package com.medical.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.rag.es.EsQueryBuilder;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ES 查询体构造单测：字段权重、合规过滤、kNN 参数与只取回 chunk_id。 */
class EsQueryBuilderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static String json(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void bm25BodyCarriesFieldsSizeAndOnlyChunkIdSource() {
        Map<String, Object> body = EsQueryBuilder.bm25Body("高血压 限盐", List.of("chunk_title^3", "content^1"), 20);
        String json = json(body);
        assertTrue(json.contains("\"size\":20"), json);
        assertEquals(List.of("chunk_id"), body.get("_source"));
        assertTrue(json.contains("\"multi_match\""), json);
        assertTrue(json.contains("\"query\":\"高血压 限盐\""), json);
        assertTrue(json.contains("\"chunk_title^3\""), json);
        assertTrue(json.contains("\"type\":\"best_fields\""), json);
        assertFalse(json.contains("_source\":[\"content\""), "不得取回正文，正文以 PG 回查为准");
    }

    @Test
    void bm25BodyAlignsComplianceFiltersWithEligibleView() {
        Map<String, Object> body = EsQueryBuilder.bm25Body("q", List.of("content"), 10);
        String json = json(body);
        assertTrue(json.contains("\"review_status\":\"APPROVED\""), json);
        assertTrue(json.contains("\"status\":\"PUBLISHED\""), json);
        assertTrue(json.contains("\"effective_date\":{\"lte\":\"now/d\"}"), json);
        assertTrue(json.contains("\"expire_date\":{\"gte\":\"now/d\"}"), json);
        // 日期为空视为长期有效：range + exists 缺失 的 should 组合，至少命中其一
        assertTrue(json.contains("{\"exists\":{\"field\":\"effective_date\"}}"), json);
        assertTrue(json.contains("{\"exists\":{\"field\":\"expire_date\"}}"), json);
        assertEquals(2, json.split("\"minimum_should_match\":1", -1).length - 1, json);
    }

    @Test
    void knnBodyCarriesVectorKNumCandidatesAndFilter() {
        Map<String, Object> body = EsQueryBuilder.knnBody(new float[]{0.5f, -0.25f}, 20, 100);
        String json = json(body);
        assertTrue(json.contains("\"field\":\"embedding\""), json);
        assertTrue(json.contains("\"query_vector\":[0.5,-0.25]"), json);
        assertTrue(json.contains("\"k\":20"), json);
        assertTrue(json.contains("\"num_candidates\":100"), json);
        assertTrue(json.contains("\"review_status\":\"APPROVED\""), json);
        assertTrue(json.contains("\"expire_date\":{\"gte\":\"now/d\"}"), json);
        assertEquals(List.of("chunk_id"), body.get("_source"));
    }

    @Test
    void knnNumCandidatesNeverBelowK() {
        Map<String, Object> body = EsQueryBuilder.knnBody(new float[]{1.0f}, 300, 100);
        assertTrue(json(body).contains("\"num_candidates\":300"));
    }
}
