package com.wxxm.controller;

import com.wxxm.common.QueryParams;
import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.diagnosis.DiagnosisService;
import com.wxxm.vo.DiagnosisItem;
import com.wxxm.vo.PageResult;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Set;

/**
 * 诊断端点（`docs/api/endpoints-order.md` §6 / §7）。
 *
 * <p>**没有 `PUT` / `PATCH`**（`C10`：诊断不可变，契约层不留后门）。命中 `PUT` 会得到
 * `405`/`404`，这正是 `shouldRejectPutOnDiagnosis` 要钉的事实。
 */
@RestController
@RequestMapping("/orders/{id}/diagnoses")
public class DiagnosisController {

    /** `GET /orders/{id}/diagnoses` 允许的查询参数。 */
    private static final Set<String> LIST_ALLOWED = Set.of("current", "size");

    private final DiagnosisService diagnosisService;

    public DiagnosisController(DiagnosisService diagnosisService) {
        this.diagnosisService = diagnosisService;
    }

    /**
     * 追加诊断版本（`§6`）。
     *
     * @param id        工单 id
     * @param rawBody   原始请求体（幂等哈希基于原文）
     * @param idemKey   `Idempotency-Key`（必填）
     * @param principal 已认证主体
     */
    @PostMapping
    @PreAuthorize("hasAuthority('diagnosis:write')")
    public R<Object> create(@PathVariable("id") Long id,
                            @RequestBody(required = false) String rawBody,
                            @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(diagnosisService.create(id, rawBody, idemKey, principal));
    }

    /**
     * 诊断版本列表（`§7`）。
     */
    @GetMapping
    @PreAuthorize("hasAuthority('order:read') or hasAuthority('order:read:self')")
    public R<PageResult<DiagnosisItem>> list(
            @PathVariable("id") Long id,
            @RequestParam(name = "current", defaultValue = "1") long current,
            @RequestParam(name = "size", defaultValue = "20") long size,
            @RequestParam Map<String, String> params,
            @AuthenticationPrincipal AuthPrincipal principal) {
        QueryParams.rejectUnknown(params, LIST_ALLOWED, "GET /orders/{id}/diagnoses");
        return R.ok(diagnosisService.list(id, current, size, principal));
    }
}
