package com.wxxm.vo;

/**
 * 报告正文渲染结果（`docs/api/endpoints-qc-report.md §5`）。
 *
 * <p>`GET /reports/{id}/content` 的响应**不是 JSON**：`Content-Type: text/html; charset=utf-8` +
 * `Content-Disposition: inline; filename="{reportNo}.html"`，另加 `X-Report-Status` 头标明
 * `DRAFT`/`ISSUED`/`VOID`（草稿可渲染但加头，客户读草稿仍是 `404`）。
 *
 * @param html      完整 HTML 文档（**只用快照数据渲染**）
 * @param fileName  下载文件名（`reportNo + ".html"`）
 * @param status    1 草稿 / 2 已签发 / 3 已作废
 * @param statusLabel `DRAFT` / `ISSUED` / `VOID`
 */
public record ReportContentVO(String html, String fileName, int status, String statusLabel) {
}
