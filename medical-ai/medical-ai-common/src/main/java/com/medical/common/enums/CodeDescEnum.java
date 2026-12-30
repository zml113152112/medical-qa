package com.medical.common.enums;

/**
 * 枚举统一协议：数字编码 code + 英文名 name + 中文描述 desc。
 * <ul>
 *   <li>{@link #code()}：数字编码（int），业务判断/展示可使用该数字值；</li>
 *   <li>{@link #name()}：英文标识（枚举名，如 ENABLED），与数据库/ES 存储值保持一致；</li>
 *   <li>{@link #desc()}：中文描述，用于界面展示与按描述匹配。</li>
 * </ul>
 */
public interface CodeDescEnum {

    /** 数字编码值 */
    int code();

    /** 英文名（枚举名，数据库/ES 存储值） */
    String name();

    /** 中文描述 */
    String desc();

    /** 按英文名、中文描述或数字编码（字符串形式）匹配，均为严格比较 */
    default boolean matches(String input) {
        if (input == null) {
            return false;
        }
        String normalized = input.trim();
        return name().equals(normalized) || desc().equals(normalized)
                || String.valueOf(code()).equals(normalized);
    }

    /** 仅按英文名严格匹配（用于数据库/ES 存储值比较） */
    default boolean matchesName(String name) {
        return this.name().equals(name);
    }

    /** 仅按数字编码匹配 */
    default boolean matchesCode(int code) {
        return this.code() == code;
    }

    /** 按英文名（大小写不敏感）、数字编码字符串或中文描述解析 */
    static <E extends Enum<E> & CodeDescEnum> E of(Class<E> type, String input) {
        if (input == null) {
            return null;
        }
        String normalized = input.trim();
        for (E value : type.getEnumConstants()) {
            if (value.name().equalsIgnoreCase(normalized) || value.desc().equals(normalized)
                    || String.valueOf(value.code()).equals(normalized)) {
                return value;
            }
        }
        return null;
    }

    /** 仅按数字编码解析 */
    static <E extends Enum<E> & CodeDescEnum> E ofCode(Class<E> type, int code) {
        for (E value : type.getEnumConstants()) {
            if (value.code() == code) {
                return value;
            }
        }
        return null;
    }

    /** 仅按英文名解析（大小写不敏感，用于权限判定等敏感场景） */
    static <E extends Enum<E> & CodeDescEnum> E ofName(Class<E> type, String name) {
        if (name == null) {
            return null;
        }
        String normalized = name.trim();
        for (E value : type.getEnumConstants()) {
            if (value.name().equalsIgnoreCase(normalized)) {
                return value;
            }
        }
        return null;
    }

    /** 解析数字编码字符串（如 "1"），非纯数字返回 null */
    static Integer parseCode(String input) {
        if (input == null) {
            return null;
        }
        String normalized = input.trim();
        if (normalized.isEmpty()) {
            return null;
        }
        int start = normalized.charAt(0) == '-' ? 1 : 0;
        if (start == normalized.length()) {
            return null;
        }
        for (int i = start; i < normalized.length(); i++) {
            if (!Character.isDigit(normalized.charAt(i))) {
                return null;
            }
        }
        try {
            return Integer.valueOf(normalized);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 按数字编码字符串或英文名解析（不接受中文描述）。
     * 用于权限/状态/角色判定：判定统一按数字编码比较，同时兼容数据库中的英文存储值。
     */
    static <E extends Enum<E> & CodeDescEnum> E ofCodeOrName(Class<E> type, String input) {
        Integer code = parseCode(input);
        if (code != null) {
            return ofCode(type, code);
        }
        return ofName(type, input);
    }

    /** 数字编码或英文名严格匹配（英文大小写敏感，不识别中文描述） */
    static <E extends Enum<E> & CodeDescEnum> E ofCodeOrNameStrict(Class<E> type, String input) {
        Integer code = parseCode(input);
        if (code != null) {
            return ofCode(type, code);
        }
        if (input == null) {
            return null;
        }
        String normalized = input.trim();
        for (E value : type.getEnumConstants()) {
            if (value.name().equals(normalized)) {
                return value;
            }
        }
        return null;
    }

    static <E extends Enum<E> & CodeDescEnum> boolean isValid(Class<E> type, String input) {
        return of(type, input) != null;
    }
}
