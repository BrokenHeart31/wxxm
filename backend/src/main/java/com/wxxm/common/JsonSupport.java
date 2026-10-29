package com.wxxm.common;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON 编解码的**唯一工具入口**（不注入 Spring 的 `ObjectMapper`，避免与容器配置耦合）。
 *
 * <p>用途三处：`order_status_log.field_diff` 的写入、`quote_version.snapshot_json` 的组装、
 * `idempotency_record.response_body` 的回放。规范化口径**不走本类**——那由 {@link JsonCanonicalizer} 负责
 * （两者职责不同：本类只做"对象 ⇄ JSON 文本"，不重排 key、不改数字表示）。
 */
public final class JsonSupport {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private JsonSupport() {
    }

    /**
     * 对象 → JSON 文本。
     *
     * @param value 任意可序列化对象（record / Map / List 均可）
     * @return JSON 文本；`null` 输入返回 `null`
     */
    public static String toJson(Object value) {
        return value == null ? null : MAPPER.writeValueAsString(value);
    }

    /**
     * JSON 文本 → `Map`/`List`/标量（回放幂等响应时使用）。
     *
     * @param json JSON 文本
     * @return 反序列化结果；`null` / 空白返回 null
     */
    public static Object fromJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return MAPPER.readValue(json, Object.class);
    }

    /**
     * JSON 文本 → 指定类型。
     *
     * @param json JSON 文本
     * @param type 目标类型
     * @param <T>  类型参数
     * @return 反序列化结果；`null` / 空白返回 null
     */
    public static <T> T fromJson(String json, Class<T> type) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return MAPPER.readValue(json, type);
    }

    /**
     * JSON 文本 → 树（用于读取某几个字段，不做完整反序列化）。
     *
     * @param json JSON 文本
     * @return 节点树；`null` / 空白返回 null
     */
    public static JsonNode readTree(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return MAPPER.readTree(json);
    }
}
