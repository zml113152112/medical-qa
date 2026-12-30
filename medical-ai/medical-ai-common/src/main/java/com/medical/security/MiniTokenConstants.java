package com.medical.security;

/**
 * 小程序 C 端令牌常量（与后台 sys_user 令牌 medical:auth:token:* 相互隔离，互不通用）。
 *
 * <ul>
 *   <li>{@link #TOKEN_KEY_PREFIX} + token → JSON 令牌内容（userId / openid / expireAt）；</li>
 *   <li>{@link #USER_TOKENS_KEY_PREFIX} + userId → Redis Set（该用户名下所有有效 token，用于停用/删除时批量吊销）。</li>
 * </ul>
 */
public final class MiniTokenConstants {

    public static final String TOKEN_KEY_PREFIX = "medical:mini:token:";
    public static final String USER_TOKENS_KEY_PREFIX = "medical:mini:user_tokens:";

    private MiniTokenConstants() {
    }
}
