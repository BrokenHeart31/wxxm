package com.wxxm.vo;

import java.util.List;

/**
 * 新建 / 覆盖报价的响应（`endpoints-quote-part.md §1 ⑩`）。
 *
 * @param versionId     版本 id
 * @param versionNo     版本号（覆盖草稿时不变）
 * @param status        版本状态码（新建/覆盖后恒 `DRAFT`）
 * @param amountNet     折后净额
 * @param taxAmount     税额
 * @param amountGross   总额
 * @param snapshotHash  `SHA-256` 小写 hex（64 位）
 * @param items         明细
 * @param needsApproval 折扣超阈值时为 true（`send` 前必须补审批）
 */
public record QuoteCreatedVO(long versionId,
                             int versionNo,
                             String status,
                             String amountNet,
                             String taxAmount,
                             String amountGross,
                             String snapshotHash,
                             List<QuoteItemView> items,
                             boolean needsApproval) {
}
