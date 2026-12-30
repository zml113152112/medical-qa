package com.medical.controller;

import com.medical.security.LoginUser;
import com.medical.service.impl.AuthServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.Map;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 任务五：健康检查接口测试、系统信息接口测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SystemControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthServiceImpl authService;

    @Test
    void healthShouldReturnUp() throws Exception {
        mockMvc.perform(get("/api/v1/system/health").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.httpCode").value(200))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("UP"))
                .andExpect(jsonPath("$.data.provider").value("mock"))
                .andExpect(jsonPath("$.data.components.application").value("UP"));
    }

    @Test
    void infoRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/system/info").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void infoShouldReturnStageAndProvider() throws Exception {
        LoginUser admin = new LoginUser();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setRoleCode("ADMIN");
        admin.setExpireAt(LocalDateTime.now().plusHours(1));
        Field field = AuthServiceImpl.class.getDeclaredField("tokens");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, LoginUser> tokens = (Map<String, LoginUser>) field.get(AopTestUtils.getTargetObject(authService));
        tokens.put("valid-admin-token", admin);

        mockMvc.perform(get("/api/v1/system/info")
                        .header("Authorization", "Bearer valid-admin-token")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.stage").value("phase-5-microservice"))
                .andExpect(jsonPath("$.data.provider").value("mock"))
                .andExpect(jsonPath("$.data.apiPrefix").value("/api/v1"));
    }

    @Test
    void actuatorHealthIsAvailable() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
