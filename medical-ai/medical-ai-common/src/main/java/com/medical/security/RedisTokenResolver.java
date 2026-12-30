package com.medical.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import com.medical.common.enums.RoleCodeEnum;
import jakarta.annotation.Resource;
/**
 * 只读 Redis 令牌解析器（knowledge-service / mini-service 使用）。
 *
 * <p>与 admin-service 写入的 {@code medical:auth:token:<token>} JSON 结构保持一致；
 * Redis 不可用时返回 null（fail-closed，写操作由网关与 admin 登录态共同保证）。
 * 当前请求线程上下文由 {@link AuthInterceptor} 写入 {@link AuthContext}。</p>
 */
@Slf4j
public class RedisTokenResolver implements TokenResolver {

    /** 与 admin-service AuthService.TOKEN_KEY_PREFIX、网关 gateway.auth.token-key-prefix 保持一致 */
    public static final String TOKEN_KEY_PREFIX = "medical:auth:token:";

    @Resource
    public ObjectProvider<StringRedisTemplate> redisProvider;
    @Resource
    public ObjectMapper objectMapper;

    public RedisTokenResolver() {
    }

    /** 供组合解析器（如 mini-service）显式传入依赖，避免重复注入 */
    public RedisTokenResolver(ObjectProvider<StringRedisTemplate> redisProvider, ObjectMapper objectMapper) {
        this.redisProvider = redisProvider;
        this.objectMapper = objectMapper;
    }

    @Override
    public LoginUser resolve(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return null;
        }
        try {
            String json = redis.opsForValue().get(TOKEN_KEY_PREFIX + token);
            if (json == null || json.isBlank()) {
                return null;
            }
            return parse(json);
        } catch (Exception e) {
            log.warn("读取共享登录令牌失败: {}", e.getMessage());
            return null;
        }
    }

    private LoginUser parse(String json) throws Exception {
        JsonNode node = objectMapper.readTree(json);
        LoginUser user = new LoginUser();
        String id = node.path("id").asText(null);
        if (id != null && !id.isBlank()) {
            user.setId(Long.parseLong(id));
        }
        user.setUsername(node.path("username").asText(null));
        user.setNickname(node.path("nickname").asText(null));
        user.setRoleCode(node.path("roleCode").asText(RoleCodeEnum.USER.name()));
        user.setRoleName(node.path("roleName").asText(null));
        user.setToken(node.path("token").asText(null));
        long expireMillis = node.path("expireAt").asLong(0L);
        if (expireMillis <= System.currentTimeMillis()) {
            return null;
        }
        user.setExpireAt(LocalDateTime.ofInstant(Instant.ofEpochMilli(expireMillis), ZoneId.systemDefault()));
        return user;
    }
}
