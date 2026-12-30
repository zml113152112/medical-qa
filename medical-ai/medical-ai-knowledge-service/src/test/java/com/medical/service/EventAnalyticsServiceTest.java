package com.medical.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.bo.SearchGapDraftBo;
import com.medical.common.BusinessException;
import com.medical.common.PageResult;
import com.medical.config.EventIndexProperties;
import com.medical.rag.es.EsEventClient;
import com.medical.rag.es.EventDocFactory;
import com.medical.service.impl.EventAnalyticsServiceImpl;
import com.medical.vo.AuditEventVO;
import com.medical.vo.SearchGapVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class EventAnalyticsServiceTest {

    private EventAnalyticsServiceImpl service;
    private EsEventClient eventClient;
    private EventIndexProperties properties;
    @TempDir Path tempDir;

    @BeforeEach
    void setUp() {
        service = new EventAnalyticsServiceImpl();
        eventClient = mock(EsEventClient.class);
        properties = new EventIndexProperties();
        properties.setSuggestionDir(tempDir.toString());
        service.eventClient = eventClient;
        service.properties = properties;
        service.objectMapper = new ObjectMapper();
        service.auditService = mock(AuditService.class);
    }

    @Test
    void searchEventFactoryNormalizesAndMasksKeyword() {
        EventDocFactory factory = new EventDocFactory();
        Map<String, Object> zero = factory.searchEvent("  阿奇霉素 13800138000 ", null, 1, 10, 0, 0, 12);
        assertEquals("public_search", zero.get("event_type"));
        assertEquals("阿奇霉素 1**********", zero.get("keyword"));
        assertEquals("阿奇霉素 1**********", zero.get("keyword_clean"));
        assertEquals(true, zero.get("zero_hit"));
        assertEquals(true, zero.get("low_hit"));
        assertEquals(12, zero.get("latency_ms"));
        assertNotNull(zero.get("event_id"));
        assertNotNull(zero.get("@timestamp"));

        Map<String, Object> hit = factory.searchEvent("高血压", "DISEASE", 1, 10, 5, 5, 3);
        assertEquals(false, hit.get("zero_hit"));
        assertEquals(false, hit.get("low_hit"));
    }

    @Test
    void searchGapsParsesEsAggregations() {
        when(eventClient.search(anyString(), anyString())).thenReturn("""
            {"hits":{"total":{"value":120}},"aggregations":{
              "zero":{"doc_count":30,"words":{"buckets":[
                {"key":"罕见病xyz","doc_count":8,
                 "first":{"value_as_string":"2026-12-20T01:02:03Z"},
                 "last":{"value_as_string":"2026-12-27T01:02:03Z"},
                 "sources":{"buckets":[{"key":"mp-weixin","doc_count":6},{"key":"h5","doc_count":2}]}}
              ]}},
              "low":{"doc_count":12,"words":{"buckets":[]}}}}
            """);
        SearchGapVO vo = service.searchGaps(7, 2, 50);
        assertEquals(120, vo.getTotalSearches());
        assertEquals(30, vo.getZeroHitSearches());
        assertEquals(12, vo.getLowHitSearches());
        assertEquals(1, vo.getZeroHitWords().size());
        assertEquals("罕见病xyz", vo.getZeroHitWords().get(0).getKeyword());
        assertEquals(8, vo.getZeroHitWords().get(0).getCount());
        assertEquals(2, vo.getZeroHitWords().get(0).getSources().size());
        assertTrue(vo.getZeroHitWords().get(0).getFirstSeen().startsWith("2026-12-20"));
    }

    @Test
    void auditPageParsesEsHits() {
        when(eventClient.search(anyString(), anyString())).thenReturn("""
            {"hits":{"total":{"value":1},"hits":[
              {"_source":{"event_id":"evt-1","operator":"admin","operation":"DOCUMENT_PUBLISH",
                "target_type":"DOCUMENT","target_id":"123","detail_masked":"发布文档",
                "ip":"127.0.0.1","@timestamp":"2026-12-28T01:00:00Z","service":"knowledge",
                "http_method":"POST","request_path":"/api/v1/knowledge/document/123/publish",
                "result":"SUCCESS","duration_ms":42}}
            ]}}
            """);
        PageResult<AuditEventVO> page = service.auditPage(1, 20, null, null, null, null, 30);
        assertEquals(1, page.getTotal());
        assertEquals(1, page.getRecords().size());
        AuditEventVO vo = page.getRecords().get(0);
        assertEquals("admin", vo.getOperator());
        assertEquals("DOCUMENT_PUBLISH", vo.getOperation());
        assertEquals("发布文档", vo.getDetail());
        assertEquals(42, vo.getDurationMs());
    }

    @Test
    void createDraftWritesSuggestionOnlyAndRejectsBadKeyword() throws Exception {
        SearchGapDraftBo bo = new SearchGapDraftBo();
        bo.setKeyword("  罕见病xyz  ");
        bo.setCategoryType("DISEASE");
        Map<String, Object> result = service.createDraft(bo);
        assertEquals("DRAFT_PENDING_REVIEW", result.get("status"));
        assertEquals("罕见病xyz", result.get("keyword"));
        Path file = Path.of(String.valueOf(result.get("file")));
        assertTrue(Files.isRegularFile(file));
        String body = Files.readString(file);
        assertTrue(body.contains("标题：罕见病xyz（用户搜索采集建议）"));
        assertTrue(body.contains("分类编码：DISEASE"));
        assertTrue(body.contains("不会自动发布"));
        verify(service.auditService).record(eq("SEARCH_GAP_DRAFT"), eq("SUGGESTION"), eq("罕见病xyz"), anyString());

        SearchGapDraftBo bad = new SearchGapDraftBo();
        bad.setKeyword("../etc/passwd");
        assertThrows(BusinessException.class, () -> service.createDraft(bad));
    }
}
