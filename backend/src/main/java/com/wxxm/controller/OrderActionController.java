package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.order.OrderActionService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 状态动作统一入口（`docs/api/endpoints-order.md §10`；**唯一**的状态迁移入口，`ADR-0031`）。
 *
 * <p>**刻意不加 `@PreAuthorize`**：契约要求的校验顺序是
 * 「幂等 → 404 → **终态 400** → **权限 403** → **边 400** → 409 → 业务前置 200」，
 * 而方法级鉴权发生在进入方法体之前，会把"终态先于权限"这条 `07 §3.3 A5` 的结论直接破坏
 * （无权限者打终态单会拿到 403 而不是 400/4102）。因此权限校验在
 * {@code OrderActionService} 的第 ④ 步显式进行（`principal.perms()` 来自令牌 claims）。
 *
 * <p>控制器本身仍然只做参数绑定 —— 所有 400 都由 `GlobalExceptionHandler` 产生。
 */
@RestController
@RequestMapping("/orders/{id}/actions")
public class OrderActionController {

    private final OrderActionService orderActionService;

    public OrderActionController(OrderActionService orderActionService) {
        this.orderActionService = orderActionService;
    }

    /**
     * 执行动作。
     *
     * @param id        工单 id
     * @param rawBody   原始请求体（`{action, expectedVersion, payload, requestId}`；幂等哈希基于原文）
     * @param idemKey   `Idempotency-Key`（必填，8~64）
     * @param principal 已认证主体
     * @return 统一响应 `{orderId,statusCode,statusLabel,version,allowedActions[],effects}`
     */
    @PostMapping
    public R<Object> act(@PathVariable("id") Long id,
                         @RequestBody(required = false) String rawBody,
                         @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                         @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(orderActionService.act(id, rawBody, idemKey, principal));
    }
}
