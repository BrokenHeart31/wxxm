package com.wxxm.controller;

import com.wxxm.common.QueryParams;
import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.aftersales.AfterSalesCaseService;
import com.wxxm.vo.CaseView;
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

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 售后事件端点（`docs/api/endpoints-qc-report.md §6~§8`；`T-P211`）。
 *
 * <p>三条红线（与 {@link OrderController} 同一条纪律）：
 * <ol>
 *   <li>**不自行构造 400**：参数错误一律由 `GlobalExceptionHandler` 产生；</li>
 *   <li>**不写原单**：本控制器没有任何"改工单"的入口，售后事件的流转**只动 `after_sales_case`**（`A-I1`）；</li>
 *   <li>**请求体以原始字符串接收**：幂等 `request_hash` 必须基于原文（`api-spec §5.3`）。</li>
 * </ol>
 *
 * <p>权限：创建 `after_sales:create`、流转 `after_sales:handle`、查询 `after_sales:read`。
 * 这些是**第一道闸门**；`REFUND` 的 `finance:refund` 与 `REWORK` 的 `order:create` 依赖请求体内容，
 * 由 service 判定后抛真实 `403`（`@PreAuthorize` 无法读 body）。
 */
@RestController
@RequestMapping("/after-sales-cases")
public class AfterSalesCaseController {

    /** `GET /after-sales-cases` 允许的查询参数（`sort` 等一律 400，契约 §8 ④）。 */
    private static final Set<String> LIST_ALLOWED = Set.of("current", "size", "orderId", "type", "status", "caseNo");

    private final AfterSalesCaseService caseService;

    public AfterSalesCaseController(AfterSalesCaseService caseService) {
        this.caseService = caseService;
    }

    /**
     * 创建售后事件（`§6`）。
     *
     * @param rawBody   原始请求体（`{orderId,type,reason,refundAmount?,attachmentIds?[],requestId}`）
     * @param idemKey   `Idempotency-Key`（必填）
     * @param principal 已认证主体
     * @return `{caseId,caseNo,orderId,type,status,refundAmount?,openedAt}`
     */
    @PostMapping
    @PreAuthorize("hasAuthority('after_sales:create')")
    public R<Object> create(@RequestBody(required = false) String rawBody,
                            @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(caseService.create(rawBody, idemKey, principal));
    }

    /**
     * 售后事件流转（`§7`）：`START / WAIT / RESUME / CLOSE / REJECT`。
     *
     * @param id        事件 id
     * @param rawBody   原始请求体（`{action,reason?,closeNote?,approvalId?,requestId}`）
     * @param idemKey   `Idempotency-Key`（必填）
     * @param principal 已认证主体
     * @return `{caseId,status,statusLabel,closedAt?,newOrderId?,approvalId?,allowedActions[]}`
     */
    @PostMapping("/{id}/actions")
    @PreAuthorize("hasAuthority('after_sales:handle')")
    public R<Object> act(@PathVariable("id") Long id,
                         @RequestBody(required = false) String rawBody,
                         @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                         @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(caseService.act(id, rawBody, idemKey, principal));
    }

    /**
     * 售后事件列表（`§8`）。数据范围按**原单网点**收敛（`CS` 本网点、`FIN` 全网点只读）。
     */
    @GetMapping
    @PreAuthorize("hasAuthority('after_sales:read')")
    public R<PageResult<CaseView>> list(
            @RequestParam(name = "current", defaultValue = "1") long current,
            @RequestParam(name = "size", defaultValue = "20") long size,
            @RequestParam(name = "orderId", required = false) Long orderId,
            @RequestParam(name = "type", required = false) List<String> type,
            @RequestParam(name = "status", required = false) List<String> status,
            @RequestParam(name = "caseNo", required = false) String caseNo,
            @RequestParam Map<String, String> params,
            @AuthenticationPrincipal AuthPrincipal principal) {
        QueryParams.rejectUnknown(params, LIST_ALLOWED, "GET /after-sales-cases");
        return R.ok(caseService.list(current, size, orderId, type, status, caseNo, principal));
    }

    /**
     * 按原单查售后事件（工单详情页用，非契约端点，返回与列表项同形）。
     *
     * <p>单独提供是因为详情页要"一次拿到本单全部事件"，而列表端点需要分页参数；
     * 走列表端点也能做到（`orderId` + `size=100`），但前端会多一次分页语义的猜测。
     * 本端点**只读、复用同一数据范围判定**，不新增写能力。
     */
    @GetMapping("/by-order/{orderId}")
    @PreAuthorize("hasAuthority('after_sales:read')")
    public R<List<CaseView>> listByOrder(@PathVariable("orderId") Long orderId,
                                         @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(caseService.listByOrder(orderId, principal));
    }
}
