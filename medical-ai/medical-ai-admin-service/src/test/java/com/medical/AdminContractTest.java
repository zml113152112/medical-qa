package com.medical;

import com.medical.bo.FeedbackListBo;
import com.medical.controller.AdminQaFeedbackController;
import com.medical.controller.AuthController;
import com.medical.security.RequireRole;
import com.medical.security.TokenResolver;
import com.medical.service.AdminFeedbackService;
import com.medical.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 管理后台服务接口契约：认证 3 端点、管理端反馈列表（仅 ADMIN）、AuthService 实现 TokenResolver。
 */
class AdminContractTest {

    @Test
    void authEndpointsAreMapped() {
        RequestMapping base = AuthController.class.getAnnotation(RequestMapping.class);
        assertNotNull(base);
        assertEquals("/api/v1/auth", base.value()[0]);
        long posts = java.util.Arrays.stream(AuthController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(PostMapping.class)).count();
        long gets = java.util.Arrays.stream(AuthController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class)).count();
        assertEquals(2, posts, "login / logout");
        assertEquals(1, gets, "current");
    }

    @Test
    void adminFeedbackListRequiresAdmin() throws NoSuchMethodException {
        RequestMapping base = AdminQaFeedbackController.class.getAnnotation(RequestMapping.class);
        assertNotNull(base);
        assertEquals("/api/v1/ai/feedback", base.value()[0]);
        Method recent = AdminQaFeedbackController.class.getMethod("recent", FeedbackListBo.class);
        assertTrue(recent.isAnnotationPresent(GetMapping.class));
        RequireRole role = recent.getAnnotation(RequireRole.class);
        assertNotNull(role, "管理端反馈列表必须标注 @RequireRole");
        assertEquals(List.of("ADMIN"), List.of(role.value()));
    }

    @Test
    void authServiceIsSharedTokenResolver() throws ClassNotFoundException {
        assertTrue(TokenResolver.class.isAssignableFrom(AuthService.class),
                "AuthService 需实现 TokenResolver 供 AuthInterceptor 使用");
        assertNotNull(Class.forName("com.medical.config.AdminInitializer"));
        assertNotNull(AdminFeedbackService.class);
    }
}
