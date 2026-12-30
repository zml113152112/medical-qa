package com.medical.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.security.MiniTokenConstants;
import com.medical.wechat.WeChatProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import com.medical.service.MiniTokenService;

import jakarta.annotation.Resource;
/**
 * 小程序 C 端令牌（与后台 sys_user 令牌 medical:auth:token:* 完全隔离，互不通用）。
 *
 * <p>令牌写入 Redis（{@code medical:mini:token:<token>}）并把 token 记录到
 * {@code medical:mini:user_tokens:<userId>} 集合，便于管理端停用/删除用户时批量吊销；
 * 同时保留内存 Map 兜底（Redis 不可用或单测环境）。</p>
 */
@Service
@Slf4j
public class MiniTokenServiceImpl implements MiniTokenService {

    @Resource
    public WeChatProperties properties;
    @Resource
    public ObjectProvider<StringRedisTemplate> redisProvider;
    @Resource
    public ObjectMapper objectMapper;
    /** Redis 失败后的熔断窗口：期间直接走内存兜底，避免每个请求都等待连接超时 */
    private static final long REDIS_BACKOFF_MILLIS = 10_000L;

    private final Map<String, TokenPayload> memoryTokens = new ConcurrentHashMap<>();
    private volatile long redisRetryAfter = 0L;

    /** 签发新令牌 */
    public IssuedToken issue(Long userId, String openid) {
        long ttl = Math.max(60L, properties.getUserTokenTtlSeconds());
        String token = UUID.randomUUID().toString().replace("-", "");
        TokenPayload payload = new TokenPayload(userId, openid, System.currentTimeMillis() + ttl * 1000L, token);
        memoryTokens.put(token, payload);
        try {
            StringRedisTemplate redis = usableRedis();
            if (redis != null) {
                redis.opsForValue().set(MiniTokenConstants.TOKEN_KEY_PREFIX + token,
                        objectMapper.writeValueAsString(payload), Duration.ofSeconds(ttl));
                String setKey = MiniTokenConstants.USER_TOKENS_KEY_PREFIX + userId;
                redis.opsForSet().add(setKey, token);
                redis.expire(setKey, Duration.ofSeconds(ttl));
            }
        } catch (Exception e) {
            markRedisFailure(e);
            log.warn("写入 Redis 小程序令牌失败（保留内存令牌兜底）: {}", e.getMessage());
        }
        return new IssuedToken(token, ttl);
    }

    /**
     * 解析令牌；无效/过期/已吊销返回 null。
     * Redis 可用时以 Redis 为准（退出登录 / 停用 / 批量吊销立即跨实例生效），
     * 仅 Redis 不可用时才回退内存兜底，与后台 AuthServiceImpl.resolve 保持一致。
     */
    public TokenPayload resolve(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        StringRedisTemplate redis = usableRedis();
        if (redis != null) {
            try {
                String json = redis.opsForValue().get(MiniTokenConstants.TOKEN_KEY_PREFIX + token);
                if (json == null) {
                    // Redis 可用但令牌不存在：已登出或被吊销，清除本地副本，不再回退内存
                    memoryTokens.remove(token);
                    return null;
                }
                TokenPayload payload = parsePayload(json, token);
                if (payload == null || payload.expireAtMillis() <= System.currentTimeMillis()) {
                    redis.delete(MiniTokenConstants.TOKEN_KEY_PREFIX + token);
                    memoryTokens.remove(token);
                    return null;
                }
                memoryTokens.put(token, payload);
                return payload;
            } catch (Exception e) {
                markRedisFailure(e);
            }
        }
        TokenPayload local = memoryTokens.get(token);
        if (local == null || local.expireAtMillis() <= System.currentTimeMillis()) {
            memoryTokens.remove(token);
            return null;
        }
        return local;
    }

    /** 吊销单个令牌（退出登录） */
    public void revoke(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        memoryTokens.remove(token);
        try {
            StringRedisTemplate redis = usableRedis();
            if (redis != null) {
                redis.delete(MiniTokenConstants.TOKEN_KEY_PREFIX + token);
            }
        } catch (Exception e) {
            markRedisFailure(e);
            log.debug("删除 Redis 小程序令牌失败: {}", e.getMessage());
        }
    }

    /** 吊销某用户的全部令牌（管理端停用/删除用户） */
    public void revokeAll(Long userId) {
        if (userId == null) {
            return;
        }
        memoryTokens.entrySet().removeIf(entry -> userId.equals(entry.getValue().userId()));
        try {
            StringRedisTemplate redis = usableRedis();
            if (redis == null) {
                return;
            }
            String setKey = MiniTokenConstants.USER_TOKENS_KEY_PREFIX + userId;
            Set<String> tokens = redis.opsForSet().members(setKey);
            if (tokens != null) {
                for (String token : tokens) {
                    redis.delete(MiniTokenConstants.TOKEN_KEY_PREFIX + token);
                }
            }
            redis.delete(setKey);
        } catch (Exception e) {
            markRedisFailure(e);
            log.warn("吊销 Redis 小程序令牌失败: {}", e.getMessage());
        }
    }

    private TokenPayload parsePayload(String json, String token) throws Exception {
        if (json == null || json.isBlank()) {
            return null;
        }
        JsonNode node = objectMapper.readTree(json);
        long userId = node.path("userId").asLong(0L);
        if (userId <= 0L) {
            return null;
        }
        return new TokenPayload(userId, node.path("openid").asText(null),
                node.path("expireAtMillis").asLong(0L), token);
    }

    private StringRedisTemplate usableRedis() {
        if (System.currentTimeMillis() < redisRetryAfter) {
            return null;
        }
        return redisProvider.getIfAvailable();
    }

    private void markRedisFailure(Exception e) {
        redisRetryAfter = System.currentTimeMillis() + REDIS_BACKOFF_MILLIS;
        log.warn("Redis 小程序令牌暂不可用，{} 秒内回退内存令牌: {}", REDIS_BACKOFF_MILLIS / 1000, e.getMessage());
    }
}
