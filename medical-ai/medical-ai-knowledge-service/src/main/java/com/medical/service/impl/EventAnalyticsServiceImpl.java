package com.medical.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.bo.SearchGapDraftBo;
import com.medical.common.BusinessException;
import com.medical.common.PageResult;
import com.medical.common.ResultCode;
import com.medical.config.EventIndexProperties;
import com.medical.rag.es.EsEventClient;
import com.medical.service.AuditService;
import com.medical.service.EventAnalyticsService;
import com.medical.utils.HashUtil;
import com.medical.utils.SensitiveInfoMasker;
import com.medical.vo.AuditEventVO;
import com.medical.vo.SearchGapVO;
import com.medical.vo.SearchGapWordVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** ES 搜索事件与平台操作日志的后台分析实现（只读 ES，不访问 PostgreSQL） */
@Service
@Slf4j
public class EventAnalyticsServiceImpl implements EventAnalyticsService {

    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    @Resource
    public EsEventClient eventClient;
    @Resource
    public EventIndexProperties properties;
    @Resource
    public ObjectMapper objectMapper;
    @Resource
    public AuditService auditService;

    public SearchGapVO searchGaps(int days, int minCount, int size) {
        int d = Math.min(365, Math.max(1, days));
        int min = Math.max(1, minCount);
        int s = Math.min(100, Math.max(1, size));
        String range = "{\"range\":{\"@timestamp\":{\"gte\":\"now-" + d + "d/d\"}}}";
        String wordsAgg = "{\"terms\":{\"field\":\"keyword_clean\",\"size\":" + s
                + ",\"min_doc_count\":" + min + "},\"aggs\":{"
                + "\"first\":{\"min\":{\"field\":\"@timestamp\"}},"
                + "\"last\":{\"max\":{\"field\":\"@timestamp\"}},"
                + "\"sources\":{\"terms\":{\"field\":\"source\",\"size\":10}}}}";
        String dsl = "{\"size\":0,\"query\":" + range + ",\"aggs\":{"
                + "\"zero\":{\"filter\":{\"term\":{\"zero_hit\":true}},\"aggs\":{\"words\":" + wordsAgg + "}},"
                + "\"low\":{\"filter\":{\"bool\":{\"must\":[{\"term\":{\"low_hit\":true}},"
                + "{\"term\":{\"zero_hit\":false}}]}},\"aggs\":{\"words\":" + wordsAgg + "}}}}";
        JsonNode root = parse(eventClient.search(properties.getSearchReadAlias(), dsl));
        JsonNode aggs = root.path("aggregations");
        SearchGapVO vo = new SearchGapVO();
        vo.setDays(d);
        vo.setTotalSearches(root.path("hits").path("total").path("value").asLong());
        vo.setZeroHitSearches(aggs.path("zero").path("doc_count").asLong());
        vo.setLowHitSearches(aggs.path("low").path("doc_count").asLong());
        vo.setZeroHitWords(words(aggs.path("zero").path("words").path("buckets")));
        vo.setLowHitWords(words(aggs.path("low").path("words").path("buckets")));
        return vo;
    }

    public PageResult<AuditEventVO> auditPage(int pageNum, int pageSize, String keyword,
                                              String operation, String operator, String result, int days) {
        int pn = Math.max(1, pageNum);
        int ps = Math.min(100, Math.max(1, pageSize));
        List<String> filters = new ArrayList<>();
        if (days > 0) {
            filters.add("{\"range\":{\"@timestamp\":{\"gte\":\"now-" + Math.min(365, days) + "d/d\"}}}");
        }
        if (has(operation)) filters.add("{\"term\":{\"operation\":\"" + escape(operation) + "\"}}");
        if (has(operator)) filters.add("{\"term\":{\"operator\":\"" + escape(operator) + "\"}}");
        if (has(result)) filters.add("{\"term\":{\"result\":\"" + escape(result) + "\"}}");
        if (has(keyword)) {
            filters.add("{\"multi_match\":{\"query\":\"" + escape(keyword)
                    + "\",\"fields\":[\"detail_masked\",\"operator\",\"operation\",\"target_id\"]}}");
        }
        String query = filters.isEmpty() ? "{\"match_all\":{}}"
                : "{\"bool\":{\"filter\":[" + String.join(",", filters) + "]}}";
        String dsl = "{\"from\":" + ((pn - 1) * ps) + ",\"size\":" + ps
                + ",\"track_total_hits\":true,\"sort\":[{\"@timestamp\":\"desc\"},{\"event_id\":\"desc\"}]"
                + ",\"query\":" + query + "}";
        JsonNode root = parse(eventClient.search(properties.getAuditReadAlias(), dsl));
        long total = root.path("hits").path("total").path("value").asLong();
        List<AuditEventVO> records = new ArrayList<>();
        for (JsonNode hit : root.path("hits").path("hits")) {
            JsonNode src = hit.path("_source");
            AuditEventVO vo = new AuditEventVO();
            vo.setId(src.path("event_id").asText());
            vo.setOperator(src.path("operator").asText());
            vo.setOperation(src.path("operation").asText());
            vo.setTargetType(src.path("target_type").asText());
            vo.setTargetId(src.path("target_id").asText());
            vo.setDetail(src.path("detail_masked").asText());
            vo.setIp(src.path("ip").asText());
            vo.setCreateTime(formatTime(src.path("@timestamp").asText()));
            vo.setService(src.path("service").asText());
            vo.setHttpMethod(src.path("http_method").asText());
            vo.setRequestPath(src.path("request_path").asText());
            vo.setResult(src.path("result").asText());
            if (src.has("duration_ms")) vo.setDurationMs(src.path("duration_ms").asInt());
            records.add(vo);
        }
        return PageResult.of(records, total, pn, ps);
    }

    public Map<String, Object> createDraft(SearchGapDraftBo bo) {
        String keyword = SensitiveInfoMasker.mask(bo.getKeyword() == null ? "" : bo.getKeyword().trim());
        if (keyword.isBlank() || keyword.length() > 100 || keyword.contains("/") || keyword.contains("\\")
                || keyword.contains("..")) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "关键词不合法或过长");
        }
        String category = bo.getCategoryType() == null ? "" : bo.getCategoryType().replaceAll("[^A-Za-z0-9_]", "");
        String file = "suggest-" + LocalDateTime.now().format(FILE_TIME) + "-"
                + HashUtil.sha256(keyword).substring(0, 8) + ".md";
        try {
            Path dir = Paths.get(properties.getSuggestionDir()).toAbsolutePath().normalize();
            Files.createDirectories(dir);
            Path target = dir.resolve(file);
            String body = "标题：" + keyword + "（用户搜索采集建议）\n"
                    + "来源机构：用户搜索空白词分析\n"
                    + (category.isBlank() ? "" : "分类编码：" + category + "\n")
                    + "标签：待采集\n\n"
                    + "# " + keyword + "\n\n"
                    + "> 本文件由管理端「搜索空白与采集建议」生成，仅为采集方向草稿，尚未纳入知识库、不会自动发布。\n\n"
                    + "## 待补充内容\n\n"
                    + "请由专业人员依据权威来源（如国家卫健委、药监局说明书、WHO、权威医学指南）补充：\n"
                    + "1. 概念与适用范围；2. 面向公众的科普要点；3. 就医与用药安全提示；4. 资料来源与发布日期。\n"
                    + "确认内容准确后，再将本文件移入 `data/collector/inbox` 并走既有审核/发布流程。\n";
            Files.writeString(target, body, StandardCharsets.UTF_8);
            auditService.record("SEARCH_GAP_DRAFT", "SUGGESTION", keyword, "生成采集建议草稿: " + file);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("status", "DRAFT_PENDING_REVIEW");
            result.put("keyword", keyword);
            result.put("file", target.toString());
            result.put("hint", "草稿仅供人工补全与审阅，需移入 inbox 并走审核发布流程，不会自动采集发布");
            return result;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("生成采集建议草稿失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "生成采集建议草稿失败: " + e.getMessage());
        }
    }

    private List<SearchGapWordVO> words(JsonNode buckets) {
        List<SearchGapWordVO> list = new ArrayList<>();
        if (buckets == null || !buckets.isArray()) return list;
        for (JsonNode b : buckets) {
            SearchGapWordVO vo = new SearchGapWordVO();
            vo.setKeyword(b.path("key").asText());
            vo.setCount(b.path("doc_count").asLong());
            vo.setFirstSeen(formatTime(b.path("first").path("value_as_string").asText()));
            vo.setLastSeen(formatTime(b.path("last").path("value_as_string").asText()));
            List<String> sources = new ArrayList<>();
            for (JsonNode s : b.path("sources").path("buckets")) sources.add(s.path("key").asText());
            vo.setSources(sources);
            list.add(vo);
        }
        return list;
    }

    private JsonNode parse(String json) {
        try {
            return objectMapper.readTree(json == null ? "{}" : json);
        } catch (Exception e) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "ES 事件查询响应解析失败: " + e.getMessage());
        }
    }

    private String formatTime(String raw) {
        return raw == null || raw.isBlank() ? "" : raw.replace('T', ' ').replaceAll("\\.\\d+Z?$", "");
    }

    private boolean has(String s) { return s != null && !s.isBlank(); }
    private String escape(String s) { return s.replace("\\", "\\\\").replace("\"", "\\\""); }
}
