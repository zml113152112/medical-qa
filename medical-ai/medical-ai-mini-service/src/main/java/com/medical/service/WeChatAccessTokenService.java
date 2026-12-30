package com.medical.service;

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
public interface WeChatAccessTokenService {

    /** 令牌快照 */
    public record CachedToken(String accessToken, long expireAtMillis) {
    }

    void scheduledRefresh();

    String getAccessToken();

    CachedToken refreshAccessToken();

    String resolvePhoneNumber(String code);

    boolean hasCachedToken();

}
