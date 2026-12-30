package com.medical.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.common.enums.RoleCodeEnum;
import com.medical.security.LoginUser;
import com.medical.security.RedisTokenResolver;
import com.medical.security.TokenResolver;
import com.medical.service.MiniTokenService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 小程序服务令牌解析器：优先校验 C 端令牌（medical:mini:token:*），
 * 兼容后台共享令牌（medical:auth:token:*，供管理端调试/运营访问 AI 接口）。
 * 两类令牌完全隔离，C 端令牌不会被网关或知识库服务当作后台管理员令牌使用。
 */
@Configuration
public class TokenResolverConfig {

    @Bean
    public TokenResolver tokenResolver(MiniTokenService miniTokenService,
                                       ObjectProvider<StringRedisTemplate> redisProvider,
                                       ObjectMapper objectMapper) {
        return new MiniServiceTokenResolver(miniTokenService, new RedisTokenResolver(redisProvider, objectMapper));
    }

    private static final class MiniServiceTokenResolver implements TokenResolver {

        private final MiniTokenService miniTokenService;
        private final TokenResolver adminTokenResolver;

        private MiniServiceTokenResolver(MiniTokenService miniTokenService, TokenResolver adminTokenResolver) {
            this.miniTokenService = miniTokenService;
            this.adminTokenResolver = adminTokenResolver;
        }

        @Override
        public LoginUser resolve(String token) {
            if (token == null || token.isBlank()) {
                return null;
            }
            MiniTokenService.TokenPayload payload = miniTokenService.resolve(token);
            if (payload != null) {
                LoginUser user = new LoginUser();
                user.setId(payload.userId());
                user.setUsername("mini:" + payload.userId());
                user.setNickname(payload.openid());
                user.setRoleCode(RoleCodeEnum.USER.name());
                user.setRoleName("小程序用户");
                user.setToken(token);
                user.setExpireAt(LocalDateTime.ofInstant(
                        Instant.ofEpochMilli(payload.expireAtMillis()), ZoneId.systemDefault()));
                return user;
            }
            return adminTokenResolver.resolve(token);
        }
    }
}
