package com.wxxm.vo;

import java.math.BigDecimal;

/**
 * 某工单在某配件上的**未结预留**（台账聚合结果，`C-11`）。
 *
 * <p>`part_usage.reserved_qty` 是**累计值**，不含"释放"（`V9-3` 已知缺口），
 * 因此"未结预留"一律用 `part_stock_txn` 聚合算：
 * {@code SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END)}。
 * 拿 `reserved_qty` 当判据会把"已释放"当成"仍占用"，导致 `COMPLETE_REPAIR` 永久 `4103`。
 */
public class OutstandingPartRow {

    public Long partId;
    public BigDecimal outstanding;
}
