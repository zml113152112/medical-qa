package com.medical.ai;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * 第一阶段 Mock Embedding：基于字符哈希生成确定性、归一化的低维向量。
 * 仅用于跑通接口流程，不用于真实语义检索。
 */
@Component
@ConditionalOnProperty(prefix = "medical.ai.embedding", name = "provider", havingValue = "mock")
public class MockEmbeddingProvider implements EmbeddingProvider {

    /** Mock 向量维度（真实维度由后续模型确定） */
    public static final int MOCK_DIMENSION = 8;

    @Override
    public float[] embed(String text) {
        float[] vector = new float[MOCK_DIMENSION];
        if (text == null || text.isBlank()) {
            return vector;
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            vector[i % MOCK_DIMENSION] += (bytes[i] & 0xFF) / 255.0f;
        }
        double norm = 0.0d;
        for (float v : vector) {
            norm += v * v;
        }
        if (norm > 0) {
            float scale = (float) (1.0d / Math.sqrt(norm));
            for (int i = 0; i < vector.length; i++) {
                vector[i] *= scale;
            }
        }
        return vector;
    }

    @Override
    public String getProviderName() {
        return "mock-embedding";
    }
}
