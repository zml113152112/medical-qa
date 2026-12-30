package com.medical.rag;

import com.medical.ai.EmbeddingProvider;
import com.medical.ai.KnowledgeCandidate;
import com.medical.config.EmbeddingProperties;
import com.medical.config.EsProperties;
import com.medical.config.RagProperties;
import com.medical.entity.RagEligibleChunk;
import com.medical.mapper.RagEligibleChunkMapper;
import com.medical.rag.es.EsClient;
import com.medical.rag.es.EsHit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** EsHybridSearchService 单测：归一化与加权融合、PG 白名单回查闸门、单路/整链降级。 */
class EsHybridSearchServiceTest {

    private EsClient esClient;
    private RagEligibleChunkMapper eligibleMapper;
    private HybridSearchService pgFallback;
    private EmbeddingProvider embeddingProvider;
    private RagProperties ragProperties;
    private EsProperties esProperties;
    private EmbeddingProperties embeddingProperties;
    private EsHybridSearchService service;

    @BeforeEach
    void setUp() {
        esClient = mock(EsClient.class);
        eligibleMapper = mock(RagEligibleChunkMapper.class);
        pgFallback = mock(HybridSearchService.class);
        embeddingProvider = new EmbeddingProvider() {
            @Override
            public float[] embed(String text) {
                return new float[]{0.1f, 0.2f, 0.3f};
            }

            @Override
            public String getProviderName() {
                return "stub-embedding";
            }
        };
        ragProperties = new RagProperties();
        esProperties = new EsProperties();
        esProperties.setFields(List.of("chunk_title^3", "content^1"));
        embeddingProperties = new EmbeddingProperties();
        embeddingProperties.setDimension(3);
        EsHybridSearchService impl = new EsHybridSearchService();
        impl.esClient = esClient;
        impl.embeddingProvider = embeddingProvider;
        impl.embeddingProperties = embeddingProperties;
        impl.ragProperties = ragProperties;
        impl.esProperties = esProperties;
        impl.eligibleMapper = eligibleMapper;
        impl.pgFallback = pgFallback;
        service = impl;
    }

    private static RagEligibleChunk row(long chunkId, long documentId, String title, String content) {
        RagEligibleChunk row = new RagEligibleChunk();
        row.setChunkId(chunkId);
        row.setDocumentId(documentId);
        row.setChunkTitle(title);
        row.setContent(content);
        row.setDocumentTitle("文档" + documentId);
        row.setSource("来源" + documentId);
        row.setPublisher("发布方");
        row.setVersion("v1.0");
        row.setSourcePage("第 1 页");
        row.setSectionPath("第一章");
        return row;
    }

    private void stubLexical(EsHit... hits) {
        when(esClient.bm25(anyString(), anyList(), anyInt())).thenReturn(List.of(hits));
    }

    private void stubVector(EsHit... hits) {
        when(esClient.knn(any(float[].class), anyInt(), anyInt())).thenReturn(List.of(hits));
    }

    @Test
    void nameIsEs() {
        assertEquals("es", service.name());
    }

    @Test
    void fusesNormalizedScoresAndAssemblesFieldsFromPostgres() {
        stubLexical(new EsHit("1001", 9.0d), new EsHit("1002", 3.0d));
        stubVector(new EsHit("1001", 0.9d), new EsHit("1002", 0.8d), new EsHit("1003", 0.7d));
        when(eligibleMapper.selectEligibleByIds(anyCollection())).thenReturn(List.of(
                row(1001L, 50L, "限盐饮食", "每日食盐不超过 5 克"),
                row(1002L, 50L, "血压监测", "家庭自测血压"),
                row(1003L, 60L, "规律运动", "每周中等强度运动")));

        List<HybridHit> hits = service.search("高血压 限盐", 3);

        assertEquals(3, hits.size());
        assertEquals("1001", hits.get(0).chunkId());
        assertEquals("1002", hits.get(1).chunkId());
        assertEquals("1003", hits.get(2).chunkId());
        // 1001: 0.45*1.0 + 0.55*(2*0.9-1)=0.45+0.44=0.89
        assertEquals(1.0d, hits.get(0).lexicalScore(), 1e-6);
        assertEquals(0.8d, hits.get(0).vectorScore(), 1e-6);
        assertEquals(0.89d, hits.get(0).score(), 1e-6);
        // 1002: 0.45*(3/9) + 0.55*(2*0.8-1)=0.15+0.33=0.48
        assertEquals(0.48d, hits.get(1).score(), 1e-6);
        // 1003: 仅向量 0.55*(2*0.7-1)=0.22
        assertEquals(0.22d, hits.get(2).score(), 1e-6);
        // 内容与元数据来自 PG 行（不是 ES _source）
        assertEquals("每日食盐不超过 5 克", hits.get(0).content());
        assertEquals("限盐饮食", hits.get(0).title());
        assertEquals("50", hits.get(0).documentId());
        assertEquals("第 1 页", hits.get(0).sourcePage());
        assertEquals("第一章", hits.get(0).sectionPath());
        // 候选窗口：size = max(topK*4, candidateSize=20) = 20
        verify(esClient).bm25("高血压 限盐", List.of("chunk_title^3", "content^1"), 20);
        verify(eligibleMapper).selectEligibleByIds(argThat(ids -> ids.size() == 3 && ids.containsAll(List.of(1001L, 1002L, 1003L))));
    }

    @Test
    void dropsHitsRejectedByEligibleViewAndNonNumericIds() {
        stubLexical(new EsHit("sample-hypertension-diet-001", 8.0d), new EsHit("1001", 6.0d));
        stubVector(new EsHit("1001", 0.9d), new EsHit("1004", 0.85d));
        // 1004 未通过回查（已下线/过期/停用）；sample-* 非数字切片直接忽略且不参与回查
        when(eligibleMapper.selectEligibleByIds(anyCollection())).thenReturn(List.of(row(1001L, 50L, "限盐", "正文")));

        List<HybridHit> hits = service.search("限盐", 5);

        assertEquals(1, hits.size());
        assertEquals("1001", hits.get(0).chunkId());
        verify(eligibleMapper).selectEligibleByIds(argThat((Collection<Long> ids) -> ids.size() == 2 && !ids.contains(null)));
    }

    @Test
    void filtersByMinScore() {
        stubLexical(new EsHit("1001", 5.0d));
        stubVector(new EsHit("1001", 0.9d), new EsHit("1002", 0.6d));
        when(eligibleMapper.selectEligibleByIds(anyCollection())).thenReturn(List.of(
                row(1001L, 50L, "A", "a"), row(1002L, 50L, "B", "b")));
        ragProperties.setMinScore(0.5d);

        List<HybridHit> hits = service.search("q", 5);

        assertEquals(1, hits.size());
        assertEquals("1001", hits.get(0).chunkId());
    }

    @Test
    void singleBranchFailureKeepsOtherBranch() {
        when(esClient.bm25(anyString(), anyList(), anyInt())).thenThrow(new RuntimeException("es down"));
        stubVector(new EsHit("1003", 0.75d));
        when(eligibleMapper.selectEligibleByIds(anyCollection())).thenReturn(List.of(row(1003L, 60L, "运动", "正文")));

        List<HybridHit> hits = service.search("q", 3);

        assertEquals(1, hits.size());
        assertEquals("1003", hits.get(0).chunkId());
        assertEquals(0.0d, hits.get(0).lexicalScore(), 1e-6);
        assertEquals(0.5d, hits.get(0).vectorScore(), 1e-6);
        verifyNoInteractions(pgFallback);
    }

    @Test
    void embeddingFailureSkipsKnnAndUsesLexicalOnly() {
        EmbeddingProvider broken = new EmbeddingProvider() {
            @Override
            public float[] embed(String text) {
                throw new RuntimeException("embedding unavailable");
            }

            @Override
            public String getProviderName() {
                return "broken";
            }
        };
        EsHybridSearchService impl = new EsHybridSearchService();
        impl.esClient = esClient;
        impl.embeddingProvider = broken;
        impl.embeddingProperties = embeddingProperties;
        impl.ragProperties = ragProperties;
        impl.esProperties = esProperties;
        impl.eligibleMapper = eligibleMapper;
        impl.pgFallback = pgFallback;
        service = impl;
        stubLexical(new EsHit("1001", 4.0d));
        when(eligibleMapper.selectEligibleByIds(anyCollection())).thenReturn(List.of(row(1001L, 50L, "限盐", "正文")));

        List<HybridHit> hits = service.search("q", 3);

        assertEquals(1, hits.size());
        assertEquals(0.45d, hits.get(0).score(), 1e-6);
        verify(esClient, never()).knn(any(float[].class), anyInt(), anyInt());
    }

    @Test
    void bothBranchesFailingFallsBackToPgvector() {
        when(esClient.bm25(anyString(), anyList(), anyInt())).thenThrow(new RuntimeException("connect timed out"));
        when(esClient.knn(any(float[].class), anyInt(), anyInt())).thenThrow(new RuntimeException("connect timed out"));
        HybridHit fallbackHit = new HybridHit("2001", "70", "PG 命中", "PG 正文", "文档70", "文档70",
                "发布方", "v1", "第2页", "第二章", 0.6d, 0.7d, 0.65d);
        when(pgFallback.search("q", 3)).thenReturn(List.of(fallbackHit));

        List<HybridHit> hits = service.search("q", 3);

        assertEquals(1, hits.size());
        assertEquals("2001", hits.get(0).chunkId());
        verify(pgFallback).search("q", 3);
    }

    @Test
    void emptyIndexFallsBackToPgvector() {
        stubLexical();
        stubVector();
        HybridHit fallbackHit = new HybridHit("2001", "70", "PG 命中", "PG 正文", "文档70", "文档70",
                "发布方", "v1", "第2页", "第二章", 0.6d, 0.7d, 0.65d);
        when(pgFallback.search("q", 2)).thenReturn(List.of(fallbackHit));

        List<HybridHit> hits = service.search("q", 2);

        assertEquals(1, hits.size());
        verify(pgFallback).search("q", 2);
        verifyNoInteractions(eligibleMapper);
    }

    @Test
    void onlyNonPgSampleHitsReturnsEmptyWithoutFallback() {
        stubLexical(new EsHit("sample-hypertension-diet-001", 6.0d));
        stubVector(new EsHit("sample-hypertension-diet-001", 0.95d));

        List<HybridHit> hits = service.search("q", 2);

        assertTrue(hits.isEmpty());
        verifyNoInteractions(eligibleMapper, pgFallback);
    }

    @Test
    void fallbackNoneReturnsEmptyWhenEsFails() {
        esProperties.setFallback("none");
        when(esClient.bm25(anyString(), anyList(), anyInt())).thenThrow(new RuntimeException("es down"));
        when(esClient.knn(any(float[].class), anyInt(), anyInt())).thenThrow(new RuntimeException("es down"));

        List<HybridHit> hits = service.search("q", 3);

        assertTrue(hits.isEmpty());
        verifyNoInteractions(pgFallback);
    }

    @Test
    void blankQuestionOrZeroTopKReturnsEmpty() {
        assertTrue(service.search("  ", 3).isEmpty());
        assertTrue(service.search("q", 0).isEmpty());
        verifyNoInteractions(esClient, eligibleMapper, pgFallback);
    }

    @Test
    void esKnowledgeRetrieverMapsHitsToCandidates() {
        stubLexical(new EsHit("1001", 5.0d));
        stubVector(new EsHit("1001", 0.9d));
        when(eligibleMapper.selectEligibleByIds(anyCollection())).thenReturn(List.of(row(1001L, 50L, "限盐", "正文")));

        EsKnowledgeRetriever retriever = new EsKnowledgeRetriever();
        retriever.esHybridSearchService = service;
        List<KnowledgeCandidate> candidates = retriever.retrieve("q", 3);

        assertEquals(1, candidates.size());
        assertEquals("1001", candidates.get(0).chunkId());
        assertEquals("50", candidates.get(0).documentId());
        assertEquals("限盐", candidates.get(0).title());
        assertTrue(candidates.get(0).score() > 0.4d);
        assertFalse(candidates.get(0).content().isBlank());
    }

    @Test
    void deduplicatesAcrossBranchesKeepingMaxScore() {
        when(esClient.bm25(anyString(), anyList(), anyInt())).thenReturn(List.of(
                new EsHit("1001", 9.0d), new EsHit("1001", 4.0d)));
        when(esClient.knn(any(float[].class), anyInt(), anyInt())).thenReturn(List.of(
                new EsHit("1001", 0.9d), new EsHit("1001", 0.6d)));
        when(eligibleMapper.selectEligibleByIds(anyCollection())).thenReturn(List.of(row(1001L, 50L, "限盐", "正文")));

        List<HybridHit> hits = service.search("q", 3);

        assertEquals(1, hits.size());
        assertEquals(1.0d, hits.get(0).lexicalScore(), 1e-6);
        assertEquals(0.8d, hits.get(0).vectorScore(), 1e-6);
        verify(eligibleMapper).selectEligibleByIds(argThat((Collection<Long> ids) -> ids.size() == 1));
    }

    @Test
    void queryVectorDimensionMismatchSkipsKnn() {
        embeddingProperties.setDimension(512);
        stubLexical(new EsHit("1001", 4.0d));
        when(eligibleMapper.selectEligibleByIds(anyCollection())).thenReturn(List.of(row(1001L, 50L, "限盐", "正文")));

        List<HybridHit> hits = service.search("q", 3);

        assertEquals(1, hits.size());
        assertEquals(0.0d, hits.get(0).vectorScore(), 1e-6);
        verify(esClient, never()).knn(any(float[].class), anyInt(), anyInt());
    }

    @Test
    void mergedIdsRetainOrderForStableTieBreak() {
        stubLexical(new EsHit("1002", 9.0d));
        stubVector(new EsHit("1001", 0.9d), new EsHit("1002", 0.9d));
        when(eligibleMapper.selectEligibleByIds(anyCollection())).thenReturn(new ArrayList<>(List.of(
                row(1001L, 50L, "A", "a"), row(1002L, 50L, "B", "b"))));

        List<HybridHit> hits = service.search("q", 5);

        // 1002 两路命中分更高：0.45*1 + 0.55*0.8 = 0.89；1001 仅向量 0.44
        assertEquals("1002", hits.get(0).chunkId());
        assertEquals("1001", hits.get(1).chunkId());
    }
}
