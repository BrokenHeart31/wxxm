package com.wxxm.vo;

/**
 * `after_sales_case` 的库内投影行（`V7__after_sales.sql` §3.21）——本段只校验建单 `sourceCaseId` 前置。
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
    public java.math.BigDecimal refundAmount;
    public Long newOrderId;
    /** 事件创建人（审批的 `requested_by` 由此推导）。 */
    public String createdBy;
}
