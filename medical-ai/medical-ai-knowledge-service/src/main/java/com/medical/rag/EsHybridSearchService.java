package com.medical.rag;

import com.medical.ai.EmbeddingProvider;
import com.medical.config.EmbeddingProperties;
import com.medical.config.EsProperties;
import com.medical.config.RagProperties;
import com.medical.entity.RagEligibleChunk;
import com.medical.mapper.RagEligibleChunkMapper;
import com.medical.rag.es.EsClient;
import com.medical.rag.es.EsHit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

import jakarta.annotation.Resource;
/**
 * ES 混合召回（retriever = es）：BM25 词法路 + kNN 向量路并发 → 归一化加权融合 → PG 白名单回查 → 组装命中。
 *
 * <p>设计要点：<b>ES 负责「找得到」，PostgreSQL 负责「给得对」</b>。</p>
 * <ul>
 *   <li>两路查询只取回 {@code chunk_id} 与分数，分数按现网量纲归一：向量路 ES kNN 分为 (1+cos)/2，
 *       还原为 cosine 相似度并裁剪到 [0,1]；词法路 BM25 无上界，取批内最大值归一。融合沿用
 *       {@code lexical-weight(0.45) * 词法 + vector-weight(0.55) * 向量} 与 {@code min-score(0.12)}，
 *       Rerank 权重无需重标。</li>
 *   <li>命中的 {@code chunk_id} 必须回查 {@code v_rag_eligible_chunks}：已下线、已驳回、已过期或切片停用的
 *       副本（ES 可见性滞后）在此丢弃；正文与元数据一律取 PG 行，不信任 ES 副本的旧内容。</li>
 *   <li>单路异常只降级该路；两路皆失败（或两路均无候选）时按 {@code medical.rag.es.fallback}
 *       回退现网 {@link HybridSearchService}（pgvector）。</li>
 * </ul>
 */
@Service
@Primary
@ConditionalOnProperty(prefix = "medical.rag", name = "retriever", havingValue = "es")
@Slf4j
public class EsHybridSearchService implements HybridSearchEngine {

    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private static final int MAX_RESULT = 100;

    @Resource
    public EsClient esClient;
    @Resource
    public EmbeddingProvider embeddingProvider;
    @Resource
    public EmbeddingProperties embeddingProperties;
    @Resource
    public RagProperties ragProperties;
    @Resource
    public EsProperties esProperties;
    @Resource
    public RagEligibleChunkMapper eligibleMapper;
    @Resource
    public HybridSearchService pgFallback;
    @Resource
    public QueryVectorCache queryVectorCache;
    @Resource
    public RecallResultCache recallResultCache;

    @Override
    public String name() {
        return "es";
    }

    @Override
    public List<HybridHit> search(String question, int topK) {
        if (question == null || question.isBlank() || topK <= 0) {
            return List.of();
        }
        int numCandidates = esProperties.getNumCandidates();
        if (recallResultCache != null) {
            List<HybridHit> cached = recallResultCache.get(question, topK, numCandidates);
            if (cached != null) {
                return cached;
            }
        }
        int size = Math.min(Math.max(topK * 4, ragProperties.getCandidateSize()), MAX_RESULT);

        // 1) 词法路（BM25）与向量路（kNN）并发；单路失败只降级该路
        CompletableFuture<List<EsHit>> lexicalFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return esClient.bm25(question, esProperties.getFields(), size);
            } catch (Exception e) {
                log.warn("ES 词法召回失败（将仅使用向量路）: {}", e.getMessage());
                return null;
            }
        });
        float[] queryVector = embedQuery(question);
        CompletableFuture<List<EsHit>> vectorFuture = queryVector == null
                ? CompletableFuture.completedFuture(null)
                : CompletableFuture.supplyAsync(() -> {
                    try {
                        return esClient.knn(queryVector, size, esProperties.getNumCandidates());
                    } catch (Exception e) {
                        log.warn("ES 向量召回失败（将仅使用词法路）: {}", e.getMessage());
                        return null;
                    }
                });
        List<EsHit> lexicalHits = lexicalFuture.join();
        List<EsHit> vectorHits = vectorFuture.join();

        if (lexicalHits == null && vectorHits == null) {
            return fallback(question, topK, "ES 两路召回均失败");
        }

        // 2) 归一到 [0,1]：词法取批内最大值归一，向量由 (1+cos)/2 还原 cosine
        Map<String, Double> lexical = new LinkedHashMap<>();
        if (lexicalHits != null && !lexicalHits.isEmpty()) {
            double max = lexicalHits.stream().mapToDouble(EsHit::rawScore).filter(s -> s > 0).max().orElse(0.0d);
            if (max > 0) {
                for (EsHit hit : lexicalHits) {
                    lexical.merge(hit.chunkId(), clamp(hit.rawScore() / max), Math::max);
                }
            }
        }
        Map<String, Double> vector = new LinkedHashMap<>();
        if (vectorHits != null) {
            for (EsHit hit : vectorHits) {
                vector.merge(hit.chunkId(), clamp(2.0d * hit.rawScore() - 1.0d), Math::max);
            }
        }
        Set<String> ids = new LinkedHashSet<>();
        ids.addAll(lexical.keySet());
        ids.addAll(vector.keySet());
        if (ids.isEmpty()) {
            return fallback(question, topK, "ES 索引无命中");
        }

        // 3) PG 白名单回查（合规闸门）：只接受数字 chunk_id 且仍在 v_rag_eligible_chunks 中的切片
        List<Long> numericIds = new ArrayList<>();
        for (String id : ids) {
            if (DIGITS.matcher(id).matches()) {
                numericIds.add(Long.parseLong(id));
            }
        }
        if (numericIds.isEmpty()) {
            log.debug("ES 命中均为非 PG 切片（样例/外部文档），已全部丢弃: {}", ids);
            return List.of();
        }
        Map<Long, RagEligibleChunk> eligibleById = new HashMap<>();
        for (RagEligibleChunk row : eligibleMapper.selectEligibleByIds(numericIds)) {
            if (row != null && row.getChunkId() != null) {
                eligibleById.put(row.getChunkId(), row);
            }
        }

        // 4) 加权融合 + 阈值过滤 + 用 PG 行组装命中
        List<HybridHit> hits = new ArrayList<>();
        int discarded = 0;
        for (String id : ids) {
            if (!DIGITS.matcher(id).matches()) {
                continue;
            }
            RagEligibleChunk row = eligibleById.get(Long.parseLong(id));
            if (row == null) {
                discarded++;
                continue;
            }
            double lex = lexical.getOrDefault(id, 0.0d);
            double vec = vector.getOrDefault(id, 0.0d);
            double score = ragProperties.getLexicalWeight() * lex + ragProperties.getVectorWeight() * vec;
            if (score < ragProperties.getMinScore()) {
                continue;
            }
            String source = StringUtils.hasText(row.getDocumentTitle()) ? row.getDocumentTitle() : row.getSource();
            String title = StringUtils.hasText(row.getChunkTitle()) ? row.getChunkTitle() : source;
            hits.add(new HybridHit(
                    id,
                    row.getDocumentId() == null ? null : String.valueOf(row.getDocumentId()),
                    title,
                    row.getContent(),
                    row.getDocumentTitle(),
                    source,
                    row.getPublisher(),
                    row.getVersion(),
                    row.getSourcePage(),
                    row.getSectionPath(),
                    lex, vec, score));
        }
        if (discarded > 0) {
            log.info("ES 命中 {} 条中 {} 条未通过 PG 白名单回查（已下线/过期/停用或非 PG 切片），已丢弃", ids.size(), discarded);
        }
        hits.sort(Comparator.comparingDouble(HybridHit::score).reversed());
        List<HybridHit> limited = hits.stream().limit(topK).toList();
        if (recallResultCache != null && !limited.isEmpty()) {
            recallResultCache.put(question, topK, numCandidates, limited);
        }
        return limited;
    }

    private float[] embedQuery(String question) {
        try {
            float[] vector = queryVectorCache == null
                    ? embeddingProvider.embed(question)
                    : queryVectorCache.getOrEmbed(question);
            if (vector == null || vector.length != embeddingProperties.getDimension()) {
                log.warn("查询向量维度 {} 与配置 {} 不一致，跳过向量召回",
                        vector == null ? 0 : vector.length, embeddingProperties.getDimension());
                return null;
            }
            return vector;
        } catch (Exception e) {
            log.warn("查询向量生成失败（将仅使用词法路）: {}", e.getMessage());
            return null;
        }
    }

    private List<HybridHit> fallback(String question, int topK, String reason) {
        if ("pgvector".equalsIgnoreCase(esProperties.getFallback())) {
            log.warn("{}，降级为 pgvector 召回", reason);
            return pgFallback == null ? List.of() : pgFallback.search(question, topK);
        }
        log.warn("{}，且 fallback={} 未启用降级，返回空结果", reason, esProperties.getFallback());
        return List.of();
    }

    private double clamp(double value) {
        return Math.max(0.0d, Math.min(1.0d, value));
    }
}
