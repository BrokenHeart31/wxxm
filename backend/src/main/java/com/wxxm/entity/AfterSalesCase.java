package com.wxxm.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * `after_sales_case` 映射（DDL `V7__after_sales.sql` §3.21；`T-P211`）。
 *
 * <p>**原单只读（`A-I1`）**：本实体只映射售后事件自身列，**没有** `repair_order` 的任何字段，
 * 从形状上排除"顺手改原单状态"的写法。
 *
 * <p>`activeCase` 是 STORED 生成列（`IF(status IN (1,2,3),1,NULL)`），由 `status` 派生，
 * **不参与 INSERT/UPDATE**，本类不映射它。
 */
public class AfterSalesCase {

    public Long id;
    /** `SH{yyyyMMdd}{6位}`，与工单/报告共用 `branch` 计数器（`C-13`）。 */
    public String caseNo;
    /** 原单 id（只读，`A-I1`）。 */
    public Long orderId;
    /** 1 返修 / 2 退款 / 3 投诉 / 4 质保争议。 */
    public Integer type;
    /** 1 待处理 / 2 处理中 / 3 待客户 / 4 已关闭 / 5 已拒绝。 */
    public Integer status;
    /** 开启原因（1~500，**不可改**：`REJECT` 的 reason 只记日志）。 */
    public String reason;
    /** 退款金额（`type=2` 必填；其余必须 NULL，`ck_asc_refund`）。 */
    public BigDecimal refundAmount;
    /** 退款审批（`REFUND` 的 `CLOSE` 必填，`approval_record(biz_type=3)`）。 */
    public Long approvalId;
    /** `REWORK` 的 `CLOSE` 派生出的新单 id。 */
    public Long newOrderId;
    /** 开启时间（应用赋值）。 */
    public LocalDateTime openedAt;
    /** 关闭时间（`CLOSE` 时写，`ck_asc_closed` 要求与 `closeNote` 同时非空）。 */
    public LocalDateTime closedAt;
    /** 关闭结论（`CLOSE` 必填）。 */
    public String closeNote;

    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
