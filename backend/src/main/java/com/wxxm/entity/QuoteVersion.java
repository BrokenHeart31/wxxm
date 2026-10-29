package com.wxxm.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * `quote_version` 映射（DDL `V4__diagnosis_quote.sql` §3.14，**只插入 + 一次性状态转换**）。
 *
 * <p>三个 DB 级硬约束（写路径必须遵守）：
 * <ol>
 *   <li>`ck_qv_confirmed`（`V4:95`）：`status=3` 时 `confirmed_by` 与 `confirmed_at` **必须同时非空**
 *       → 确认必须用**一条** UPDATE 同写三列，拆两步或漏写必 `3819` → `500`；</li>
 *   <li>`ck_qv_gross`：`amount_gross = amount_net + tax_amount`（Java 侧算完再写，不靠 DB 兜）；</li>
 *   <li>`uk_qv_active`（`order_id, active_flag`，`active_flag = status IN (1,2)`）：同单最多 1 个
 *       `DRAFT`/`SENT`；取代时**必须先把旧 `SENT` 置 6**再插新草稿，顺序反了必 `1062`。</li>
 * </ol>
 * `active_flag` 是生成列，**不映射**。
 */
public class QuoteVersion {

    public Long id;
    public Long orderId;
    public Integer versionNo;
    /** 1 草稿 / 2 已发送 / 3 已确认 / 4 已拒绝 / 5 已作废 / 6 被取代。 */
    public Integer status;
    public BigDecimal amountNet;
    public BigDecimal taxAmount;
    public BigDecimal amountGross;
    /** `DECIMAL(5,4)`，如 `0.1300`。 */
    public BigDecimal taxRate;
    /** `DECIMAL(5,2)`。 */
    public BigDecimal discountPct;
    public BigDecimal discountAmount;
    public Long approvalId;
    /** 提交时的完整快照（`09 §1.7` 规范化 JSON）。 */
    public String snapshotJson;
    /** `SHA-256` 小写 hex（64 位，`CHAR(64) ascii_bin`）。 */
    public String snapshotHash;
    public Long supersedesVersionId;
    /** 1 客户拒绝 / 2 诊断实质变更 / 3 订单取消 / 4 人工作废 / 5 被新版本取代。 */
    public Integer voidReason;
    public String voidNote;
    public LocalDateTime sentAt;
    public String confirmedBy;
    public LocalDateTime confirmedAt;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
