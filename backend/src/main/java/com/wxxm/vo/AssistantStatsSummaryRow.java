package com.wxxm.vo;

/**
 * 调用统计汇总行（`model_call_log` 聚合；`ADR-0074`）。
 *
 * <p>用 public 字段 + MyBatis 自动映射（项目既有 row 类同款），避免为一条 SQL 写构造器映射。
 */
public class AssistantStatsSummaryRow {

    public Long totalCalls;
    public Long modelCalls;
    public Long cloudCalls;
    public Long successCalls;
    public Long fallbackCalls;
    public Long streamedCalls;
    public Long localFailures;
    public Double avgElapsedMs;
    public Long promptTokens;
    public Long completionTokens;
    public Long estimatedCostMicros;
    public String costCurrency;
}
