package com.medical.rag;

import com.medical.ai.EmbeddingProvider;
import com.medical.config.EmbeddingProperties;
import com.medical.config.RagProperties;
import com.medical.mapper.RagSearchMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.annotation.Resource;
/**
 * 第三阶段混合检索核心：词法召回（pg_trgm/ILIKE）+ 向量召回（pgvector 余弦）+ 加权融合。
 *
 * <p>所有召回都经过 v_rag_eligible_chunks 白名单，落实「知识权限过滤」；
 * 与 VectorizationService 共用 EmbeddingProvider，保证入库/查询向量空间一致。
 * PgVectorKnowledgeRetriever 与 RAG 调试接口都委托本服务。</p>
 */
@Service
@Slf4j
public class HybridSearchService implements HybridSearchEngine {

    private static final double LEXICAL_THRESHOLD = 0.05d;
    private static final List<String> QUESTION_WORDS = Arrays.asList(
            "什么是", "什么叫", "请问", "为什么", "怎么样", "怎么办", "如何", "怎么", "怎样",
            "告诉我", "有关的", "关于", "一下", "是不是", "有没有", "的", "吗", "呢");

    @Resource
    public RagSearchMapper ragSearchMapper;
    @Resource
    public EmbeddingProvider embeddingProvider;
    @Resource
    public EmbeddingProperties embeddingProperties;
    @Resource
    public RagProperties ragProperties;
    @Resource
    public QueryVectorCache queryVectorCache;

    @Override
    public String name() {
        return "pgvector";
    }

    /** 混合检索，返回带词法/向量/融合分的命中列表（按融合分降序）。 */
    @Override
    public List<HybridHit> search(String question, int topK) {
        if (question == null || question.isBlank() || topK <= 0) return List.of();
        int size = Math.min(Math.max(topK * 4, ragProperties.getCandidateSize()), 100);
        String keyword = extractKeyword(question);
        Map<Long, RagSearchMapper.RagHit> meta = new HashMap<>();
        Map<Long, Double> lexical = new HashMap<>();
        Map<Long, Double> vector = new HashMap<>();

        // 1. 词法召回
        try {
            for (RagSearchMapper.RagHit hit : ragSearchMapper.lexicalSearch(question, keyword, LEXICAL_THRESHOLD, size)) {
                if (hit.getChunkId() == null) continue;
                meta.putIfAbsent(hit.getChunkId(), hit);
                lexical.merge(hit.getChunkId(), clamp(hit.getLexicalScore()), Math::max);
            }
        } catch (Exception e) {
            log.warn("词法召回失败（将退化为纯向量检索）: {}", e.getMessage());
        }

        // 2. 向量召回
        try {
            float[] qv = queryVectorCache == null
                    ? embeddingProvider.embed(question)
                    : queryVectorCache.getOrEmbed(question);
            if (qv.length != embeddingProperties.getDimension()) {
                log.warn("查询向量维度 {} 与配置 {} 不一致，跳过向量召回", qv.length, embeddingProperties.getDimension());
            } else {
                for (RagSearchMapper.RagHit hit : ragSearchMapper.vectorSearch(
                        toVectorLiteral(qv), size, embeddingProperties.getDimension())) {
                    if (hit.getChunkId() == null) continue;
                    meta.putIfAbsent(hit.getChunkId(), hit);
                    vector.merge(hit.getChunkId(), clamp(hit.getVectorScore()), Math::max);
                }
            }
        } catch (Exception e) {
            log.warn("向量召回失败（将退化为纯词法检索）: {}", e.getMessage());
        }

        // 3. 加权融合
        List<HybridHit> hits = new ArrayList<>();
        for (Map.Entry<Long, RagSearchMapper.RagHit> entry : meta.entrySet()) {
            RagSearchMapper.RagHit hit = entry.getValue();
            double lex = lexical.getOrDefault(entry.getKey(), 0.0d);
            double vec = vector.getOrDefault(entry.getKey(), 0.0d);
            double score = ragProperties.getLexicalWeight() * lex + ragProperties.getVectorWeight() * vec;
            if (score < ragProperties.getMinScore()) continue;
            String source = hit.getDocumentTitle() != null && !hit.getDocumentTitle().isBlank()
                    ? hit.getDocumentTitle() : hit.getSource();
            hits.add(new HybridHit(
                    String.valueOf(entry.getKey()),
                    hit.getDocumentId() == null ? null : String.valueOf(hit.getDocumentId()),
                    hit.getChunkTitle() == null || hit.getChunkTitle().isBlank() ? source : hit.getChunkTitle(),
                    hit.getContent(),
                    hit.getDocumentTitle(), source, hit.getPublisher(), hit.getVersion(),
                    hit.getSourcePage(), hit.getSectionPath(), lex, vec, score));
        }
        hits.sort(Comparator.comparingDouble(HybridHit::score).reversed());
        return hits.stream().limit(topK).toList();
    }

    public String getEmbeddingProviderName() {
        return embeddingProvider.getProviderName();
    }

    private double clamp(Double value) {
        if (value == null) return 0.0d;
        return Math.max(0.0d, Math.min(1.0d, value));
    }

    /** 从问题中抽取核心关键词用于 ILIKE 子串召回（去掉疑问词、标点，取最长片段）。 */
    private String extractKeyword(String question) {
        String text = question.replaceAll("[?？，,。.!！、；;：:\\s]+", " ").trim();
        for (String word : QUESTION_WORDS) text = text.replace(word, " ");
        String best = "";
        for (String part : text.split("\\s+")) {
            if (part.length() > best.length()) best = part;
        }
        if (best.isBlank()) best = question.trim();
        return best.length() > 50 ? best.substring(0, 50) : best.toLowerCase(Locale.ROOT);
    }

    private String toVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 9 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format(Locale.ROOT, "%.6f", vector[i]));
        }
        return sb.append(']').toString();
    }
}
