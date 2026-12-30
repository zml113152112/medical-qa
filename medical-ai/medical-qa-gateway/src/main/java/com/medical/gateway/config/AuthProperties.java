package com.medical.gateway.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 网关鉴权配置（前缀 gateway.auth），来源于 Nacos 的 medical-qa-gateway.yaml。
 * 修改 Nacos 配置后由 Spring Cloud 刷新事件自动重新绑定，无需重启网关。
 */
@ConfigurationProperties(prefix = "gateway.auth")
@Getter
@Setter
public class AuthProperties {

    /** 是否启用网关鉴权（关闭后仅做路由转发，用于本地排障） */
    private boolean enabled = true;

    /** 后台令牌在 Redis 中的 key 前缀，必须与后端 AuthService.TOKEN_KEY_PREFIX 一致 */
    private String tokenKeyPrefix = "medical:auth:token:";

    /** 小程序 C 端令牌前缀，仅用于 /api/v1/ai/** 的登录态校验，与后台令牌严格隔离 */
    private String miniTokenKeyPrefix = "medical:mini:token:";

    /** 免登录白名单（Ant/PathPattern 风格路径），如 /api/v1/auth/login、/api/v1/knowledge/public/** */
    private List<String> permitPaths = new ArrayList<>();

    /**
     * 方法级免登录白名单：路径命中 patterns 且 HTTP 方法在 methods 内（methods 为空表示不限方法）才放行。
     * 用于只放行接口的特定方法（如仅 POST /api/v1/ai/feedback 提交反馈，而不放行同路径的读取）。
     * 优先级与 permit-paths 相同：任一命中即免登录。
     */
    private List<PermitRule> permitRules = new ArrayList<>();

    /**
     * 角色权限规则，按顺序首个命中的规则生效：
     * 路径 + HTTP 方法命中后，要求令牌角色在 roles 中，否则返回 403。
     * 未命中任何规则的受保护路径只要求已登录（任意角色）。
     */
    private List<RoleRule> rules = new ArrayList<>();

    /** 单条方法级白名单规则 */
    @Getter
    @Setter
    public static class PermitRule {

        /** 路径模式列表（PathPattern 语法，如 /api/v1/ai/feedback） */
        private List<String> patterns = new ArrayList<>();

        /** HTTP 方法列表（GET/POST/PUT/DELETE），为空表示不限方法 */
        private List<String> methods = new ArrayList<>();

        /** 规则说明，仅用于可读性与排障 */
        private String description;

    }

    /** 单条角色权限规则 */
    @Getter
    @Setter
    public static class RoleRule {

        /** 路径模式列表（PathPattern 语法，如 /api/v1/knowledge/**） */
        private List<String> patterns = new ArrayList<>();

        /** HTTP 方法列表（GET/POST/PUT/DELETE），为空表示匹配所有方法 */
        private List<String> methods = new ArrayList<>();

        /** 允许访问的角色编码（ADMIN / REVIEWER / USER） */
        private List<String> roles = new ArrayList<>();

        /** 规则说明，仅用于可读性与排障 */
        private String description;

    }
}
