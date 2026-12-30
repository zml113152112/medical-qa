package com.medical.common.enums;

/** 文档解析状态（medical_document.parse_status / medical_document_parse_task.status）。 */
public enum ParseStatusEnum implements CodeDescEnum {
    PENDING(1, "待解析"),
    PARSING(2, "解析中"),
    PARSED(3, "已解析"),
    FAILED(4, "解析失败");

    private final int code;
    private final String desc;

    ParseStatusEnum(int code, String desc) {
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

    public static ParseStatusEnum of(String input) {
        return CodeDescEnum.of(ParseStatusEnum.class, input);
    }

    public static ParseStatusEnum ofCode(int code) {
        return CodeDescEnum.ofCode(ParseStatusEnum.class, code);
    }

    public static ParseStatusEnum ofName(String name) {
        return CodeDescEnum.ofName(ParseStatusEnum.class, name);
    }

    public static boolean isValid(String input) {
        return of(input) != null;
    }
}
