package com.wxxm.vo;

import java.time.LocalDate;
import java.util.List;

/**
 * 助手调用统计（`GET /assistant/admin/stats`，`ADR-0074`；P5 四轮补 P95 样本语义）。
 *
 * <p><b>只给管理员看聚合数字</b>：不含 prompt、不含客户数据、不含凭据；
 * 成本是"估算成本"（价格来自配置），不是账单。
 *
 * <p><b>P95 口径</b>：最近秩法（nearest-rank），取第 `ceil(0.95×n)` 个观测值。
 * 样本量 {@code p95SampleSize} 与 {@code p95Reliable} 必须一起看——
 * n 很小的时候 P95 没有统计意义，不能拿它当服务水平指标（见设计 36 §9）。
 */
public record AssistantStatsVO(LocalDate from, LocalDate to, long totalCalls, long modelCalls,
                               long cloudCalls, long successCalls, double successRate,
                               long avgElapsedMs, long p95ElapsedMs, long p95SampleSize,
                               boolean p95Reliable, long promptTokens,
                               long completionTokens, long estimatedCostMicros, String currency,
                               long localFailures, long fallbackCalls, long streamedCalls,
                               List<DailyRow> byDay, List<ModelRow> byModel,
                               BudgetView budget, ConfigView config) {

    /** 按日。 */
    public record DailyRow(LocalDate date, long calls, long cloudCalls, long failedCalls,
                           long avgElapsedMs, long estimatedCostMicros) {
    }

    /** 按模型。 */
    public record ModelRow(String provider, String model, long calls, long failedCalls,
                           long avgElapsedMs, long promptTokens, long completionTokens,
                           long estimatedCostMicros) {
    }

    /** 预算视图（管理页用；金额单位为 micros，1e-6 货币单位）。 */
    public record BudgetView(boolean allowed, String reason, String description, long dailyUsed,
                             long dailyLimit, long monthlyUsed, long monthlyLimit,
                             long dailyReserved, long monthlyReserved) {
    }

    /** 配置视图（**只读、无凭据**）：管理员能确认"现在到底允许什么"。 */
    public record ConfigView(String mode, List<String> allowedModes, boolean allowCloudFallback,
                             boolean cloudEnabled, boolean cloudConfigured, String cloudProviderId,
                             String cloudModel, String priceVersion, String priceCurrency,
                             boolean localStreaming, boolean cloudStreaming) {
    }
}
