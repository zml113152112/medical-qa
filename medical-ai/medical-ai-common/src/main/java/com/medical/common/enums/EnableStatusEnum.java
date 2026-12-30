package com.medical.common.enums;

/**
 * 通用启停状态（sys_user / mini_user / sys_role / medical_category / medical_chunk 共用）。
 * 数字编码：1=启用，0=禁用；英文名 ENABLED / DISABLED 与数据库存储值一致。
 */
public enum EnableStatusEnum implements CodeDescEnum {
    ENABLED(1, "启用"),
    DISABLED(0, "禁用");

    private final int code;
    private final String desc;

    EnableStatusEnum(int code, String desc) {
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
    public static EnableStatusEnum of(String input) {
        return CodeDescEnum.of(EnableStatusEnum.class, input);
    }

    /** 按数字编码解析 */
    public static EnableStatusEnum ofCode(int code) {
        return CodeDescEnum.ofCode(EnableStatusEnum.class, code);
    }

    /** 仅按英文名解析（大小写不敏感） */
    public static EnableStatusEnum ofName(String name) {
        return CodeDescEnum.ofName(EnableStatusEnum.class, name);
    }

    public static boolean isValid(String input) {
        return of(input) != null;
    }

    /** 按数字编码判断启用（1） */
    public static boolean isEnabled(int code) {
        return ENABLED.matchesCode(code);
    }

    /** 按数字编码字符串或库内英文名判断启用，内部按数字编码比较；中文描述不命中 */
    public static boolean isEnabled(String value) {
        EnableStatusEnum status = CodeDescEnum.ofCodeOrNameStrict(EnableStatusEnum.class, value);
        return status != null && isEnabled(status.code());
    }

    /** 按数字编码判断禁用（0） */
    public static boolean isDisabled(int code) {
        return DISABLED.matchesCode(code);
    }

    /** 按数字编码字符串或库内英文名判断禁用，内部按数字编码比较；中文描述不命中 */
    public static boolean isDisabled(String value) {
        EnableStatusEnum status = CodeDescEnum.ofCodeOrNameStrict(EnableStatusEnum.class, value);
        return status != null && isDisabled(status.code());
    }
}
