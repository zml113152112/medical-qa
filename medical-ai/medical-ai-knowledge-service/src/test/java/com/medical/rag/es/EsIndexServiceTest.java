package com.medical.rag.es;

import com.medical.rag.es.impl.EsIndexServiceImpl;
import com.medical.mapper.EsSyncMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** EsIndexService 单测：文档级刷新先写后删、全量重建、定时补偿差异修复、向量解析与字段映射。 */
class EsIndexServiceTest {

    private EsClient esClient;
    private EsSyncMapper syncMapper;
    private EsIndexService service;

    @BeforeEach
    void setUp() {
        esClient = mock(EsClient.class);
        syncMapper = mock(EsSyncMapper.class);
        EsIndexServiceImpl impl = new EsIndexServiceImpl();
        impl.esClient = esClient;
        impl.syncMapper = syncMapper;
        service = impl;
    }

    private static EsSyncMapper.EsChunkRow row(String chunkId, String documentId, String contentHash) {
        EsSyncMapper.EsChunkRow row = new EsSyncMapper.EsChunkRow();
        row.setChunkId(chunkId);
        row.setDocumentId(documentId);
        row.setChunkIndex(0);
        row.setChunkTitle("限盐饮食");
        row.setContent("每日食盐摄入量不超过 5 克");
        row.setDocumentTitle("高血压科普手册");
        row.setSectionPath("第三章 > 3.2 饮食");
        row.setSourcePage("第 12 页");
        row.setCategoryId(100L);
        row.setReviewStatus("APPROVED");
        row.setStatus("PUBLISHED");
        row.setTokenCount(80);
        row.setSource("国家卫健委");
        row.setPublisher("国家卫健委");
        row.setVersion("2026.1");
        row.setPublishDate("2026-01-15");
        row.setEffectiveDate("2026-01-01");
        row.setExpireDate(null);
        row.setContentHash(contentHash);
        row.setEmbeddingText("[0.5,1.5,-0.25]");
        return row;
    }

    private static EsSyncMapper.EsChunkHashRow hash(String chunkId, String documentId, String contentHash) {
        EsSyncMapper.EsChunkHashRow row = new EsSyncMapper.EsChunkHashRow();
        row.setChunkId(chunkId);
        row.setDocumentId(documentId);
        row.setContentHash(contentHash);
        return row;
    }

    @Test
    void refreshDocumentIndexesEligibleChunksBeforeDeletingStaleCopies() {
        when(syncMapper.selectEligibleByDocument(50L)).thenReturn(List.of(row("1001", "50", "h1"), row("1002", "50", "h2")));
        when(esClient.indexDocuments(anyList())).thenAnswer(inv -> ((List<?>) inv.getArgument(0)).size());
        when(esClient.deleteByDocumentExcluding(org.mockito.ArgumentMatchers.eq("50"), anyCollectionOf())).thenReturn(2L);

        int written = service.refreshDocument(50L);

        assertEquals(2, written);
        // 先写后删：写入期间旧副本仍可召回，避免检索空窗
        InOrder order = inOrder(esClient);
        order.verify(esClient).indexDocuments(anyList());
        order.verify(esClient).deleteByDocumentExcluding(org.mockito.ArgumentMatchers.eq("50"),
                argThat((Collection<String> ids) -> ids.size() == 2 && ids.contains("1001") && ids.contains("1002")));
    }

    @Test
    void refreshDocumentKeepsOldCopiesWhenWriteIsIncomplete() {
        when(syncMapper.selectEligibleByDocument(50L)).thenReturn(List.of(row("1001", "50", "h1"), row("1002", "50", "h2")));
        when(esClient.indexDocuments(anyList())).thenReturn(1);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> service.refreshDocument(50L));
        verify(esClient, never()).deleteByDocumentExcluding(org.mockito.ArgumentMatchers.anyString(), anyCollectionOf());
        verify(esClient, never()).deleteByDocument("50");
    }

    @Test
    void refreshDocumentMapsFieldsAndSkipsEmptyValues() {
        when(esClient.deleteByDocument("50")).thenReturn(0L);
        when(syncMapper.selectEligibleByDocument(50L)).thenReturn(List.of(row("1001", "50", "h1")));
        when(esClient.indexDocuments(anyList())).thenReturn(1);

        service.refreshDocument(50L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Map<String, Object>>> captor = ArgumentCaptor.forClass(List.class);
        verify(esClient).indexDocuments(captor.capture());
        Map<String, Object> doc = captor.getValue().get(0);
        assertEquals("1001", doc.get("chunk_id"));
        assertEquals("50", doc.get("document_id"));
        assertEquals(0, doc.get("chunk_index"));
        assertEquals("限盐饮食", doc.get("chunk_title"));
        assertEquals("每日食盐摄入量不超过 5 克", doc.get("content"));
        assertEquals("APPROVED", doc.get("review_status"));
        assertEquals("PUBLISHED", doc.get("status"));
        assertEquals("2026-01-15", doc.get("publish_date"));
        assertEquals("h1", doc.get("content_hash"));
        assertEquals(List.of(0.5f, 1.5f, -0.25f), doc.get("embedding"));
        // expire_date 为 null：不写入，索引侧以「字段缺失」表达长期有效
        assertFalse(doc.containsKey("expire_date"));
    }

    @Test
    void refreshDocumentWithNoEligibleChunksOnlyDeletes() {
        when(syncMapper.selectEligibleByDocument(51L)).thenReturn(List.of());
        when(esClient.deleteByDocumentExcluding(org.mockito.ArgumentMatchers.eq("51"), anyCollectionOf())).thenReturn(3L);

        int written = service.refreshDocument(51L);

        assertEquals(0, written);
        verify(esClient).deleteByDocumentExcluding(org.mockito.ArgumentMatchers.eq("51"),
                argThat((Collection<String> ids) -> ids.isEmpty()));
        verify(esClient, never()).indexDocuments(anyList());
    }

    @Test
    void refreshDocumentIgnoresNullDocumentId() {
        assertEquals(0, service.refreshDocument(null));
        verifyNoInteractions(esClient, syncMapper);
    }

    @Test
    void reindexAllClearsThenWritesAllEligible() {
        when(esClient.deleteAll()).thenReturn(139L);
        when(syncMapper.selectAllEligible()).thenReturn(List.of(
                row("1001", "50", "h1"), row("1002", "50", "h2"), row("1003", "60", "h3")));
        when(esClient.indexDocuments(anyList())).thenReturn(3);

        int written = service.reindexAll();

        assertEquals(3, written);
        InOrder order = inOrder(esClient);
        order.verify(esClient).deleteAll();
        order.verify(esClient).indexDocuments(anyList());
    }

    @Test
    void compensateUpsertsDirtyDocumentsAndDeletesExtraNumericIds() {
        when(syncMapper.selectEligibleHashes()).thenReturn(List.of(
                hash("1001", "50", "h1"), hash("1002", "60", "h2")));
        when(esClient.chunkHashes()).thenReturn(Map.of(
                "1001", "h1", "1002", "h-old", "1009", "", "sample-hypertension-diet-001", ""));
        when(esClient.deleteByDocument("60")).thenReturn(1L);
        when(syncMapper.selectEligibleByDocument(60L)).thenReturn(List.of(row("1002", "60", "h2")));
        when(esClient.indexDocuments(anyList())).thenReturn(1);
        when(esClient.deleteByChunkIds(anyCollectionOf())).thenReturn(1L);

        EsIndexService.CompensateResult result = service.compensate();

        assertEquals(1, result.missing());
        assertEquals(1, result.extra());
        assertEquals(1, result.dirtyDocuments());
        assertEquals(1, result.upserted());
        assertEquals(1L, result.deleted());
        // 一致文档 50 不重刷；脏文档 60 走覆盖写入 + 过期副本清理
        verify(esClient, never()).deleteByDocument("50");
        verify(esClient).deleteByDocumentExcluding(org.mockito.ArgumentMatchers.eq("60"), anyCollectionOf());
        // 多余只删数字 ID（1009）；样例/外部文档（非数字）不自动删除，召回时由白名单回查丢弃
        verify(esClient).deleteByChunkIds(argThat((Collection<String> ids) -> ids.size() == 1 && ids.contains("1009")));
    }

    @Test
    void compensateIsNoopWhenIndexMatchesPostgres() {
        when(syncMapper.selectEligibleHashes()).thenReturn(List.of(hash("1001", "50", "h1")));
        when(esClient.chunkHashes()).thenReturn(Map.of("1001", "h1"));

        EsIndexService.CompensateResult result = service.compensate();

        assertEquals(0, result.missing());
        assertEquals(0, result.extra());
        assertEquals(0, result.upserted());
        assertEquals(0L, result.deleted());
        verify(esClient, never()).indexDocuments(anyList());
        verify(esClient, never()).deleteByChunkIds(anyList());
    }

    @Test
    void compensateTreatsBlankPgHashAsDirtyWhenEsHashMissing() {
        when(syncMapper.selectEligibleHashes()).thenReturn(List.of(hash("1001", "50", null)));
        when(esClient.chunkHashes()).thenReturn(Map.of());
        when(syncMapper.selectEligibleByDocument(50L)).thenReturn(List.of(row("1001", "50", null)));
        when(esClient.indexDocuments(anyList())).thenReturn(1);

        EsIndexService.CompensateResult result = service.compensate();

        assertEquals(1, result.missing());
        verify(esClient).deleteByDocumentExcluding(org.mockito.ArgumentMatchers.eq("50"), anyCollectionOf());
        verify(esClient, times(1)).indexDocuments(anyList());
    }

    @Test
    void compensateContinuesWithOtherDocumentsAndExtraCleanupWhenOneDocumentFails() {
        when(syncMapper.selectEligibleHashes()).thenReturn(List.of(
                hash("1001", "50", "h1"), hash("1002", "60", "h2"), hash("1003", "70", "h3")));
        when(esClient.chunkHashes()).thenReturn(Map.of("1001", "h1", "1002", "h-old", "1003", "h-old", "1009", ""));
        when(esClient.deleteByDocument("60")).thenReturn(1L);
        when(syncMapper.selectEligibleByDocument(60L)).thenReturn(List.of(row("1002", "60", "h2")));
        when(esClient.indexDocuments(anyList())).thenThrow(new RuntimeException("read timed out"));
        when(syncMapper.selectEligibleByDocument(70L)).thenReturn(List.of(row("1003", "70", "h3")));
        when(esClient.deleteByChunkIds(anyCollectionOf())).thenReturn(1L);

        EsIndexService.CompensateResult result = service.compensate();

        // 文档 60 补写失败被隔离，文档 70 仍继续补写（此处同样抛错），多余副本仍被清理
        assertEquals(2, result.dirtyDocuments());
        assertEquals(2, result.failed());
        assertEquals(0, result.upserted());
        assertEquals(1L, result.deleted());
        assertEquals(1, result.extra());
        verify(esClient).deleteByChunkIds(argThat((Collection<String> ids) -> ids.size() == 1 && ids.contains("1009")));
    }

    @Test
    void parseVectorHandlesPgLiteral() {
        assertEquals(List.of(0.5f, 1.5f, -0.25f), EsIndexServiceImpl.parseVector("[0.5,1.5,-0.25]"));
        assertEquals(List.of(), EsIndexServiceImpl.parseVector(null));
        assertEquals(List.of(), EsIndexServiceImpl.parseVector("[]"));
        assertTrue(EsIndexServiceImpl.parseVector(" [1,2] ").contains(2.0f));
    }

    private static Collection<String> anyCollectionOf() {
        return org.mockito.ArgumentMatchers.anyCollection();
    }
}
