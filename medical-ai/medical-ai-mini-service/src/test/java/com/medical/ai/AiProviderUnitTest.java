package com.medical.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 小程序服务侧模型抽象单元测试（Mock 大模型实现）。
 * Embedding / Rerank 已随知识库域迁移到 knowledge-service。
 */
class AiProviderUnitTest {

    @Test
    void mockModelProviderShouldGenerateScienceAnswer() {
        ModelProvider provider = new MockModelProvider();
        String answer = provider.chat("什么是高血压？");
        assertEquals("mock", provider.getProviderName());
        assertTrue(answer.contains("什么是高血压"));
        assertTrue(answer.contains("健康科普"));
        assertFalse(answer.contains("我诊断"));
    }
}
