package com.medical.service;

import java.util.Map;

/**
 * 小程序 C 端令牌（与后台 sys_user 令牌 medical:auth:token:* 完全隔离，互不通用）。
 *
 * <p>令牌写入 Redis（{@code medical:mini:token:<token>}）并把 token 记录到
 * {@code medical:mini:user_tokens:<userId>} 集合，便于管理端停用/删除用户时批量吊销；
 * 同时保留内存 Map 兜底（Redis 不可用或单测环境）。</p>
 */
public interface MiniTokenService {

    /** 令牌载荷（写入 Redis 的 JSON 结构） */
    public record TokenPayload(Long userId, String openid, long expireAtMillis, String token) {
    }
    /** 签发结果 */
    public record IssuedToken(String token, long expiresInSeconds) {
    }

    IssuedToken issue(Long userId, String openid);

    TokenPayload resolve(String token);

    void revoke(String token);

    void revokeAll(Long userId);

}
