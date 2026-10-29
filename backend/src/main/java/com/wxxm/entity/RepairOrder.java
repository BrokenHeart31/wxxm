package com.wxxm.entity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * `repair_order` 映射（DDL `V3__order_core.sql` §3.11，聚合根）。
 *
 * <p>字段刻意用 `public`：MyBatis 的 `Reflector` 支持公有字段直连（`SetFieldInvoker`/`GetFieldInvoker`），
 * 省掉纯样板访问器，同时保持列名 ⇄ 属性名可机械对照（`map-underscore-to-camel-case=true`）。
 *
 * <p>三条与 DDL CHECK 相关的硬约束（写在这里提醒写路径）：
 * <ol>
 *   <li>`ck_ro_delivered`（`V3:80`）：`status=70` 时 `delivered_at`/`receiver_name`/`receiver_phone`/
 *       `paid_amount` **必须同时非空** → `DELIVER` 必须一条 UPDATE 写完，不能分两步；</li>
 *   <li>`ck_ro_warranty_end`（`V3:79`）：`status=70` 时 `warranty_end_at` 非空；</li>
 *   <li>`ck_ro_cancel`（`V3`）：`cancel_reason_code` ∈ 1~5 或 NULL。</li>
 * </ol>
 */
public class RepairOrder {

    public Long id;
    /** `WX{yyyyMMdd}{6位}`，`branch` 单一计数器发号，同事务读回（`C-13`）。 */
    public String orderNo;
    public Long customerId;
    public Long deviceId;
    /** 数据权限维度：取主体网点，客户端永不参与。 */
    public Long branchId;
    /** 10/20/30/40/50/60/70/80（`ck_ro_status`）。 */
    public Integer status;
    public String faultDesc;
    public Long currentDiagnosisRevisionId;
    public Long currentQuoteVersionId;
    public Long currentReportVersionId;
    /** 0 待判定 / 1 在保 / 2 超保 / 3 特批。 */
    public Integer warrantyStatus;
    public String warrantyRuleCode;
    public String warrantyBasis;
    public String warrantyDecidedBy;
    public LocalDateTime warrantyDecidedAt;
    /** 裁决前原值（`COALESCE` 语义：只写一次，绝不覆盖）。 */
    public Integer warrantyOriginalValue;
    public Integer warrantyMonths;
    public LocalDate warrantyEndAt;
    /** 0 无需 / 1 草稿 / 2 已发送 / 3 已确认 / 4 已拒绝 / 5 已作废。 */
    public Integer quoteStatus;
    public Integer nff;
    public String blockedReason;
    public LocalDateTime blockedSince;
    public String repairNote;
    /** 检测费（收款级 `DECIMAL(14,2)`；服务端常量，客户端不得提供）。 */
    public BigDecimal inspectionFee;
    public BigDecimal paidAmount;
    public String receiverName;
    public String receiverPhone;
    public Long signatureAttachmentId;
    public LocalDateTime deliveredAt;
    public Long relatedOrderId;
    public Long sourceCaseId;
    public Integer cancelReasonCode;
    /** 乐观锁版本：凡本表 UPDATE 一律 `WHERE id=? AND version=?` + `version+1`（`C-08`）。 */
    public Integer version;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
