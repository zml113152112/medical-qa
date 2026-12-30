package com.medical.security;

/** 当前请求的登录上下文（ThreadLocal，由 AuthInterceptor 设置与清理）。 */
public final class AuthContext {

    private static final ThreadLocal<LoginUser> CURRENT = new ThreadLocal<>();

    private AuthContext() {
    }

    public static void set(LoginUser user) {
        CURRENT.set(user);
    }

    public static LoginUser get() {
        return CURRENT.get();
    }

    /** 当前操作人登录名，未登录时返回 anonymous */
    public static String operator() {
        LoginUser user = CURRENT.get();
        return user == null ? "anonymous" : user.getUsername();
    }

    /** 当前角色编码，未登录时返回空串 */
    public static String roleCode() {
        LoginUser user = CURRENT.get();
        return user == null ? "" : user.getRoleCode();
    }

    public static void clear() {
        CURRENT.remove();
    }
}
