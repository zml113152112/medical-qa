package com.medical;

import com.medical.ai.EmbeddingProvider;
import com.medical.config.RagProperties;
import com.medical.dubbo.provider.KnowledgeRetrievalDubboServiceImpl;
import com.medical.service.RagRetrievalService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 知识库服务 Spring 上下文启动测试（H2 + mock 检索/向量，Dubbo 在 test profile 关闭）。
 * Dubbo 提供方实现以普通对象方式直接实例化，验证召回委托与探活返回值。
 */
@SpringBootTest
@ActiveProfiles("test")
class MedicalKnowledgeApplicationTests {

    @Autowired
    private RagRetrievalService ragRetrievalService;

    @Autowired
    private RagProperties ragProperties;

    @Autowired
    private EmbeddingProvider embeddingProvider;

    @Test
    void contextLoadsWithKnowledgeBeans() {
        assertNotNull(ragRetrievalService);
        assertNotNull(ragProperties);
        assertEquals("mock-embedding", embeddingProvider.getProviderName());
        assertEquals("mock", ragProperties.getRetriever());
        // 无命中时返回空列表（不抛异常）
        assertTrue(ragRetrievalService.retrieve("什么是高血压？", 3).size() <= 3);
    }

    @Test
    void dubboProviderDelegatesToRagRetrievalAndRespondsToPing() {
        KnowledgeRetrievalDubboServiceImpl provider = new KnowledgeRetrievalDubboServiceImpl();
        provider.ragRetrievalService = ragRetrievalService;
        assertEquals("medical-qa-knowledge-service/dubbo/1.0.0", provider.ping());
        assertNotNull(provider.retrieve("什么是高血压？", 3));
        assertTrue(provider.retrieve("什么是高血压？", 3).size() <= 3);
        // 空问题与非法 topK 走默认/空结果，不抛异常
        assertTrue(provider.retrieve("  ", 3).isEmpty());
        assertTrue(provider.retrieve("什么是高血压？", 0).size() <= 3);
    }
}
