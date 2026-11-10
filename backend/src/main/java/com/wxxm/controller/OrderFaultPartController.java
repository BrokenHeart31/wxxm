package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.order.OrderFaultPartService;
import com.wxxm.vo.FaultPartVO;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 工单故障部件端点（`ROUND-2` / 2.1）。
 *
 * <p>把 3D 结构部件变成业务数据：标记之后，诊断、质检、交付与售后都能读到同一份部件清单。
 * 权限在服务层统一判定（读 = 工单读；写 = 诊断录入 + 工单写）。
 */
@RestController
@RequestMapping("/orders/{orderId}/fault-parts")
public class OrderFaultPartController {

    private final OrderFaultPartService service;

    public OrderFaultPartController(OrderFaultPartService service) {
        this.service = service;
    }

    /** 本单故障部件清单。 */
    @GetMapping
    @PreAuthorize("hasAuthority('order:read')")
    public R<List<FaultPartVO>> list(@PathVariable("orderId") Long orderId,
                                     @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(service.list(orderId, principal));
    }

    /** 标记一个故障部件（幂等）。 */
    @PostMapping
    @PreAuthorize("hasAuthority('diagnosis:write')")
    public R<List<FaultPartVO>> mark(@PathVariable("orderId") Long orderId,
                                     @RequestBody(required = false) MarkRequest body,
                                     @AuthenticationPrincipal AuthPrincipal principal) {
        if (body == null) {
            throw new BadRequestException("请求体不能为空");
        }
        return R.ok(service.mark(orderId, body.partId(), body.partName(), body.deviceKind(),
                body.note(), principal));
    }

    /** 取消标记（幂等）。 */
    @DeleteMapping("/{partId}")
    @PreAuthorize("hasAuthority('diagnosis:write')")
    public R<List<FaultPartVO>> unmark(@PathVariable("orderId") Long orderId,
                                       @PathVariable("partId") String partId,
                                       @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(service.unmark(orderId, partId, principal));
    }

    /**
     * 标记请求。
     *
     * @param partId     结构部件标识（稳定 ID）
     * @param partName   部件名（前端目录快照）
     * @param deviceKind 设备形态
     * @param note       补充说明（可空）
     */
    public record MarkRequest(String partId, String partName, String deviceKind, String note) {
    }
}
