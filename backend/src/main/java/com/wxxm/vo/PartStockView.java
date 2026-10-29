package com.wxxm.vo;

import java.time.LocalDateTime;

/**
 * `GET /api/parts/{id}/stock` 的返回体（endpoints-quote-part §9 ⑩/⑭，字段名逐字对照契约）。
 *
 * <p>数量与金额一律**字符串 2 位小数**（与 {@link PartItem#refPrice()} 同口径）；
 * `available = qty_on_hand - qty_reserved` **由服务端计算**，客户端不得自算后回传。
 * `part_stock` 无行时 `qtyOnHand/qtyReserved/available = "0.00"`、`version = 0`、`stockInitialized = false`。
 *
 * @param partId           part.id
 * @param branchId         本次查询的网点 id
 * @param qtyOnHand        part_stock.qty_on_hand
 * @param qtyReserved      part_stock.qty_reserved
 * @param available        服务端计算的可用量
 * @param version          part_stock.version（乐观锁版本；无行时为 0）
 * @param stockInitialized 是否存在库存行（false 表示"未初始化"，不是"查询失败"）
 * @param updatedAt        part_stock.updated_at（无行时为 null）
 */
public record PartStockView(Long partId,
                            Long branchId,
                            String qtyOnHand,
                            String qtyReserved,
                            String available,
                            Integer version,
                            boolean stockInitialized,
                            LocalDateTime updatedAt) {
}
