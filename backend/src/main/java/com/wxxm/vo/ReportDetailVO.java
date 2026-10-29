package com.wxxm.vo;

import tools.jackson.databind.JsonNode;

/**
 * 报告元数据 + 快照（`docs/api/endpoints-qc-report.md §4 ⑩`）。
 *
 * <p>**`snapshot` 只从 `report_version.snapshot_json` 反序列化**，绝不实时聚合——
 * 这是 `R-I4`（签发后修改业务数据不回溯报告）在读取路径上的唯一实现方式。
 *
 * @param reportId           报告版本 id
 * @param reportNo           报告号
 * @param orderId            工单 id
 * @param versionNo          版本号
 * @param status             1 草稿 / 2 已签发 / 3 已作废
 * @param statusLabel        `DRAFT` / `ISSUED` / `VOID`
 * @param templateCode       `NORMAL` / `NFF`
 * @param templateVersion    模板版本
 * @param contentHash        `SHA-256` 小写 hex（已复算校验通过）
 * @param traces             三列追溯 id
 * @param supersedesVersionId 被更正的前一版（可空）
 * @param generatedBy        生成人
 * @param generatedAt        生成时间
 * @param issuedBy           签发人（可空）
 * @param issuedAt           签发时间（可空）
 * @param voidReason         作废原因（可空）
 * @param snapshot           快照本体（`snapshot_json` 直接反序列化）
 */
public record ReportDetailVO(Long reportId,
                             String reportNo,
                             Long orderId,
                             int versionNo,
                             int status,
                             String statusLabel,
                             String templateCode,
                             String templateVersion,
                             String contentHash,
                             ReportGeneratedVO.Traces traces,
                             Long supersedesVersionId,
                             String generatedBy,
                             String generatedAt,
                             String issuedBy,
                             String issuedAt,
                             String voidReason,
                             JsonNode snapshot) {
}
