package com.medical.wechat;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 微信小程序开放接口配置（medical.wechat.*）：登录 jscode2session、access_token、手机号快速验证。
 * AppID / AppSecret 通过环境变量 WECHAT_APPID / WECHAT_APP_SECRET 注入，禁止硬编码入库。
 */
@ConfigurationProperties(prefix = "medical.wechat")
@Getter
@Setter
public class WeChatProperties {

    /** 小程序 AppID（为空时视为未配置） */
    private String appid = "";

    /** 小程序 AppSecret（为空时视为未配置；只用于服务端换取 openid / access_token，禁止下发前端） */
    private String secret = "";

    /** 微信 API 基础地址（可指向代理/测试桩） */
    private String apiBaseUrl = "https://api.weixin.qq.com";

    /**
     * 未配置 AppID/Secret 时是否允许开发登录（用设备标识生成 dev_ 伪 openid）。
     * 生产环境配置好 AppID/Secret 后会自动忽略该开关；未配置时若设为 false 则登录直接报未配置。
     */
    private boolean devLoginEnabled = true;

    /** access_token 定时刷新间隔（毫秒），默认 30 分钟（微信 access_token 有效期 7200 秒） */
    private long tokenRefreshMs = 1_800_000L;

    /** 应用启动后首次刷新 access_token 的延迟（毫秒） */
    private long tokenInitialDelayMs = 15_000L;

    /** access_token 写入 Redis 的 TTL 相对微信返回的有效期预留的安全余量（秒） */
    private long tokenSafetySeconds = 300L;

    /** 小程序 C 端令牌有效期（秒），默认 7 天 */
    private long userTokenTtlSeconds = 604_800L;

    /** 用户头像存储目录（挂在 mini-data 卷内，容器重建不丢失） */
    private String avatarDir = "./data/mini/avatars";

    /** 头像文件大小上限（字节），默认 2MB */
    private long avatarMaxBytes = 2L * 1024 * 1024;

    /** 是否已配置真实的微信小程序凭据 */
    public boolean isConfigured() {
        return appid != null && !appid.isBlank() && secret != null && !secret.isBlank();
    }
}
