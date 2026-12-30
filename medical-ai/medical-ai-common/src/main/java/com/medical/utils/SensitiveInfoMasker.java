package com.medical.utils;

import java.util.regex.Pattern;

/**
 * 敏感信息脱敏工具。
 * 落实安全要求"不允许向外部模型发送未脱敏的患者敏感信息"：
 * 提问在进入检索/Prompt/模型之前统一脱敏。
 */
public final class SensitiveInfoMasker {

    private static final Pattern PHONE = Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");
    private static final Pattern ID_CARD = Pattern.compile("(?<!\\d)\\d{17}[\\dXx](?!\\d)");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+\\.[\\w.]+");

    private SensitiveInfoMasker() {
    }

    /** 对手机号、身份证号、邮箱做掩码处理 */
    public static String mask(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String result = PHONE.matcher(text).replaceAll("1**********");
        result = ID_CARD.matcher(result).replaceAll("******************");
        result = EMAIL.matcher(result).replaceAll("***@***.***");
        return result;
    }

    /** 是否包含疑似敏感信息 */
    public static boolean containsSensitiveInfo(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        return PHONE.matcher(text).find() || ID_CARD.matcher(text).find() || EMAIL.matcher(text).find();
    }
}
