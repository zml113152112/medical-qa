package com.medical.gateway;

import com.medical.gateway.config.AuthProperties;
import com.medical.gateway.config.CorsProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * 医疗健康知识问答系统 · Spring Cloud Gateway 统一网关。
 *
 * <p>职责：</p>
 * <ul>
 *   <li>作为唯一对外入口（默认 8088），通过 Nacos 服务发现把 /api/v1/** 路由到 medical-qa-service；</li>
 *   <li>统一登录保护：除白名单外，所有请求必须携带登录接口签发的 Bearer 令牌，令牌从 Redis 共享存储校验；</li>
 *   <li>统一角色权限校验：按 Nacos 配置的角色规则（gateway.auth.rules）拦截越权请求；</li>
 *   <li>路由、白名单、权限规则全部存放在 Nacos 配置中心（medical-qa-gateway.yaml），可动态调整。</li>
 * </ul>
 */
@SpringBootApplication
@EnableConfigurationProperties({AuthProperties.class, CorsProperties.class})
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
