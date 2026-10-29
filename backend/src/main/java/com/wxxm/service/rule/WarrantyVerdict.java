package com.wxxm.service.rule;

import java.time.LocalDate;
import java.util.List;

/**
 * 保修判定输出（`T-P106`）。
 *
 * @param warrantyStatus 结论（`0 PENDING` / `1 IN_WARRANTY` / `2 OUT_OF_WARRANTY` / `3 WAIVED`）
 * @param ruleCode       命中的规则码（`W-01`~`W-07`）
 * @param basis          给人看的一句话（**必含到期日**，`AGENTS §7.2` 可解释性要求）
 * @param missingInputs  缺失的输入项字段名（仅 `PENDING` 时非空；供人工裁决页展示"缺什么"）
 * @param expiresAt      质保到期日（`purchaseDate.plusMonths(warrantyMonths)`；无购买日期时为 null）
 */
public record WarrantyVerdict(WarrantyStatus warrantyStatus,
                              WarrantyRuleCode ruleCode,
                              String basis,
                              List<String> missingInputs,
                              LocalDate expiresAt) {

    /** 归一化：`missingInputs` 永不为 null。 */
    public WarrantyVerdict {
        missingInputs = missingInputs == null ? List.of() : List.copyOf(missingInputs);
    }

    /** 是否阻断进 S40（`PENDING` 时 `SUBMIT_DIAGNOSIS` 必须 `4103`）。 */
    public boolean isBlocking() {
        return warrantyStatus == WarrantyStatus.PENDING;
    }
}
