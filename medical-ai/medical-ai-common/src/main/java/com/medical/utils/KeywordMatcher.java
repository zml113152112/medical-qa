package com.medical.utils;

import java.util.HashSet;
import java.util.Set;

/**
 * 关键词与文本相似度工具（供安全检测、Mock 检索与 Mock Rerank 复用）。
 */
public final class KeywordMatcher {

    private KeywordMatcher() {
    }

    /** 返回 text 中命中的关键词列表（忽略大小写、去除空白） */
    public static java.util.List<String> match(String text, java.util.List<String> keywords) {
        if (text == null || keywords == null || keywords.isEmpty()) {
            return java.util.List.of();
        }
        String normalized = normalize(text);
        return keywords.stream()
                .filter(k -> k != null && !k.isBlank() && normalized.contains(normalize(k)))
                .distinct()
                .toList();
    }

    /** 基于字符二元组的简易相似度，取值 [0, 1] */
    public static double bigramSimilarity(String a, String b) {
        Set<String> left = bigrams(a);
        Set<String> right = bigrams(b);
        if (left.isEmpty() || right.isEmpty()) {
            return 0.0d;
        }
        int intersection = 0;
        for (String gram : left) {
            if (right.contains(gram)) {
                intersection++;
            }
        }
        return (double) intersection / left.size();
    }

    /** 关键词检索匹配分，取值 [0, 1] */
    public static double keywordScore(String text, String query) {
        Set<String> grams = bigrams(query);
        if (grams.isEmpty()) {
            return 0.0d;
        }
        String target = normalize(text);
        int hit = 0;
        for (String gram : grams) {
            if (target.contains(gram)) {
                hit++;
            }
        }
        return (double) hit / grams.size();
    }

    private static Set<String> bigrams(String text) {
        Set<String> result = new HashSet<>();
        String normalized = normalize(text);
        if (normalized.length() < 2) {
            if (!normalized.isEmpty()) {
                result.add(normalized);
            }
            return result;
        }
        for (int i = 0; i < normalized.length() - 1; i++) {
            result.add(normalized.substring(i, i + 2));
        }
        return result;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replaceAll("\\s+", "").toLowerCase();
    }
}
