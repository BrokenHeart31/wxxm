package com.wxxm.vo;

import java.time.LocalDate;

/** 按日聚合行（`ADR-0074`）。 */
public class AssistantStatsDailyRow {

    public LocalDate statDate;
    public Long totalCalls;
    public Long cloudCalls;
    public Long failedCalls;
    public Double avgElapsedMs;
    public Long estimatedCostMicros;
}
