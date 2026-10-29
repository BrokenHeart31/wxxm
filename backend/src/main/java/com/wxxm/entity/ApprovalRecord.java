package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `approval_record` 映射（DDL `V7__after_sales.sql` §3.22，**只追加**）。
 *
 * <p>**已知边界（`V9-1`，必须如实记录）**：本表**无唯一键**。"同一 `(bizType, bizId)` 只允许一条通过"
 * **仅由服务层保证**（`approvals` 端点先查后插），DB 不拦重复 —— 并发两个审批人同时通过时理论上可能落两行。
 * 不要在任何文档 / 注释里声称"已由数据库约束"。
 */
public class ApprovalRecord {

    public Long id;
    /** 1 NFF / 2 折扣 / 3 退款 / 4 特批（本段只开放 1~4）。 */
    public Integer bizType;
    /** 关联业务对象 id（`biz_type=1/4` → `repair_order.id`；`2` → `quote_version.id`；`3` → `after_sales_case.id`）。 */
    public Long bizId;
    public String requestedBy;
    /** 审批人（≠ 申请人，服务层校验）。 */
    public String approver;
    /** 1 通过 / 2 驳回。 */
    public Integer decision;
    public String comment;
    public LocalDateTime approvedAt;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
