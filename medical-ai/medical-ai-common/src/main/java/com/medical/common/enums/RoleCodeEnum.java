package com.medical.common.enums;

/**
 * 后台 RBAC 角色编码（sys_role.role_code）。
 * 内置角色：ADMIN / REVIEWER / AI_REVIEWER / USER，不可删除、不可改角色编码。
 */
public enum RoleCodeEnum implements CodeDescEnum {
    ADMIN(1, "管理员"),
    REVIEWER(2, "审核员"),
    AI_REVIEWER(3, "AI审核员"),
    USER(4, "普通用户");

    private final int code;
    private final String desc;

    RoleCodeEnum(int code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    @Override
    public int code() {
        return code;
    }

    @Override
    public String desc() {
        return desc;
    }

    /** 按英文名（大小写不敏感）、数字编码或中文描述解析 */
    public static RoleCodeEnum of(String input) {
        return CodeDescEnum.of(RoleCodeEnum.class, input);
    }

    /** 按数字编码解析 */
    public static RoleCodeEnum ofCode(int code) {
        return CodeDescEnum.ofCode(RoleCodeEnum.class, code);
    }

    /** 仅按英文名解析（大小写不敏感，用于权限判定） */
    public static RoleCodeEnum ofName(String name) {
        return CodeDescEnum.ofName(RoleCodeEnum.class, name);
    }

    public static boolean isValid(String input) {
        return of(input) != null;
    }

    /** 是否内置角色（按数字编码判定，1~4 为内置角色） */
    public static boolean isBuiltin(int code) {
        return CodeDescEnum.ofCode(RoleCodeEnum.class, code) != null;
    }

    /** 按数字编码字符串或库内英文名判断内置角色，内部按数字编码比较；中文描述不命中 */
    public static boolean isBuiltin(String value) {
        RoleCodeEnum role = CodeDescEnum.ofCodeOrName(RoleCodeEnum.class, value);
        return role != null && isBuiltin(role.code());
    }

    /** 是否管理员（按数字编码判定，ADMIN=1） */
    public static boolean isAdmin(int code) {
        return ADMIN.matchesCode(code);
    }

    /** 按数字编码字符串或库内英文名判断管理员，内部按数字编码比较；中文描述不命中 */
    public static boolean isAdmin(String value) {
        RoleCodeEnum role = CodeDescEnum.ofCodeOrName(RoleCodeEnum.class, value);
        return role != null && isAdmin(role.code());
    }
}
