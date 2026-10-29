package com.wxxm.vo;

/**
 * 生成报告草稿的回执（`docs/api/endpoints-qc-report.md §2 ⑩`）。
 *
 * @param reportId      报告版本 id
 * @param reportNo      报告号（`WG{yyyyMMdd}{6位}`，每版一号）
 * @param versionNo     版本号
 * @param status        固定 `"DRAFT"`（字符串枚举，DB 存 1）
 * @param templateCode  `NORMAL` / `NFF`
 * @param contentHash   `SHA-256` 小写 hex
 * @param traces        三列追溯 id（NFF 单的 `quoteVersionId`/`qcCheckId` 为 null）
 */
public record ReportGeneratedVO(Long reportId,
                                String reportNo,
                                int versionNo,
                                String status,
                                String templateCode,
                                String contentHash,
                                Traces traces) {

    /**
     * 追溯三列（`R-I3`：报告的每一版都能指回它依据的诊断/报价/质检）。
     *
     * @param diagnosisRevisionId 诊断版本 id
     * @param quoteVersionId      已确认报价版本 id（NFF 单为 null）
     * @param qcCheckId           质检轮次 id（NFF 单为 null）
     */
    public record Traces(Long diagnosisRevisionId, Long quoteVersionId, Long qcCheckId) {
    }
}
