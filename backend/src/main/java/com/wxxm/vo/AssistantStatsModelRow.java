package com.wxxm.vo;

/** 按模型聚合行（`ADR-0074`）。 */
public class AssistantStatsModelRow {

    public String provider;
    public String model;
    public Long calls;
    public Long failedCalls;
    public Double avgElapsedMs;
    public Long promptTokens;
    public Long completionTokens;
    public Long estimatedCostMicros;
}
