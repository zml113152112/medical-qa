package com.medical.ai;

import java.util.List;

/**
 * 统一大语言模型接口（需求文档 6.1）。
 *
 * <p>问答业务层只依赖本接口，切换供应商时不允许修改业务层代码。
 * 第一阶段由 MockModelProvider 实现；后续可增加 DeepSeek / Qwen / OpenAI 实现。</p>
 */
public interface ModelProvider {

    /**
     * 根据问题生成回答。
     *
     * @param question 用户问题（已通过安全检测）
     * @return 生成的回答文本
     */
    String chat(String question);

    /**
     * 带 RAG Prompt 的调用（向后兼容扩展）：
     * 真实模型实现可覆写本方法使用 Prompt；Mock 实现默认退化为 {@link #chat(String)}。
     *
     * @param question 用户问题
     * @param prompt   由检索结果构建的完整 Prompt
     * @return 生成的回答文本
     */
    default String chat(String question, String prompt) {
        return chat(question);
    }

    /**
     * 带连续对话历史的调用（第四阶段）：
     * 真实模型实现可覆写本方法把历史轮次注入消息上下文；默认退化为 {@link #chat(String, String)}。
     *
     * @param question 当前问题
     * @param prompt   由检索结果与历史构建的完整 Prompt
     * @param history  最近的对话轮次（按时间正序）
     * @return 生成的回答文本
     */
    default String chat(String question, String prompt, List<ChatTurn> history) {
        return chat(question, prompt);
    }

    /**
     * 带模型真实 Token 用量的调用：真实供应商返回 usage 时供统计落库；
     * 默认退化到 {@link #chat(String, String, List)}，usage 为 null（由上层回退估算）。
     */
    default ModelResponse chatWithUsage(String question, String prompt, List<ChatTurn> history) {
        return new ModelResponse(chat(question, prompt, history), null, null, null, getProviderName());
    }

    /** 供应商名称，用于回答中标识来源 */
    String getProviderName();
}
