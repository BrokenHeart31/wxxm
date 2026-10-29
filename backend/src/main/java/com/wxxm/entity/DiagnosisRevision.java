package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `diagnosis_revision` 映射（DDL `V4__diagnosis_quote.sql` §3.13，**只插入**）。
 *
 * <p>**已知边界（`C10`，必须如实记录）**：本表**没有 UPDATE 保护触发器**（`V4` 只给
 * `quote_version` / `quote_item` 建了三个触发器），"诊断不可变"**只由服务层保证**
 * ——不暴露 `PUT` / `PATCH` 端点。这比报价/报告弱一档：DBA 直连或误写 SQL 可原地改历史诊断，DB 不拦。
 */
public class DiagnosisRevision {

    public Long id;
    public Long orderId;
    /** 版本号，从 1 递增（`uk_dr_order_rev`）。 */
    public Integer revisionNo;
    /** 故障类型（实质性字段）。 */
    public String faultType;
    /** 1 可修 / 2 NFF / 3 不可修（实质性字段）。 */
    public Integer result;
    public String symptom;
    public String rootCause;
    /** 建议处置（实质性字段）。 */
    public String suggestedAction;
    /** 计划更换件 JSON（实质性字段，比对前先规范化）。 */
    public String partsPlanJson;
    /** 是否需要质检（`result=2` 时必须 0，`ck_dr_nff_qc`）。 */
    public Integer qcRequired;
    /** 是否实质变更（纯函数计算，**不由客户端传**）。 */
    public Integer materialChange;
    public String changeSummary;
    /** 上一版本 id。 */
    public Long supersedesId;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
