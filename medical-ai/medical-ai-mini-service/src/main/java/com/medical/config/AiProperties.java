package com.medical.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 模型供应商配置（medical.ai.*）。
 * 切换模型只修改配置，不需要修改问答业务层代码。
 */
@ConfigurationProperties(prefix = "medical.ai")
@Getter
@Setter
public class AiProperties {

    /** mock / openai-compatible（兼容 DeepSeek / Qwen / OpenAI 等 /v1/chat/completions 接口） */
    private String provider = "mock";

    /** OpenAI 兼容大模型参数（medical.ai.openai.*） */
    private OpenAi openai = new OpenAi();

    /** OpenAI 兼容聊天接口配置 */
    @Getter
    @Setter
    public static class OpenAi {

        /** 形如 https://api.deepseek.com/v1 或 http://127.0.0.1:11434/v1 */
        private String baseUrl = "http://127.0.0.1:11434/v1";
        private String apiKey = "";
        private String model = "qwen2.5";
        private Double temperature = 0.3;
        private Integer maxTokens = 1024;
        private int timeoutSeconds = 60;

    }
}
