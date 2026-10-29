package com.wxxm.vo;

/**
 * 配件台账端点的单行结果（预留 / 消耗 / 退回 / 释放共用）。
 *
 * <p>数量一律出网为 **2 位小数字符串**（与 `DECIMAL(12,2)` 列同口径，避免前端浮点尾差）。
 * `replayed=true` 表示该行命中了内层业务键（`biz_key`）的同参重放：库存**没有被再次扣减/增加**，
 * `txnId` 是第一次写入的那条流水（`api-spec §5.5` `C16`）。
 *
 * @param partId      配件 id
 * @param qty         本次数量（正数绝对值）
 * @param qtyOnHand   变更后在手量
 * @param qtyReserved 变更后预留量（退回/释放语义不同，见各端点契约）
 * @param available   `qtyOnHand - qtyReserved`（服务端算）
 * @param txnId       `part_stock_txn.id`
 * @param replayed    是否内层业务键重放
 */
public record PartMovementLine(long partId,
                               String qty,
                               String qtyOnHand,
                               String qtyReserved,
                               String available,
                               long txnId,
                               boolean replayed) {
}
