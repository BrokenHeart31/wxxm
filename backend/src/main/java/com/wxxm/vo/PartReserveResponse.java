package com.wxxm.vo;

import java.util.List;

/**
 * `POST /api/orders/{id}/parts/reservations` 响应（契约 `endpoints-quote-part §5 ⑩`）。
 *
 * <p>契约的 `partUsageVersion` 在 `part_usage` 表**没有对应列**（该表无 version），
 * 因此改为下发可用的累计汇总 `partUsage`，并把该字段差异记录在
 * `docs/design/12-p2-contract-deltas.md`；不伪造一个恒为 0 的假版本号。
 *
 * @param orderId   工单 id
 * @param reserved  逐配件结果
 * @param partUsage `part_usage` 累计汇总（与本次 items 同序）
 */
public record PartReserveResponse(long orderId,
                                  List<PartMovementLine> reserved,
                                  List<PartUsageSummary> partUsage) {
}
