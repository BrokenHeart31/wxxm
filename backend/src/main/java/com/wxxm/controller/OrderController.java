package com.wxxm.controller;

import com.wxxm.common.QueryParams;
import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.order.OrderService;
import com.wxxm.vo.CreateOrderResponse;
import com.wxxm.vo.OrderDetailVO;
import com.wxxm.vo.OrderListItem;
import com.wxxm.vo.PageResult;
import com.wxxm.vo.PatchOrderResponse;
import com.wxxm.vo.TimelineItem;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
 * 工单端点（`docs/api/endpoints-order.md` §1~§5；路径前缀由 `server.servlet.context-path=/api` 提供）。
 *
 * <p>**控制器只做参数绑定 + 调 service**（`AGENTS §6.1`）。三条红线：
 * <ol>
 *   <li>**不自行构造 400 响应**（不出现 `ResponseEntity` 的 badRequest 调用、也不用 400 状态常量）——
 *       400 只由 `GlobalExceptionHandler` 产生（`11-p2-core-loop-arch.md §5.5` 禁令 1）；</li>
 *   <li>`branch_id` 只从令牌主体推导，**永不读请求体 / Header**；</li>
 *   <li>请求体以**原始字符串**接收：幂等 `request_hash` 必须基于原文（`api-spec §5.3`），
 *       禁止用"重序列化后的对象"算哈希。</li>
 * </ol>
 */
@RestController
@RequestMapping("/orders")
public class OrderController {

    /** `GET /orders` 允许的查询参数（其余一律 400：`sort`/`orderBy`/`includeItems`… 都不接受）。 */
    private static final Set<String> LIST_ALLOWED = Set.of("current", "size", "status", "customerId",
            "deviceSn", "orderNo", "createdFrom", "createdTo", "branchId");
    /** `GET /orders/{id}/timeline` 允许的查询参数。 */
    private static final Set<String> TIMELINE_ALLOWED = Set.of("current", "size", "eventType", "action");

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /**
     * 建单（`§1`）。
     *
     * @param rawBody   原始请求体
     * @param idemKey   `Idempotency-Key`（必填，8~64）
     * @param principal 已认证主体
     */
    @PostMapping
    @PreAuthorize("hasAuthority('order:create')")
    public R<Object> create(@RequestBody(required = false) String rawBody,
                            @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(orderService.create(rawBody, idemKey, principal));
    }

    /**
     * 工单列表（`§2`）。`sort` / `order` / `orderBy` 传入 → 400（排序固定，`§2 ④`）。
     */
    @GetMapping
    @PreAuthorize("hasAuthority('order:read') or hasAuthority('order:read:self')")
    public R<PageResult<OrderListItem>> list(
            @RequestParam(name = "current", defaultValue = "1") long current,
            @RequestParam(name = "size", defaultValue = "20") long size,
            @RequestParam(name = "status", required = false) List<String> status,
            @RequestParam(name = "customerId", required = false) Long customerId,
            @RequestParam(name = "deviceSn", required = false) String deviceSn,
            @RequestParam(name = "orderNo", required = false) String orderNo,
            @RequestParam(name = "createdFrom", required = false) String createdFrom,
            @RequestParam(name = "createdTo", required = false) String createdTo,
            @RequestParam(name = "branchId", required = false) Long branchId,
            @RequestParam Map<String, String> params,
            @AuthenticationPrincipal AuthPrincipal principal) {
        // 排序固定 created_at DESC, id DESC（api-spec §1），任何排序类参数一律 400
        QueryParams.rejectUnknown(params, LIST_ALLOWED, "GET /orders");
        return R.ok(orderService.list(current, size, status, customerId, deviceSn, orderNo,
                createdFrom, createdTo, branchId, principal));
    }

    /**
     * 工单聚合详情（`§3`）。客户访问他人工单 → 404（不泄露存在性）。
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('order:read') or hasAuthority('order:read:self')")
    public R<OrderDetailVO> detail(@PathVariable("id") Long id,
                                   @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(orderService.detail(id, principal));
    }

    /**
     * 状态流水（`§4`）：排序固定 `operated_at ASC, id ASC`，`sort` 参数同样拒绝。
     */
    @GetMapping("/{id}/timeline")
    @PreAuthorize("hasAuthority('order:read') or hasAuthority('order:read:self')")
    public R<PageResult<TimelineItem>> timeline(
            @PathVariable("id") Long id,
            @RequestParam(name = "current", defaultValue = "1") long current,
            @RequestParam(name = "size", defaultValue = "20") long size,
            @RequestParam(name = "eventType", required = false) List<String> eventType,
            @RequestParam(name = "action", required = false) String action,
            @RequestParam Map<String, String> params,
            @AuthenticationPrincipal AuthPrincipal principal) {
        QueryParams.rejectUnknown(params, TIMELINE_ALLOWED, "GET /orders/{id}/timeline");
        return R.ok(orderService.timeline(id, current, size, eventType, action, principal));
    }

    /**
     * 改基础信息（`§5`）：N 个字段 → N 行 `event_type=6` 流水；`expectedVersion` 必填。
     */
    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('order:update')")
    public R<PatchOrderResponse> patch(@PathVariable("id") Long id,
                                       @RequestBody(required = false) String rawBody,
                                       @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(orderService.patch(id, rawBody, principal));
    }
}
