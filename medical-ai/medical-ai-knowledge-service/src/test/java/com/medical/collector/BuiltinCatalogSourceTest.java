package com.medical.collector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.config.MedicalCollectorProperties;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BuiltinCatalogSource 单测：内置医学科普语料可加载、字段完整、分类合法且缺失资源时报错。 */
class BuiltinCatalogSourceTest {

    private final BuiltinCatalogSource source = builtinSource();
    private final MedicalCollectorProperties props = new MedicalCollectorProperties();

    private static BuiltinCatalogSource builtinSource() {
        BuiltinCatalogSource source = new BuiltinCatalogSource();
        source.objectMapper = new ObjectMapper();
        return source;
    }
    private static final Set<String> CATEGORIES = Set.of(
            "DISEASE_CARDIO", "DISEASE_RESPIRATORY", "DISEASE_DIGESTIVE", "DISEASE_ENDOCRINE",
            "DISEASE_NEURO", "DISEASE_OTHER", "DRUG", "EXAMINATION", "ARTICLE", "OTHER");

    private static MedicalCollectorProperties.SourceConfig config(String name, String resource) {
        MedicalCollectorProperties.SourceConfig c = new MedicalCollectorProperties.SourceConfig();
        c.setName(name);
        c.setType("catalog");
        c.setResource(resource);
        return c;
    }

    @Test
    void typeIsCatalog() {
        assertEquals("catalog", source.type());
    }

    @Test
    void loadsBuiltInMedicalCatalogWithCompleteFields() throws Exception {
        List<CollectedItem> items = source.collect(config("builtin-medical-catalog", "collector/medical-catalog.json"), props);

        assertTrue(items.size() >= 20, "内置语料应至少 20 条，实际 " + items.size());
        for (CollectedItem item : items) {
            assertEquals("builtin-medical-catalog", item.sourceName());
            assertNotNull(item.externalId());
            assertFalse(item.title().isBlank());
            assertTrue(item.content().length() >= 200, "条目 " + item.externalId() + " 正文过短");
            assertTrue(CATEGORIES.contains(item.categoryCode()), "非法分类: " + item.categoryCode());
            assertNotNull(item.source());
            assertNotNull(item.publisher());
            assertTrue(item.sourceUrl().startsWith("collector://catalog/"));
            assertNotNull(item.publishDate());
            assertFalse(item.tags().isEmpty(), "条目 " + item.externalId() + " 缺少标签");
        }
        assertTrue(items.stream().anyMatch(i -> "hypertension".equals(i.externalId())));
        assertTrue(items.stream().anyMatch(i -> "metformin".equals(i.externalId())));
        assertTrue(items.stream().anyMatch(i -> "blood-routine".equals(i.externalId())));
        // 章节标题用于切片器按章节切分
        assertTrue(items.stream().anyMatch(i -> i.content().contains("一、")));
    }

    @Test
    void missingResourceFailsWithClearMessage() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> source.collect(config("bad", "collector/not-exists.json"), props));
        assertTrue(e.getMessage().contains("内置语料资源不存在"), e.getMessage());
    }
}
