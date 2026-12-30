package com.medical.utils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import com.medical.utils.TimeUtil;
/** 接口契约时间格式：yyyy-MM-dd HH:mm:ss / yyyy-MM-dd / yyyyMM，时区由 application.yml 统一为 GMT+8。 */
public final class TimeUtil {

    public static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    /** 对象存储按月分目录（yyyyMM） */
    public static final DateTimeFormatter YEAR_MONTH = DateTimeFormatter.ofPattern("yyyyMM");

    private TimeUtil() {
    }

    public static String format(LocalDateTime value) {
        return value == null ? null : value.format(DATETIME);
    }

    public static String format(LocalDate value) {
        return value == null ? null : value.format(DATE);
    }

    /** 为空时返回空串（VO 列表展示字段统一用空串而非 null） */
    public static String formatOrEmpty(LocalDateTime value) {
        return value == null ? "" : value.format(DATETIME);
    }

    public static LocalDate parseDate(String value) {
        return value == null || value.isBlank() ? null : LocalDate.parse(value.trim(), DATE);
    }

    public static LocalDateTime parseDateTime(String value) {
        return value == null || value.isBlank() ? null : LocalDateTime.parse(value.trim(), DATETIME);
    }
}
