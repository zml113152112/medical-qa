package com.medical.ai;

import com.medical.config.AiProperties;
import com.medical.config.QaProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

import jakarta.annotation.Resource;
/**
 * 通用 OpenAI 兼容大模型实现（Ollama / llama.cpp / 通义 / OpenAI 等）。
 *
 * <p>通过 {@code medical.ai.provider=openai-compatible} 启用；API Key 只从后端配置或环境变量读取，
 * 绝不写入前端。DeepSeek 请使用 {@link DeepSeekModelProvider}。</p>
 */
@Component
@ConditionalOnProperty(prefix = "medical.ai", name = "provider", havingValue = "openai-compatible")
public class OpenAiCompatibleModelProvider implements ModelProvider {

    @Resource
    public AiProperties aiProperties;
    @Resource
    public QaProperties qaProperties;
    @Resource
    public OpenAiChatClient client;

    @Override
    public String chat(String question) {
        return chat(question, null, List.of());
    }

    @Override
    public String chat(String question, String prompt, List<ChatTurn> history) {
        return chatWithUsage(question, prompt, history).answer();
    }

    @Override
    public ModelResponse chatWithUsage(String question, String prompt, List<ChatTurn> history) {
        String systemRule = qaProperties.getSystemPrompt();
        String userContent = extractUserContent(prompt, systemRule, question);
        List<ChatTurn> structuredHistory = prompt == null && history != null ? history : List.of();
        return client.chat(aiProperties.getOpenai(), systemRule, userContent, structuredHistory, false);
    }

    @Override
    public String getProviderName() {
        return "openai-compatible";
    }

    private static String extractUserContent(String prompt, String systemRule, String question) {
        String body = prompt == null || prompt.isBlank() ? question : prompt;
        if (systemRule != null && !systemRule.isBlank()) {
            String normalized = systemRule.trim();
            String candidate = body.trim();
            if (candidate.startsWith(normalized)) {
                return candidate.substring(normalized.length()).trim();
            }
        }
        return body;
    }
}
