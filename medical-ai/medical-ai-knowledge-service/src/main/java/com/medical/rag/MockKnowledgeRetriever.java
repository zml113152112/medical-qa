package com.medical.rag;

import com.medical.ai.EmbeddingProvider;
import com.medical.ai.KnowledgeCandidate;
import com.medical.utils.KeywordMatcher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

import jakarta.annotation.Resource;
/**
 * 第一阶段 Mock 混合检索：关键词（全文）得分 + Mock Embedding 余弦相似度加权。
 *
 * <p>内置的 Mock 知识均标记为"审核通过且已发布"，模拟 v_rag_eligible_chunks 视图的过滤结果。
 * 第三阶段接入 pgvector / Elasticsearch 后替换本实现，业务层无需改动。</p>
 */
@Component
@ConditionalOnProperty(prefix = "medical.rag", name = "retriever", havingValue = "mock")
public class MockKnowledgeRetriever implements KnowledgeRetriever {

    private static final double LEXICAL_WEIGHT = 0.6d;
    private static final double VECTOR_WEIGHT = 0.4d;

    private static final List<KnowledgeCandidate> MOCK_CORPUS = List.of(
            new KnowledgeCandidate("MOCK-CHUNK-001", "MOCK-DOC-001", "高血压的基本概念",
                    "高血压是以体循环动脉血压持续升高为主要特征的常见慢性疾病。了解血压水平、定期测量、保持低盐饮食与规律运动是常见的健康管理常识。",
                    "《中国高血压防治指南》科普摘要", "国家心血管病中心", "v1.0", "第 1 章", 0.0d),
            new KnowledgeCandidate("MOCK-CHUNK-002", "MOCK-DOC-002", "糖尿病的日常管理常识",
                    "糖尿病是一组以血糖水平升高为特征的代谢性疾病。合理膳食、规律运动、遵医嘱监测血糖属于常见健康管理内容。",
                    "《糖尿病健康管理科普读本》", "中华医学会糖尿病学分会", "v1.0", "第 2 节", 0.0d),
            new KnowledgeCandidate("MOCK-CHUNK-003", "MOCK-DOC-003", "普通感冒的常见常识",
                    "普通感冒多由病毒引起，通常具有自限性。注意休息、补充水分、保持室内通风是常见的一般护理常识。",
                    "《常见呼吸道疾病科普手册》", "中国疾控中心", "v1.0", "第 3 章", 0.0d),
            new KnowledgeCandidate("MOCK-CHUNK-004", "MOCK-DOC-004", "布洛芬说明书知识（科普）",
                    "布洛芬属于非甾体抗炎药类，常见于解热镇痛类药品说明书。使用前应阅读说明书并咨询医生或药师，注意禁忌与注意事项。",
                    "《常见非处方药说明书知识汇编》", "国家药监局科普资料", "v1.0", "第 5 章", 0.0d),
            new KnowledgeCandidate("MOCK-CHUNK-005", "MOCK-DOC-005", "血常规检查的常见指标含义",
                    "血常规是常见的血液检查项目，报告中包含白细胞、红细胞、血红蛋白、血小板等指标。单项指标不能单独用于判断某种疾病，应结合临床由医生综合解读。",
                    "《临床检验报告科普解读》", "中华医学会检验医学分会", "v1.0", "第 4 章", 0.0d)
    );

    @Resource
    public EmbeddingProvider embeddingProvider;

    @Override
    public List<KnowledgeCandidate> retrieve(String question, int topK) {
        if (question == null || question.isBlank() || topK <= 0) {
            return List.of();
        }
        float[] queryVector = embeddingProvider.embed(question);
        return MOCK_CORPUS.stream()
                // 全文检索门槛：无任何关键词重叠的文档不得进入候选集
                .filter(c -> KeywordMatcher.keywordScore(c.title() + c.content(), question) > 0)
                .map(c -> {
                    double lexical = KeywordMatcher.keywordScore(c.title() + c.content(), question);
                    double vector = cosine(queryVector, embeddingProvider.embed(c.title() + c.content()));
                    return c.withScore(LEXICAL_WEIGHT * lexical + VECTOR_WEIGHT * Math.max(0, vector));
                })
                .filter(c -> c.score() > 0)
                .sorted(Comparator.comparingDouble(KnowledgeCandidate::score).reversed())
                .limit(topK)
                .toList();
    }

    private double cosine(float[] a, float[] b) {
        if (a.length != b.length) {
            return 0.0d;
        }
        double dot = 0.0d;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
        }
        // MockEmbeddingProvider 输出已归一化
        return dot;
    }
}
