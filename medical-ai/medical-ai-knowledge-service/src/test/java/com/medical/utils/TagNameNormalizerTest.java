package com.medical.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TagNameNormalizer 单测：全半角、空白、零宽字符、首尾分隔符、截断与合法性校验。 */
class TagNameNormalizerTest {

    @Test
    void normalizesFullWidthSpacesAndEdgeSeparators() {
        assertEquals("儿童用药", TagNameNormalizer.normalize("　儿童用药　"));
        assertEquals("WHO EMLc 2025", TagNameNormalizer.normalize("  WHO　EMLc\t2025  "));
        assertEquals("LDL-C", TagNameNormalizer.normalize("，LDL-C。"));
        assertEquals("中成药(国药准字Z)", TagNameNormalizer.normalize("中成药（国药准字Z）"));
    }

    @Test
    void stripsZeroWidthCharactersAndCollapsesWhitespace() {
        assertEquals("抗真菌", TagNameNormalizer.normalize("抗\u200B真菌"));
        assertEquals("儿童 用药", TagNameNormalizer.normalize("儿童   用药"));
        assertNull(TagNameNormalizer.normalize("\u200B   "));
        assertNull(TagNameNormalizer.normalize(null));
    }

    @Test
    void truncatesToMaxLengthAndBuildsCaseInsensitiveKey() {
        assertEquals("一二三四五", TagNameNormalizer.normalize("一二三四五六七", 5));
        assertEquals("who emlc 2025", TagNameNormalizer.key("  WHO EMLc 2025 "));
        assertEquals(TagNameNormalizer.key("LDL-C"), TagNameNormalizer.key("ldl-c"));
    }

    @Test
    void validatesLengthAndMeaningfulCharacters() {
        assertTrue(TagNameNormalizer.isValid("CT", 2));
        assertTrue(TagNameNormalizer.isValid("2型糖尿病", 2));
        assertFalse(TagNameNormalizer.isValid("儿", 2));
        assertFalse(TagNameNormalizer.isValid("，。！", 1));
        assertFalse(TagNameNormalizer.isValid(null, 1));
    }
}
