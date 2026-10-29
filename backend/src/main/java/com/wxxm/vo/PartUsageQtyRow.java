package com.wxxm.vo;

import java.math.BigDecimal;

/** `part_usage` 的累计三列（mapper 投影，避免为读三列造完整实体）。 */
public class PartUsageQtyRow {

    public Long partId;
    public BigDecimal reservedQty;
    public BigDecimal consumedQty;
    public BigDecimal returnedQty;
    public BigDecimal unitPriceSnapshot;
}
