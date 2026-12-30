package com.medical.collector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.config.MedicalCollectorProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Resource;
/**
 * 内置医学科普语料源（type=catalog）：读取 classpath 下的 JSON 语料（默认 collector/medical-catalog.json）。
 *
 * <p>语料条目覆盖疾病、用药、检查与健康问答，按章节标题组织正文；每条自带分类编码、标签与来源说明，
 * 由后续入库服务统一追加免责声明并写入知识库。资源缺失或格式错误直接抛异常，由编排层记为源级失败。</p>
 */
@Component
@Slf4j
public class BuiltinCatalogSource implements CollectorSource {

    private static final String DEFAULT_SOURCE = "公开权威医学科普与指南要点整理";
    private static final String DEFAULT_PUBLISHER = "内置医学知识库（科普整理）";

    @Resource
    public ObjectMapper objectMapper;

    @Override
    public String type() {
        return "catalog";
    }

    @Override
    public List<CollectedItem> collect(MedicalCollectorProperties.SourceConfig config,
                                       MedicalCollectorProperties props) throws Exception {
        String resource = StringUtils.hasText(config.getResource())
                ? config.getResource() : "collector/medical-catalog.json";
        ClassPathResource classPath = new ClassPathResource(resource);
        if (!classPath.exists()) {
            throw new IllegalStateException("内置语料资源不存在: classpath:" + resource);
        }
        JsonNode root;
        try (InputStream in = classPath.getInputStream()) {
            root = objectMapper.readTree(in);
        }
        JsonNode items = root.isArray() ? root : root.path("items");
        if (!items.isArray()) {
            throw new IllegalStateException("内置语料格式错误（缺少 items 数组）: classpath:" + resource);
        }
        List<CollectedItem> result = new ArrayList<>();
        for (JsonNode node : items) {
            String id = text(node, "id");
            String title = text(node, "title");
            String content = text(node, "content");
            if (!StringUtils.hasText(title) || !StringUtils.hasText(content)) {
                log.warn("内置语料条目缺少标题或正文，已跳过: id={}", id);
                continue;
            }
            List<String> tags = new ArrayList<>();
            if (node.path("tags").isArray()) {
                for (JsonNode tag : node.path("tags")) {
                    if (tag.isTextual() && StringUtils.hasText(tag.asText())) {
                        tags.add(tag.asText().trim());
                    }
                }
            }
            String sourceUrl = text(node, "sourceUrl");
            if (!StringUtils.hasText(sourceUrl)) {
                sourceUrl = "collector://catalog/" + (StringUtils.hasText(id) ? id : Integer.toHexString(title.hashCode()));
            }
            result.add(new CollectedItem(
                    config.getName(),
                    id,
                    title.trim(),
                    content,
                    StringUtils.hasText(text(node, "categoryCode")) ? text(node, "categoryCode") : config.getCategoryCode(),
                    StringUtils.hasText(text(node, "source")) ? text(node, "source") : DEFAULT_SOURCE,
                    StringUtils.hasText(text(node, "publisher")) ? text(node, "publisher") : DEFAULT_PUBLISHER,
                    sourceUrl,
                    parseDate(text(node, "publishDate")),
                    tags));
        }
        log.debug("内置语料源 {} 读取 {} 条", config.getName(), result.size());
        return result;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() || value.isNumber() ? value.asText().trim() : null;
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
