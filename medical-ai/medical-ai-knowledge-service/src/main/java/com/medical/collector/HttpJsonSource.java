package com.medical.collector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.config.MedicalCollectorProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import jakarta.annotation.Resource;
/**
 * HTTP JSON 数据源（type=http，默认关闭）：GET 一个返回 JSON 的公开数据接口，按字段映射把条目数组归一化为知识条目。
 *
 * <p>只支持无认证或静态请求头（headers）的公开 JSON 接口；抓取失败、响应非 200、条目数组缺失时抛异常，
 * 由编排层记为源级失败且不影响其他数据源。不跟随重定向，超时取 medical.collector.http-timeout-ms。</p>
 */
@Component
@Slf4j
public class HttpJsonSource implements CollectorSource {

    private static final Pattern TAG_SPLIT = Pattern.compile("[,，;；、\\s]+");

    @Resource
    public ObjectMapper objectMapper;

    @Override
    public String type() {
        return "http";
    }

    @Override
    public List<CollectedItem> collect(MedicalCollectorProperties.SourceConfig config,
                                       MedicalCollectorProperties props) throws Exception {
        if (!StringUtils.hasText(config.getUrl())) {
            throw new IllegalStateException("HTTP 数据源未配置 url: " + config.getName());
        }
        int timeoutMs = Math.max(500, props.getHttpTimeoutMs());
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(config.getUrl().trim()))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Accept", "application/json");
        if (config.getHeaders() != null) {
            config.getHeaders().forEach((k, v) -> {
                if (StringUtils.hasText(k) && v != null) {
                    builder.header(k, v);
                }
            });
        }
        if (config.getHeaders() == null || config.getHeaders().keySet().stream()
                .noneMatch(k -> "User-Agent".equalsIgnoreCase(k))) {
            builder.header("User-Agent", "MedicalQA-Collector/1.0");
        }
        HttpResponse<String> response;
        try {
            response = client.send(builder.GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("HTTP 数据源请求被中断: " + config.getName(), e);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("HTTP 数据源返回状态码 " + response.statusCode() + ": " + config.getName());
        }
        JsonNode root = objectMapper.readTree(response.body() == null ? "{}" : response.body());
        JsonNode items = navigate(root, config.getItemsPath());
        if (items == null || !items.isArray()) {
            throw new IllegalStateException("HTTP 数据源响应中未找到条目数组（items-path="
                    + config.getItemsPath() + "）: " + config.getName());
        }
        List<CollectedItem> result = new ArrayList<>();
        int index = 0;
        for (JsonNode node : items) {
            index++;
            String title = text(node, config.getTitleField());
            String content = text(node, config.getContentField());
            if (!StringUtils.hasText(title) || !StringUtils.hasText(content)) {
                log.warn("HTTP 数据源 {} 第 {} 条缺少标题或正文，已跳过", config.getName(), index);
                continue;
            }
            String externalId = firstNonBlank(text(node, config.getIdField()), "row-" + index);
            String category = firstNonBlank(text(node, config.getCategoryField()), config.getCategoryCode());
            String source = firstNonBlank(text(node, config.getSourceField()), "HTTP 采集源：" + config.getName());
            String publisher = firstNonBlank(text(node, config.getPublisherField()), source);
            String sourceUrl = firstNonBlank(text(node, config.getSourceUrlField()),
                    "collector://http/" + config.getName() + "/" + externalId);
            result.add(new CollectedItem(
                    config.getName(),
                    externalId,
                    title.trim(),
                    content,
                    category,
                    source,
                    publisher,
                    sourceUrl,
                    parseDate(text(node, config.getPublishDateField())),
                    parseTags(node, config.getTagsField())));
        }
        return result;
    }

    private static JsonNode navigate(JsonNode root, String path) {
        if (root == null || root.isMissingNode() || root.isNull()) {
            return null;
        }
        if (!StringUtils.hasText(path)) {
            return root;
        }
        JsonNode current = root;
        for (String segment : path.split("\\.")) {
            if (segment.isBlank()) {
                continue;
            }
            current = current.path(segment.trim());
            if (current.isMissingNode() || current.isNull()) {
                // 根就是数组且未显式给路径时直接使用根
                return root.isArray() ? root : null;
            }
        }
        return current;
    }

    private static List<String> parseTags(JsonNode node, String tagsField) {
        List<String> tags = new ArrayList<>();
        if (!StringUtils.hasText(tagsField)) {
            return tags;
        }
        JsonNode tagsNode = node.path(tagsField);
        if (tagsNode.isArray()) {
            for (JsonNode t : tagsNode) {
                if (t.isTextual() && StringUtils.hasText(t.asText())) {
                    tags.add(t.asText().trim());
                }
            }
        } else if (tagsNode.isTextual() && StringUtils.hasText(tagsNode.asText())) {
            for (String part : TAG_SPLIT.split(tagsNode.asText().trim())) {
                if (StringUtils.hasText(part)) {
                    tags.add(part.trim());
                }
            }
        }
        return tags;
    }

    private static String text(JsonNode node, String field) {
        if (!StringUtils.hasText(field)) {
            return null;
        }
        JsonNode value = node.path(field.trim());
        return value.isTextual() || value.isNumber() ? value.asText().trim() : null;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (StringUtils.hasText(v)) {
                return v.trim();
            }
        }
        return null;
    }

    private static LocalDate parseDate(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (Exception e) {
            return null;
        }
    }
}
