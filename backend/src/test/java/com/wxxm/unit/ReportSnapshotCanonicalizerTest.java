package com.wxxm.unit;

import com.wxxm.service.report.ReportSnapshotCanonicalizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 报告快照规范化与 `content_hash` 的单测（`T-P212`；契约 `docs/api/api-spec.md §1.7` 七条、
 * `09 §1.7`、`ADR-0042`）。
 *
 * <p>两条必须成立的性质（破了就等于报告防篡改失效）：
 * <ol>
 *   <li>**同内容稳定**：同一份字段表重复生成的 `content_hash` 必须逐字节相同，
 *       且与"库内文本再规范化一次"的结果相同（`hashOf` 是 `GET`/`issue` 的校验口径）；</li>
 *   <li>**对字段变更敏感**：任何一个字段改值、增删键，`content_hash` 必须变。</li>
 * </ol>
 */
class ReportSnapshotCanonicalizerTest {

    private static Map<String, Object> baseSnapshot() {
        Map<String, Object> diagnosis = new LinkedHashMap<>();
        diagnosis.put("revisionId", 9001L);
        diagnosis.put("revisionNo", 1);
        diagnosis.put("faultType", "POWER");
        diagnosis.put("result", "REPAIRABLE");
        diagnosis.put("symptom", null); // 空值必须被省略（第 4 条）

        Map<String, Object> delivery = new LinkedHashMap<>();
        delivery.put("inspectionFee", "50.00");
        delivery.put("warrantyMonths", 3);
        delivery.put("warrantyEndAt", "2027-01-31");

        Map<String, Object> part = new LinkedHashMap<>();
        part.put("partId", 501L);
        part.put("name", "电池");
        part.put("unit", "个");
        part.put("qty", "1.00");
        part.put("unitPrice", "99.50");

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("specVersion", "1");
        snapshot.put("orderId", 10001L);
        snapshot.put("orderNo", "WX20261028000001");
        snapshot.put("diagnosis", diagnosis);
        snapshot.put("parts", List.of(part));
        snapshot.put("delivery", delivery);
        snapshot.put("generatedBy", "cs01");
        snapshot.put("generatedAt", "2026-10-28T17:00:00.000+08:00");
        return snapshot;
    }

    @Test
    @DisplayName("同内容重复生成 -> content_hash 逐字节相同（稳定）")
    void shouldProduceStableHashForSameContent() {
        ReportSnapshotCanonicalizer.Snapshot first = ReportSnapshotCanonicalizer.of(baseSnapshot());
        ReportSnapshotCanonicalizer.Snapshot second = ReportSnapshotCanonicalizer.of(baseSnapshot());

        assertThat(first.hash()).isEqualTo(second.hash());
        assertThat(first.json()).isEqualTo(second.json());
        assertThat(first.hash()).matches("[0-9a-f]{64}");
    }

    @Test
    @DisplayName("key 插入顺序不同 -> 规范化后仍相同（第 1 条：按 UTF-8 字节序升序）")
    void shouldIgnoreKeyInsertionOrder() {
        Map<String, Object> reversed = new LinkedHashMap<>();
        List<String> keys = List.copyOf(baseSnapshot().keySet());
        Map<String, Object> source = baseSnapshot();
        for (int i = keys.size() - 1; i >= 0; i--) {
            reversed.put(keys.get(i), source.get(keys.get(i)));
        }
        assertThat(ReportSnapshotCanonicalizer.of(reversed).hash())
                .isEqualTo(ReportSnapshotCanonicalizer.of(source).hash());
    }

    @Test
    @DisplayName("空值省略：写 null 与不写该键 -> 同一哈希（第 4 条）")
    void shouldOmitNullKeys() {
        Map<String, Object> withNull = baseSnapshot();
        Map<String, Object> withoutNull = baseSnapshot();
        ((Map<String, Object>) withoutNull.get("diagnosis")).remove("symptom");

        assertThat(ReportSnapshotCanonicalizer.of(withNull).hash())
                .isEqualTo(ReportSnapshotCanonicalizer.of(withoutNull).hash());
        // 规范化文本里不得出现 "symptom":null
        assertThat(ReportSnapshotCanonicalizer.of(withNull).json()).doesNotContain("symptom");
    }

    @Test
    @DisplayName("字段值变更 -> content_hash 必变（敏感）")
    void shouldChangeHashWhenFieldChanges() {
        String baseline = ReportSnapshotCanonicalizer.of(baseSnapshot()).hash();

        Map<String, Object> amountChanged = baseSnapshot();
        ((Map<String, Object>) amountChanged.get("delivery")).put("inspectionFee", "60.00");
        assertThat(ReportSnapshotCanonicalizer.of(amountChanged).hash()).isNotEqualTo(baseline);

        Map<String, Object> noteAdded = baseSnapshot();
        noteAdded.put("repairNote", "更换电池");
        assertThat(ReportSnapshotCanonicalizer.of(noteAdded).hash()).isNotEqualTo(baseline);

        Map<String, Object> orderChanged = baseSnapshot();
        orderChanged.put("orderNo", "WX20261028000002");
        assertThat(ReportSnapshotCanonicalizer.of(orderChanged).hash()).isNotEqualTo(baseline);
    }

    @Test
    @DisplayName("数组顺序敏感（第 5 条：数组保持业务顺序，不排序）")
    void shouldBeSensitiveToArrayOrder() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("partId", 1L);
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("partId", 2L);

        Map<String, Object> forward = baseSnapshot();
        forward.put("parts", List.of(a, b));
        Map<String, Object> backward = baseSnapshot();
        backward.put("parts", List.of(b, a));

        assertThat(ReportSnapshotCanonicalizer.of(forward).hash())
                .isNotEqualTo(ReportSnapshotCanonicalizer.of(backward).hash());
    }

    @Test
    @DisplayName("hashOf(落库文本) == 生成时哈希（可复算，防篡改校验口径）")
    void shouldRecomputeHashFromStoredJson() {
        ReportSnapshotCanonicalizer.Snapshot snapshot = ReportSnapshotCanonicalizer.of(baseSnapshot());
        assertThat(ReportSnapshotCanonicalizer.hashOf(snapshot.json())).isEqualTo(snapshot.hash());
        // 模拟 MySQL JSON 列重排 key / 加空白：再规范化后哈希仍必须一致
        String reordered = "{ \"orderNo\" : \"WX20261028000001\" , \"specVersion\" : \"1\" }";
        assertThat(ReportSnapshotCanonicalizer.hashOf(reordered))
                .isEqualTo(ReportSnapshotCanonicalizer.sha256Hex("{\"orderNo\":\"WX20261028000001\",\"specVersion\":\"1\"}"));
    }
}
