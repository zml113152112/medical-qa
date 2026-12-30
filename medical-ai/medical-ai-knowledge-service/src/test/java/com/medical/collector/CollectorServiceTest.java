package com.medical.collector;

import com.medical.collector.impl.CollectorServiceImpl;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.MedicalCollectorProperties;
import com.medical.knowledge.VectorizationService;
import com.medical.mapper.MedicalDocumentMapper;
import com.medical.service.AuditService;
import com.medical.vo.BackfillResultVO;
import com.medical.vo.CollectorRunResultVO;
import com.medical.vo.CollectorStatusVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** CollectorService 单测：多源编排、限流、失败隔离、向量化回填顺延、状态查询与并发/开关保护。 */
class CollectorServiceTest {

    private MedicalCollectorProperties props;
    private CollectorIngestService ingestService;
    private VectorizationService vectorizationService;
    private AuditService auditService;
    private MedicalDocumentMapper documentMapper;
    private StubSource catalog;
    private StubSource inbox;
    private CollectorService service;

    @BeforeEach
    void setUp() {
        props = new MedicalCollectorProperties();
        props.setMaxItemsPerRun(50);
        List<MedicalCollectorProperties.SourceConfig> configs = new ArrayList<>();
        configs.add(sourceConfig("builtin-medical-catalog", "catalog"));
        configs.add(sourceConfig("inbox", "inbox"));
        props.setSources(configs);

        ingestService = mock(CollectorIngestService.class);
        vectorizationService = mock(VectorizationService.class);
        auditService = mock(AuditService.class);
        documentMapper = mock(MedicalDocumentMapper.class);
        when(documentMapper.selectCount(any())).thenReturn(5L);
        catalog = new StubSource("catalog");
        inbox = new StubSource("inbox");
        CollectorServiceImpl impl = new CollectorServiceImpl();
        impl.properties = props;
        impl.ingestService = ingestService;
        impl.vectorizationService = vectorizationService;
        impl.auditService = auditService;
        impl.documentMapper = documentMapper;
        impl.sources = List.of(catalog, inbox);
        impl.init();
        service = impl;
    }

    private static MedicalCollectorProperties.SourceConfig sourceConfig(String name, String type) {
        MedicalCollectorProperties.SourceConfig c = new MedicalCollectorProperties.SourceConfig();
        c.setName(name);
        c.setType(type);
        c.setEnabled(true);
        return c;
    }

    private static CollectedItem item(String title) {
        return new CollectedItem("src", title, title, "一、章节\n正文内容足够长用于测试采集入库流程。", "ARTICLE",
                "来源", "机构", "collector://test/" + title, LocalDate.of(2025, 1, 1), List.of());
    }

    @Test
    void runsEnabledSourcesAggregatesCountsAndTriggersVectorization() {
        catalog.items = List.of(item("A"), item("B"));
        inbox.items = List.of();
        when(ingestService.ingest(any(), anyBoolean(), anyString()))
                .thenReturn(new CollectorIngestService.Outcome(1L, 4, false, true))
                .thenReturn(new CollectorIngestService.Outcome(2L, 2, false, true));
        BackfillResultVO backfill = new BackfillResultVO();
        backfill.setIndexed(6);
        backfill.setFailed(0);
        when(vectorizationService.backfill(false, null)).thenReturn(backfill);

        CollectorRunResultVO result = service.run(null, null);

        assertEquals("ALL", result.getSource());
        assertEquals("OK", result.getResult());
        assertEquals(2, result.getFetched());
        assertEquals(2, result.getInserted());
        assertEquals(0, result.getSkipped());
        assertEquals(0, result.getFailed());
        assertEquals(6, result.getChunks());
        assertEquals(2, result.getPublished());
        assertEquals(6, result.getVectorized());
        assertFalse(result.isVectorizeDeferred());
        assertEquals(2, result.getSources().size());
        assertEquals("inbox", result.getSources().get(1).getSource());
        assertNotNull(result.getFinishTime());
        // 第二次 ingest 调用传入 autoPublish=true 与 operator=collector
        verify(ingestService, times(2)).ingest(any(), eq(true), eq("collector"));
        verify(vectorizationService).backfill(false, null);
        verify(auditService).record(eq("COLLECTOR_RUN"), eq("COLLECTOR"), eq("ALL"), contains("inserted=2"));

        CollectorStatusVO status = service.status();
        assertEquals("OK", status.getLastResult());
        assertEquals("ALL", status.getLastSource());
        assertEquals(2, status.getLastInserted());
        assertEquals(6, status.getLastChunks());
        assertEquals(6, status.getLastVectorized());
        assertEquals(5L, status.getCollectedDocuments());
        assertFalse(status.isRunning());
        assertEquals(2, status.getSources().size());
        assertEquals(2, status.getLastSources().size());
        assertTrue(status.isEnabled());
    }

    @Test
    void skippedAndFailedItemsYieldPartialAndNoVectorizationWhenNothingInserted() {
        catalog.items = List.of(item("skip-me"), item("boom"));
        when(ingestService.ingest(any(), anyBoolean(), anyString()))
                .thenReturn(new CollectorIngestService.Outcome(9L, 3, true, true))
                .thenThrow(new RuntimeException("db down"));

        CollectorRunResultVO result = service.run("builtin-medical-catalog", null);

        assertEquals("PARTIAL", result.getResult());
        assertEquals(2, result.getFetched());
        assertEquals(0, result.getInserted());
        assertEquals(1, result.getSkipped());
        assertEquals(1, result.getFailed());
        assertTrue(result.getSources().get(0).getError().contains("入库失败"));
        verify(vectorizationService, never()).backfill(anyBoolean(), any());
        assertEquals("PARTIAL", service.status().getLastResult());
        assertTrue(service.status().getLastError().contains("入库失败"));
    }

    @Test
    void sourceFailureIsIsolatedAndAllFailedMarksFail() {
        catalog.failWith = new IllegalStateException("endpoint down");
        inbox.items = List.of();

        CollectorRunResultVO result = service.run(null, null);

        assertEquals("FAIL", result.getResult());
        assertEquals(0, result.getInserted());
        assertTrue(result.getSources().get(0).getError().contains("endpoint down"));
        assertEquals(0, result.getSources().get(0).getFetched());
        assertNotNull(result.getSources().get(1));
        assertTrue(service.status().getLastResult().startsWith("FAIL: "));
        assertTrue(service.status().getLastResult().contains("endpoint down"));
        assertTrue(service.status().getLastError().contains("endpoint down"));
    }

    @Test
    void disabledCollectorRejectsRun() {
        props.setEnabled(false);
        BusinessException e = assertThrows(BusinessException.class, () -> service.run(null, null));
        assertTrue(e.getMessage().contains("数据采集未启用"), e.getMessage());
        verifyNoInteractions(ingestService, vectorizationService);
    }

    @Test
    void unknownSourceRejectedAndLockReleasedForNextRun() {
        BusinessException e = assertThrows(BusinessException.class, () -> service.run("missing", null));
        assertTrue(e.getMessage().contains("数据源不存在或未启用"), e.getMessage());
        assertFalse(service.status().isRunning());
        // 参数校验错误不污染 lastResult
        assertEquals("NONE", service.status().getLastResult());

        catalog.items = List.of(item("A"));
        when(ingestService.ingest(any(), anyBoolean(), anyString()))
                .thenReturn(new CollectorIngestService.Outcome(1L, 1, false, true));
        BackfillResultVO bf = new BackfillResultVO();
        bf.setIndexed(1);
        when(vectorizationService.backfill(false, null)).thenReturn(bf);
        CollectorRunResultVO ok = service.run("builtin-medical-catalog", null);
        assertEquals("OK", ok.getResult());
        assertEquals(1, ok.getInserted());

        // 成功后再传未知数据源，仍保留上一次成功结果
        assertThrows(BusinessException.class, () -> service.run("missing", null));
        assertEquals("OK", service.status().getLastResult());
        assertFalse(service.status().isRunning());
    }

    @Test
    void respectsLimitWhileReportingAllFetched() {
        catalog.items = List.of(item("A"), item("B"), item("C"));
        when(ingestService.ingest(any(), anyBoolean(), anyString()))
                .thenReturn(new CollectorIngestService.Outcome(1L, 1, false, true));

        CollectorRunResultVO result = service.run("builtin-medical-catalog", 2);

        assertEquals(3, result.getFetched());
        assertEquals(2, result.getInserted());
        verify(ingestService, times(2)).ingest(any(), anyBoolean(), anyString());
    }

    @Test
    void onlyRequestedSourceIsCollected() {
        inbox.items = List.of(item("A"));
        when(ingestService.ingest(any(), anyBoolean(), anyString()))
                .thenReturn(new CollectorIngestService.Outcome(1L, 1, false, true));
        BackfillResultVO bf = new BackfillResultVO();
        bf.setIndexed(1);
        when(vectorizationService.backfill(false, null)).thenReturn(bf);

        CollectorRunResultVO result = service.run("inbox", null);

        assertEquals("inbox", result.getSource());
        assertEquals(1, result.getSources().size());
        assertEquals(0, catalog.collectCalls.get());
        assertEquals(1, inbox.collectCalls.get());
    }

    @Test
    void vectorizationDeferredWhenBackfillAlreadyRunning() {
        props.setSources(List.of(sourceConfig("builtin-medical-catalog", "catalog")));
        CollectorServiceImpl impl = new CollectorServiceImpl();
        impl.properties = props;
        impl.ingestService = ingestService;
        impl.vectorizationService = vectorizationService;
        impl.auditService = auditService;
        impl.documentMapper = documentMapper;
        impl.sources = List.of(catalog);
        impl.init();
        service = impl;
        catalog.items = List.of(item("A"));
        when(ingestService.ingest(any(), anyBoolean(), anyString()))
                .thenReturn(new CollectorIngestService.Outcome(1L, 2, false, true));
        when(vectorizationService.backfill(false, null))
                .thenThrow(new BusinessException(ResultCode.VECTORIZATION_RUNNING, "向量化回填任务正在执行，请稍后重试"));

        CollectorRunResultVO result = service.run(null, null);

        assertTrue(result.isVectorizeDeferred());
        assertEquals(0, result.getVectorized());
        assertEquals("OK", result.getResult());
        assertTrue(result.getVectorizeMessage().contains("正在执行"));
        assertTrue(service.status().isLastVectorizeDeferred());
    }

    @Test
    void scheduledRunAutoPublishesEvenWhenManualRunsWaitForReview() {
        props.setAutoPublish(false);
        props.setScheduledAutoPublish(true);
        catalog.items = List.of(item("A"));
        when(ingestService.ingest(any(), anyBoolean(), anyString()))
                .thenReturn(new CollectorIngestService.Outcome(1L, 2, false, true));
        BackfillResultVO bf = new BackfillResultVO();
        bf.setIndexed(2);
        when(vectorizationService.backfill(false, null)).thenReturn(bf);

        // 定时任务：自动发布，忽略 auto-publish=false
        service.scheduledRun();
        verify(ingestService, times(1)).ingest(any(), eq(true), eq("collector"));
        assertEquals(1, service.status().getLastPublished());

        // 手动触发：默认沿用 auto-publish=false（落待审核草稿）
        catalog.items = List.of(item("B"));
        when(ingestService.ingest(any(), anyBoolean(), anyString()))
                .thenReturn(new CollectorIngestService.Outcome(2L, 2, false, false));
        CollectorRunResultVO manual = service.run("builtin-medical-catalog", null);
        assertEquals(0, manual.getPublished());
        verify(ingestService, times(1)).ingest(any(), eq(false), eq("collector"));

        // 手动触发可显式覆盖 autoPublish=true
        catalog.items = List.of(item("C"));
        when(ingestService.ingest(any(), anyBoolean(), anyString()))
                .thenReturn(new CollectorIngestService.Outcome(3L, 2, false, true));
        CollectorRunResultVO override = service.run("builtin-medical-catalog", null, true);
        assertEquals(1, override.getPublished());
        verify(ingestService, times(2)).ingest(any(), eq(true), eq("collector"));
    }

    @Test
    void scheduledRunHonorsScheduledAutoPublishDisabled() {
        props.setAutoPublish(false);
        props.setScheduledAutoPublish(false);
        catalog.items = List.of(item("A"));
        when(ingestService.ingest(any(), anyBoolean(), anyString()))
                .thenReturn(new CollectorIngestService.Outcome(1L, 2, false, false));

        service.scheduledRun();

        verify(ingestService, times(1)).ingest(any(), eq(false), eq("collector"));
        assertEquals(0, service.status().getLastPublished());
        assertFalse(service.status().isScheduledAutoPublish());
    }

    @Test
    void statusExposesConfiguredSourcesAndDefaults() {
        CollectorStatusVO status = service.status();

        assertTrue(status.isEnabled());
        assertTrue(status.isAutoPublish());
        assertTrue(status.isScheduledAutoPublish());
        assertEquals("0 0 * * * *", status.getCron());
        assertEquals("collector", status.getOperator());
        assertEquals(50, status.getMaxItemsPerRun());
        assertTrue(status.isTriggerVectorization());
        assertEquals("NONE", status.getLastResult());
        assertEquals(2, status.getSources().size());
        assertEquals("builtin-medical-catalog", status.getSources().get(0).getName());
        assertEquals("catalog", status.getSources().get(0).getType());
        assertTrue(status.getSources().get(0).isEnabled());
        assertEquals(5L, status.getCollectedDocuments());
    }

    /** 可编程数据源桩 */
    private static class StubSource implements CollectorSource {
        private final String type;
        List<CollectedItem> items = List.of();
        RuntimeException failWith;
        final AtomicInteger collectCalls = new AtomicInteger();

        StubSource(String type) {
            this.type = type;
        }

        @Override
        public String type() {
            return type;
        }

        @Override
        public List<CollectedItem> collect(MedicalCollectorProperties.SourceConfig config,
                                           MedicalCollectorProperties props) {
            collectCalls.incrementAndGet();
            if (failWith != null) {
                throw failWith;
            }
            return items;
        }
    }
}
