package com.medical.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.config.RagProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 召回结果缓存单测：命中 / 版本号隔离 / 回填 / Redis 异常降级 / 版本递增。 */
class RecallResultCacheTest {

    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private RagProperties ragProperties;
    private ObjectMapper objectMapper;
    private RecallResultCache cache;
    private List<HybridHit> hits;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redis = Mockito.mock(StringRedisTemplate.class);
        valueOps = Mockito.mock(ValueOperations.class);
        ragProperties = new RagProperties();
        objectMapper = new ObjectMapper();
        ObjectProvider<StringRedisTemplate> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redis);
        when(redis.opsForValue()).thenReturn(valueOps);
        RecallResultCache impl = new RecallResultCache();
        impl.redisProvider = provider;
        impl.ragProperties = ragProperties;
        impl.objectMapper = objectMapper;
        cache = impl;
        hits = List.of(new HybridHit("1001", "50", "限盐饮食", "正文", "高血压", "指南",
                "国家卫健委", "v1.0", "第 1 页", "第一章", 0.8d, 0.9d, 0.855d));
    }

    @Test
    void cacheHitReturnsDeserializedHits() throws Exception {
        String key = "medical:recall:v1:3:" + QueryVectorCache.sha256Hex(
                "高血压怎么吃|5|50".getBytes(StandardCharsets.UTF_8));
        when(valueOps.get(RecallResultCache.VERSION_KEY)).thenReturn("3");
        when(valueOps.get(key)).thenReturn(objectMapper.writeValueAsString(hits));

        List<HybridHit> cached = cache.get("高血压怎么吃", 5, 50);

        assertNotNull(cached);
        assertEquals(1, cached.size());
        assertEquals("1001", cached.get(0).chunkId());
        assertEquals("限盐饮食", cached.get(0).title());
        assertEquals(0.855d, cached.get(0).score(), 1e-9);
    }

    @Test
    void versionChangeMissesOldKey() {
        when(valueOps.get(RecallResultCache.VERSION_KEY)).thenReturn("4");
        String oldKey = "medical:recall:v1:3:" + QueryVectorCache.sha256Hex(
                "高血压怎么吃|5|50".getBytes(StandardCharsets.UTF_8));
        when(valueOps.get(oldKey)).thenReturn("[...]");
        when(valueOps.get("medical:recall:v1:4:" + QueryVectorCache.sha256Hex(
                "高血压怎么吃|5|50".getBytes(StandardCharsets.UTF_8)))).thenReturn(null);

        assertNull(cache.get("高血压怎么吃", 5, 50));
    }

    @Test
    void putWritesJsonWithConfiguredTtl() {
        cache.put("高血压怎么吃", 5, 50, hits);
        verify(valueOps).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void emptyHitsAreNotCached() {
        cache.put("高血压怎么吃", 5, 50, List.of());
        verify(valueOps, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void redisFailureDegradesToNull() {
        when(valueOps.get(anyString())).thenThrow(new RuntimeException("redis down"));
        assertNull(cache.get("高血压怎么吃", 5, 50));
    }

    @Test
    void bumpVersionIncrementsGlobalVersionKey() {
        cache.bumpVersion();
        verify(valueOps).increment(eq(RecallResultCache.VERSION_KEY));
    }

    @Test
    void disabledCacheNeverTouchesRedis() {
        ragProperties.setRecallCacheEnabled(false);
        assertNull(cache.get("高血压怎么吃", 5, 50));
        verify(valueOps, never()).get(anyString());
    }
}
