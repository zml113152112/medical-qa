package com.medical.security;

/**
 * 登录令牌解析 SPI：各微服务用同一份 Redis 令牌（{@code medical:auth:token:<token>}）独立校验。
 *
 * <ul>
 *   <li>admin-service：{@code AuthService} 实现（Redis 为准 + 内存兜底，负责登录/登出）；</li>
 *   <li>knowledge-service / mini-service：使用 {@link RedisTokenResolver} 只读 Redis，不写令牌。</li>
 * </ul>
 */
public interface TokenResolver {

    /** 解析 Bearer token 对应的登录用户；无效/过期/不存在返回 null。 */
    LoginUser resolve(String token);
}
