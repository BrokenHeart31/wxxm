package com.wxxm.service.diagnosis;

import com.wxxm.common.JsonCanonicalizer;
import com.wxxm.common.JsonSupport;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 诊断实质性变更判定（**纯函数**，`T-P202`/`T-P213` 共用；口径写死于
 * `docs/design/07-domain-arch.md §4.1 D-I3` 与 `endpoints-order.md §6` 尾注）。
 *
 * <p>比对字段 = `fault_type` / `result` / `suggested_action` / `parts_plan_json`；任一变化即实质变更。
 * 比对对象 = 同 `(order_id, revision_no-1)` 的行；**首版恒 `0`**。
 *
 * <p>`parts_plan_json` 必须**先规范化再比对**（key 升序 + 数组按 `partId` 升序）：
 * 否则运维把同一份计划里的两行换个顺序就会被判成"实质变更"，进而作废一张客户已经看过的报价
 * （`shouldNotMarkMaterialChangeWhenPlanOrderChanges` 就是钉这条）。
 */
public final class MaterialChangeDetector {

    private MaterialChangeDetector() {
    }

    /**
     * 判定本次诊断相对上一版是否实质性变更。
     *
     * @param previousFaultType        上一版故障类型（`null` = 首版）
     * @param previousResult           上一版结论
     * @param previousSuggestedAction  上一版建议处置
     * @param previousPartsPlan        上一版计划件（原始 JSON，内部会规范化）
     * @param faultType                本次故障类型
     * @param result                   本次结论
     * @param suggestedAction          本次建议处置
     * @param partsPlan                本次计划件（原始 JSON，内部会规范化）
     * @return `true` = 实质性变更
     */
    public static boolean isMaterialChange(String previousFaultType, Integer previousResult,
                                           String previousSuggestedAction, String previousPartsPlan,
                                           String faultType, Integer result,
                                           String suggestedAction, String partsPlan) {
        if (previousFaultType == null && previousResult == null && previousSuggestedAction == null
                && previousPartsPlan == null) {
            // 首版：无可比对对象 → 恒 0（D-I3）
            return false;
        }
        if (!Objects.equals(trim(previousFaultType), trim(faultType))) {
            return true;
        }
        if (!Objects.equals(previousResult, result)) {
            return true;
        }
        if (!Objects.equals(trim(previousSuggestedAction), trim(suggestedAction))) {
            return true;
        }
        return !Objects.equals(canonicalizePartsPlan(previousPartsPlan), canonicalizePartsPlan(partsPlan));
    }

    /**
     * 规范化计划件 JSON：对象 key 按 UTF-8 字节序升序 + 数组按 `partId` 升序（`09 §1.7` 口径）。
     *
     * <p>规范化用 {@link JsonCanonicalizer}（与 `idempotency_record.request_hash` 同一实现），
     * 只在**数组元素重排**上做额外处理：`JsonCanonicalizer` 按契约"数组保持业务顺序、不排序"，
     * 而 `parts_plan_json` 的语义是**集合**，顺序不携带信息，故必须先自行排序再交给它。
     *
     * @param raw 原始 JSON（可空 / 空串）
     * @return 规范化字符串；空输入返回空串（空与空相等，避免"加了个空数组"被判实质变更）
     */
    public static String canonicalizePartsPlan(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        List<Map<String, Object>> normalized = new ArrayList<>();
        Object parsed = JsonSupport.fromJson(raw);
        if (parsed instanceof List<?> list) {
            for (Object element : list) {
                if (element instanceof Map<?, ?> map) {
                    normalized.add(normalizeEntry(map));
                } else {
                    // 非对象元素（理论上不存在）：原样保留，交给规范化做稳定序列化
                    normalized.add(Map.of("value", String.valueOf(element)));
                }
            }
        } else if (parsed instanceof Map<?, ?> map) {
            normalized.add(normalizeEntry(map));
        } else {
            return JsonCanonicalizer.canonicalize(raw);
        }
        normalized.sort(Comparator.comparing(entry -> String.valueOf(entry.get("partId")),
                MaterialChangeDetector::compareNumericAware));
        return JsonCanonicalizer.canonicalize(JsonSupport.toJson(normalized));
    }

    private static Map<String, Object> normalizeEntry(Map<?, ?> source) {
        Map<String, Object> entry = new java.util.LinkedHashMap<>();
        for (Map.Entry<?, ?> e : source.entrySet()) {
            entry.put(String.valueOf(e.getKey()), e.getValue());
        }
        return entry;
    }

    /** `partId` 可能是数字或数字字符串：先按数值比，退化时按字符串比，保证排序稳定。 */
    private static int compareNumericAware(String left, String right) {
        try {
            return new java.math.BigDecimal(left).compareTo(new java.math.BigDecimal(right));
        } catch (NumberFormatException ignored) {
            return left.compareTo(right);
        }
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }
}
