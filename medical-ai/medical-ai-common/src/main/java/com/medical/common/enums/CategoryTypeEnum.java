package com.medical.common.enums;

/** 知识分类类型（medical_category.category_type）。 */
public enum CategoryTypeEnum implements CodeDescEnum {
    DISEASE(1, "疾病"),
    DRUG(2, "药品"),
    EXAMINATION(3, "检查"),
    ARTICLE(4, "文章"),
    OTHER(5, "其他");

    private final int code;
    private final String desc;

    CategoryTypeEnum(int code, String desc) {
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

    public static CategoryTypeEnum of(String input) {
        return CodeDescEnum.of(CategoryTypeEnum.class, input);
    }

    public static CategoryTypeEnum ofCode(int code) {
        return CodeDescEnum.ofCode(CategoryTypeEnum.class, code);
    }

    public static CategoryTypeEnum ofName(String name) {
        return CodeDescEnum.ofName(CategoryTypeEnum.class, name);
    }

    public static boolean isValid(String input) {
        return of(input) != null;
    }
}
