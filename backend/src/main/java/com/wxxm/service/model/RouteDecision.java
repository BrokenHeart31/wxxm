package com.wxxm.service.model;

/**
 * 一次生成的路由决策（`T-P502` / `ADR-0074`）。
 *
 * <p>**这是"当时怎么选的"的唯一证据**：落 `model_call_log.requested_mode/routing_mode/
 * fallback_used/fallback_reason/cloud_authorized`，事后可复算。
 *
 * @param requestedMode  用户请求的模式（未指定时 = 配置默认值）
 * @param effectiveMode  实际生效的模式（与 requested 不同 = 被管理员策略收敛过，需在 reason 说明）
 * @param primary        首选 Provider（必非空）
 * @param fallback       降级 Provider（null = 不允许降级）
 * @param cloudAuthorized 云端访问是否已通过全部授权检查（primary 或 fallback 为云端时必须为 true）
 * @param reason         决策原因闭集（见 {@code ModelRouter} 的常量）
 */
public record RouteDecision(RoutingMode requestedMode, RoutingMode effectiveMode,
                            LlmProvider primary, LlmProvider fallback,
                            boolean cloudAuthorized, String reason) {

    /** 是否配置了降级路径（不等于一定发生）。 */
    public boolean fallbackConfigured() {
        return fallback != null;
    }
}
