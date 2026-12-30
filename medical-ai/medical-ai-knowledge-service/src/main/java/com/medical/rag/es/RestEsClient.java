package com.medical.rag.es;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.config.EsProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
/**
 * ES REST 访问实现：基于 Spring 6 {@link RestClient}（无需新增 Maven 依赖）。
 *
 * <p>连接/读取超时取 {@code medical.rag.es.connect-timeout-ms / read-timeout-ms}；
 * 检索失败直接抛出运行时异常，由 {@code EsHybridSearchService} 决定单路降级或整链回退 pgvector。</p>
 */
@Component
@Slf4j
public class RestEsClient implements EsClient {

    /** 补偿扫描单批大小与最大批次数（CR-009：search_after 滚动，避免固定 size 上限截断） */
    private static final int SCAN_SIZE = 1000;
    private static final int MAX_SCAN_PAGES = 1000;

    @Resource
    public EsProperties properties;
    @Resource
    public ObjectMapper objectMapper;

    private RestClient restClient;
    /** 写入/扫描专用客户端：读超时更长（bulk 带 refresh=wait_for、delete_by_query 带 refresh=true） */
    private RestClient writeClient;
    private String readAlias;
    private String writeAlias;
    private String pipeline;

    @PostConstruct
    public void init() {
        String baseUrl = properties.getBaseUrl() == null ? "http://127.0.0.1:9200" : properties.getBaseUrl().replaceAll("/+$", "");
        Duration connect = Duration.ofMillis(Math.max(50, properties.getConnectTimeoutMs()));
        Duration read = Duration.ofMillis(Math.max(100, properties.getReadTimeoutMs()));
        Duration writeRead = Duration.ofMillis(Math.max(500, properties.getWriteReadTimeoutMs()));
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory(connect, read)).build();
        this.writeClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory(connect, writeRead)).build();
        this.readAlias = properties.getIndexReadAlias();
        this.writeAlias = properties.getIndexWriteAlias();
        this.pipeline = properties.getPipeline();
    }

    private static SimpleClientHttpRequestFactory factory(Duration connect, Duration read) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connect);
        factory.setReadTimeout(read);
        return factory;
    }

    @Override
    public List<EsHit> bm25(String question, List<String> fields, int size) {
        String text = restClient.post()
                .uri("/{index}/_search", readAlias)
                .contentType(MediaType.APPLICATION_JSON)
                .body(EsQueryBuilder.bm25Body(question, fields, size))
                .retrieve()
                .body(String.class);
        return parseHits(text);
    }

    @Override
    public List<EsHit> knn(float[] queryVector, int k, int numCandidates) {
        String text = restClient.post()
                .uri("/{index}/_search", readAlias)
                .contentType(MediaType.APPLICATION_JSON)
                .body(EsQueryBuilder.knnBody(queryVector, k, numCandidates))
                .retrieve()
                .body(String.class);
        return parseHits(text);
    }

    @Override
    public int indexDocuments(List<Map<String, Object>> docs) {
        if (docs == null || docs.isEmpty()) {
            return 0;
        }
        StringBuilder ndjson = new StringBuilder();
        int sent = 0;
        for (Map<String, Object> doc : docs) {
            Object id = doc.get("chunk_id");
            if (id == null) {
                continue;
            }
            try {
                Map<String, Object> action = Map.of("index",
                        Map.of("_index", writeAlias, "_id", String.valueOf(id)));
                ndjson.append(objectMapper.writeValueAsString(action)).append('\n')
                        .append(objectMapper.writeValueAsString(doc)).append('\n');
                sent++;
            } catch (Exception e) {
                throw new IllegalStateException("序列化 ES 文档失败（chunk_id=" + id + "）: " + e.getMessage(), e);
            }
        }
        if (sent == 0) {
            return 0;
        }
        // ES _bulk 响应 Content-Type 为 application/octet-stream，按字节读后再按 UTF-8 解码
        byte[] raw = writeClient.post()
                .uri("/{index}/_bulk?pipeline={pipeline}&refresh=wait_for", writeAlias, pipeline)
                .contentType(new MediaType("application", "x-ndjson", StandardCharsets.UTF_8))
                // 显式 UTF-8 字节：避免 StringHttpMessageConverter 按容器默认字符集编码导致中文乱码被 ES 拒绝
                .body(ndjson.toString().getBytes(StandardCharsets.UTF_8))
                .retrieve()
                .body(byte[].class);
        String text = raw == null || raw.length == 0 ? "" : new String(raw, StandardCharsets.UTF_8);
        return parseBulkResult(text, sent);
    }

    @Override
    public long deleteByDocument(String documentId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", Map.of("term", Map.of("document_id", String.valueOf(documentId))));
        return parseDeleted(postJson("/{index}/_delete_by_query?refresh=true", body));
    }

    @Override
    public long deleteByDocumentExcluding(String documentId, Collection<String> keepChunkIds) {
        Map<String, Object> docIdTerm = Map.of("term", Map.of("document_id", String.valueOf(documentId)));
        Map<String, Object> query;
        if (keepChunkIds == null || keepChunkIds.isEmpty()) {
            query = docIdTerm;
        } else {
            Map<String, Object> bool = new LinkedHashMap<>();
            bool.put("must", List.of(docIdTerm));
            bool.put("must_not", List.of(Map.of("terms", Map.of("chunk_id", new ArrayList<>(keepChunkIds)))));
            query = Map.of("bool", bool);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", query);
        return parseDeleted(postJson("/{index}/_delete_by_query?refresh=true", body));
    }

    @Override
    public long deleteByChunkIds(Collection<String> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return 0;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", Map.of("terms", Map.of("chunk_id", new ArrayList<>(chunkIds))));
        return parseDeleted(postJson("/{index}/_delete_by_query?refresh=true", body));
    }

    @Override
    public long deleteAll() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", Map.of("match_all", Map.of()));
        return parseDeleted(postJson("/{index}/_delete_by_query?refresh=true", body));
    }

    @Override
    public Map<String, String> chunkHashes() {
        Map<String, String> result = new LinkedHashMap<>();
        List<Object> searchAfter = null;
        try {
            for (int page = 0; page < MAX_SCAN_PAGES; page++) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("size", SCAN_SIZE);
                body.put("track_total_hits", false);
                body.put("_source", List.of("chunk_id", "content_hash"));
                body.put("query", Map.of("match_all", Map.of()));
                // search_after 需要稳定唯一的排序键；以 _id 升序滚动，不受 10000 条上限限制
                body.put("sort", List.of(Map.of("_id", "asc")));
                if (searchAfter != null) {
                    body.put("search_after", searchAfter);
                }
                String text = postJson("/{index}/_search", body);
                JsonNode hits = objectMapper.readTree(text == null ? "{}" : text).path("hits").path("hits");
                int hitCount = hits.size();
                JsonNode lastSort = null;
                for (JsonNode hit : hits) {
                    String id = hit.path("_source").path("chunk_id").asText(hit.path("_id").asText(null));
                    if (id == null || id.isBlank()) {
                        continue;
                    }
                    result.put(id, hit.path("_source").path("content_hash").asText(""));
                    lastSort = hit.path("sort");
                }
                if (hitCount < SCAN_SIZE || lastSort == null || !lastSort.isArray() || lastSort.isEmpty()) {
                    break;
                }
                searchAfter = objectMapper.convertValue(lastSort, new TypeReference<List<Object>>() {
                });
            }
        } catch (Exception e) {
            throw new IllegalStateException("扫描 ES chunkHashes 响应失败: " + e.getMessage(), e);
        }
        return result;
    }

    private String postJson(String uriTemplate, Map<String, Object> body) {
        byte[] raw = writeClient.post()
                .uri(uriTemplate, writeAlias)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(byte[].class);
        return raw == null ? null : new String(raw, StandardCharsets.UTF_8);
    }

    private List<EsHit> parseHits(String text) {
        List<EsHit> hits = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(text == null ? "{}" : text);
            for (JsonNode hit : root.path("hits").path("hits")) {
                String id = hit.path("_source").path("chunk_id").asText(hit.path("_id").asText(null));
                if (id == null || id.isBlank()) {
                    continue;
                }
                hits.add(new EsHit(id, hit.path("_score").asDouble(0.0d)));
            }
        } catch (Exception e) {
            throw new IllegalStateException("解析 ES 搜索响应失败: " + e.getMessage(), e);
        }
        return hits;
    }

    private int parseBulkResult(String text, int sent) {
        try {
            JsonNode root = objectMapper.readTree(text == null ? "{}" : text);
            int ok = 0;
            for (JsonNode item : root.path("items")) {
                JsonNode op = item.has("index") ? item.get("index") : item.get("create");
                int status = op == null ? 0 : op.path("status").asInt(0);
                if (status >= 200 && status < 300) {
                    ok++;
                }
            }
            if (root.path("errors").asBoolean(false)) {
                log.warn("ES bulk 部分失败: 成功 {}/{}", ok, sent);
            }
            return ok;
        } catch (Exception e) {
            throw new IllegalStateException("解析 ES bulk 响应失败: " + e.getMessage(), e);
        }
    }

    private long parseDeleted(String text) {
        try {
            return objectMapper.readTree(text == null ? "{}" : text).path("deleted").asLong(0L);
        } catch (Exception e) {
            throw new IllegalStateException("解析 ES delete_by_query 响应失败: " + e.getMessage(), e);
        }
    }
}
