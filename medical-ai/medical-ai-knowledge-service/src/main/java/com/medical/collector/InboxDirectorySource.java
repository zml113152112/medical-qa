package com.medical.collector;

import com.medical.config.MedicalCollectorProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 本地投稿箱数据源（type=inbox）：扫描目录下的 .txt / .md 文本文件，解析头部元信息后作为知识条目。
 *
 * <p>文件格式（可选元信息行在前，支持中英文冒号）：<br>
 * 标题：xxx<br>
 * 来源机构：xxx<br>
 * 分类编码：DISEASE_CARDIO<br>
 * 标签：高血压,限盐<br>
 * 发布日期：2025-01-01<br>
 * 原文链接：https://...<br>
 * （空行后为正文，也可直接紧接正文）</p>
 *
 * <p>目录不存在或不是目录时返回空列表（不视为错误），便于容器首次启动未挂载投稿箱。</p>
 */
@Component
@Slf4j
public class InboxDirectorySource implements CollectorSource {

    private static final Pattern META = Pattern.compile(
            "^(标题|来源机构|来源|发布机构|分类编码|分类|标签|发布日期|原文链接|来源链接)[:：]\\s*(.*)$");
    private static final Pattern TAG_SPLIT = Pattern.compile("[,，;；、\\s]+");

    @Override
    public String type() {
        return "inbox";
    }

    @Override
    public List<CollectedItem> collect(MedicalCollectorProperties.SourceConfig config,
                                       MedicalCollectorProperties props) {
        List<CollectedItem> result = new ArrayList<>();
        Path dir = Paths.get(StringUtils.hasText(config.getDir()) ? config.getDir() : "./data/collector/inbox")
                .toAbsolutePath().normalize();
        if (!Files.isDirectory(dir)) {
            log.debug("投稿箱目录不存在或不可读，跳过: {}", dir);
            return result;
        }
        List<Path> files;
        try (Stream<Path> stream = Files.list(dir)) {
            files = stream.filter(Files::isRegularFile)
                    .filter(p -> {
                        String name = p.getFileName().toString().toLowerCase();
                        return name.endsWith(".txt") || name.endsWith(".md");
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        } catch (Exception e) {
            throw new IllegalStateException("读取投稿箱目录失败: " + e.getMessage(), e);
        }
        for (Path file : files) {
            try {
                String raw = Files.readString(file, StandardCharsets.UTF_8);
                CollectedItem item = parse(file, raw, config);
                if (item != null) {
                    result.add(item);
                }
            } catch (Exception e) {
                log.warn("投稿箱文件 {} 解析失败，已跳过: {}", file.getFileName(), e.getMessage());
            }
        }
        log.debug("投稿箱源 {} 读取目录 {}，解析 {} 条", config.getName(), dir, result.size());
        return result;
    }

    private CollectedItem parse(Path file, String raw, MedicalCollectorProperties.SourceConfig config) {
        String fileName = file.getFileName().toString();
        String baseName = fileName.contains(".")
                ? fileName.substring(0, fileName.lastIndexOf('.')) : fileName;
        Map<String, String> meta = new LinkedHashMap<>();
        StringBuilder body = new StringBuilder();
        boolean inBody = false;
        for (String line : raw.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            String trimmed = line.trim();
            if (!inBody) {
                Matcher m = META.matcher(trimmed);
                if (m.matches()) {
                    meta.put(m.group(1), m.group(2).trim());
                    continue;
                }
                if (trimmed.isEmpty() && meta.isEmpty()) {
                    continue;
                }
                inBody = true;
            }
            body.append(line).append('\n');
        }
        String content = body.toString().trim();
        String title = firstNonBlank(meta.get("标题"), baseName);
        if (!StringUtils.hasText(content)) {
            log.warn("投稿箱文件 {} 正文为空，已跳过", fileName);
            return null;
        }
        List<String> tags = new ArrayList<>();
        String rawTags = meta.get("标签");
        if (StringUtils.hasText(rawTags)) {
            Arrays.stream(TAG_SPLIT.split(rawTags.trim()))
                    .filter(StringUtils::hasText)
                    .map(String::trim)
                    .forEach(tags::add);
        }
        String categoryCode = firstNonBlank(meta.get("分类编码"), meta.get("分类"), config.getCategoryCode());
        String source = firstNonBlank(meta.get("来源机构"), meta.get("来源"), "本地投稿箱");
        String publisher = firstNonBlank(meta.get("发布机构"), meta.get("来源机构"), "本地投稿箱");
        String sourceUrl = firstNonBlank(meta.get("原文链接"), meta.get("来源链接"), "collector://inbox/" + fileName);
        return new CollectedItem(config.getName(), fileName, title, content, categoryCode,
                source, publisher, sourceUrl, parseDate(meta.get("发布日期")), tags);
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
