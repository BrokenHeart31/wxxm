package com.wxxm.vo;

import java.math.BigDecimal;

/**
 * 工单维度某配件的**实际消耗**（`part_usage` + `part.name`/`unit` 投影）。
 *
 * <p>报告快照的"配件明细"（`07 §4.5 R-I2`）取**实际消耗**而不是报价里的计划件：
 * 报告是交付凭证，写的是"这台机器里装了什么"，不是"客户同意换什么"。
 * 计划件另有 `partsPlanned`（来自 `quote_item`），两者都进快照以便追溯差异。
 */
public class PartUsageRow {

    public Long partId;
    public String name;
    public String unit;
    public BigDecimal consumedQty;
}
