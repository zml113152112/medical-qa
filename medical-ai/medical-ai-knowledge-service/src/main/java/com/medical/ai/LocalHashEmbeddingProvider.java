package com.medical.ai;

import com.medical.config.EmbeddingProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
/**
 * 第三阶段默认 Embedding 实现：1536 维离线确定性哈希向量。
 *
 * <p>用字符 + 相邻二元组哈希到固定桶并做 L2 归一化，保证「同文本必得同向量」、
 * 入库向量与查询向量在同一空间，且无需网络与 API 密钥即可跑通 pgvector 全链路。
 * 这是<b>工程验证用</b>的确定性编码，不是语义模型；真实语义检索请切到
 * {@link OpenAiCompatibleEmbeddingProvider} 并执行全量重建（/vectorization/reindex）。</p>
 */
@Component
@ConditionalOnProperty(prefix = "medical.ai.embedding", name = "provider",
        havingValue = "local-hash", matchIfMissing = true)
public class LocalHashEmbeddingProvider implements EmbeddingProvider {

    @Resource
    public EmbeddingProperties properties;

    private int dimension;

    @PostConstruct
    public void init() {
        this.dimension = properties.getDimension();
    }

    @Override
    public float[] embed(String text) {
        float[] vector = new float[dimension];
        if (text == null || text.isBlank()) {
            return vector;
        }
        String normalized = text.trim();
        int len = normalized.length();
        for (int i = 0; i < len; i++) {
            char c = normalized.charAt(i);
            add(vector, hash(c, 0), 1.0f);
            if (i + 1 < len) {
                add(vector, hash(c, normalized.charAt(i + 1)), 1.5f);
            }
        }
        // 英文/数字词整体特征，增强词形区分度
        byte[] bytes = normalized.getBytes(StandardCharsets.UTF_8);
        int word = 0;
        for (byte b : bytes) {
            if (Character.isLetterOrDigit(b & 0xFF)) {
                word = word * 31 + (b & 0xFF);
            } else if (word != 0) {
                add(vector, Math.floorMod(word, dimension), 0.8f);
                word = 0;
            }
        }
        if (word != 0) add(vector, Math.floorMod(word, dimension), 0.8f);

        double norm = 0.0d;
        for (float v : vector) norm += v * v;
        if (norm > 0) {
            float scale = (float) (1.0d / Math.sqrt(norm));
            for (int i = 0; i < vector.length; i++) vector[i] *= scale;
        }
        return vector;
    }

    private void add(float[] vector, int bucket, float weight) {
        vector[Math.floorMod(bucket, dimension)] += weight;
    }

    private int hash(char a, int b) {
        int h = 17;
        h = h * 31 + a;
        h = h * 31 + b;
        h ^= (h >>> 16);
        return Math.floorMod(h, dimension);
    }

    @Override
    public String getProviderName() {
        return "local-hash-" + dimension;
    }
}
