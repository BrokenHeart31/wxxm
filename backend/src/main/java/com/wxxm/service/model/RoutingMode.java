package com.wxxm.service.model;

import java.util.Locale;

/**
 * 路由模式闭集（`T-P502` / `ADR-0074`）。
 *
 * <ul>
 *   <li>{@link #LOCAL_ONLY}：只用本地模型；**不访问云端**，本地失败就明确报错；</li>
 *   <li>{@link #CLOUD_ONLY}：只用经管理员授权的云端模型；未授权/未配置 → 明确拒绝（不偷偷回落本地）；</li>
 *   <li>{@link #AUTO}：按管理员规则选择；默认本地，只有显式开启降级才允许本地失败后转云端。</li>
 * </ul>
 */
public enum RoutingMode {

    LOCAL_ONLY,
    CLOUD_ONLY,
    AUTO;

    /** 严格解析（大小写/空白容忍）；未知值返回 null（由调用方报 400，不猜）。 */
    public static RoutingMode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** 该模式是否可能访问云端（用于配置一致性校验）。 */
    public boolean mayUseCloud() {
        return this == CLOUD_ONLY || this == AUTO;
    }
}
