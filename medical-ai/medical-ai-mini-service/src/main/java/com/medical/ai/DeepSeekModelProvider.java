package com.medical.ai;

import com.medical.config.AiProperties;
import com.medical.config.QaProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

import jakarta.annotation.Resource;
/**
 * 深度求索（DeepSeek）真实大模型实现。
 *
 * <p>通过 {@code medical.ai.provider=deepseek} 启用；API Key 只从 Nacos / 环境变量
 * {@code medical.ai.openai.api-key}（{@code AI_API_KEY}）读取，绝不写入前端或代码库。</p>
 */
@Component
@ConditionalOnProperty(prefix = "medical.ai", name = "provider", havingValue = "deepseek")
public class DeepSeekModelProvider implements ModelProvider {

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
        AiProperties.OpenAi cfg = aiProperties.getOpenai();
        if (cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) {
            cfg.setBaseUrl("https://api.deepseek.com/v1");
        }
        if (cfg.getModel() == null || cfg.getModel().isBlank()) {
            cfg.setModel("deepseek-chat");
        }
        String systemRule = qaProperties.getSystemPrompt();
        String userContent = extractUserContent(prompt, systemRule, question);
        List<ChatTurn> structuredHistory = prompt == null && history != null ? history : List.of();
        return client.chat(cfg, systemRule, userContent, structuredHistory, true);
    }

    @Override
    public String getProviderName() {
        return "deepseek";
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
