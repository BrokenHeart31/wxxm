package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `report_version` 映射（DDL `V6__qc_report.sql` §3.20，**只插入 + DRAFT 可原地重建**）。
 *
 * <p>三条 DB 级硬约束（写路径必须满足）：
 * <ol>
 *   <li>`ck_rv_issued`：`status=2` 时 `issued_by` 与 `issued_at` **必须同时非空**；</li>
 *   <li>`ck_rv_void`：`status=3` 时 `void_reason` 非空；</li>
 *   <li>触发器 `trg_report_version_bu`（`09 §3.20`）：`OLD.status <> 1` 时 `snapshot_json`/`content_hash`
 *       等**内容列冻结**（含 `status=3` 也冻结 —— 否则"作废"会成为绕开不可变的后门）。
 *       因此"重建草稿"只能是**同一条 `status=1` 行的原地 UPDATE**。</li>
 * </ol>
 *
 * <p>`template_version` 是 `NOT NULL`（`V6:82`）：NORMAL / NFF 两种模板都必须给值，首版常量 `"1"`。
 */
public class ReportVersion {

    public Long id;
    /** `WG{yyyyMMdd}{6位}`，版本级唯一（`uk_rv_report_no`）。 */
    public String reportNo;
    public Long orderId;
    /** 版本号，1 起（`uk_rv_order_ver`）。 */
    public Integer versionNo;
    /** 1 DRAFT / 2 ISSUED / 3 VOID。 */
    public Integer status;
    /** 快照所依据的诊断版本（NFF 单也有；可空仅因历史脏数据）。 */
    public Long diagnosisRevisionId;
    /** 已确认报价版本；NFF 单必须 NULL。 */
    public Long quoteVersionId;
    /** 质检轮次；NFF 单必须 NULL。 */
    public Long qcCheckId;
    /** `NORMAL` / `NFF`（由 `repair_order.nff` 决定，客户端不得传）。 */
    public String templateCode;
    /** 模板版本，首版常量 `"1"`（**NOT NULL**）。 */
    public String templateVersion;
    /** 完整快照（`09 §1.7` 规范化 JSON；要素见 `07 §4.5 R-I2`）。 */
    public String snapshotJson;
    /** `SHA-256` 小写 hex（64 位，`CHAR(64) ascii_bin`）。 */
    public String contentHash;
    /** 被更正的前一版本。 */
    public Long supersedesVersionId;
    public String generatedBy;
    public LocalDateTime generatedAt;
    public String issuedBy;
    public LocalDateTime issuedAt;
    public String voidReason;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
