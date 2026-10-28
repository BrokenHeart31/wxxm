package com.wxxm.common;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * JSON 规范化（纯函数，可单测）：写死 docs/design/09-db-schema.md 第 1.7 节的 5 条可机读规则。
 *
 * <ol>
 *   <li>object 的 key 按 UTF-8 字节序升序；无缩进；分隔符后不带空格</li>
 *   <li>空值省略 key（不写 "x": null）；数组保持业务顺序，不排序</li>
 *   <li>布尔小写 true/false；数字用 toPlainString（禁科学计数法）</li>
 *   <li>字符串做 Unicode NFC 归一化，不做大小写折叠</li>
 *   <li>金额"字符串 + 2 位小数"由调用方保证（规范化不猜语义）</li>
 * </ol>
 *
 * <p>用途：idempotency_record.request_hash 的 body 规范化；将来 report_version.content_hash 复用同一口径。
 */
public final class JsonCanonicalizer {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private JsonCanonicalizer() {
    }

    /** null / 空白输入按空串处理（无 body 的请求其规范化 body 就是空串）。 */
    public static String canonicalize(String json) {
        if (json == null || json.isBlank()) {
            return "";
        }
        JsonNode node;
        try {
            node = MAPPER.readTree(json);
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("请求体不是合法 JSON", ex);
        }
        StringBuilder sb = new StringBuilder();
        write(node, sb);
        return sb.toString();
    }

    private static void write(JsonNode node, StringBuilder sb) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            sb.append("null");
            return;
        }
        if (node.isObject()) {
            List<Map.Entry<String, JsonNode>> entries = new ArrayList<>(node.properties());
            entries.removeIf(e -> e.getValue() == null || e.getValue().isNull());
            entries.sort(Comparator.comparing(e -> e.getKey().getBytes(StandardCharsets.UTF_8),
                    JsonCanonicalizer::compareUnsigned));
            sb.append('{');
            for (int i = 0; i < entries.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(quote(entries.get(i).getKey())).append(':');
                write(entries.get(i).getValue(), sb);
            }
            sb.append('}');
            return;
        }
        if (node.isArray()) {
            sb.append('[');
            for (int i = 0; i < node.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                write(node.get(i), sb);
            }
            sb.append(']');
            return;
        }
        if (node.isTextual()) {
            sb.append(quote(Normalizer.normalize(node.asText(), Normalizer.Form.NFC)));
            return;
        }
        if (node.isBoolean()) {
            sb.append(node.booleanValue());
            return;
        }
        if (node.isNumber()) {
            // 去掉无意义的尾随零，保证 1000 / 1.0E3 / 1000.0 得到同一表示（金额按规则 2 一律是字符串）
            sb.append(new BigDecimal(node.asText()).stripTrailingZeros().toPlainString());
            return;
        }
        sb.append(quote(node.asText()));
    }

    private static int compareUnsigned(byte[] a, byte[] b) {
        return Arrays.compareUnsigned(a, b);
    }

    private static String quote(String value) {
        return MAPPER.writeValueAsString(value);
    }
}
