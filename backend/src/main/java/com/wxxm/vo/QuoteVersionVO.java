package com.wxxm.vo;

import java.util.List;

/**
 * 报价版本列表项（`endpoints-quote-part.md §2 ⑩`）。
 *
 * @param versionId      版本 id
 * @param versionNo      版本号
 * @param status         状态字符串码（`DRAFT`/`SENT`/`CONFIRMED`/`REJECTED`/`VOID`/`SUPERSEDED`）
 * @param amountNet      折后净额
 * @param taxAmount      税额
 * @param amountGross    总额
 * @param taxRate        税率（4 位小数字符串）
 * @param discountPct    折扣百分比
 * @param discountAmount 折扣金额
 * @param voidReason     作废原因码（1 客户拒绝 / 2 诊断实质变更 / 3 订单取消 / 4 人工作废 / 5 被新版本取代）
 * @param sentAt         发送时间
 * @param confirmedAt    确认时间
 * @param isCurrent      是否为当前生效版（`repair_order.current_quote_version_id = id`）
 * @param items          明细（`line_no ASC`）
 */
public record QuoteVersionVO(long versionId,
                             int versionNo,
                             String status,
                             String amountNet,
                             String taxAmount,
                             String amountGross,
                             String taxRate,
                             String discountPct,
                             String discountAmount,
                             Integer voidReason,
                             /** `SHA-256` 小写 hex：`CONFIRM_QUOTE` 的 `payload.snapshotHash` 来源（`ADR-0059`）。 */
                             String snapshotHash,
                             String sentAt,
                             String confirmedAt,
                             boolean isCurrent,
                             List<QuoteItemView> items) {
}
