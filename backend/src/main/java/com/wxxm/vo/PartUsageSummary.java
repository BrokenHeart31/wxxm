package com.wxxm.vo;

/**
 * `part_usage` 的工单维度累计口径（**只读**汇总，不是库存事实来源）。
 *
 * <p>注意 `reservedQty` 是**累计预留**且不含释放（`V9-3` 已知缺口）：
 * 判断"是否还有未结预留"必须用 `part_stock_txn` 台账聚合，**不得**用本对象。
 *
 * @param partId      配件 id
 * @param reservedQty 累计预留
 * @param consumedQty 累计消耗
 * @param returnedQty 累计退回
 */
public record PartUsageSummary(long partId,
                               String reservedQty,
                               String consumedQty,
                               String returnedQty) {
}
