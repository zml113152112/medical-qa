package com.medical.utils;

import java.text.Normalizer;
import java.util.Locale;

/**
 * 标签名称规范化工具（采集自动标签与后台手工标签共用）。
 *
 * <p>规则：NFKC 统一全半角 → 零宽/控制字符转空白 → 空白压缩 → 去除首尾分隔符/空白 → 按上限截断。
 * 比对键另统一小写，实现大小写不敏感的去重与白名单匹配。</p>
 */
public final class TagNameNormalizer {

    private static final int DEFAULT_MAX_LENGTH = 40;
    private static final int KEY_MAX_LENGTH = 256;
    private static final String ZERO_WIDTH = "[\\u200B-\\u200D\\u2060\\uFEFF]";
    private static final String CONTROL = "[\\p{Cntrl}]";
    private static final String EDGE_SEPARATORS = "^[\\s,，、;；:：.。·|/\\\\-]+|[\\s,，、;；:：.。·|/\\\\-]+$";

    private TagNameNormalizer() {
    }

    public static String normalize(String raw) {
        return normalize(raw, DEFAULT_MAX_LENGTH);
    }

    /**
     * 规范化标签名；null/空白返回 null。
     *
     * @param maxLength 最大字符数（<=0 取默认 40）
     */
    public static String normalize(String raw, int maxLength) {
        String s = basic(raw);
        if (s == null) {
            return null;
        }
        s = s.replaceAll(EDGE_SEPARATORS, "").trim();
        if (s.isEmpty()) {
            return null;
        }
        int max = maxLength > 0 ? maxLength : DEFAULT_MAX_LENGTH;
        if (s.length() > max) {
            s = s.substring(0, max).trim();
        }
        return s.isEmpty() ? null : s;
    }

    /** 大小写不敏感比对/去重键；null/空白返回 null。 */
    public static String key(String raw) {
        String s = basic(raw);
        return s == null ? null : s.toLowerCase(Locale.ROOT);
    }

    /** 校验规范化后的名称：非空、长度达标且至少包含一个字母/数字/汉字。 */
    public static boolean isValid(String normalized, int minLength) {
        if (normalized == null || normalized.isEmpty()) {
            return false;
        }
        int min = Math.max(1, minLength);
        if (normalized.codePointCount(0, normalized.length()) < min) {
            return false;
        }
        return normalized.codePoints().anyMatch(Character::isLetterOrDigit);
    }

    private static String basic(String raw) {
        if (raw == null) {
            return null;
        }
        String s = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        s = s.replaceAll(ZERO_WIDTH, "");
        s = s.replaceAll(CONTROL, " ");
        s = s.replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) {
            return null;
        }
        return s.length() > KEY_MAX_LENGTH ? s.substring(0, KEY_MAX_LENGTH) : s;
    }
}
