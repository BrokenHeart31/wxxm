package com.wxxm.vo;

import java.util.List;

/**
 * `PATCH /api/orders/{id}` 的响应（`endpoints-order.md §5 ⑩`）。
 *
 * @param orderId       工单 id
 * @param version       更新后的版本号
 * @param changedFields 实际变更的字段名列表（每个字段对应 **1 行** `event_type=6` 流水）
 */
public record PatchOrderResponse(long orderId, int version, List<String> changedFields) {
}
