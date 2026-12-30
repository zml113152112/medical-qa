package com.medical.common.enums;

/** 知识文档发布状态（medical_document.status）。 */
public enum DocumentStatusEnum implements CodeDescEnum {
    DRAFT(1, "草稿"),
    PUBLISHED(2, "已发布"),
    OFFLINE(3, "已下线");

    private final int code;
    private final String desc;

    DocumentStatusEnum(int code, String desc) {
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

    public static DocumentStatusEnum of(String input) {
        return CodeDescEnum.of(DocumentStatusEnum.class, input);
    }

    public static DocumentStatusEnum ofCode(int code) {
        return CodeDescEnum.ofCode(DocumentStatusEnum.class, code);
    }

    public static DocumentStatusEnum ofName(String name) {
        return CodeDescEnum.ofName(DocumentStatusEnum.class, name);
    }

    public static boolean isValid(String input) {
        return of(input) != null;
    }
}
