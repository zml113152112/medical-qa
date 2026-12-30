package com.medical.service;

import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.QaProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.annotation.Resource;

/**
 * 按登录用户维度的问答限流（每分钟固定窗口，Redis 优先、内存兜底）。
 *
 * <p>网关已有按 IP 的令牌桶限流；此处补齐按用户配额，避免同一账号绕过 IP 限制持续调用付费大模型。
 * Redis 不可用时退化为单实例内存窗口，保证 fail-closed 行为不因依赖故障而消失。</p>
 */
@Component
@Slf4j
public class ChatRateLimiter {

    private static final String KEY_PREFIX = "medical:qa:chat:limit:";
    private static final long WINDOW_SECONDS = 60L;
    private static final long REDIS_BACKOFF_MILLIS = 10_000L;

    @Resource
    public QaProperties qaProperties;
    @Resource
    public ObjectProvider<StringRedisTemplate> redisProvider;

    private final ConcurrentHashMap<String, Window> localWindows = new ConcurrentHashMap<>();
    private volatile long redisRetryAfter = 0L;

    /** 超过配额抛 429；未登录（userId 为 null）时同样拒绝，由调用方保证已鉴权 */
    public void check(Long userId) {
        if (userId == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        int limit = Math.max(1, qaProperties.getMaxChatRequestsPerMinute());
        String key = KEY_PREFIX + userId;
        StringRedisTemplate redis = usableRedis();
        if (redis != null) {
            try {
                Long count = redis.opsForValue().increment(key);
                if (count != null) {
                    if (count == 1L) {
                        redis.expire(key, Duration.ofSeconds(WINDOW_SECONDS));
                    }
                    if (count > limit) {
                        throw new BusinessException(ResultCode.RATE_LIMITED);
                    }
                    return;
                }
            } catch (BusinessException e) {
                throw e;
            } catch (Exception e) {
                markRedisFailure(e);
            }
        }
        long now = System.currentTimeMillis();
        Window window = localWindows.computeIfAbsent(key, k -> new Window(now, 0));
        synchronized (window) {
            if (now - window.startMillis >= WINDOW_SECONDS * 1000L) {
                window.startMillis = now;
                window.count = 0;
            }
            window.count++;
            if (window.count > limit) {
                throw new BusinessException(ResultCode.RATE_LIMITED);
            }
        }
        if (localWindows.size() > 10000) {
            localWindows.entrySet().removeIf(e -> now - e.getValue().startMillis >= WINDOW_SECONDS * 1000L);
        }
    }

    private StringRedisTemplate usableRedis() {
        if (System.currentTimeMillis() < redisRetryAfter) {
            return null;
        }
        return redisProvider.getIfAvailable();
    }

    private void markRedisFailure(Exception e) {
        redisRetryAfter = System.currentTimeMillis() + REDIS_BACKOFF_MILLIS;
        log.warn("Redis 问答限流暂不可用，{} 秒内回退内存计数: {}", REDIS_BACKOFF_MILLIS / 1000, e.getMessage());
    }

    private static final class Window {
        private long startMillis;
        private int count;

        private Window(long startMillis, int count) {
            this.startMillis = startMillis;
            this.count = count;
        }
    }
}
