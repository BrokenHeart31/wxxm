package com.wxxm.vo;

import java.util.List;

/**
 * 建单响应（`endpoints-order.md §1 ⑩`）。
 *
 * <p>`allowedActions[]` **只允许动作码**（13 码闭集）；`PATCH` 不是 action，不得混入。
 * 建单后状态为 `10 RECEIVED`，因此 `allowedActions = [START_DIAGNOSIS, CANCEL_EARLY]`。
 *
 * @param orderId        新单 id
 * @param orderNo        业务单号 `WX{yyyyMMdd}{6位}`
 * @param status         状态字符串码（`RECEIVED`）
 * @param statusLabel    状态中文名
 * @param statusCode     状态落库码（`10`）
 * @param version        乐观锁版本（建单恒 `0`）
 * @param allowedActions 当前状态允许的动作码
 */
public record CreateOrderResponse(long orderId,
                                  String orderNo,
                                  String status,
                                  String statusLabel,
                                  int statusCode,
                                  int version,
                                  List<String> allowedActions) {
}
