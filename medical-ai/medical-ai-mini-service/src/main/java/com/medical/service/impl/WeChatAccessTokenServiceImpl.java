package com.medical.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.wechat.WeChatApiClient;
import com.medical.wechat.WeChatApiException;
import com.medical.wechat.WeChatProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import com.medical.service.WeChatAccessTokenService;

import jakarta.annotation.Resource;
/**
 * 微信 access_token 管理（全局接口调用凭据）。
 *
 * <p>小程序服务端调用微信接口（如手机号换取 getuserphonenumber）需要 access_token，微信对其有
 * 7200 秒有效期与每日获取次数限制，因此：</p>
 * <ol>
 *   <li>应用启动后延迟 {@code medical.wechat.token-initial-delay-ms} 首次刷新，随后按
 *       {@code medical.wechat.token-refresh-ms}（默认 30 分钟）定时刷新并写 Redis
 *       {@code medical:wechat:access_token:<appid>}（TTL = expires_in - 安全余量）；</li>
 *   <li>业务调用前通过 {@link #getAccessToken()} 取缓存令牌，缓存缺失/临期时按需刷新；</li>
 *   <li>未配置 WECHAT_APPID / WECHAT_APP_SECRET 时定时任务直接跳过（仅 debug 日志），不影响其他功能。</li>
 * </ol>
 */
@Service
@Slf4j
public class WeChatAccessTokenServiceImpl implements WeChatAccessTokenService {

    /** Redis key：微信 access_token（按 appid 隔离，多环境共用 Redis 时不串用） */
    public static final String TOKEN_KEY_PREFIX = "medical:wechat:access_token:";

    @Resource
    public WeChatProperties properties;
    @Resource
    public WeChatApiClient apiClient;
    @Resource
    public ObjectProvider<StringRedisTemplate> redisProvider;
    @Resource
    public ObjectMapper objectMapper;

    /** 内存缓存（Redis 不可用时的兜底；也是正常路径的一级缓存） */
    private volatile CachedToken memoryToken;

    /** 定时刷新：默认启动后 15 秒首次、之后每 30 分钟一次；未配置凭据时跳过 */
    @Scheduled(fixedDelayString = "${medical.wechat.token-refresh-ms:1800000}",
            initialDelayString = "${medical.wechat.token-initial-delay-ms:15000}")
    public void scheduledRefresh() {
        if (!properties.isConfigured()) {
            log.debug("微信 AppID/AppSecret 未配置，跳过 access_token 定时刷新");
            return;
        }
        try {
            CachedToken token = refreshAccessToken();
            long remainSec = Math.max(0L, (token.expireAtMillis() - System.currentTimeMillis()) / 1000);
            log.info("微信 access_token 定时刷新成功，缓存剩余有效期约 {} 秒（下次刷新间隔 {} 秒）",
                    remainSec, properties.getTokenRefreshMs() / 1000);
        } catch (Exception e) {
            log.warn("微信 access_token 定时刷新失败: {}", e.getMessage());
        }
    }

    /**
     * 获取可用的 access_token：内存缓存 → Redis 缓存 → 按需强制刷新。
     */
    public synchronized String getAccessToken() {
        requireConfigured();
        long now = System.currentTimeMillis();
        CachedToken cached = memoryToken;
        if (cached != null && cached.expireAtMillis() > now + 30_000L) {
            return cached.accessToken();
        }
        CachedToken fromRedis = readRedisToken();
        if (fromRedis != null) {
            // 以 Redis 剩余 TTL 为准，避免硬编码 5 分钟导致使用已过期令牌（CR-016）
            memoryToken = fromRedis;
            return fromRedis.accessToken();
        }
        return refreshAccessToken().accessToken();
    }

    /** 强制向微信刷新 access_token，并写入内存与 Redis */
    public synchronized CachedToken refreshAccessToken() {
        requireConfigured();
        WeChatApiClient.AccessToken fresh;
        try {
            fresh = apiClient.fetchAccessToken();
        } catch (WeChatApiException e) {
            log.warn("获取微信 access_token 失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.WECHAT_API_ERROR, "获取微信接口凭据失败");
        }
        long expiresIn = fresh.expiresInSeconds() > 0 ? fresh.expiresInSeconds() : 7200L;
        long ttlSeconds = Math.max(60L, expiresIn - properties.getTokenSafetySeconds());
        CachedToken token = new CachedToken(fresh.accessToken(), System.currentTimeMillis() + ttlSeconds * 1000L);
        memoryToken = token;
        writeRedisToken(token.accessToken(), ttlSeconds);
        return token;
    }

    /**
     * 用 button open-type="getPhoneNumber" 回调 code 换取手机号；
     * access_token 失效（40001/40014/42001）时强制刷新并重试一次。
     */
    public String resolvePhoneNumber(String code) {
        requireConfigured();
        String accessToken = getAccessToken();
        try {
            return apiClient.getPhoneNumber(accessToken, code);
        } catch (WeChatApiException e) {
            if (e.isTokenInvalid()) {
                log.info("微信 access_token 已失效（{}），刷新后重试手机号获取", e.getMessage());
                String refreshed = refreshAccessToken().accessToken();
                try {
                    return apiClient.getPhoneNumber(refreshed, code);
                } catch (WeChatApiException retryError) {
                    throw new BusinessException(ResultCode.WECHAT_API_ERROR, "微信手机号获取失败");
                }
            }
            log.warn("获取微信手机号失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.WECHAT_API_ERROR,
                    "微信手机号获取失败，请确认用户已授权手机号");
        }
    }

    /** 当前是否已有缓存的 access_token（用于诊断，不返回令牌内容） */
    public boolean hasCachedToken() {
        if (!properties.isConfigured()) {
            return false;
        }
        CachedToken cached = memoryToken;
        if (cached != null && cached.expireAtMillis() > System.currentTimeMillis()) {
            return true;
        }
        return readRedisToken() != null;
    }

    private void requireConfigured() {
        if (!properties.isConfigured()) {
            throw new BusinessException(ResultCode.WECHAT_NOT_CONFIGURED);
        }
    }

    private String redisKey() {
        return TOKEN_KEY_PREFIX + properties.getAppid();
    }

    /** 读取 Redis 令牌时一并取回真实剩余 TTL（减去 30 秒安全余量），避免内存缓存超期。 */
    private CachedToken readRedisToken() {
        try {
            StringRedisTemplate redis = redisProvider.getIfAvailable();
            if (redis == null) {
                return null;
            }
            String value = redis.opsForValue().get(redisKey());
            if (value == null || value.isBlank()) {
                return null;
            }
            Long ttlSeconds = redis.getExpire(redisKey(), TimeUnit.SECONDS);
            if (ttlSeconds == null || ttlSeconds <= 30L) {
                return null;
            }
            return new CachedToken(value, System.currentTimeMillis() + (ttlSeconds - 30L) * 1000L);
        } catch (Exception e) {
            log.debug("读取 Redis 微信 access_token 失败: {}", e.getMessage());
            return null;
        }
    }

    private void writeRedisToken(String token, long ttlSeconds) {
        try {
            StringRedisTemplate redis = redisProvider.getIfAvailable();
            if (redis == null) {
                return;
            }
            redis.opsForValue().set(redisKey(), token, Duration.ofSeconds(ttlSeconds));
        } catch (Exception e) {
            log.warn("写入 Redis 微信 access_token 失败（保留内存缓存兜底）: {}", e.getMessage());
        }
    }
}
