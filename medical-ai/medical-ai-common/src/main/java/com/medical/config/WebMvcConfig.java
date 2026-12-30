package com.medical.config;

import com.medical.security.AuthInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;

import jakarta.annotation.Resource;
/** 注册鉴权拦截器与后台联调用的 CORS 配置。 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    /**
     * 后端直连场景仅放行本机开发源；生产应统一走网关，由网关维护可信来源白名单。
     * 不再使用 allowedOriginPatterns("*")，避免与网关白名单策略冲突（CR-018）。
     */
    @Value("${medical.cors.allowed-origin-patterns:http://localhost:*,http://127.0.0.1:*}")
    private String allowedOriginPatterns;

    @Resource
    public AuthInterceptor authInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/v1/**")
                .excludePathPatterns("/api/v1/auth/login", "/api/v1/knowledge/public/**");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] configured = allowedOriginPatterns == null ? new String[0] : allowedOriginPatterns.split(",");
        String[] origins = Arrays.stream(configured)
                .map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
        registry.addMapping("/api/v1/**")
                .allowedOriginPatterns(origins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .maxAge(3600);
    }
}
