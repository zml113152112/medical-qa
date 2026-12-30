package com.medical.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.AiProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.medical.common.enums.MessageRoleEnum;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
/**
 * OpenAI 兼容 {@code /chat/completions} 客户端：统一处理请求、鉴权、回答解析与真实 usage 解析。
 *
 * <p>DeepSeek、通义、OpenAI、本地 Ollama 均复用本客户端，业务层不感知供应商差异。</p>
 */
@Component
@Slf4j
public class OpenAiChatClient {

    private static final int ERROR_BODY_MAX_LENGTH = 500;

    @Resource
    public ObjectMapper objectMapper;

    private HttpClient httpClient;

    @PostConstruct
    public void init() {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    /**
     * 执行一次聊天补全调用。
     *
     * @param cfg              模型配置
     * @param systemRule       系统提示词
     * @param userContent      用户输入（Prompt 渲染结果）
     * @param structuredHistory 无 prompt 直调时的结构化历史，可为空
     */
    public ModelResponse chat(AiProperties.OpenAi cfg,
                              String systemRule,
                              String userContent,
                              List<ChatTurn> structuredHistory,
                              boolean requireApiKey) {
        if (cfg == null || !hasText(cfg.getBaseUrl()) || !hasText(cfg.getModel())) {
            throw new BusinessException(ResultCode.PROVIDER_UNAVAILABLE, "大模型 base-url 或 model 未配置");
        }
        if (requireApiKey && !hasText(cfg.getApiKey())) {
            throw new BusinessException(ResultCode.PROVIDER_UNAVAILABLE,
                    "大模型 API Key 未配置，请在 Nacos 的 medical-qa-mini-service.yaml 中设置 medical.ai.openai.api-key（AI_API_KEY）");
        }
        String endpoint = normalizeEndpoint(cfg.getBaseUrl());

        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(message("system", systemRule == null ? "" : systemRule));
        if (structuredHistory != null) {
            for (ChatTurn turn : structuredHistory) {
                messages.add(message(MessageRoleEnum.USER.matches(turn.role()) ? MessageRoleEnum.USER.apiRole() : MessageRoleEnum.ASSISTANT.apiRole(), turn.content()));
            }
        }
        messages.add(message("user", userContent == null ? "" : userContent));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", cfg.getModel());
        payload.put("messages", messages);
        payload.put("stream", false);
        if (cfg.getTemperature() != null) {
            payload.put("temperature", cfg.getTemperature());
        }
        if (cfg.getMaxTokens() != null && cfg.getMaxTokens() > 0) {
            payload.put("max_tokens", cfg.getMaxTokens());
        }

        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(Math.max(5, cfg.getTimeoutSeconds())))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)));
            if (hasText(cfg.getApiKey())) {
                builder.header("Authorization", "Bearer " + cfg.getApiKey().trim());
            }
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String body = response.body() == null ? "" : response.body();
                log.error("大模型调用失败 endpoint={} status={} body={}", endpoint, response.statusCode(),
                        body.length() > ERROR_BODY_MAX_LENGTH ? body.substring(0, ERROR_BODY_MAX_LENGTH) : body);
                String detail = response.statusCode() == 401 || response.statusCode() == 403
                        ? "（请检查 API Key 是否正确）" : "";
                throw new BusinessException(ResultCode.PROVIDER_UNAVAILABLE,
                        "大模型服务返回 HTTP " + response.statusCode() + detail);
            }
            return parseResponse(response.body(), cfg.getModel());
        } catch (BusinessException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ResultCode.PROVIDER_UNAVAILABLE, "大模型调用被中断");
        } catch (Exception e) {
            log.error("大模型调用异常 endpoint={} message={}", endpoint, e.getMessage());
            throw new BusinessException(ResultCode.PROVIDER_UNAVAILABLE, "无法连接大模型服务，请检查服务地址与模型配置");
        }
    }

    /** 支持 https://api.deepseek.com 与 https://api.deepseek.com/v1 两种写法。 */
    public static String normalizeEndpoint(String baseUrl) {
        String base = baseUrl.trim().replaceAll("/+$", "");
        if (base.endsWith("/chat/completions")) {
            return base;
        }
        if (base.contains("api.deepseek.com") && !base.endsWith("/v1")) {
            base = base + "/v1";
        }
        return base + "/chat/completions";
    }

    /** 解析回答与 usage；usage 缺失时返回 null 字段，由上层回退估算。 */
    public ModelResponse parseResponse(String json, String defaultModel) throws Exception {
        JsonNode root = objectMapper.readTree(json);
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new BusinessException(ResultCode.PROVIDER_UNAVAILABLE, "大模型响应缺少 choices");
        }
        JsonNode msg = choices.get(0).path("message");
        JsonNode content = msg.path("content");
        String answer = content.isMissingNode() || content.isNull() ? "" : content.asText().trim();
        if (answer.isEmpty()) {
            throw new BusinessException(ResultCode.PROVIDER_UNAVAILABLE, "大模型返回空回答");
        }
        JsonNode usage = root.path("usage");
        Long promptTokens = nullableLong(usage, "prompt_tokens");
        Long completionTokens = nullableLong(usage, "completion_tokens");
        Long totalTokens = nullableLong(usage, "total_tokens");
        if (totalTokens == null && promptTokens != null && completionTokens != null) {
            totalTokens = promptTokens + completionTokens;
        }
        JsonNode modelNode = root.path("model");
        String model = modelNode.isMissingNode() || modelNode.isNull() || modelNode.asText().isBlank()
                ? defaultModel : modelNode.asText().trim();
        return new ModelResponse(answer, promptTokens, completionTokens, totalTokens, model);
    }

    private static Long nullableLong(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() || !value.isNumber() ? null : value.asLong();
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    private static Map<String, String> message(String role, String content) {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("role", role);
        map.put("content", content == null ? "" : content);
        return map;
    }
}
