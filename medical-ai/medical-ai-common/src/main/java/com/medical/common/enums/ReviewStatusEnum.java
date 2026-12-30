package com.medical.common.enums;

/** 知识文档审核状态（medical_document.review_status / medical_document_review.result）。 */
public enum ReviewStatusEnum implements CodeDescEnum {
    PENDING(1, "待审核"),
    APPROVED(2, "已通过"),
    REJECTED(3, "已驳回");

    private final int code;
    private final String desc;

    ReviewStatusEnum(int code, String desc) {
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

    public static ReviewStatusEnum of(String input) {
        return CodeDescEnum.of(ReviewStatusEnum.class, input);
    }

    public static ReviewStatusEnum ofCode(int code) {
        return CodeDescEnum.ofCode(ReviewStatusEnum.class, code);
    }

    public static ReviewStatusEnum ofName(String name) {
        return CodeDescEnum.ofName(ReviewStatusEnum.class, name);
    }

    public static boolean isValid(String input) {
        return of(input) != null;
    }
}
