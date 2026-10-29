package com.wxxm.common;

import com.wxxm.common.exception.BadRequestException;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 请求体读取助手（**手工解析 JSON 树**，不用 DTO 自动绑定）。
 *
 * <p>为什么不用 Spring 的 DTO 绑定：契约要求"**命中禁止字段即 400**"（`api-spec §1` 的禁止字段表 +
 * `endpoints-order.md §10 ④`）。Spring Boot 默认 `FAIL_ON_UNKNOWN_PROPERTIES=false`，未知字段会被**静默忽略**，
 * 于是 `{"targetStatus":40}` 会被当成合法请求一路走到状态机 —— 这正好破坏 `M-ACT-28`。
 * 手工解析可以把"未知字段"变成显式拒绝，也顺带解决"幂等 `request_hash` 需要原始 body"的问题
 * （`api-spec §5.3` 的 `canonical_json(body)` 必须基于原文，不能基于重序列化后的对象）。
 *
 * <p>本类只做"取值 + 类型 + 未知字段"，**不做业务规则**；业务规则在各自 service。
 */
public final class JsonBody {

    private JsonBody() {
    }

    /**
     * 解析请求体为 JSON 树，并要求根是对象。
     *
     * @param raw 原始请求体（可空 → 视为 `{}`）
     * @return 根节点（必为对象）
     * @throws BadRequestException 不是合法 JSON，或根不是对象
     */
    public static JsonNode object(String raw) {
        if (raw == null || raw.isBlank()) {
            return JsonSupport.readTree("{}");
        }
        JsonNode root;
        try {
            root = JsonSupport.readTree(raw);
        } catch (RuntimeException ex) {
            throw new BadRequestException("请求体不是合法 JSON");
        }
        if (root == null || !root.isObject()) {
            throw new BadRequestException("请求体必须是 JSON 对象");
        }
        return root;
    }

    /**
     * 拒绝未声明字段（含契约的禁止字段表：`targetStatus`/`status`/`operator`/`branchId`…）。
     *
     * @param node    待检查的节点（可为 null，表示该层缺省）
     * @param allowed 该层允许出现的字段名
     * @param where   出错位置（进错误消息，如 `payload`）
     * @throws BadRequestException 出现未声明字段
     */
    public static void rejectUnknown(JsonNode node, Set<String> allowed, String where) {
        if (node == null || node.isNull() || !node.isObject()) {
            return;
        }
        Set<String> unknown = new LinkedHashSet<>();
        for (String name : node.propertyNames()) {
            if (!allowed.contains(name)) {
                unknown.add(name);
            }
        }
        if (!unknown.isEmpty()) {
            throw new BadRequestException(where + " 含未声明字段：" + String.join(",", unknown));
        }
    }

    /**
     * 取字符串节点。
     *
     * @param parent 父对象（可 null）
     * @param field  字段名
     * @return 字符串；缺失 / null / 空串返回 null
     */
    public static String str(JsonNode parent, String field) {
        JsonNode node = child(parent, field);
        if (node == null || node.isNull()) {
            return null;
        }
        String value = node.isTextual() ? node.asString() : node.asString();
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * 取必填字符串并校验长度。
     *
     * @param parent    父对象
     * @param field     字段名
     * @param maxLength 长度上限
     * @return 非空字符串
     * @throws BadRequestException 缺失或超长
     */
    public static String requiredStr(JsonNode parent, String field, int maxLength) {
        String value = str(parent, field);
        if (value == null) {
            throw new BadRequestException(field + " 必填");
        }
        if (value.length() > maxLength) {
            throw new BadRequestException(field + " 长度不得超过 " + maxLength);
        }
        return value;
    }

    /**
     * 取可选字符串并校验长度（缺失返回 null）。
     *
     * @param parent    父对象
     * @param field     字段名
     * @param maxLength 长度上限
     * @return 字符串或 null
     */
    public static String optionalStr(JsonNode parent, String field, int maxLength) {
        String value = str(parent, field);
        if (value != null && value.length() > maxLength) {
            throw new BadRequestException(field + " 长度不得超过 " + maxLength);
        }
        return value;
    }

    /**
     * 取整数字段。
     *
     * @param parent 父对象
     * @param field  字段名
     * @return 整数；缺失返回 null
     * @throws BadRequestException 类型不是整数
     */
    public static Integer intOrNull(JsonNode parent, String field) {
        JsonNode node = child(parent, field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isNumber() || !node.canConvertToExactIntegral()) {
            throw new BadRequestException(field + " 必须是整数");
        }
        return node.asInt();
    }

    /**
     * 取必填整数字段。
     *
     * @param parent 父对象
     * @param field  字段名
     * @return 整数
     * @throws BadRequestException 缺失或类型错误
     */
    public static int requiredInt(JsonNode parent, String field) {
        Integer value = intOrNull(parent, field);
        if (value == null) {
            throw new BadRequestException(field + " 必填");
        }
        return value;
    }

    /**
     * 取长整数字段。
     *
     * @param parent 父对象
     * @param field  字段名
     * @return 长整数；缺失返回 null
     */
    public static Long longOrNull(JsonNode parent, String field) {
        JsonNode node = child(parent, field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isNumber() || !node.canConvertToExactIntegral()) {
            throw new BadRequestException(field + " 必须是整数");
        }
        return node.asLong();
    }

    /**
     * 取必填长整数字段。
     *
     * @param parent 父对象
     * @param field  字段名
     * @return 长整数
     */
    public static long requiredLong(JsonNode parent, String field) {
        Long value = longOrNull(parent, field);
        if (value == null) {
            throw new BadRequestException(field + " 必填");
        }
        return value;
    }

    /**
     * 取布尔字段。
     *
     * @param parent       父对象
     * @param field        字段名
     * @param defaultValue 缺失时的默认值
     * @return 布尔值
     */
    public static boolean bool(JsonNode parent, String field, boolean defaultValue) {
        JsonNode node = child(parent, field);
        if (node == null || node.isNull()) {
            return defaultValue;
        }
        if (!node.isBoolean()) {
            throw new BadRequestException(field + " 必须是布尔值");
        }
        return node.booleanValue();
    }

    /**
     * 取金额字段（接受 `"1280.00"` 或 `1280.00`，一律转 `BigDecimal`，禁用 double）。
     *
     * @param parent 父对象
     * @param field  字段名
     * @return 金额；缺失返回 null
     */
    public static BigDecimal decimalOrNull(JsonNode parent, String field) {
        String text = str(parent, field);
        if (text == null) {
            return null;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException ex) {
            throw new BadRequestException(field + " 不是合法金额");
        }
    }

    /**
     * 取日期字段（`yyyy-MM-dd`）。
     *
     * @param parent 父对象
     * @param field  字段名
     * @return 日期；缺失返回 null
     */
    public static LocalDate dateOrNull(JsonNode parent, String field) {
        String text = str(parent, field);
        if (text == null) {
            return null;
        }
        try {
            return LocalDate.parse(text);
        } catch (RuntimeException ex) {
            throw new BadRequestException(field + " 必须是 yyyy-MM-dd 格式的日期");
        }
    }

    /**
     * 取数组节点（缺失返回空列表；非数组 → 400）。
     *
     * @param parent 父对象
     * @param field  字段名
     * @return 元素列表
     */
    public static List<JsonNode> arrayOrEmpty(JsonNode parent, String field) {
        JsonNode node = child(parent, field);
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new BadRequestException(field + " 必须是数组");
        }
        List<JsonNode> elements = new ArrayList<>();
        for (JsonNode element : node) {
            elements.add(element);
        }
        return elements;
    }

    /**
     * 取子对象节点。
     *
     * @param parent 父对象
     * @param field  字段名
     * @return 子节点；缺失返回 null
     */
    public static JsonNode child(JsonNode parent, String field) {
        if (parent == null || !parent.isObject()) {
            return null;
        }
        JsonNode node = parent.get(field);
        return node == null || node.isNull() ? null : node;
    }

    /**
     * 取子树的 JSON 文本（用于 `parts_plan_json` / `field_diff` 这类原样落库的列）。
     *
     * @param node 子树
     * @return JSON 文本；null 输入返回 null
     */
    public static String rawJson(JsonNode node) {
        return node == null || node.isNull() ? null : JsonSupport.toJson(node);
    }

    /**
     * 字段是否存在（用于区分"没传"与"传了 null"）。
     *
     * @param parent 父对象
     * @param field  字段名
     * @return 是否出现该键
     */
    public static boolean has(JsonNode parent, String field) {
        return parent != null && parent.isObject() && parent.has(field);
    }
}
