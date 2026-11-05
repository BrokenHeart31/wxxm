package com.wxxm.service.model;

import java.util.Locale;

/**
 * Provider 注册表（`T-P502` / `ADR-0074`）。
 *
 * <p>为什么需要它：路由必须能同时看见"本地"和"云端"两个实现，而业务层只该看见
 * **被选中的那一个**。注册表把"有哪几个 Provider"与"这一次用哪个"分开：
 * 业务层拿 {@link RouteDecision}，不再自己判断配置。
 *
 * <p>本类**不**做授权判断（那属于 {@code ModelRouter}）：它只回答"装了没有"。
 */
public class AssistantProviderRegistry {

    private final LlmProvider local;
    private final LlmProvider cloud;

    /**
     * @param local 本地 Provider（必非空；ollama 或测试用 fake）
     * @param cloud 云端 Provider（null = 未装配）
     */
    public AssistantProviderRegistry(LlmProvider local, LlmProvider cloud) {
        if (local == null) {
            throw new IllegalArgumentException("本地 Provider 必须存在：LOCAL_ONLY 是默认且必须可用的路径");
        }
        this.local = local;
        this.cloud = cloud;
    }

    public LlmProvider local() {
        return local;
    }

    /** 云端 Provider；未装配返回 null。 */
    public LlmProvider cloud() {
        return cloud;
    }

    /** 云端是否已装配且配置完整（凭据齐备）。 */
    public boolean cloudReady() {
        return cloud != null && cloud.configured();
    }

    /**
     * 按标识取 Provider（用于"降级后实际调用的是谁"的核对与测试）。
     *
     * @param providerId 标识（大小写不敏感）
     * @return Provider；找不到返回 null
     */
    public LlmProvider byId(String providerId) {
        if (providerId == null) {
            return null;
        }
        String normalized = providerId.trim().toLowerCase(Locale.ROOT);
        if (local.providerId().toLowerCase(Locale.ROOT).equals(normalized)) {
            return local;
        }
        if (cloud != null && cloud.providerId().toLowerCase(Locale.ROOT).equals(normalized)) {
            return cloud;
        }
        return null;
    }
}
