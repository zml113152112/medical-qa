package com.medical.common.enums;

/** 审计日志目标类型（sys_audit_log.target_type）。 */
public enum AuditTargetTypeEnum implements CodeDescEnum {
    DOCUMENT(1, "文档"),
    CHUNK(2, "分块"),
    CATEGORY(3, "分类"),
    TAG(4, "标签"),
    PARSE_TASK(5, "解析任务"),
    COLLECTOR(6, "采集源"),
    INDEX(7, "索引");

    private final int code;
    private final String desc;

    AuditTargetTypeEnum(int code, String desc) {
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

    public static AuditTargetTypeEnum of(String input) {
        return CodeDescEnum.of(AuditTargetTypeEnum.class, input);
    }

    public static AuditTargetTypeEnum ofCode(int code) {
        return CodeDescEnum.ofCode(AuditTargetTypeEnum.class, code);
    }

    public static AuditTargetTypeEnum ofName(String name) {
        return CodeDescEnum.ofName(AuditTargetTypeEnum.class, name);
    }

    public static boolean isValid(String input) {
        return of(input) != null;
    }
}
