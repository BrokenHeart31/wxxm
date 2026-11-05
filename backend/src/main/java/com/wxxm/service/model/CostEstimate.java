package com.wxxm.service.model;

/**
 * 云端成本估算（`T-P502` / `ADR-0074`）。
 *
 * <p><b>成本永远是"估算"而不是账单</b>：价格来自配置表，token 来自 Provider 的 usage；
 * 两者任一缺失就只能标 {@code estimated=true}。前端与报表必须显示"估算成本"，
 * 不得当作真实账单金额。
 *
 * @param amountMicros 金额（货币 1e-6 单位）；本地模型为 null（不折算成云端费用）
 * @param currency     币种（ISO 4217）
 * @param priceVersion 价格配置版本（复算依据）
 * @param usageEstimated token 是否为估算（Provider 未返回 usage 时为 true）
 * @param local        是否本地模型（true = 只统计本地资源消耗，无金额）
 */
public record CostEstimate(Long amountMicros, String currency, String priceVersion,
                           boolean usageEstimated, boolean local) {

    /** 本地资源消耗（无金额）。 */
    public static CostEstimate localUsage() {
        return new CostEstimate(null, null, null, false, true);
    }
}
