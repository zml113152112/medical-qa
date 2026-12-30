package com.medical.common.enums;

/** 问答消息角色（qa_message.role；仅 USER / ASSISTANT 参与上下文与 Token 统计）。 */
public enum MessageRoleEnum implements CodeDescEnum {
    USER(1, "用户"),
    ASSISTANT(2, "助手");

    private final int code;
    private final String desc;

    MessageRoleEnum(int code, String desc) {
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

    /** 按数字编码判断是否为对话消息角色（USER=1 / ASSISTANT=2） */
    public static boolean isChatRole(int code) {
        return USER.matchesCode(code) || ASSISTANT.matchesCode(code);
    }

    /** 按数字编码字符串或库内英文名判断对话消息角色；英文名严格大小写，中文描述不命中 */
    public static boolean isChatRole(String value) {
        MessageRoleEnum role = CodeDescEnum.ofCodeOrNameStrict(MessageRoleEnum.class, value);
        return role != null && isChatRole(role.code());
    }

    /** 对应 OpenAI 兼容协议的 role 字段（user / assistant） */
    public String apiRole() {
        return this == USER ? "user" : "assistant";
    }

    public static MessageRoleEnum of(String input) {
        return CodeDescEnum.of(MessageRoleEnum.class, input);
    }

    public static MessageRoleEnum ofCode(int code) {
        return CodeDescEnum.ofCode(MessageRoleEnum.class, code);
    }

    public static MessageRoleEnum ofName(String name) {
        return CodeDescEnum.ofName(MessageRoleEnum.class, name);
    }

    public static boolean isValid(String input) {
        return of(input) != null;
    }
}
