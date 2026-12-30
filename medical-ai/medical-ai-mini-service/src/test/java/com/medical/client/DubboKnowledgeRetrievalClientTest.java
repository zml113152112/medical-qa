package com.medical.client;

import com.medical.ai.KnowledgeCandidate;
import com.medical.dubbo.api.KnowledgeRetrievalDubboService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dubbo 消费端客户端单元测试：透传 provider 结果；provider 抛异常（超时/无提供者）时
 * 降级为空列表而不影响问答主流程。
 */
class DubboKnowledgeRetrievalClientTest {

    private static final KnowledgeCandidate SAMPLE = new KnowledgeCandidate(
            "c1", "d1", "高血压的基本概念",
            "高血压是以体循环动脉血压持续升高为主要特征的常见慢性疾病。",
            "《中国高血压防治指南》科普摘要", "国家心血管病中心", "v1.0", "第 1 章", 0.82d);

    @Test
    void shouldPassThroughProviderCandidates() {
        KnowledgeRetrievalDubboService stub = new KnowledgeRetrievalDubboService() {
            @Override
            public List<KnowledgeCandidate> retrieve(String question, int topK) {
                return List.of(SAMPLE);
            }

            @Override
            public String ping() {
                return "stub";
            }
        };
        DubboKnowledgeRetrievalClient client = new DubboKnowledgeRetrievalClient(stub);
        List<KnowledgeCandidate> result = client.retrieve("什么是高血压？", 3);
        assertEquals(1, result.size());
        assertEquals("c1", result.get(0).chunkId());
    }

    @Test
    void shouldDegradeToEmptyWhenProviderThrows() {
        KnowledgeRetrievalDubboService failing = new KnowledgeRetrievalDubboService() {
            @Override
            public List<KnowledgeCandidate> retrieve(String question, int topK) {
                throw new IllegalStateException("No provider available for the service");
            }

            @Override
            public String ping() {
                throw new IllegalStateException("unreachable");
            }
        };
        DubboKnowledgeRetrievalClient client = new DubboKnowledgeRetrievalClient(failing);
        assertTrue(client.retrieve("什么是高血压？", 3).isEmpty());
        assertThrows(IllegalStateException.class, failing::ping);
    }

    @Test
    void shouldShortCircuitBlankQuestionAndMissingReference() {
        DubboKnowledgeRetrievalClient client = new DubboKnowledgeRetrievalClient();
        assertTrue(client.retrieve("  ", 3).isEmpty());
        assertTrue(client.retrieve("什么是高血压？", 3).isEmpty());
    }
}
