package com.medical.common.enums;

/** 审核记录动作（medical_document_review.action）。 */
public enum ReviewActionEnum implements CodeDescEnum {
    SUBMIT(1, "提交审核"),
    APPROVE(2, "通过审核"),
    REJECT(3, "驳回");

    private final int code;
    private final String desc;

    ReviewActionEnum(int code, String desc) {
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

    public static ReviewActionEnum of(String input) {
        return CodeDescEnum.of(ReviewActionEnum.class, input);
    }

    public static ReviewActionEnum ofCode(int code) {
        return CodeDescEnum.ofCode(ReviewActionEnum.class, code);
    }

    public static ReviewActionEnum ofName(String name) {
        return CodeDescEnum.ofName(ReviewActionEnum.class, name);
    }

    public static boolean isValid(String input) {
        return of(input) != null;
    }
}
