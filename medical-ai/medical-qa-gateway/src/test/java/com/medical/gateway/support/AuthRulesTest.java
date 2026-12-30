package com.medical.gateway.support;

import com.medical.gateway.config.AuthProperties;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 网关白名单与角色规则匹配单元测试（与 Nacos 中的 gateway.auth 配置结构一致）。 */
class AuthRulesTest {

    private AuthProperties properties() {
        AuthProperties props = new AuthProperties();
        // 不限方法白名单：只保留登录与健康检查
        props.setPermitPaths(List.of(
                "/api/v1/auth/login",
                "/api/v1/system/health"
        ));
        // 方法级白名单：小程序 C 端内容接口 + 知识库公开只读
        List<AuthProperties.PermitRule> permitRules = new ArrayList<>();
        permitRules.add(permitRule(List.of("/api/v1/ai/chat"), List.of("POST")));
        permitRules.add(permitRule(List.of("/api/v1/ai/history"), List.of("GET")));
        permitRules.add(permitRule(List.of("/api/v1/ai/session/**"), List.of("GET", "DELETE")));
        permitRules.add(permitRule(List.of("/api/v1/ai/feedback"), List.of("POST", "GET")));
        permitRules.add(permitRule(List.of("/api/v1/knowledge/public/**"), List.of("GET")));
        props.setPermitRules(permitRules);
        props.setRules(List.of(
                rule(List.of("/api/v1/ai/feedback/list"), List.of("GET"), List.of("ADMIN")),
                rule(List.of("/api/v1/knowledge/document/*/review"), List.of("POST"), List.of("ADMIN", "REVIEWER")),
                rule(List.of("/api/v1/knowledge/**"), List.of("GET"), List.of("ADMIN", "REVIEWER")),
                rule(List.of("/api/v1/knowledge/**"), List.of("POST", "PUT", "DELETE"), List.of("ADMIN")),
                rule(List.of("/api/v1/system/**"), List.of(), List.of("ADMIN")),
                rule(List.of("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**", "/webjars/**"), List.of(), List.of("ADMIN")),
                rule(List.of("/api/v1/ai/**"), List.of(), List.of("ADMIN"))
        ));
        return props;
    }

    private AuthProperties.RoleRule rule(List<String> patterns, List<String> methods, List<String> roles) {
        AuthProperties.RoleRule rule = new AuthProperties.RoleRule();
        rule.setPatterns(patterns);
        rule.setMethods(methods);
        rule.setRoles(roles);
        return rule;
    }

    private AuthProperties.PermitRule permitRule(List<String> patterns, List<String> methods) {
        AuthProperties.PermitRule rule = new AuthProperties.PermitRule();
        rule.setPatterns(patterns);
        rule.setMethods(methods);
        return rule;
    }

    @Test
    void whitelistOnlyAllowsC端AndPublicKnowledge() {
        AuthRules rules = AuthRules.of(properties());
        // 不限方法白名单
        assertTrue(rules.isPermitted("/api/v1/auth/login", "POST"));
        assertTrue(rules.isPermitted("/api/v1/system/health", "GET"));
        // 小程序 C 端内容接口（方法级白名单）
        assertTrue(rules.isPermitted("/api/v1/ai/chat", "POST"));
        assertTrue(rules.isPermitted("/api/v1/ai/history", "GET"));
        assertTrue(rules.isPermitted("/api/v1/ai/session/abc123", "GET"));
        assertTrue(rules.isPermitted("/api/v1/ai/session/abc123", "DELETE"));
        assertTrue(rules.isPermitted("/api/v1/ai/feedback", "POST"));
        assertTrue(rules.isPermitted("/api/v1/ai/feedback", "GET"));
        // 知识库公开只读
        assertTrue(rules.isPermitted("/api/v1/knowledge/public/categories", "GET"));
        assertTrue(rules.isPermitted("/api/v1/knowledge/public/document/1", "GET"));
        assertTrue(rules.isPermitted("/api/v1/knowledge/public/search", "GET"));

        // 管理端/内部接口不在白名单
        assertFalse(rules.isPermitted("/api/v1/knowledge/document/page", "GET"));
        assertFalse(rules.isPermitted("/api/v1/knowledge/category/tree", "GET"));
        assertFalse(rules.isPermitted("/api/v1/knowledge/document/upload", "POST"));
        assertFalse(rules.isPermitted("/api/v1/auth/current", "GET"));
        assertFalse(rules.isPermitted("/api/v1/auth/logout", "POST"));
        assertFalse(rules.isPermitted("/api/v1/ai/feedback/list", "GET"));
        // 已从白名单移除：系统信息、接口文档、actuator
        assertFalse(rules.isPermitted("/api/v1/system/info", "GET"));
        assertFalse(rules.isPermitted("/swagger-ui/index.html", "GET"));
        assertFalse(rules.isPermitted("/v3/api-docs", "GET"));
        assertFalse(rules.isPermitted("/actuator/health", "GET"));
    }

    @Test
    void permitRulesMatchByMethod() {
        AuthRules rules = AuthRules.of(properties());
        // 同一路径不同方法：只放行配置的方法
        assertTrue(rules.isPermitted("/api/v1/ai/chat", "POST"));
        assertFalse(rules.isPermitted("/api/v1/ai/chat", "GET"));
        assertTrue(rules.isPermitted("/api/v1/ai/session/1", "GET"));
        assertTrue(rules.isPermitted("/api/v1/ai/session/1", "DELETE"));
        assertFalse(rules.isPermitted("/api/v1/ai/session/1", "POST"));
        assertTrue(rules.isPermitted("/api/v1/ai/feedback", "POST"));
        assertTrue(rules.isPermitted("/api/v1/ai/feedback", "GET"));
        assertFalse(rules.isPermitted("/api/v1/ai/feedback", "DELETE"));
        // 知识库公开段只允许 GET，写方法仍需登录
        assertTrue(rules.isPermitted("/api/v1/knowledge/public/categories", "GET"));
        assertFalse(rules.isPermitted("/api/v1/knowledge/public/categories", "POST"));
        // 单参重载仅匹配不限方法白名单
        assertTrue(rules.isPermitted("/api/v1/system/health"));
        assertFalse(rules.isPermitted("/api/v1/ai/chat"));
        assertFalse(rules.isPermitted("/api/v1/knowledge/public/categories"));
    }

    @Test
    void knowledgeReadRequiresAdminOrReviewer() {
        AuthRules rules = AuthRules.of(properties());
        assertTrue(rules.allowed("/api/v1/knowledge/document/list", "GET", "ADMIN"));
        assertTrue(rules.allowed("/api/v1/knowledge/document/list", "GET", "REVIEWER"));
        assertFalse(rules.allowed("/api/v1/knowledge/document/list", "GET", "USER"));
        assertNotNull(rules.match("/api/v1/knowledge/document/list", "GET"));
    }

    @Test
    void knowledgeWriteRequiresAdmin() {
        AuthRules rules = AuthRules.of(properties());
        assertTrue(rules.allowed("/api/v1/knowledge/document/upload", "POST", "ADMIN"));
        assertFalse(rules.allowed("/api/v1/knowledge/document/upload", "POST", "REVIEWER"));
        assertFalse(rules.allowed("/api/v1/knowledge/category/1", "DELETE", "REVIEWER"));
        assertFalse(rules.allowed("/api/v1/knowledge/vectorization/reindex", "POST", "USER"));
    }

    @Test
    void reviewEndpointAllowsReviewerBeforeGenericWriteRule() {
        AuthRules rules = AuthRules.of(properties());
        assertTrue(rules.allowed("/api/v1/knowledge/document/101/review", "POST", "REVIEWER"));
        assertTrue(rules.allowed("/api/v1/knowledge/document/101/review", "POST", "ADMIN"));
        assertFalse(rules.allowed("/api/v1/knowledge/document/101/review", "POST", "USER"));
    }

    @Test
    void feedbackListRequiresAdmin() {
        AuthRules rules = AuthRules.of(properties());
        assertTrue(rules.allowed("/api/v1/ai/feedback/list", "GET", "ADMIN"));
        assertFalse(rules.allowed("/api/v1/ai/feedback/list", "GET", "REVIEWER"));
        assertFalse(rules.allowed("/api/v1/ai/feedback/list", "GET", "USER"));
        // 提交/回执查询反馈走方法级白名单（不依赖角色规则）
        assertTrue(rules.isPermitted("/api/v1/ai/feedback", "POST"));
        assertTrue(rules.isPermitted("/api/v1/ai/feedback", "GET"));
        assertEquals(7, rules.ruleCount());
        assertEquals(7, rules.permitCount());
    }

    @Test
    void adminOnlyForSystemInfoSwaggerAndNonWhitelistAi() {
        AuthRules rules = AuthRules.of(properties());
        // 系统信息（health 已在白名单）仅 ADMIN
        assertTrue(rules.allowed("/api/v1/system/info", "GET", "ADMIN"));
        assertFalse(rules.allowed("/api/v1/system/info", "GET", "REVIEWER"));
        assertFalse(rules.allowed("/api/v1/system/info", "GET", "USER"));
        // 接口文档仅 ADMIN（防接口清单泄露）
        assertFalse(rules.allowed("/swagger-ui/index.html", "GET", "USER"));
        assertFalse(rules.allowed("/v3/api-docs", "GET", "REVIEWER"));
        assertTrue(rules.allowed("/swagger-ui/index.html", "GET", "ADMIN"));
        assertTrue(rules.allowed("/v3/api-docs", "GET", "ADMIN"));
        // AI 模块非白名单接口兜底仅 ADMIN
        assertFalse(rules.allowed("/api/v1/ai/feedback/list", "GET", "USER"));
        assertFalse(rules.allowed("/api/v1/ai/internal/debug", "GET", "REVIEWER"));
        assertTrue(rules.allowed("/api/v1/ai/internal/debug", "GET", "ADMIN"));
    }

    @Test
    void unprotectedProtectedPathWithoutRuleAllowsAnyLoggedInRole() {
        AuthRules rules = AuthRules.of(properties());
        // 未命中角色规则的路径：只要登录（令牌有效）即放行，由后端 @RequireRole 做最终兜底
        assertTrue(rules.allowed("/api/v1/auth/current", "GET", "USER"));
        assertTrue(rules.allowed("/api/v1/auth/logout", "POST", "USER"));
        assertNull(rules.match("/api/v1/auth/current", "GET"));
    }
}
