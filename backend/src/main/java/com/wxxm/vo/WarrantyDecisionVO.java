package com.wxxm.vo;

import java.util.List;

/**
 * 保修人工裁决响应（`endpoints-order.md §9 ⑩`）。
 *
 * @param warrantyStatus        新结论码（0~3）
 * @param warrantyOriginalValue 裁决前原值（**首次裁决时写入，之后不覆盖**）
 * @param ruleCode              `MANUAL_DECISION`（人工裁决固定码，不占用 `W-01`~`W-07`）
 * @param basis                 裁决理由（落 `warranty_basis`）
 * @param decidedBy             裁决人
 * @param decidedAt             裁决时间
 * @param version               更新后的 `repair_order.version`
 */
public record WarrantyDecisionVO(int warrantyStatus,
                                 Integer warrantyOriginalValue,
                                 String ruleCode,
                                 String basis,
                                 String decidedBy,
                                 String decidedAt,
                                 int version,
                                 List<Long> evidenceAttachmentIds) {
}
