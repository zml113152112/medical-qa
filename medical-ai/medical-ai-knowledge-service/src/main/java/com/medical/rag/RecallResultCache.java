package com.medical.rag;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.config.RagProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import jakarta.annotation.Resource;
/**
 * 召回结果短 TTL 缓存：相同 question + topK + numCandidates 直接返回命中列表，不访问 ES。
 *
 * <p>一致性：文档发布/下线/删除/审核等索引变更由 {@link com.medical.rag.es.EsSyncService} 在同步成功后
 * 调用 {@link #bumpVersion()} 递增全局版本号，key 携带版本号，旧 key 自然失效并依赖 TTL 回收。
 * Redis 不可用或异常时自动降级为直查 ES，不影响主链路。</p>
 */
@Component
@Slf4j
public class RecallResultCache {

    static final String VERSION_KEY = "medical:recall:ver";
    private static final String PREFIX = "medical:recall:v1:";

    @Resource
    public ObjectProvider<StringRedisTemplate> redisProvider;
    @Resource
    public RagProperties ragProperties;
    @Resource
    public ObjectMapper objectMapper;
    private volatile boolean redisDisabled = false;
    private volatile long disabledUntil = 0L;

    /** 命中返回命中列表；未命中/未启用/异常返回 null。 */
    public List<HybridHit> get(String question, int topK, int numCandidates) {
        if (question == null || question.isBlank()) return null;
        StringRedisTemplate redis = usableRedis();
        if (redis == null) return null;
        try {
            String key = key(redis, question, topK, numCandidates);
            String json = redis.opsForValue().get(key);
            if (json == null) return null;
            return objectMapper.readValue(json, new TypeReference<List<HybridHit>>() {});
        } catch (Exception e) {
            markFailure("读取", e);
            return null;
        }
    }

    public void put(String question, int topK, int numCandidates, List<HybridHit> hits) {
        if (question == null || question.isBlank() || hits == null || hits.isEmpty()) return;
        StringRedisTemplate redis = usableRedis();
        if (redis == null) return;
        try {
            String key = key(redis, question, topK, numCandidates);
            redis.opsForValue().set(key, objectMapper.writeValueAsString(hits),
                    Duration.ofSeconds(Math.max(1L, ragProperties.getRecallCacheTtlSeconds())));
        } catch (Exception e) {
            markFailure("写入", e);
        }
    }

    /** 文档索引变更后递增全局版本号，使旧缓存 key 失效（旧 key 依赖 TTL 自然回收）。 */
    public void bumpVersion() {
        StringRedisTemplate redis = usableRedis();
        if (redis == null) return;
        try {
            redis.opsForValue().increment(VERSION_KEY);
        } catch (Exception e) {
            markFailure("版本递增", e);
        }
    }

    private String key(StringRedisTemplate redis, String question, int topK, int numCandidates) {
        String ver = redis.opsForValue().get(VERSION_KEY);
        String version = ver == null || ver.isBlank() ? "0" : ver;
        String raw = question.trim() + "|" + topK + "|" + numCandidates;
        return PREFIX + version + ":" + QueryVectorCache.sha256Hex(raw.getBytes(StandardCharsets.UTF_8));
    }

    private StringRedisTemplate usableRedis() {
        if (!ragProperties.isRecallCacheEnabled()) return null;
        if (redisDisabled) {
            if (System.currentTimeMillis() < disabledUntil) return null;
            redisDisabled = false;
        }
        if (redisProvider == null) return null;
        return redisProvider.getIfAvailable();
    }

    private void markFailure(String op, Exception e) {
        log.debug("召回结果缓存{}失败，降级直查 ES: {}", op, e.getMessage());
        redisDisabled = true;
        disabledUntil = System.currentTimeMillis() + 60_000L;
    }
}
