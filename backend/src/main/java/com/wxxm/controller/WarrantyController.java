package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.warranty.WarrantyService;
import com.wxxm.vo.WarrantyEvaluationVO;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 保修端点（`docs/api/endpoints-order.md` §8 / §9）。
 *
 * <p>两个端点的权限刻意不同：
 * <ul>
 *   <li>`warranty-evaluations` 只要 `order:read` —— 持 `order:read:self` 的客户**不得**调用（→ 403），
 *       否则会暴露内部规则码与判定依据（`§8 ③`）；</li>
 *   <li>`warranty-decisions` 要 `order:waiver` —— 技师 / 客服一律 403（`§9 ③`）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/orders/{id}")
public class WarrantyController {

    private final WarrantyService warrantyService;

    public WarrantyController(WarrantyService warrantyService) {
        this.warrantyService = warrantyService;
    }

    /**
     * 保修资格评估（只算不判、零写入，**不要求** `Idempotency-Key` / `requestId` / `expectedVersion`）。
     */
    @PostMapping("/warranty-evaluations")
    @PreAuthorize("hasAuthority('order:read')")
    public R<WarrantyEvaluationVO> evaluate(@PathVariable("id") Long id,
                                            @RequestBody(required = false) String rawBody,
                                            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(warrantyService.evaluate(id, rawBody, principal));
    }

    /**
     * 人工裁决 / 特批（写 `warranty_*` 六列 + 1 行 `event_type=6` 流水）。
     */
    @PostMapping("/warranty-decisions")
    @PreAuthorize("hasAuthority('order:waiver')")
    public R<Object> decide(@PathVariable("id") Long id,
                            @RequestBody(required = false) String rawBody,
                            @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(warrantyService.decide(id, rawBody, idemKey, principal));
    }
}
