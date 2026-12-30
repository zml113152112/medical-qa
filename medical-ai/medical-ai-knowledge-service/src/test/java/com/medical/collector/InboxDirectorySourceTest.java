package com.medical.collector;

import com.medical.config.MedicalCollectorProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** InboxDirectorySource 单测：投稿箱文本头部元信息解析、缺省值、非文本文件忽略与目录缺失。 */
class InboxDirectorySourceTest {

    private final InboxDirectorySource source = new InboxDirectorySource();
    private final MedicalCollectorProperties props = new MedicalCollectorProperties();

    private static MedicalCollectorProperties.SourceConfig config(Path dir) {
        MedicalCollectorProperties.SourceConfig c = new MedicalCollectorProperties.SourceConfig();
        c.setName("inbox");
        c.setType("inbox");
        c.setDir(dir.toString());
        c.setCategoryCode("ARTICLE");
        return c;
    }

    @Test
    void parsesHeaderMetadataAndBody(@TempDir Path dir) throws Exception {
        String text = "标题：高血压用药常见误区\n"
                + "来源机构：社区健康服务中心\n"
                + "分类编码：DISEASE_CARDIO\n"
                + "标签：高血压, 用药安全、误区\n"
                + "发布日期：2025-03-01\n"
                + "原文链接：https://example.org/hypertension-med\n"
                + "\n"
                + "一、误区一\n降压药不能自行停用。\n";
        Files.writeString(dir.resolve("高血压用药误区.txt"), text, StandardCharsets.UTF_8);

        List<CollectedItem> items = source.collect(config(dir), props);

        assertEquals(1, items.size());
        CollectedItem item = items.get(0);
        assertEquals("inbox", item.sourceName());
        assertEquals("高血压用药误区.txt", item.externalId());
        assertEquals("高血压用药常见误区", item.title());
        assertEquals("DISEASE_CARDIO", item.categoryCode());
        assertEquals("社区健康服务中心", item.source());
        assertEquals("社区健康服务中心", item.publisher());
        assertEquals(LocalDate.of(2025, 3, 1), item.publishDate());
        assertEquals("https://example.org/hypertension-med", item.sourceUrl());
        assertEquals(List.of("高血压", "用药安全", "误区"), item.tags());
        assertTrue(item.content().startsWith("一、误区一"), "正文不应包含头部元信息行");
        assertTrue(item.content().contains("降压药不能自行停用"));
    }

    @Test
    void fallsBackToFileNameAndDefaultCategoryWhenNoHeader(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("运动建议.md"), "每周至少 150 分钟中等强度有氧运动。\n", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("notes.json"), "{\"ignored\":true}", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("空文件.txt"), "   \n", StandardCharsets.UTF_8);

        List<CollectedItem> items = source.collect(config(dir), props);

        assertEquals(1, items.size());
        CollectedItem item = items.get(0);
        assertEquals("运动建议", item.title());
        assertEquals("ARTICLE", item.categoryCode());
        assertEquals("collector://inbox/运动建议.md", item.sourceUrl());
        assertEquals("本地投稿箱", item.source());
        assertTrue(item.content().contains("150 分钟"));
        assertTrue(item.tags().isEmpty());
    }

    @Test
    void missingDirectoryReturnsEmptyList(@TempDir Path dir) {
        List<CollectedItem> items = source.collect(config(dir.resolve("not-exists")), props);
        assertNotNull(items);
        assertTrue(items.isEmpty());
    }
}
