package com.wxxm.service.assistant;

import com.wxxm.config.AssistantProperties;
import com.wxxm.mapper.ModelCallLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 云端预算闸门（`T-P502` / `ADR-0074`）。
 *
 * <p><b>口径</b>：已花费 = `model_call_log.estimated_cost_micros` 的日/月累计；
 * 只有云端调用会写这个字段（本地写 NULL），因此不需要再按 provider 名称猜。
 *
 * <p><b>三条纪律</b>：
 * <ol>
 *   <li>限额 `0` = **不允许云端花费**（默认值，安全）；负数 = 不限额；</li>
 *   <li>查询失败 **fail-closed**（判定为不允许），不允许"查不到就当没花钱"；</li>
 *   <li>预算只拦"新发起的云端调用"，不改写历史记录——已花的钱不会因为改配置消失。</li>
 * </ol>
 */
@Component
public class CloudBudgetService {

    private static final Logger log = LoggerFactory.getLogger(CloudBudgetService.class);

    private final ModelCallLogMapper callLogMapper;
    private final AssistantProperties.Limits limits;

    public CloudBudgetService(ModelCallLogMapper callLogMapper, AssistantProperties properties) {
        this.callLogMapper = callLogMapper;
        this.limits = properties.getLimits();
    }

    /**
     * 当前预算状态。
     *
     * @return 是否允许新的云端调用 + 日/月使用量（用于管理页与路由决策）
     */
    public Status status() {
        long dailyLimit = limits.getDailyCloudBudgetMicros();
        long monthlyLimit = limits.getMonthlyCloudBudgetMicros();
        long dailyUsed;
        long monthlyUsed;
        try {
            dailyUsed = callLogMapper.sumEstimatedCostSince(LocalDate.now().atStartOfDay());
            monthlyUsed = callLogMapper.sumEstimatedCostSince(
                    LocalDate.now().withDayOfMonth(1).atStartOfDay());
        } catch (RuntimeException ex) {
            // fail-closed：查不到用量就不允许新的云端花费（不能把 DB 故障当成"没花钱"）
            log.error("云端预算用量查询失败，按不允许处理（fail-closed）", ex);
            return new Status(false, "BUDGET_UNAVAILABLE", 0L, dailyLimit, 0L, monthlyLimit);
        }
        if (dailyLimit == 0 || monthlyLimit == 0) {
            return new Status(false, "BUDGET_ZERO", dailyUsed, dailyLimit, monthlyUsed, monthlyLimit);
        }
        if (dailyLimit > 0 && dailyUsed >= dailyLimit) {
            return new Status(false, "DAILY_BUDGET_EXCEEDED", dailyUsed, dailyLimit, monthlyUsed, monthlyLimit);
        }
        if (monthlyLimit > 0 && monthlyUsed >= monthlyLimit) {
            return new Status(false, "MONTHLY_BUDGET_EXCEEDED", dailyUsed, dailyLimit, monthlyUsed, monthlyLimit);
        }
        return new Status(true, "OK", dailyUsed, dailyLimit, monthlyUsed, monthlyLimit);
    }

    /**
     * 预算状态快照。
     *
     * @param allowed     是否允许新的云端调用
     * @param reason      原因闭集（OK / BUDGET_ZERO / DAILY_BUDGET_EXCEEDED / MONTHLY_BUDGET_EXCEEDED / BUDGET_UNAVAILABLE）
     * @param dailyUsed   今日已用（micros）
     * @param dailyLimit  日限额（micros；0=不允许，负数=不限额）
     * @param monthlyUsed 本月已用（micros）
     * @param monthlyLimit 月限额（micros；同上）
     */
    public record Status(boolean allowed, String reason, long dailyUsed, long dailyLimit,
                         long monthlyUsed, long monthlyLimit) {

        /** 给用户看的简述（不含金额以外的东西）。 */
        public String describe() {
            return switch (reason) {
                case "OK" -> "预算正常";
                case "BUDGET_ZERO" -> "云端预算未配置（策略为 0，禁止云端花费）";
                case "DAILY_BUDGET_EXCEEDED" -> "云端每日预算已用尽";
                case "MONTHLY_BUDGET_EXCEEDED" -> "云端每月预算已用尽";
                default -> "云端预算状态不可用";
            };
        }
    }
}
