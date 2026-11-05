package com.wxxm.service.assistant;

import com.wxxm.config.AssistantProperties;
import com.wxxm.mapper.ModelCallLogMapper;
import com.wxxm.service.model.AssistantProviderRegistry;
import com.wxxm.service.model.LlmProvider;
import com.wxxm.service.model.ModelRouter;
import com.wxxm.service.model.RoutingMode;
import com.wxxm.vo.AssistantStatsDailyRow;
import com.wxxm.vo.AssistantStatsModelRow;
import com.wxxm.vo.AssistantStatsSummaryRow;
import com.wxxm.vo.AssistantStatsVO;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 助手调用统计（`GET /assistant/admin/stats`，`ADR-0074`）。
 *
 * <p><b>能给管理员什么</b>：调用量（本地/云端）、成功率、平均与 P95 延迟、token 用量、
 * 估算成本、本地失败次数、降级次数、按日/按模型汇总。
 *
 * <p><b>不能给什么</b>：prompt 正文、客户信息、凭据、检索候选内容——统计只需要数字。
 *
 * <p><b>成本口径</b>：`estimated_cost_micros` 是"按配置价格估算"，不是账单；
 * 多币种不混加（同一部署只用一种币种，取 `MAX(cost_currency)`，详见 ADR-0074）。
 */
@Service
public class AssistantStatsService {

    private static final int MAX_RANGE_DAYS = 90;

    private final ModelCallLogMapper callLogMapper;
    private final CloudBudgetService budgetService;
    private final AssistantProperties properties;
    private final AssistantProviderRegistry registry;
    private final ModelRouter router;

    public AssistantStatsService(ModelCallLogMapper callLogMapper, CloudBudgetService budgetService,
                                 AssistantProperties properties, AssistantProviderRegistry registry,
                                 ModelRouter router) {
        this.callLogMapper = callLogMapper;
        this.budgetService = budgetService;
        this.properties = properties;
        this.registry = registry;
        this.router = router;
    }

    /**
     * 统计区间。
     *
     * @param from 起始日（含；null = 6 天前）
     * @param to   结束日（含；null = 今天）
     * @return 统计
     */
    public AssistantStatsVO stats(LocalDate from, LocalDate to) {
        LocalDate end = to == null ? LocalDate.now() : to;
        LocalDate start = from == null ? end.minusDays(6) : from;
        if (start.isAfter(end)) {
            throw new com.wxxm.common.exception.BadRequestException("from 不能晚于 to");
        }
        long days = ChronoUnit.DAYS.between(start, end) + 1;
        if (days > MAX_RANGE_DAYS) {
            throw new com.wxxm.common.exception.BadRequestException("统计区间不能超过 " + MAX_RANGE_DAYS + " 天");
        }
        var fromTime = start.atStartOfDay();
        var toTime = end.plusDays(1).atStartOfDay();

        AssistantStatsSummaryRow summary = callLogMapper.summary(fromTime, toTime);
        Long p95 = callLogMapper.p95ElapsedMs(fromTime, toTime);
        List<AssistantStatsDailyRow> dayRows = callLogMapper.byDay(fromTime, toTime);
        List<AssistantStatsModelRow> modelRows = callLogMapper.byModel(fromTime, toTime);

        long total = value(summary == null ? null : summary.totalCalls);
        long success = value(summary == null ? null : summary.successCalls);
        double successRate = total == 0 ? 0d : round4((double) success / total);

        List<AssistantStatsVO.DailyRow> byDay = new ArrayList<>(dayRows.size());
        for (AssistantStatsDailyRow row : dayRows) {
            byDay.add(new AssistantStatsVO.DailyRow(row.statDate, value(row.totalCalls), value(row.cloudCalls),
                    value(row.failedCalls), Math.round(row.avgElapsedMs == null ? 0 : row.avgElapsedMs),
                    value(row.estimatedCostMicros)));
        }
        List<AssistantStatsVO.ModelRow> byModel = new ArrayList<>(modelRows.size());
        for (AssistantStatsModelRow row : modelRows) {
            byModel.add(new AssistantStatsVO.ModelRow(row.provider, row.model, value(row.calls),
                    value(row.failedCalls), Math.round(row.avgElapsedMs == null ? 0 : row.avgElapsedMs),
                    value(row.promptTokens), value(row.completionTokens), value(row.estimatedCostMicros)));
        }

        CloudBudgetService.Status budget = budgetService.status();
        AssistantProperties.Cloud cloud = properties.getProvider().getCloud();
        LlmProvider local = registry.local();
        LlmProvider cloudProvider = registry.cloud();
        List<String> allowedModes = new ArrayList<>(router.allowedModes().stream().map(RoutingMode::name).toList());
        AssistantStatsVO.ConfigView config = new AssistantStatsVO.ConfigView(
                router.defaultMode().name(), allowedModes, properties.getRouting().isAllowCloudFallback(),
                cloud.isEnabled(), registry.cloudReady(), cloudProvider == null ? null : cloudProvider.providerId(),
                cloudProvider == null ? null : cloudProvider.modelId(),
                cloud.getPrice().getVersion(), cloud.getPrice().getCurrency(),
                local.capabilities().streaming(), cloudProvider != null && cloudProvider.capabilities().streaming());

        return new AssistantStatsVO(start, end, total,
                value(summary == null ? null : summary.modelCalls),
                value(summary == null ? null : summary.cloudCalls),
                success, successRate,
                Math.round(summary == null || summary.avgElapsedMs == null ? 0 : summary.avgElapsedMs),
                p95 == null ? 0L : p95,
                total,
                total >= properties.getLimits().getP95MinSample(),
                value(summary == null ? null : summary.promptTokens),
                value(summary == null ? null : summary.completionTokens),
                value(summary == null ? null : summary.estimatedCostMicros),
                summary == null ? null : summary.costCurrency,
                value(summary == null ? null : summary.localFailures),
                value(summary == null ? null : summary.fallbackCalls),
                value(summary == null ? null : summary.streamedCalls),
                byDay, byModel,
                new AssistantStatsVO.BudgetView(budget.allowed(), budget.reason(), budget.describe(),
                        budget.dailyUsed(), budget.dailyLimit(), budget.monthlyUsed(), budget.monthlyLimit(),
                        budget.dailyReserved(), budget.monthlyReserved()),
                config);
    }

    private static long value(Long value) {
        return value == null ? 0L : value;
    }

    private static double round4(double value) {
        return Math.round(value * 10_000d) / 10_000d;
    }
}
