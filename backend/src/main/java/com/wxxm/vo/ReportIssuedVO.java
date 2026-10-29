package com.wxxm.vo;

/**
 * 签发报告的回执（`docs/api/endpoints-qc-report.md §3 ⑩`）。
 *
 * @param reportId    报告版本 id
 * @param reportNo    报告号
 * @param status      固定 `"ISSUED"`
 * @param issuedBy    签发人 username
 * @param issuedAt    签发时间（`yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`）
 * @param contentHash 内容哈希（签发不改内容，故与草稿期一致）
 */
public record ReportIssuedVO(Long reportId,
                             String reportNo,
                             String status,
                             String issuedBy,
                             String issuedAt,
                             String contentHash) {
}
