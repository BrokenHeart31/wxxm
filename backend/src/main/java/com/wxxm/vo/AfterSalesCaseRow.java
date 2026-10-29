package com.wxxm.vo;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * `after_sales_case` 的库内投影行（`V7__after_sales.sql` §3.21）。
 *
 * <p>用于两处**既有**调用方：`OrderService` 校验建单的 `sourceCaseId` 前置、`ApprovalService` 校验退款审批。
 * 新代码请直接用 `AfterSalesCase` 实体（`AfterSalesCaseMapper#findEntityById`），它含流转所需的全部列。
 */
public class AfterSalesCaseRow {

    public Long id;
    public String caseNo;
    /** 原单（只读，`A-I1`）。 */
    public Long orderId;
    /** 1 返修 / 2 退款 / 3 投诉 / 4 质保争议。 */
    public Integer type;
    /** 1 待处理 / 2 处理中 / 3 待客户 / 4 已关闭 / 5 已拒绝。 */
    public Integer status;
    public String reason;
    public BigDecimal refundAmount;
    /** 退款审批 id（`REFUND` 的 `CLOSE` 写）。 */
    public Long approvalId;
    /** `REWORK` 的 `CLOSE` 派生出的新单 id。 */
    public Long newOrderId;
    /** 开启时间。 */
    public LocalDateTime openedAt;
    /** 关闭时间（未终结为 null）。 */
    public LocalDateTime closedAt;
    /** 关闭结论。 */
    public String closeNote;
    /** 事件创建人（审批的 `requested_by` 由此推导）。 */
    public String createdBy;
}
