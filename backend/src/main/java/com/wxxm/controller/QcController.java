package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.qc.QcService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 质检端点（`docs/api/endpoints-qc-report.md §1`）。
 *
 * <p>权限码 `qc:inspect`（`QC`/`MGR`/`ADMIN`，`V9` 角色矩阵）。这里是**非迁移入口**（不改
 * `repair_order.status`），因此状态不满足仍走 `HTTP 200 + 4101/4102`（`ADR-0052` 只收窄 `/actions`），
 * 权限在这里用 `@PreAuthorize` 拦截成真实 403。
 */
@RestController
@RequestMapping("/orders/{id}/qc")
public class QcController {

    private final QcService qcService;

    public QcController(QcService qcService) {
        this.qcService = qcService;
    }

    /**
     * 提交质检轮次。
     *
     * @param id        工单 id
     * @param rawBody   原始请求体（`{items[], remark?, attachmentIds?[], requestId}`）
     * @param idemKey   `Idempotency-Key`（必填）
     * @param principal 已认证主体（`inspector` 取自它）
     * @return `{qcCheckId,roundNo,result,resultLabel,failedItems[],pendingItems[]}`
     */
    @PostMapping
    @PreAuthorize("hasAuthority('qc:inspect')")
    public R<Object> submit(@PathVariable("id") Long id,
                            @RequestBody(required = false) String rawBody,
                            @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(qcService.submit(id, rawBody, idemKey, principal));
    }
}
