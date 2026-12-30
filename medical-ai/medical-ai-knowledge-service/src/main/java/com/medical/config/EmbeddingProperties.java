package com.medical.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 第三阶段 Embedding 模型配置（medical.ai.embedding.*）。 */
@ConfigurationProperties(prefix = "medical.ai.embedding")
@Getter
@Setter
public class EmbeddingProperties {

    /** local-hash | openai-compatible | mock */
    private String provider = "local-hash";
    /** 必须与 pgvector 列类型一致：默认 512（本地 BGE 中文语义模型，V3 迁移）；回退 local-hash 需设为 1536 */
    private int dimension = 512;

    private final OpenAi openai = new OpenAi();

    @Getter
    @Setter
    public static class OpenAi {
        private String baseUrl = "https://api.openai.com/v1";
        private String apiKey = "";
        private String model = "text-embedding-3-small";
        private int timeoutSeconds = 20;

    }
}
