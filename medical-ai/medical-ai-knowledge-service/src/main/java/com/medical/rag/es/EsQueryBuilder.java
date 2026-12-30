package com.medical.rag.es;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.medical.common.enums.DocumentStatusEnum;
import com.medical.common.enums.ReviewStatusEnum;
/**
 * ES 查询体构造（词法 BM25 路 / 向量 kNN 路），与 scripts/verify-es.js 验证过的语法保持一致。
 *
 * <p>合规过滤与 v_rag_eligible_chunks 视图对齐：review_status=APPROVED、status=PUBLISHED、
 * effective_date 为空或已生效、expire_date 为空或未过期。切片停用（ENABLED）由写路径同步保证
 * （停用切片不会写入 ES，且召回结果仍以 PG 白名单回查为准）。</p>
 */
public final class EsQueryBuilder {

    /** 仅取回 chunk_id，正文与元数据一律回查 PostgreSQL */
    static final List<String> SOURCE_FIELDS = List.of("chunk_id");

    private EsQueryBuilder() {
    }

    /** 合规过滤子句（词法路 bool.filter 与向量路 knn.filter.must 共用）。 */
    public static List<Map<String, Object>> filterClauses() {
        List<Map<String, Object>> filters = new ArrayList<>();
        filters.add(Map.of("term", Map.of("review_status", ReviewStatusEnum.APPROVED.name())));
        filters.add(Map.of("term", Map.of("status", DocumentStatusEnum.PUBLISHED.name())));
        filters.add(rangeOrMissing("effective_date", "lte", "now/d"));
        filters.add(rangeOrMissing("expire_date", "gte", "now/d"));
        return filters;
    }

    /** 词法路：multi_match（best_fields）+ 合规 filter。 */
    public static Map<String, Object> bm25Body(String question, List<String> fields, int size) {
        Map<String, Object> multiMatch = new LinkedHashMap<>();
        multiMatch.put("query", question);
        multiMatch.put("fields", fields);
        multiMatch.put("type", "best_fields");
        multiMatch.put("tie_breaker", 0.3d);

        Map<String, Object> bool = new LinkedHashMap<>();
        bool.put("must", List.of(Map.of("multi_match", multiMatch)));
        bool.put("filter", filterClauses());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("size", size);
        body.put("track_total_hits", false);
        body.put("_source", SOURCE_FIELDS);
        body.put("query", Map.of("bool", bool));
        return body;
    }

    /** 向量路：kNN（维度由 medical.ai.embedding.dimension 配置，默认 512，cosine/HNSW）+ 合规 filter。 */
    public static Map<String, Object> knnBody(float[] queryVector, int k, int numCandidates) {
        List<Float> vector = new ArrayList<>(queryVector.length);
        for (float v : queryVector) {
            vector.add(v);
        }
        Map<String, Object> knn = new LinkedHashMap<>();
        knn.put("field", "embedding");
        knn.put("query_vector", vector);
        knn.put("k", k);
        knn.put("num_candidates", Math.max(k, numCandidates));
        knn.put("filter", Map.of("bool", Map.of("must", filterClauses())));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("size", k);
        body.put("track_total_hits", false);
        body.put("_source", SOURCE_FIELDS);
        body.put("knn", knn);
        return body;
    }

    /** range 条件或字段缺失：日期字段为空视为长期有效。 */
    private static Map<String, Object> rangeOrMissing(String field, String op, String value) {
        Map<String, Object> range = Map.of("range", Map.of(field, Map.of(op, value)));
        Map<String, Object> missing = Map.of("bool",
                Map.of("must_not", List.of(Map.of("exists", Map.of("field", field)))));
        Map<String, Object> should = new LinkedHashMap<>();
        should.put("should", List.of(range, missing));
        should.put("minimum_should_match", 1);
        return Map.of("bool", should);
    }
}
