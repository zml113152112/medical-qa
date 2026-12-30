package com.medical.rag;

import com.medical.ai.EmbeddingProvider;
import com.medical.config.EmbeddingProperties;
import com.medical.config.EsProperties;
import com.medical.config.RagProperties;
import com.medical.mapper.RagEligibleChunkMapper;
import com.medical.rag.es.EsClient;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 召回结果缓存命中时直接返回，不访问 ES/Embedding/PostgreSQL。 */
class EsHybridSearchCacheTest {

    @Test
    void cachedHitsBypassEsAndEmbedding() {
        EsClient esClient = Mockito.mock(EsClient.class);
        EmbeddingProvider embeddingProvider = Mockito.mock(EmbeddingProvider.class);
        RagEligibleChunkMapper eligibleMapper = Mockito.mock(RagEligibleChunkMapper.class);
        RecallResultCache recallCache = Mockito.mock(RecallResultCache.class);
        EsProperties esProperties = new EsProperties();
        List<HybridHit> cached = List.of(new HybridHit("1001", "50", "限盐饮食", "正文",
                "高血压", "指南", "国家卫健委", "v1.0", "第 1 页", "第一章", 0.8d, 0.9d, 0.855d));
        when(recallCache.get("高血压怎么吃", 3, esProperties.getNumCandidates())).thenReturn(cached);

        EsHybridSearchService service = new EsHybridSearchService();
        service.esClient = esClient;
        service.embeddingProvider = embeddingProvider;
        service.embeddingProperties = new EmbeddingProperties();
        service.ragProperties = new RagProperties();
        service.esProperties = esProperties;
        service.eligibleMapper = eligibleMapper;
        service.pgFallback = null;
        service.queryVectorCache = null;
        service.recallResultCache = recallCache;

        List<HybridHit> hits = service.search("高血压怎么吃", 3);

        assertEquals(1, hits.size());
        assertEquals("1001", hits.get(0).chunkId());
        verifyNoInteractions(esClient, embeddingProvider, eligibleMapper);
    }
}
