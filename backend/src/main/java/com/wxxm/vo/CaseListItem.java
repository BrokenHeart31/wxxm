package com.wxxm.vo;

import java.time.LocalDateTime;

/**
 * `GET /api/after-sales-cases` 的**库内投影**行（`T-P211`；契约 §8 ⑩）。
 *
 * <p>只做数据库 → Java 的搬运，**不出网**：出网形态是 {@link CaseView}（`type`/`status` 转字符串码、
 * `activeFlag` 转 `isActive`、时间转 ISO 串）。分两层是为了让 SQL 别名与对外契约解耦。
 */
public class CaseListItem {

    public Long caseId;
    public String caseNo;
    public Long orderId;
    public Integer type;
    public Integer status;
    public String reason;
    public java.math.BigDecimal refundAmount;
    public LocalDateTime openedAt;
    public LocalDateTime closedAt;
    public Long newOrderId;
    public String createdBy;
    public Long refundApprovalId;
    public Integer refundApprovalDecision;
    /** STORED 生成列 `active_case`：活跃为 `1`，终态为 `null`。 */
    public Integer activeFlag;
}
