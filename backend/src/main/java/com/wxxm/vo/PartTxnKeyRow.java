package com.wxxm.vo;

import java.math.BigDecimal;

/**
 * 按 `biz_key` 回读到的库存流水关键列（`uk_pst_biz_key` 冲突时判"同参"还是"异参"用）。
 *
 * <p>只取比较所需的列：`txn_type` 恒为 3（RELEASE），其余五列用于与本次写入意图逐项比对。
 */
public class PartTxnKeyRow {

    public Long id;
    public Long partId;
    public Long branchId;
    public Long orderId;
    public Integer txnType;
    public BigDecimal qty;
    public Integer reasonCode;
}
