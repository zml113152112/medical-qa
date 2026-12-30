package com.medical.common.enums;

/** 问答会话状态（qa_session.status）；当前会话采用物理删除，仅 ACTIVE 有效。 */
public enum SessionStatusEnum implements CodeDescEnum {
    ACTIVE(1, "活跃");

    private final int code;
    private final String desc;

    SessionStatusEnum(int code, String desc) {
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

    public static SessionStatusEnum of(String input) {
        return CodeDescEnum.of(SessionStatusEnum.class, input);
    }

    public static SessionStatusEnum ofCode(int code) {
        return CodeDescEnum.ofCode(SessionStatusEnum.class, code);
    }

    public static SessionStatusEnum ofName(String name) {
        return CodeDescEnum.ofName(SessionStatusEnum.class, name);
    }

    public static boolean isValid(String input) {
        return of(input) != null;
    }
}
