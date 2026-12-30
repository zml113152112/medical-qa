package com.medical.gateway.support;

import com.medical.gateway.config.AuthProperties;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.util.ArrayList;
import java.util.List;

/**
 * 网关鉴权规则匹配器（白名单 + 角色规则），不依赖 Spring 容器，便于单元测试。
 * 规则来自 Nacos 配置 gateway.auth.permit-paths / permit-rules / rules。
 */
public final class AuthRules {

    private final List<PathPattern> permitPatterns;
    private final List<PermitRulePattern> permitRules;
    private final List<CompiledRule> rules;

    private AuthRules(List<PathPattern> permitPatterns, List<PermitRulePattern> permitRules,
                      List<CompiledRule> rules) {
        this.permitPatterns = permitPatterns;
        this.permitRules = permitRules;
        this.rules = rules;
    }

    public static AuthRules of(AuthProperties properties) {
        PathPatternParser parser = PathPatternParser.defaultInstance;
        List<PathPattern> permit = new ArrayList<>();
        if (properties.getPermitPaths() != null) {
            for (String pattern : properties.getPermitPaths()) {
                if (pattern != null && !pattern.isBlank()) {
                    permit.add(parser.parse(pattern.trim()));
                }
            }
        }
        List<PermitRulePattern> permitByMethod = new ArrayList<>();
        if (properties.getPermitRules() != null) {
            for (AuthProperties.PermitRule rule : properties.getPermitRules()) {
                if (rule == null || rule.getPatterns() == null || rule.getPatterns().isEmpty()) {
                    continue;
                }
                List<PathPattern> patterns = new ArrayList<>();
                for (String pattern : rule.getPatterns()) {
                    if (pattern != null && !pattern.isBlank()) {
                        patterns.add(parser.parse(pattern.trim()));
                    }
                }
                if (patterns.isEmpty()) {
                    continue;
                }
                List<String> methods = rule.getMethods() == null ? List.of() : rule.getMethods();
                permitByMethod.add(new PermitRulePattern(patterns, methods));
            }
        }
        List<CompiledRule> compiled = new ArrayList<>();
        if (properties.getRules() != null) {
            for (AuthProperties.RoleRule rule : properties.getRules()) {
                if (rule == null || rule.getPatterns() == null || rule.getPatterns().isEmpty()) {
                    continue;
                }
                List<PathPattern> patterns = new ArrayList<>();
                for (String pattern : rule.getPatterns()) {
                    if (pattern != null && !pattern.isBlank()) {
                        patterns.add(parser.parse(pattern.trim()));
                    }
                }
                List<String> methods = rule.getMethods() == null ? List.of() : rule.getMethods();
                List<String> roles = rule.getRoles() == null ? List.of() : rule.getRoles();
                compiled.add(new CompiledRule(patterns, methods, roles, rule.getDescription()));
            }
        }
        return new AuthRules(permit, permitByMethod, compiled);
    }

    /** 是否命中免登录白名单（不限方法：permit-paths 或 methods 为空的 permit-rules） */
    public boolean isPermitted(String path) {
        PathContainer container = PathContainer.parsePath(path);
        for (PathPattern pattern : permitPatterns) {
            if (pattern.matches(container)) {
                return true;
            }
        }
        for (PermitRulePattern rule : permitRules) {
            if (rule.matchesAnyMethod(container)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 方法级白名单判断：permit-paths 命中任意方法，或 permit-rules 的路径 + HTTP 方法同时命中。
     *
     * @param method 请求方法（GET/POST/PUT/DELETE...）；为 null 时仅匹配不限方法的白名单
     */
    public boolean isPermitted(String path, String method) {
        PathContainer container = PathContainer.parsePath(path);
        for (PathPattern pattern : permitPatterns) {
            if (pattern.matches(container)) {
                return true;
            }
        }
        for (PermitRulePattern rule : permitRules) {
            if (rule.matches(container, method)) {
                return true;
            }
        }
        return false;
    }

    /** 首个命中的角色规则；未命中返回 null（仅要求已登录，不限定角色） */
    public CompiledRule match(String path, String method) {
        PathContainer container = PathContainer.parsePath(path);
        for (CompiledRule rule : rules) {
            if (rule.matches(container, method)) {
                return rule;
            }
        }
        return null;
    }

    /** 角色是否允许访问该路径与方法 */
    public boolean allowed(String path, String method, String roleCode) {
        CompiledRule rule = match(path, method);
        if (rule == null) {
            return true;
        }
        return rule.allows(roleCode);
    }

    public int ruleCount() {
        return rules.size();
    }

    public int permitCount() {
        return permitPatterns.size() + permitRules.size();
    }

    /** 编译后的方法级白名单规则 */
    public record PermitRulePattern(List<PathPattern> patterns, List<String> methods) {

        boolean pathMatched(PathContainer path) {
            return patterns.stream().anyMatch(p -> p.matches(path));
        }

        boolean matches(PathContainer path, String method) {
            if (!pathMatched(path)) {
                return false;
            }
            if (methods.isEmpty()) {
                return true;
            }
            if (method == null) {
                return false;
            }
            return methods.stream().anyMatch(m -> m.equalsIgnoreCase(method));
        }

        boolean matchesAnyMethod(PathContainer path) {
            return methods.isEmpty() && pathMatched(path);
        }
    }

    /** 编译后的单条规则 */
    public record CompiledRule(List<PathPattern> patterns, List<String> methods, List<String> roles,
                               String description) {

        boolean matches(PathContainer path, String method) {
            boolean pathMatched = patterns.stream().anyMatch(p -> p.matches(path));
            if (!pathMatched) {
                return false;
            }
            if (methods.isEmpty()) {
                return true;
            }
            return methods.stream().anyMatch(m -> m.equalsIgnoreCase(method));
        }

        public boolean allows(String roleCode) {
            if (roles.isEmpty()) {
                return true;
            }
            if (roleCode == null) {
                return false;
            }
            return roles.stream().anyMatch(r -> r.equalsIgnoreCase(roleCode));
        }
    }
}
