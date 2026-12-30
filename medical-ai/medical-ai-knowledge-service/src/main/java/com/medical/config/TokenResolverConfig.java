package com.medical.config;

import com.medical.security.RedisTokenResolver;
import com.medical.security.TokenResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 知识库服务使用只读 Redis 令牌解析器：与 admin-service 共享登录态，不负责登录/登出。 */
@Configuration
public class TokenResolverConfig {

    @Bean
    public TokenResolver tokenResolver() {
        return new RedisTokenResolver();
    }
}
