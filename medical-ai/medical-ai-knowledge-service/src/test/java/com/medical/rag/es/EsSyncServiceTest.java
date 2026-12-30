package com.medical.rag.es;

import com.medical.rag.es.impl.EsSyncServiceImpl;
import com.medical.config.EsProperties;
import com.medical.config.RagProperties;
import com.medical.service.AuditService;
import com.medical.vo.RagEsReindexVO;
import com.medical.vo.RagEsSyncStatusVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** EsSyncService 单测：事件分发、异常隔离、开关控制、状态与重建/补偿指标。 */
class EsSyncServiceTest {

    private EsIndexService esIndexService;
    private EsProperties esProperties;
    private RagProperties ragProperties;
    private AuditService auditService;
    private EsSyncService service;

    @BeforeEach
    void setUp() {
        esIndexService = mock(EsIndexService.class);
        esProperties = new EsProperties();
        ragProperties = new RagProperties();
        auditService = mock(AuditService.class);
        EsSyncServiceImpl impl = new EsSyncServiceImpl();
        impl.esIndexService = esIndexService;
        impl.esProperties = esProperties;
        impl.ragProperties = ragProperties;
        impl.auditService = auditService;
        service = impl;
    }

    @Test
    void refreshEventRefreshesDocumentAndMarksOk() {
        when(esIndexService.refreshDocument(50L)).thenReturn(2);

        service.onChunkIndexEvent(ChunkIndexEvent.refresh(50L));

        verify(esIndexService).refreshDocument(50L);
        RagEsSyncStatusVO status = service.status();
        assertEquals("OK", status.getLastResult());
        assertEquals("pgvector", status.getRetriever());
        assertTrue(status.isSyncEnabled());
        assertEquals("0 */5 * * * *", status.getCompensateCron());
    }

    @Test
    void deleteEventDeletesDocument() {
        service.onChunkIndexEvent(ChunkIndexEvent.delete(50L));

        verify(esIndexService).deleteDocument(50L);
        assertEquals("OK", service.status().getLastResult());
    }

    @Test
    void eventsAreIgnoredWhenSyncDisabled() {
        esProperties.getSync().setEnabled(false);

        service.onChunkIndexEvent(ChunkIndexEvent.refresh(50L));
        service.onChunkIndexEvent(ChunkIndexEvent.delete(50L));
        service.scheduledCompensate();

        verifyNoInteractions(esIndexService);
        assertTrue(!service.status().isSyncEnabled());
    }

    @Test
    void eventFailureIsSwallowedAndRecorded() {
        when(esIndexService.refreshDocument(50L)).thenThrow(new RuntimeException("connect timed out"));

        assertDoesNotThrow(() -> service.onChunkIndexEvent(ChunkIndexEvent.refresh(50L)));

        String last = service.status().getLastResult();
        assertTrue(last.startsWith("FAIL"), last);
        assertTrue(last.contains("connect timed out"), last);
    }

    @Test
    void nullEventOrDocumentIdIsIgnored() {
        service.onChunkIndexEvent(null);
        service.onChunkIndexEvent(ChunkIndexEvent.refresh(null));

        verifyNoInteractions(esIndexService);
    }

    @Test
    void reindexRecordsAuditAndMetrics() {
        when(esIndexService.reindexAll()).thenReturn(139);

        RagEsReindexVO vo = service.reindex();

        assertEquals(139, vo.getIndexed());
        assertNotNull(vo.getFinishTime());
        assertTrue(vo.getDurationMs() >= 0L);
        verify(auditService).record(eq("ES_REINDEX"), eq("INDEX"), isNull(), contains("139"));
        RagEsSyncStatusVO status = service.status();
        assertEquals("OK", status.getLastResult());
        assertEquals(139, status.getLastUpserted());
        assertEquals(0L, status.getLastDeleted());
        assertNotNull(status.getLastCompensateTime());
    }

    @Test
    void reindexFailureWrapsBusinessExceptionAndRecordsFail() {
        when(esIndexService.reindexAll()).thenThrow(new RuntimeException("es down"));

        assertDoesNotThrow(() -> {
            try {
                service.reindex();
            } catch (RuntimeException e) {
                assertTrue(e.getMessage().contains("ES 全量重建失败"), e.getMessage());
            }
        });
        assertTrue(service.status().getLastResult().startsWith("FAIL"));
        verifyNoInteractions(auditService);
    }

    @Test
    void compensateUpdatesLastMetricsAndStatus() {
        when(esIndexService.compensate()).thenReturn(new EsIndexService.CompensateResult(3, 1L, 2, 3, 1, 0));

        EsIndexService.CompensateResult result = service.compensate();

        assertEquals(3, result.upserted());
        RagEsSyncStatusVO status = service.status();
        assertEquals("OK", status.getLastResult());
        assertEquals(3, status.getLastUpserted());
        assertEquals(1L, status.getLastDeleted());
        assertNotNull(status.getLastCompensateTime());
        assertTrue(status.getLastDurationMs() >= 0L);
    }

    @Test
    void compensatePartialFailureMarksLastResultPartial() {
        when(esIndexService.compensate()).thenReturn(new EsIndexService.CompensateResult(2, 1L, 3, 3, 1, 1));

        service.compensate();

        RagEsSyncStatusVO status = service.status();
        assertTrue(status.getLastResult().startsWith("PARTIAL"), status.getLastResult());
        assertEquals(2, status.getLastUpserted());
        assertEquals(1L, status.getLastDeleted());
    }

    @Test
    void scheduledCompensateUsesCompensateAndSwallowsFailure() {
        when(esIndexService.compensate()).thenThrow(new RuntimeException("es down"));

        assertDoesNotThrow(() -> service.scheduledCompensate());

        assertTrue(service.status().getLastResult().startsWith("FAIL"));
        verify(esIndexService).compensate();
    }

    @Test
    void auditDetailOnReindexMentionsCount() {
        when(esIndexService.reindexAll()).thenReturn(7);
        service.reindex();
        verify(auditService).record(eq("ES_REINDEX"), eq("INDEX"), isNull(), contains("7"));
        verify(auditService, org.mockito.Mockito.never()).record(eq("ES_REINDEX"), anyString(), anyString(), anyString());
    }
}
