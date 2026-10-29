package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.part.PartMovementService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 配件台账端点（`docs/api/endpoints-quote-part.md §5~§7、§12`）。
 *
 * <p>权限码与契约逐条对应：预留/释放 `part:issue`、消耗 `part:consume`、退回 `part:return`。
 * 控制层只做绑定，**不构造 400**、**不读请求体里的 branchId/operator**（`AGENTS §6.1`）。
 *
 * <p>与 {@link PartController}（`/parts` 主数据与余额查询）分开：两者路径前缀不同，
 * 避免一个控制器同时承担"读主数据"与"写库存流水"两类职责。
 */
@RestController
@RequestMapping("/orders/{id}/parts")
public class PartStockController {

    private final PartMovementService partMovementService;

    public PartStockController(PartMovementService partMovementService) {
        this.partMovementService = partMovementService;
    }

    /** 预留配件（`§5`，`scope=part:reserve`）。 */
    @PostMapping("/reservations")
    @PreAuthorize("hasAuthority('part:issue')")
    public R<Object> reserve(@PathVariable("id") Long id,
                             @RequestBody(required = false) String rawBody,
                             @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                             @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(partMovementService.reserve(id, rawBody, idemKey, principal));
    }

    /** 消耗配件（`§6`，`scope=part:consume`）。 */
    @PostMapping("/consumptions")
    @PreAuthorize("hasAuthority('part:consume')")
    public R<Object> consume(@PathVariable("id") Long id,
                             @RequestBody(required = false) String rawBody,
                             @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                             @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(partMovementService.consume(id, rawBody, idemKey, principal));
    }

    /** 退回未用件（`§7`，`scope=part:return`）。 */
    @PostMapping("/returns")
    @PreAuthorize("hasAuthority('part:return')")
    public R<Object> returns(@PathVariable("id") Long id,
                             @RequestBody(required = false) String rawBody,
                             @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                             @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(partMovementService.returnStock(id, rawBody, idemKey, principal));
    }

    /** 释放预留（`§12`，`scope=part:release`）：只减 `qty_reserved`，不碰 `qty_on_hand`。 */
    @PostMapping("/releases")
    @PreAuthorize("hasAuthority('part:issue')")
    public R<Object> release(@PathVariable("id") Long id,
                             @RequestBody(required = false) String rawBody,
                             @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                             @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(partMovementService.release(id, rawBody, idemKey, principal));
    }
}
