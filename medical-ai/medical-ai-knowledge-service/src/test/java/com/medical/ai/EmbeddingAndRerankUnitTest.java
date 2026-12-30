package com.medical.ai;

import com.medical.config.EmbeddingProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 知识库服务侧 Embedding / Rerank 单元测试（Mock 实现）。
 */
class EmbeddingAndRerankUnitTest {

    @Test
    void mockEmbeddingShouldBeDeterministicAndNormalized() {
        EmbeddingProperties properties = new EmbeddingProperties();
        EmbeddingProvider provider = new MockEmbeddingProvider();
        float[] first = provider.embed("高血压");
        float[] second = provider.embed("高血压");
        assertEquals(MockEmbeddingProvider.MOCK_DIMENSION, first.length);
        for (int i = 0; i < first.length; i++) {
            assertEquals(first[i], second[i], 1e-6f);
        }
        double norm = 0.0d;
        for (float v : first) {
            norm += v * v;
        }
        assertEquals(1.0d, norm, 1e-4);
        assertEquals("mock-embedding", provider.getProviderName());
        assertEquals(512, properties.getDimension());
    }

    @Test
    void mockRerankShouldSortByScoreDescending() {
        RerankProvider provider = new MockRerankProvider();
        List<KnowledgeCandidate> candidates = List.of(
                new KnowledgeCandidate("c1", "d1", "无关标题", "毫无关系的内容", "s", "p", "v1", "1", 0.1d),
                new KnowledgeCandidate("c2", "d2", "高血压的基本概念", "高血压是常见慢性疾病", "s", "p", "v1", "2", 0.1d));
        List<KnowledgeCandidate> result = provider.rerank("什么是高血压", candidates);
        assertEquals(2, result.size());
        assertEquals("c2", result.get(0).chunkId());
        assertTrue(result.get(0).score() >= result.get(1).score());
        assertEquals("mock-rerank", provider.getProviderName());
    }
}
