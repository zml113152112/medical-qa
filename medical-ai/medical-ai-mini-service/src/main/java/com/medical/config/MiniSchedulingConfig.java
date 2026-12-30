package com.medical.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 开启定时任务（当前用于微信 access_token 定时刷新：WeChatAccessTokenService#scheduledRefresh）。
 */
@Configuration
@EnableScheduling
public class MiniSchedulingConfig {
}
