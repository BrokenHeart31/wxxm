package com.wxxm.vo;

import java.util.List;

/**
 * `POST /api/orders/{id}/parts/consumptions` 响应（契约 `endpoints-quote-part §6 ⑩`）。
 *
 * @param orderId            工单 id
 * @param consumed           逐配件结果
 * @param allReservedSettled 台账聚合是否已无未结预留（供 `COMPLETE_REPAIR` 前置提示）
 */
public record PartConsumeResponse(long orderId,
                                  List<PartMovementLine> consumed,
                                  boolean allReservedSettled) {
}
