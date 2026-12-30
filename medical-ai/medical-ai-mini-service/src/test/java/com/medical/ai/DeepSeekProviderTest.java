package com.medical.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.common.BusinessException;
import com.medical.config.AiProperties;
import com.medical.config.QaProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** DeepSeek / OpenAI 兼容客户端：真实 usage 解析与 API Key 校验。 */
class DeepSeekProviderTest {


    private static OpenAiChatClient chatClient() {
        OpenAiChatClient client = new OpenAiChatClient();
        client.objectMapper = new ObjectMapper();
        client.init();
        return client;
    }

    private static DeepSeekModelProvider deepSeekProvider(AiProperties ai, QaProperties qa, OpenAiChatClient client) {
        DeepSeekModelProvider provider = new DeepSeekModelProvider();
        provider.aiProperties = ai;
        provider.qaProperties = qa;
        provider.client = client;
        return provider;
    }

    @Test
    void parseRealUsageAndAuthorizationHeader() throws Exception {
        AtomicReference<String> authHeader = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String body = "{\"id\":\"chatcmpl-1\",\"model\":\"deepseek-chat\","
                    + "\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"  高血压需低盐饮食  \"}}],"
                    + "\"usage\":{\"prompt_tokens\":123,\"completion_tokens\":45,\"total_tokens\":168}}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        try {
            AiProperties ai = new AiProperties();
            ai.getOpenai().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
            ai.getOpenai().setApiKey("sk-test-key");
            ai.getOpenai().setModel("deepseek-chat");
            QaProperties qa = new QaProperties();
            DeepSeekModelProvider provider = deepSeekProvider(ai, qa, chatClient());

            ModelResponse resp = provider.chatWithUsage("高血压怎么吃", null, List.of());

            assertEquals("高血压需低盐饮食", resp.answer());
            assertEquals(123L, resp.promptTokens());
            assertEquals(45L, resp.completionTokens());
            assertEquals(168L, resp.totalTokens());
            assertEquals("deepseek-chat", resp.model());
            assertTrue(resp.hasUsage());
            assertEquals("Bearer sk-test-key", authHeader.get());
            assertEquals("deepseek", provider.getProviderName());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void missingApiKeyFailsWithClearMessage() {
        AiProperties ai = new AiProperties();
        ai.getOpenai().setBaseUrl("https://api.deepseek.com/v1");
        ai.getOpenai().setApiKey("");
        ai.getOpenai().setModel("deepseek-chat");
        DeepSeekModelProvider provider = deepSeekProvider(ai, new QaProperties(), chatClient());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> provider.chatWithUsage("高血压", null, List.of()));
        assertTrue(ex.getMessage().contains("API Key"));
    }

    @Test
    void normalizeDeepSeekBaseUrl() {
        assertEquals("https://api.deepseek.com/v1/chat/completions",
                OpenAiChatClient.normalizeEndpoint("https://api.deepseek.com"));
        assertEquals("https://api.deepseek.com/v1/chat/completions",
                OpenAiChatClient.normalizeEndpoint("https://api.deepseek.com/v1/"));
        assertEquals("http://127.0.0.1:11434/v1/chat/completions",
                OpenAiChatClient.normalizeEndpoint("http://127.0.0.1:11434/v1"));
    }

    @Test
    void missingUsageReturnsNullTokens() throws Exception {
        OpenAiChatClient client = chatClient();
        ModelResponse resp = client.parseResponse(
                "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}", "deepseek-chat");
        assertEquals("ok", resp.answer());
        assertEquals(null, resp.promptTokens());
        assertEquals(null, resp.completionTokens());
        assertEquals("deepseek-chat", resp.model());
    }
}
