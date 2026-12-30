package com.medical.rag;

import com.medical.ai.EmbeddingProvider;
import com.medical.config.EmbeddingProperties;
import com.medical.config.RagProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;

import jakarta.annotation.Resource;
/**
 * 查询向量缓存（P0 性能优化）：缓存 question → 512 维 float[]，避免重复请求本地 Embedding 服务。
 *
 * <p>向量只依赖问题文本，不依赖知识库内容，因此缓存无数据一致性风险；Redis 不可用或缓存异常时
 * 自动降级为实时向量化，不影响主链路。</p>
 */
@Component
@Slf4j
public class QueryVectorCache {

    /** v2：key 中加入 provider/model/dimension，切换 Embedding 模型不会命中旧向量（CR-014） */
    private static final String PREFIX = "medical:qvec:v2:";

    @Resource
    public ObjectProvider<StringRedisTemplate> redisProvider;
    @Resource
    public RagProperties ragProperties;
    @Resource
    public EmbeddingProperties embeddingProperties;
    @Resource
    public EmbeddingProvider embeddingProvider;
    private volatile boolean redisDisabled = false;
    private volatile long disabledUntil = 0L;

    /** 优先读缓存，未命中则调用 EmbeddingProvider 并回填。 */
    public float[] getOrEmbed(String question) {
        if (question == null || question.isBlank()) {
            return null;
        }
        String key = key(question);
        StringRedisTemplate redis = usableRedis();
        if (redis != null) {
            try {
                String cached = redis.opsForValue().get(key);
                if (cached != null) {
                    float[] vector = decode(cached);
                    if (vector != null && vector.length == embeddingProperties.getDimension()) {
                        return vector;
                    }
                }
            } catch (Exception e) {
                markRedisFailure("读取", e);
            }
        }

        float[] vector = embeddingProvider.embed(question);
        if (vector != null && vector.length == embeddingProperties.getDimension() && redis != null) {
            try {
                redis.opsForValue().set(key, encode(vector),
                        Duration.ofSeconds(Math.max(1L, ragProperties.getQueryVectorCacheTtlSeconds())));
            } catch (Exception e) {
                markRedisFailure("写入", e);
            }
        }
        return vector;
    }

    private StringRedisTemplate usableRedis() {
        if (!ragProperties.isQueryVectorCacheEnabled()) return null;
        if (redisDisabled) {
            if (System.currentTimeMillis() < disabledUntil) return null;
            redisDisabled = false;
        }
        if (redisProvider == null) return null;
        return redisProvider.getIfAvailable();
    }

    private void markRedisFailure(String op, Exception e) {
        log.debug("查询向量缓存{}失败，降级实时向量化: {}", op, e.getMessage());
        redisDisabled = true;
        disabledUntil = System.currentTimeMillis() + 60_000L;
    }

    /** 外部预热/失效用：必须显式传入模型标识，避免与当前实例配置不一致。 */
    public static String cacheKey(String question, String provider, String model, int dimension) {
        String identity = (provider == null ? "unknown" : provider.trim()) + "|"
                + (model == null ? "" : model.trim()) + "|" + dimension;
        return PREFIX + sha256Hex(identity.getBytes(StandardCharsets.UTF_8)) + ":"
                + sha256Hex(question.trim().getBytes(StandardCharsets.UTF_8));
    }

    /** 与 QueryVectorCache 的 key 一致，便于外部预热/失效。 */
    public String cacheKey(String question) {
        EmbeddingProperties cfg = embeddingProperties;
        String provider = cfg == null ? "unknown" : cfg.getProvider();
        String model = cfg == null || cfg.getOpenai() == null ? "" : cfg.getOpenai().getModel();
        int dimension = cfg == null ? 0 : cfg.getDimension();
        return cacheKey(question, provider, model, dimension);
    }

    private String key(String question) {
        return cacheKey(question);
    }

    static float[] decode(String base64) {
        try {
            byte[] bytes = Base64.getDecoder().decode(base64);
            if (bytes.length % 4 != 0) return null;
            ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            float[] vector = new float[bytes.length / 4];
            for (int i = 0; i < vector.length; i++) vector[i] = buffer.getFloat();
            return vector;
        } catch (Exception e) {
            return null;
        }
    }

    static String encode(float[] vector) {
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : vector) buffer.putFloat(v);
        return Base64.getEncoder().encodeToString(buffer.array());
    }

    static String sha256Hex(byte[] input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(java.util.Arrays.hashCode(input));
        }
    }
}
