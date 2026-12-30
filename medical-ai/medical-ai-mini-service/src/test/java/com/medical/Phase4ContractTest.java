package com.medical;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.ai.ChatTurn;
import com.medical.ai.KnowledgeCandidate;
import com.medical.ai.OpenAiChatClient;
import com.medical.ai.OpenAiCompatibleModelProvider;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.AiProperties;
import com.medical.config.QaProperties;
import com.medical.bo.QaFeedbackBo;
import com.medical.rag.PromptTemplate;
import com.medical.service.DbQaSessionStore;
import com.medical.service.InMemoryQaSessionStore;
import com.medical.service.QaFeedbackService;
import com.medical.service.impl.QaFeedbackServiceImpl;
import com.medical.service.QaSessionStore;
import com.medical.controller.QaFeedbackController;
import com.medical.vo.ReferenceVO;
import com.sun.net.httpserver.HttpServer;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第四阶段契约与真实模型调用单测（纯 JUnit + 本地 HttpServer，不依赖 Spring 上下文与 pgvector）。
 */
class Phase4ContractTest {

    @Test
    void phase4InfrastructureClassesExist() throws ClassNotFoundException {
        for (String name : Arrays.asList(
                "com.medical.ai.ChatTurn",
                "com.medical.ai.OpenAiCompatibleModelProvider",
                "com.medical.service.QaSessionStore",
                "com.medical.service.DbQaSessionStore",
                "com.medical.service.QaFeedbackService",
                "com.medical.controller.QaFeedbackController",
                "com.medical.bo.QaFeedbackBo",
                "com.medical.vo.QaFeedbackVO")) {
            assertNotNull(Class.forName(name), "缺少类 " + name);
        }
        assertTrue(QaFeedbackController.class.isAnnotationPresent(
                org.springframework.stereotype.Controller.class));
        assertTrue(QaFeedbackController.class.isAnnotationPresent(
                org.springframework.web.bind.annotation.ResponseBody.class));
        assertTrue(DbQaSessionStore.class.isAnnotationPresent(
                org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class));
    }

    @Test
    void phase4ConfigDefaultsAndErrorCodes() {
        assertEquals(4005, ResultCode.MESSAGE_NOT_FOUND.getCode());
        assertEquals(5001, ResultCode.PROVIDER_UNAVAILABLE.getCode());
        AiProperties ai = new AiProperties();
        assertEquals("mock", ai.getProvider());
        assertEquals(60, ai.getOpenai().getTimeoutSeconds());
        QaProperties qa = new QaProperties();
        assertEquals("db", qa.getSessionStore());
        assertEquals(3, qa.getHistoryTurns());
        assertTrue(qa.getSystemPrompt().contains("不进行疾病诊断"));
    }


    private static OpenAiCompatibleModelProvider openAiCompatibleProvider(AiProperties ai) {
        OpenAiChatClient client = new OpenAiChatClient();
        client.objectMapper = new ObjectMapper();
        client.init();
        OpenAiCompatibleModelProvider provider = new OpenAiCompatibleModelProvider();
        provider.aiProperties = ai;
        provider.qaProperties = new QaProperties();
        provider.client = client;
        return provider;
    }

    @Test
    void chatTurnRejectsInvalidRole() {
        assertEquals("USER", ChatTurn.of("USER", "什么是高血压？").role());
        assertThrows(IllegalArgumentException.class, () -> ChatTurn.of("SYSTEM", "非法角色"));
    }

    @Test
    void promptTemplateInjectsHistoryAndCustomSystemRule() {
        QaProperties props = new QaProperties();
        props.setSystemPrompt("自定义安全规则：仅回答已审核资料内容。");
        PromptTemplate template = new PromptTemplate();
        template.qaProperties = props;
        String prompt = template.build("那应该怎么预防？", List.of(), "科普声明",
                List.of(ChatTurn.of("USER", "什么是高血压？"), ChatTurn.of("ASSISTANT", "高血压是常见慢病。")));
        assertTrue(prompt.contains("自定义安全规则"));
        assertTrue(prompt.contains("【历史对话】"));
        assertTrue(prompt.contains("用户：什么是高血压？"));
        assertTrue(prompt.contains("助手：高血压是常见慢病。"));
        assertTrue(prompt.contains("【用户问题】"));
    }

    @Test
    void openAiCompatibleProviderCallsChatCompletions() throws Exception {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] response = ("{\"choices\":[{\"message\":{\"role\":\"assistant\","
                    + "\"content\":\"根据已审核资料，高血压需定期监测血压。\"}}]}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            AiProperties ai = new AiProperties();
            ai.setProvider("openai-compatible");
            ai.getOpenai().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
            ai.getOpenai().setApiKey("test-secret-key");
            ai.getOpenai().setModel("qwen2.5");
            OpenAiCompatibleModelProvider provider = openAiCompatibleProvider(ai);

            KnowledgeCandidate candidate = new KnowledgeCandidate("2", "1", "高血压防治",
                    "定期监测血压是管理高血压的基础。", "高血压手册", "国家卫健委", "v1.0", "第 3 页", 0.8);
            String prompt = new PromptTemplate().build("如何预防？", List.of(candidate), "科普声明",
                    List.of(ChatTurn.of("USER", "什么是高血压？")));
            String answer = provider.chat("如何预防？", prompt,
                    List.of(ChatTurn.of("USER", "什么是高血压？")));

            assertEquals("根据已审核资料，高血压需定期监测血压。", answer);
            assertEquals("openai-compatible", provider.getProviderName());
            assertEquals("Bearer test-secret-key", capturedAuth.get());
            JsonNode body = new ObjectMapper().readTree(capturedBody.get());
            assertEquals("qwen2.5", body.path("model").asText());
            assertEquals("system", body.path("messages").get(0).path("role").asText());
            assertTrue(body.path("messages").get(0).path("content").asText().contains("不进行疾病诊断"));
            String userContent = body.path("messages").get(1).path("content").asText();
            assertTrue(userContent.contains("【历史对话】"));
            assertTrue(userContent.contains("【已审核参考资料】"));
            assertTrue(userContent.contains("如何预防？"));
            assertFalse(userContent.contains("硬性约束"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void openAiCompatibleProviderMapsHttpErrorToProviderUnavailable() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] response = "{\"error\":\"model not found\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(404, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            AiProperties ai = new AiProperties();
            ai.getOpenai().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
            ai.getOpenai().setModel("unknown-model");
            OpenAiCompatibleModelProvider provider = openAiCompatibleProvider(ai);
            BusinessException ex = assertThrows(BusinessException.class, () -> provider.chat("什么是高血压？"));
            assertEquals(ResultCode.PROVIDER_UNAVAILABLE.getCode(), ex.getCode());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void sessionStoreRecentHistoryIsChronological() {
        QaSessionStore store = new InMemoryQaSessionStore();
        QaSessionStore.StoredSession session = store.createOrGet(null, "什么是高血压？");
        List<ReferenceVO> refs = new ArrayList<>();
        store.append(session.id(), "USER", "什么是高血压？", List.of());
        store.append(session.id(), "ASSISTANT", "高血压是常见慢病。", refs);
        store.append(session.id(), "USER", "如何预防？", List.of());
        List<ChatTurn> history = store.recentHistory(session.id(), 3);
        assertEquals(3, history.size());
        assertEquals("USER", history.get(0).role());
        assertEquals("什么是高血压？", history.get(0).content());
        assertEquals("ASSISTANT", history.get(1).role());
        assertEquals("如何预防？", history.get(2).content());
        assertEquals("什么是高血压？", store.find(session.id()).title());
        assertTrue(store.delete(session.id()));
        assertEquals(null, store.find(session.id()));
    }

    @Test
    void feedbackRequestValidationEnforcesBounds() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        QaFeedbackBo request = new QaFeedbackBo();
        assertEquals(2, validator.validate(request).size(), "messageId 与 rating 均不能为空");
        request.setMessageId(123L);
        request.setRating(6);
        Set<?> violations = validator.validate(request);
        assertEquals(1, violations.size(), "评分超出 0~5 范围");
        request.setRating(1);
        assertTrue(validator.validate(request).isEmpty());
        assertNotNull(new QaFeedbackServiceImpl());
    }
}
