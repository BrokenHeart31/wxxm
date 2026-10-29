package com.wxxm.vo;

import java.util.List;

/**
 * `POST /api/orders/{id}/parts/returns` 响应（契约 `endpoints-quote-part §7 ⑩`）。
 *
 * @param orderId   工单 id
 * @param returned  逐配件结果
 * @param partUsage 变更后的累计汇总（与本次 items 同序）
 */
public record PartReturnResponse(long orderId,
                                 List<PartMovementLine> returned,
                                 List<PartUsageSummary> partUsage) {
}
