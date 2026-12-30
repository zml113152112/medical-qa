package com.medical.ai;

/**
 * 大模型一次调用的返回内容与真实 Token 用量（OpenAI 兼容 usage 字段）。
 *
 * @param answer           回答正文
 * @param promptTokens     输入 Token（含 system prompt 与历史对话）
 * @param completionTokens 输出 Token
 * @param totalTokens      合计 Token
 * @param model            实际调用的模型名
 */
public record ModelResponse(
        String answer,
        Long promptTokens,
        Long completionTokens,
        Long totalTokens,
        String model
) {
    public boolean hasUsage() {
        return promptTokens != null || completionTokens != null || totalTokens != null;
    }
}
