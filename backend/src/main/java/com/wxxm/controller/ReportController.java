package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.report.ReportService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 报告的**写端点**（`docs/api/endpoints-qc-report.md §2` 生成草稿、`§3` 签发）。
 *
 * <p>读端点（`§4` 元数据、`§5` 正文）在 {@link ReportQueryController}：它们挂在 `/reports/{id}` 下，
 * 与订单路径不同前缀，拆开可以避免一个控制器两套 `@RequestMapping` 造成的路由歧义。
 *
 * <p>两个端点都是**非迁移入口**（不改 `repair_order.status`），故状态不满足走 `HTTP 200 + 4101/4102`。
 */
@RestController
@RequestMapping("/orders/{id}/reports")
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    /**
     * 生成报告草稿（`§2`）：实时聚合 → 规范化快照 → `content_hash` → `status=1`。
     *
     * @param id        工单 id
     * @param rawBody   原始请求体（`{requestId, expectedVersion, templateCode?}`）
     * @param idemKey   `Idempotency-Key`（必填）
     * @param principal 已认证主体
     * @return `{reportId,reportNo,versionNo,status:"DRAFT",templateCode,contentHash,traces{...}}`
     */
    @PostMapping
    @PreAuthorize("hasAuthority('report:generate')")
    public R<Object> generate(@PathVariable("id") Long id,
                              @RequestBody(required = false) String rawBody,
                              @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                              @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(reportService.generate(id, rawBody, idemKey, principal));
    }

    /**
     * 签发报告（`§3`）：`1 DRAFT → 2 ISSUED`，之后内容永久冻结。
     *
     * @param id        工单 id
     * @param vid       报告版本 id
     * @param rawBody   原始请求体（**必须为空体**）
     * @param idemKey   `Idempotency-Key`（必填）
     * @param principal 已认证主体
     * @return `{reportId,reportNo,status:"ISSUED",issuedBy,issuedAt,contentHash}`
     */
    @PostMapping("/{vid}/issue")
    @PreAuthorize("hasAuthority('report:issue')")
    public R<Object> issue(@PathVariable("id") Long id,
                           @PathVariable("vid") Long vid,
                           @RequestBody(required = false) String rawBody,
                           @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                           @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(reportService.issue(id, vid, rawBody, idemKey, principal));
    }
}
