package com.medical.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.EmbeddingProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
/**
 * OpenAI 兼容 /v1/embeddings 接口实现（真实语义 Embedding）。
 *
 * <p>配置 medical.ai.embedding.provider=openai-compatible + api-key / model 即可切换；
 * 请求与响应遵循 OpenAI embeddings 协议，兼容多数国内模型服务商。</p>
 */
@Component
@ConditionalOnProperty(prefix = "medical.ai.embedding", name = "provider", havingValue = "openai-compatible")
public class OpenAiCompatibleEmbeddingProvider implements EmbeddingProvider {

    @Resource
    public EmbeddingProperties properties;
    @Resource
    public ObjectMapper objectMapper;

    private HttpClient httpClient;

    @PostConstruct
    public void init() {
        EmbeddingProperties.OpenAi cfg = properties.getOpenai();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.max(1, cfg.getTimeoutSeconds())))
                .build();
    }

    @Override
    public float[] embed(String text) {
        EmbeddingProperties.OpenAi cfg = properties.getOpenai();
        if (cfg.getApiKey() == null || cfg.getApiKey().isBlank()) {
            throw new BusinessException(ResultCode.EMBEDDING_PROVIDER_UNAVAILABLE,
                    "未配置 medical.ai.embedding.openai.api-key");
        }
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("model", cfg.getModel());
            body.put("input", text == null ? "" : text);
            String url = cfg.getBaseUrl().replaceAll("/+$", "") + "/embeddings";
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(Math.max(1, cfg.getTimeoutSeconds())))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + cfg.getApiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new BusinessException(ResultCode.EMBEDDING_PROVIDER_UNAVAILABLE,
                        "Embedding 接口返回 HTTP " + response.statusCode());
            }
            JsonNode arr = objectMapper.readTree(response.body()).path("data").path(0).path("embedding");
            if (!arr.isArray() || arr.isEmpty()) {
                throw new BusinessException(ResultCode.EMBEDDING_PROVIDER_UNAVAILABLE, "Embedding 响应缺少向量数据");
            }
            float[] vector = new float[arr.size()];
            for (int i = 0; i < arr.size(); i++) vector[i] = (float) arr.get(i).asDouble();
            return vector;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ResultCode.EMBEDDING_PROVIDER_UNAVAILABLE,
                    "Embedding 调用失败: " + e.getMessage());
        }
    }

    @Override
    public String getProviderName() {
        return "openai-compatible:" + properties.getOpenai().getModel();
    }
}
