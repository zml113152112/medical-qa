package com.medical.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.common.ApiResponse;
import com.medical.common.ResultCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;

import jakarta.annotation.Resource;
/**
 * 统一鉴权拦截器（最小放行原则）：
 * 除明确列出的登录、健康检查、头像读取与知识库公开 GET 路径外，/api/v1/** 一律要求 Bearer token；
 * 带 @RequireRole 的方法按权限矩阵校验角色。mini-service 的令牌解析器负责识别 C 端令牌。
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    @Resource
    public TokenResolver tokenResolver;
    @Resource
    public ObjectMapper objectMapper;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        String path = request.getRequestURI();
        String httpMethod = request.getMethod();
        if (isPublicEndpoint(path, httpMethod)) {
            return true;
        }
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        // 仅拦截 API；其他应用资源由对应的 Handler 处理。
        if (!path.startsWith("/api/v1/")) {
            return true;
        }
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            write(response, ApiResponse.fail(ResultCode.UNAUTHORIZED));
            return false;
        }
        LoginUser user = tokenResolver.resolve(header.substring(7).trim());
        if (user == null) {
            write(response, ApiResponse.fail(ResultCode.UNAUTHORIZED));
            return false;
        }
        RequireRole required = method.getMethodAnnotation(RequireRole.class);
        if (required == null) {
            required = method.getBeanType().getAnnotation(RequireRole.class);
        }
        if (required != null && Arrays.stream(required.value())
                .map(role -> role.toUpperCase(Locale.ROOT))
                .noneMatch(role -> role.equals(user.getRoleCode() == null
                        ? "" : user.getRoleCode().toUpperCase(Locale.ROOT)))) {
            write(response, ApiResponse.fail(ResultCode.FORBIDDEN));
            return false;
        }
        AuthContext.set(user);
        return true;
    }

    /** 明确列出匿名可访问端点；不要按整个业务路径前缀放行。 */
    static boolean isPublicEndpoint(String path, String method) {
        if (path == null || method == null) {
            return false;
        }
        String verb = method.toUpperCase(Locale.ROOT);
        if ("POST".equals(verb) && ("/api/v1/auth/login".equals(path)
                || "/api/v1/mini/auth/login".equals(path))) {
            return true;
        }
        if ("GET".equals(verb) && ("/api/v1/system/health".equals(path)
                || "/api/v1/mini/auth/config".equals(path)
                || path.matches("^/api/v1/mini/user/avatar/[^/]+$"))) {
            return true;
        }
        return "GET".equals(verb) && path.startsWith("/api/v1/knowledge/public/");
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        AuthContext.clear();
    }

    private void write(HttpServletResponse response, ApiResponse body) throws IOException {
        response.setStatus(HttpStatus.OK.value());
        response.setContentType("application/json;charset=UTF-8");
        objectMapper.writeValue(response.getWriter(), body);
    }
}
