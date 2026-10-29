package com.wxxm.common;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 时间出网格式（`api-spec §1` + `09 §1.7` 规则 3）。
 *
 * <p>口径：`yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`（**含毫秒与偏移**），服务端时区 `Asia/Shanghai`；
 * 纯日期列（如 `warranty_end_at DATE`）出网 `yyyy-MM-dd`。
 *
 * <p>所有 VO 的时间字段一律用本类预格式化成**字符串**：不在 Jackson 层做全局日期配置，
 * 避免"某个 DTO 忘了配 `@JsonFormat` 就悄悄换成 ISO 默认格式"这类漂移。
 */
public final class TimeFormats {

    /** 服务端固定偏移（契约写死 `+08:00`，不用系统默认时区）。 */
    public static final ZoneOffset OFFSET = ZoneOffset.ofHours(8);

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private TimeFormats() {
    }

    /**
     * 时间 → 带毫秒与偏移的 ISO-8601 串。
     *
     * @param value 本地时间（可空）
     * @return 格式化串；null 输入返回 null
     */
    public static String iso(LocalDateTime value) {
        return value == null ? null : value.atOffset(OFFSET).format(DATE_TIME);
    }

    /**
     * 纯日期 → `yyyy-MM-dd`。
     *
     * @param value 日期（可空）
     * @return 格式化串；null 输入返回 null
     */
    public static String date(LocalDate value) {
        return value == null ? null : value.format(DATE);
    }

    /**
     * 解析入网时间串（`createdFrom` / `createdTo`）。
     *
     * @param text ISO-8601 串（可带偏移，也可为纯日期）
     * @param field 字段名（进错误消息）
     * @return 本地时间；null / 空白返回 null
     * @throws IllegalArgumentException 无法解析
     */
    public static LocalDateTime parseDateTime(String text, String field) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.trim();
        try {
            // 先按"带偏移的 ISO-8601"解析（契约要求，含毫秒），失败再退化为本地日期时间
            return java.time.OffsetDateTime.parse(trimmed).toLocalDateTime();
        } catch (RuntimeException ignored) {
            try {
                return LocalDateTime.parse(trimmed);
            } catch (RuntimeException ex) {
                throw new IllegalArgumentException(field + " 不是合法的 ISO-8601 时间：" + trimmed, ex);
            }
        }
    }
}
