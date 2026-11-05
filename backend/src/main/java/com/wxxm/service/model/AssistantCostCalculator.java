package com.wxxm.service.model;

import com.wxxm.config.AssistantProperties;

/**
 * 成本计算（`T-P502` / `ADR-0074`）。
 *
 * <p><b>唯一价格来源是配置</b>（`wxxm.assistant.provider.cloud.price.*`）：
 * Java 代码里出现的任何单价都是违规的（价格会变、币种会变、不同部署不同）。
 *
 * <p><b>本地模型不计金额</b>：本地推理消耗的是自有硬件与电费，折算成云端 API 费用
 * 既不可比也不可审计；这里只返回 {@link CostEstimate#localUsage()}，
 * 界面上叫"本地资源消耗"（token/耗时），不叫"成本"。
 */
public class AssistantCostCalculator {

    /** 中文 token ≈ chars / 1.5（与上下文预算同口径；只用于 usage 缺失时的估算）。 */
    private static final double CHARS_PER_TOKEN = 1.5;

    private final AssistantProperties.Price price;

    public AssistantCostCalculator(AssistantProperties.Price price) {
        this.price = price;
    }

    /**
     * 计算一次调用的成本估算。
     *
     * @param provider 实际 Provider
     * @param request  请求（usage 缺失时用输入字符数估算）
     * @param result   结果（usage 缺失时用输出字符数估算）
     * @return 成本估算（云端）或本地资源标记
     */
    public CostEstimate estimate(LlmProvider provider, ChatRequest request, ChatResult result) {
        if (provider == null || !"CLOUD".equals(provider.providerKind())) {
            return CostEstimate.localUsage();
        }
        if (result == null) {
            return new CostEstimate(0L, price.getCurrency(), price.getVersion(), true, false);
        }
        boolean usageEstimated = result.promptTokens() == null || result.completionTokens() == null;
        long promptTokens = result.promptTokens() != null
                ? result.promptTokens()
                : estimateTokens(request == null ? 0 : request.totalChars());
        long completionTokens = result.completionTokens() != null
                ? result.completionTokens()
                : estimateTokens(result.text() == null ? 0 : result.text().length());
        long amount = costOf(promptTokens, price.getInputPer1kMicros())
                + costOf(completionTokens, price.getOutputPer1kMicros());
        return new CostEstimate(amount, price.getCurrency(), price.getVersion(), usageEstimated, false);
    }

    /** 字符数 → token 估算（向上取整；明确标记为估算值）。 */
    static long estimateTokens(int chars) {
        if (chars <= 0) {
            return 0L;
        }
        return (long) Math.ceil(chars / CHARS_PER_TOKEN);
    }

    /** 每 1K token 单价（micros）→ 本次金额（micros，向上取整，不产生 0.4 分这种账面数）。 */
    static long costOf(long tokens, long pricePer1kMicros) {
        if (tokens <= 0 || pricePer1kMicros <= 0) {
            return 0L;
        }
        return (tokens * pricePer1kMicros + 999L) / 1000L;
    }
}
