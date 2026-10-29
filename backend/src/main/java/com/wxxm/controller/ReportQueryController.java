package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.report.ReportService;
import com.wxxm.vo.ReportContentVO;
import com.wxxm.vo.ReportDetailVO;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * 报告的**读端点**（`docs/api/endpoints-qc-report.md §4` 元数据 + 快照、`§5` 正文渲染）。
 *
 * <p>权限是**二选一**：员工 `report:read`，或客户 `order:read:self`（且报告所属订单客户 = 令牌主体，
 * 且报告已签发 —— 草稿对客户 `404`，判定在 `ReportService#requireVisibleReport`）。
 *
 * <p>两个端点都**零写入**，且都先复算 `content_hash`，不一致 → `200` + `4102`（`data.expectedHash/actualHash`）。
 * `§5` 的正文不是 JSON：`Content-Type: text/html; charset=utf-8` +
 * `Content-Disposition: inline; filename="{reportNo}.html"` + `X-Report-Status`。
 */
@RestController
@RequestMapping("/reports/{id}")
public class ReportQueryController {

    /** 正文状态头（草稿渲染时标明 `DRAFT`，作废仍可下载标 `VOID`）。 */
    private static final String HEADER_REPORT_STATUS = "X-Report-Status";

    private final ReportService reportService;

    public ReportQueryController(ReportService reportService) {
        this.reportService = reportService;
    }

    /**
     * 报告元数据 + 快照（`§4`）：**只从 `snapshot_json` 读**，不实时聚合。
     *
     * @param id        报告版本 id
     * @param principal 已认证主体
     * @return `{reportId,reportNo,...,traces{...},snapshot{...}}`
     */
    @GetMapping
    @PreAuthorize("hasAuthority('report:read') or hasAuthority('order:read:self')")
    public R<ReportDetailVO> detail(@PathVariable("id") Long id,
                                    @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(reportService.detail(id, principal));
    }

    /**
     * 报告正文（`§5`）：由快照渲染 HTML，`inline` 下载。
     *
     * @param id        报告版本 id
     * @param principal 已认证主体
     * @return HTML 响应（失败时仍走统一 JSON 出口）
     */
    @GetMapping("/content")
    @PreAuthorize("hasAuthority('report:read') or hasAuthority('order:read:self')")
    public ResponseEntity<String> content(@PathVariable("id") Long id,
                                          @AuthenticationPrincipal AuthPrincipal principal) {
        ReportContentVO content = reportService.content(id, principal);
        HttpHeaders headers = new HttpHeaders();
        // 契约口径：首版只 HTML；Content-Type 固定，不接受 format 参数
        headers.setContentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8));
        headers.set(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + content.fileName() + "\"");
        headers.set(HEADER_REPORT_STATUS, content.statusLabel());
        return new ResponseEntity<>(content.html(), headers, org.springframework.http.HttpStatus.OK);
    }
}
