package com.medical;

import com.medical.common.ResultCode;
import com.medical.controller.CategoryController;
import com.medical.controller.ChunkController;
import com.medical.controller.DashboardController;
import com.medical.controller.DocumentController;
import com.medical.controller.EventAnalyticsController;
import com.medical.controller.ParseTaskController;
import com.medical.controller.PublicController;
import com.medical.controller.ReviewController;
import com.medical.controller.TagController;
import com.medical.security.RequireRole;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第二阶段接口契约核对（纯反射，不依赖 Spring 上下文与数据库）：
 * 34 项知识管理接口（其中标签修改/删除为 2 个端点）+ 3 个认证接口 = 38 个端点，
 * 错误码扩充与权限注解齐全。
 */
class Phase2ContractTest {

    // 拆分后本模块负责知识库域接口（认证接口迁移到 admin-service，不在本模块断言）
    private static final List<Class<?>> CONTROLLERS = Arrays.asList(
            DocumentController.class, ChunkController.class,
            ParseTaskController.class, ReviewController.class, CategoryController.class,
            TagController.class, DashboardController.class, PublicController.class,
            EventAnalyticsController.class
    );

    @Test
    void allContractEndpointsAreMapped() {
        Set<String> paths = new HashSet<>();
        int count = 0;
        for (Class<?> controller : CONTROLLERS) {
            RequestMapping base = controller.getAnnotation(RequestMapping.class);
            assertNotNull(base, controller.getSimpleName() + " 缺少 @RequestMapping");
            String prefix = base.value().length == 0 ? "" : base.value()[0];
            for (Method method : controller.getDeclaredMethods()) {
                String[] sub = subPaths(method);
                if (sub == null) {
                    continue;
                }
                count++;
                for (String s : sub.length == 0 ? new String[]{""} : sub) {
                    paths.add(prefix + (s.isEmpty() ? "" : (s.startsWith("/") ? s : "/" + s)));
                }
            }
        }
        assertEquals(42, count, "应实现 42 个知识库域端点（既有 39 + /analytics/search-gaps + /analytics/search-gap/draft + /audit/event-page）");
        for (String path : Arrays.asList(
                "/api/v1/knowledge/document/upload", "/api/v1/knowledge/document/page",
                "/api/v1/knowledge/document/{id}", "/api/v1/knowledge/document/{id}/review",
                "/api/v1/knowledge/document/{id}/publish", "/api/v1/knowledge/document/{id}/offline",
                "/api/v1/knowledge/document/{id}/file", "/api/v1/knowledge/document/{id}/versions",
                "/api/v1/knowledge/document/{id}/version/{versionNo}/rollback",
                "/api/v1/knowledge/document/{id}/chunks", "/api/v1/knowledge/document/{id}/chunk/rebuild",
                "/api/v1/knowledge/chunk/{id}", "/api/v1/knowledge/chunk/{id}/status",
                "/api/v1/knowledge/parse/task/{id}", "/api/v1/knowledge/parse/tasks",
                "/api/v1/knowledge/parse/task/{id}/retry", "/api/v1/knowledge/review/todo",
                "/api/v1/knowledge/document/{id}/reviews", "/api/v1/knowledge/category/tree",
                "/api/v1/knowledge/category", "/api/v1/knowledge/category/{id}",
                "/api/v1/knowledge/category/{id}/status", "/api/v1/knowledge/tag",
                "/api/v1/knowledge/tag/options", "/api/v1/knowledge/tag/cleanup-orphans",
                "/api/v1/knowledge/tag/merge", "/api/v1/knowledge/tag/stats",
                "/api/v1/knowledge/tag/{id}", "/api/v1/knowledge/document/{id}/tags",
                "/api/v1/knowledge/dashboard/overview", "/api/v1/knowledge/audit-log/page",
                "/api/v1/knowledge/public/categories", "/api/v1/knowledge/public/document/{id}",
                "/api/v1/knowledge/public/search", "/api/v1/knowledge/analytics/search-gaps",
                "/api/v1/knowledge/analytics/search-gap/draft", "/api/v1/knowledge/audit/event-page")) {
            assertTrue(paths.contains(path), "缺少接口: " + path);
        }
    }

    @Test
    void phase2ErrorCodesAreDefined() {
        Set<Integer> codes = Arrays.stream(ResultCode.values())
                .map(ResultCode::getCode).collect(Collectors.toSet());
        for (int code = 3001; code <= 3014; code++) {
            assertTrue(codes.contains(code), "缺少错误码 " + code);
        }
        assertTrue(codes.contains(4010), "缺少错误码 4010");
    }

    @Test
    void roleProtectionAndAuthInfrastructureExist() throws ClassNotFoundException {
        assertNotNull(Class.forName("com.medical.security.AuthInterceptor"));
        assertNotNull(Class.forName("com.medical.config.WebMvcConfig"));
        for (Class<?> controller : CONTROLLERS) {
            if (controller == PublicController.class) {
                continue;
            }
            assertNotNull(controller.getAnnotation(RequireRole.class),
                    controller.getSimpleName() + " 必须按权限矩阵标注 @RequireRole");
        }
        assertNotNull(DocumentController.class.getAnnotation(RequireRole.class));
    }

    private String[] subPaths(Method method) {
        if (method.isAnnotationPresent(GetMapping.class)) return method.getAnnotation(GetMapping.class).value();
        if (method.isAnnotationPresent(PostMapping.class)) return method.getAnnotation(PostMapping.class).value();
        if (method.isAnnotationPresent(PutMapping.class)) return method.getAnnotation(PutMapping.class).value();
        if (method.isAnnotationPresent(DeleteMapping.class)) return method.getAnnotation(DeleteMapping.class).value();
        return null;
    }
}
