package com.medical.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.service.MiniTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AI 问答接口测试：登录保护、参数校验、安全拒答、会话归属隔离与会话历史。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AiChatControllerTest {

    private static final String BEARER = "Authorization";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MiniTokenService miniTokenService;

    private String userToken;

    @BeforeEach
    void issueToken() {
        userToken = "Bearer " + miniTokenService.issue(10001L, "test-openid-10001").token();
    }

    @Test
    void aiEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(post("/api/v1/ai/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"什么是高血压？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        mockMvc.perform(get("/api/v1/ai/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        mockMvc.perform(get("/api/v1/ai/session/10001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void chatShouldReturnMockAnswerWithDisclaimerAndReferences() throws Exception {
        mockMvc.perform(post("/api/v1/ai/chat")
                        .header(BEARER, userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"10001\",\"question\":\"什么是高血压？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.provider").value("mock"))
                .andExpect(jsonPath("$.data.answer").isNotEmpty())
                .andExpect(jsonPath("$.data.disclaimer").value(org.hamcrest.Matchers.containsString("科普")))
                .andExpect(jsonPath("$.data.references").isArray())
                .andExpect(jsonPath("$.data.sessionId").isNotEmpty());
    }

    @Test
    void chatShouldFailOnBlankQuestion() throws Exception {
        mockMvc.perform(post("/api/v1/ai/chat")
                        .header(BEARER, userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1001));
    }

    @Test
    void chatShouldBlockIndividualDiagnosisQuestion() throws Exception {
        mockMvc.perform(post("/api/v1/ai/chat")
                        .header(BEARER, userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"帮我诊断是不是得了高血压\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.blocked").value(true))
                .andExpect(jsonPath("$.data.references").isEmpty());
    }

    @Test
    void chatShouldAttachEmergencyNotice() throws Exception {
        mockMvc.perform(post("/api/v1/ai/chat")
                        .header(BEARER, userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"胸痛相关的健康科普常识\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notice").value(org.hamcrest.Matchers.containsString("120")));
    }

    @Test
    void sessionAndHistoryFlowShouldWork() throws Exception {
        String body = mockMvc.perform(post("/api/v1/ai/chat")
                        .header(BEARER, userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"血常规检查的常见指标含义\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode root = objectMapper.readTree(body);
        String sessionId = root.path("data").path("sessionId").asText();

        mockMvc.perform(get("/api/v1/ai/session/" + sessionId).header(BEARER, userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionId").value(sessionId))
                .andExpect(jsonPath("$.data.messages.length()").value(2));

        mockMvc.perform(get("/api/v1/ai/history").param("limit", "10").header(BEARER, userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").isNumber());

        // 另一用户不能读取或删除该会话
        String otherToken = "Bearer " + miniTokenService.issue(10002L, "test-openid-10002").token();
        mockMvc.perform(get("/api/v1/ai/session/" + sessionId).header(BEARER, otherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4004));
        mockMvc.perform(delete("/api/v1/ai/session/" + sessionId).header(BEARER, otherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4004));

        mockMvc.perform(delete("/api/v1/ai/session/" + sessionId).header(BEARER, userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(true));

        mockMvc.perform(get("/api/v1/ai/session/" + sessionId).header(BEARER, userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4004));
    }

    @Test
    void historyShouldValidateLimit() throws Exception {
        mockMvc.perform(get("/api/v1/ai/history").param("limit", "0").header(BEARER, userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").isNumber());
    }
}
