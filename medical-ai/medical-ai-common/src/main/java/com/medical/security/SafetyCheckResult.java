package com.medical.security;

import java.util.List;

/**
 * 安全检查结果。
 *
 * @param passed          是否允许继续问答流程
 * @param action          PASS / BLOCK / EMERGENCY
 * @param message         拦截或提示信息
 * @param notice          需要附加到回答中的提示（如紧急症状就医提示）
 * @param matchedKeywords 命中的规则关键词
 */
public record SafetyCheckResult(
        boolean passed,
        String action,
        String message,
        String notice,
        List<String> matchedKeywords
) {

    public static SafetyCheckResult pass() {
        return new SafetyCheckResult(true, "PASS", null, null, List.of());
    }

    public static SafetyCheckResult block(String message, List<String> keywords) {
        return new SafetyCheckResult(false, "BLOCK", message, null, keywords);
    }

    public static SafetyCheckResult emergency(String notice, List<String> keywords) {
        return new SafetyCheckResult(true, "EMERGENCY", null, notice, keywords);
    }

    public boolean isEmergency() {
        return "EMERGENCY".equals(action);
    }
}
