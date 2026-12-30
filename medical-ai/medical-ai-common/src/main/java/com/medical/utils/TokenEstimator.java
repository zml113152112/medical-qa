package com.medical.utils;

/**
 * Token 估算工具（无外部 tokenizer 依赖，供管理端 Token 计算器与问答消耗统计共用）。
 *
 * <p>规则：中文/日韩字符及全角标点按 1 字≈1 token；英文、数字、半角符号与空白按 4 字符≈1 token
 * （向上取整，空白单独不计）。结果用于容量规划与消耗趋势观察，不保证与具体模型 tokenizer 完全一致。</p>
 */
public final class TokenEstimator {

    public static final String RULE =
            "中文/日韩字符及全角标点按 1 字≈1 token；英文、数字、半角符号按 4 字符≈1 token（向上取整）；空白不计。结果为近似估算，实际值以模型 tokenizer 为准。";

    private TokenEstimator() {
    }

    /** 估算结果：总字符数（Unicode 码点）、CJK 字符数、其他非空白字符数、估算 token 数。 */
    public record Estimate(int characters, int cjkCharacters, int otherCharacters, int tokens) {
    }

    public static Estimate estimate(String text) {
        if (text == null || text.isEmpty()) {
            return new Estimate(0, 0, 0, 0);
        }
        int characters = text.codePointCount(0, text.length());
        int cjk = 0;
        int other = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp)) {
                continue;
            }
            if (isCjk(cp)) {
                cjk++;
            } else {
                other++;
            }
        }
        int tokens = cjk + (other == 0 ? 0 : (other + 3) / 4);
        return new Estimate(characters, cjk, other, tokens);
    }

    public static int tokens(String text) {
        return estimate(text).tokens();
    }

    private static boolean isCjk(int cp) {
        return (cp >= 0x4E00 && cp <= 0x9FFF)      // CJK 统一表意文字
                || (cp >= 0x3400 && cp <= 0x4DBF)  // 扩展 A
                || (cp >= 0xF900 && cp <= 0xFAFF)  // 兼容表意文字
                || (cp >= 0x3000 && cp <= 0x303F)  // CJK 标点
                || (cp >= 0xFF00 && cp <= 0xFFEF)  // 全角字符
                || (cp >= 0x3040 && cp <= 0x30FF)  // 日文假名
                || (cp >= 0xAC00 && cp <= 0xD7AF)  // 韩文音节
                || (cp >= 0x20000 && cp <= 0x2A6DF); // 扩展 B
    }
}
