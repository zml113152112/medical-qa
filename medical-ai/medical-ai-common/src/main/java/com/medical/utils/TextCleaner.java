package com.medical.utils;

/**
 * 文本清洗工具：统一换行、去除控制字符与多余空白，供文档解析、切片重建、采集入库共用。
 */
public final class TextCleaner {

    private TextCleaner() {
    }

    /** 内容清洗：统一换行、去控制字符与多余空白 */
    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replace("\r\n", "\n").replace('\r', '\n')
                .replace("\u0000", "").replace("\uFEFF", "");
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("\n")) {
            String trimmed = line.strip().replaceAll("[\\t\\u00A0]+", " ");
            if (!trimmed.isEmpty()) {
                sb.append(trimmed).append('\n');
            }
        }
        return sb.toString().trim();
    }
}
