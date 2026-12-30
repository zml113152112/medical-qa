package com.medical.rag;

import com.medical.ai.EmbeddingProvider;
import com.medical.config.EmbeddingProperties;
import com.medical.config.RagProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 查询向量缓存单测：命中 / 回填 / Redis 异常降级 / 编解码往返。 */
class QueryVectorCacheTest {

    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private EmbeddingProvider embeddingProvider;
    private RagProperties ragProperties;
    private EmbeddingProperties embeddingProperties;
    private QueryVectorCache cache;
    private float[] vector;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redis = Mockito.mock(StringRedisTemplate.class);
        valueOps = Mockito.mock(ValueOperations.class);
        embeddingProvider = Mockito.mock(EmbeddingProvider.class);
        ragProperties = new RagProperties();
        embeddingProperties = new EmbeddingProperties();
        embeddingProperties.setDimension(4);
        vector = new float[]{0.1f, -0.2f, 0.3f, 0.4f};
        ObjectProvider<StringRedisTemplate> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redis);
        when(redis.opsForValue()).thenReturn(valueOps);
        QueryVectorCache impl = new QueryVectorCache();
        impl.redisProvider = provider;
        impl.ragProperties = ragProperties;
        impl.embeddingProperties = embeddingProperties;
        impl.embeddingProvider = embeddingProvider;
        cache = impl;
    }

    @Test
    void encodeDecodeRoundTrip() {
        assertArrayEquals(vector, QueryVectorCache.decode(QueryVectorCache.encode(vector)), 1e-6f);
    }

    @Test
    void cacheKeyIsolatedByProviderModelAndDimension() {
        String a = QueryVectorCache.cacheKey("高血压", "openai-compatible", "text-embedding-3-small", 1536);
        String b = QueryVectorCache.cacheKey("高血压", "openai-compatible", "text-embedding-3-large", 1536);
        String c = QueryVectorCache.cacheKey("高血压", "local-hash", "", 512);
        assertNotEquals(a, b);
        assertNotEquals(a, c);
        assertEquals(a, QueryVectorCache.cacheKey("高血压", "openai-compatible", "text-embedding-3-small", 1536));
    }

    @Test
    void cacheHitSkipsEmbeddingProvider() {
        when(valueOps.get(cache.cacheKey("高血压怎么控制")))
                .thenReturn(QueryVectorCache.encode(vector));
        assertArrayEquals(vector, cache.getOrEmbed("高血压怎么控制"), 1e-6f);
        verify(embeddingProvider, never()).embed(anyString());
    }

    @Test
    void cacheMissCallsEmbeddingAndWritesBack() {
        when(valueOps.get(anyString())).thenReturn(null);
        when(embeddingProvider.embed("高血压怎么控制")).thenReturn(vector);
        assertArrayEquals(vector, cache.getOrEmbed("高血压怎么控制"), 1e-6f);
        verify(embeddingProvider).embed("高血压怎么控制");
        verify(valueOps).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void redisFailureDegradesToLiveEmbedding() {
        when(valueOps.get(anyString())).thenThrow(new RuntimeException("redis down"));
        when(embeddingProvider.embed("高血压怎么控制")).thenReturn(vector);
        assertArrayEquals(vector, cache.getOrEmbed("高血压怎么控制"), 1e-6f);
        verify(embeddingProvider).embed("高血压怎么控制");
    }

    @Test
    void disabledCacheCallsEmbeddingDirectly() {
        ragProperties.setQueryVectorCacheEnabled(false);
        when(embeddingProvider.embed("高血压怎么控制")).thenReturn(vector);
        assertArrayEquals(vector, cache.getOrEmbed("高血压怎么控制"), 1e-6f);
        verify(valueOps, never()).get(anyString());
        assertTrue(ragProperties.getQueryVectorCacheTtlSeconds() > 0);
        assertEquals(4, embeddingProperties.getDimension());
    }
}
