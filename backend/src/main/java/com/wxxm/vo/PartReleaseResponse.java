package com.wxxm.vo;

import java.util.List;

/**
 * `POST /api/orders/{id}/parts/releases` 响应（契约 `endpoints-quote-part §12 ⑩`）。
 *
 * @param orderId     工单 id
 * @param released    逐配件结果
 * @param outstanding 释放后本单仍未结的预留（台账聚合，`HAVING outstanding > 0`）
 */
public record PartReleaseResponse(long orderId,
                                  List<PartMovementLine> released,
                                  List<PartOutstandingLine> outstanding) {
}
