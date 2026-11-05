package com.wxxm.unit;

import com.wxxm.common.exception.AssistantBudgetExceededException;
import com.wxxm.common.exception.AssistantCloudUnavailableException;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.config.AssistantProperties;
import com.wxxm.service.assistant.CloudBudgetService;
import com.wxxm.service.assistant.pii.PiiSanitizer;
import com.wxxm.service.assistant.pii.SanitizationResult;
import com.wxxm.service.model.AssistantProviderRegistry;
import com.wxxm.service.model.FakeChatProvider;
import com.wxxm.service.model.LlmProvider;
import com.wxxm.service.model.ModelRouter;
import com.wxxm.service.model.RouteDecision;
import com.wxxm.service.model.RoutingMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 路由决策单测（`T-P502` / `ADR-0074`；P5 四轮改为消费真实 {@link SanitizationResult}）。
 *
 * <p>重点不是"选对了"，而是**每个拒绝都有明确原因**：
 * 未授权、未脱敏、模型不在白名单、预算超限都不能被"反正本地也能跑"掩盖。
 */
@DisplayName("模型路由与降级授权")
class ModelRouterTest {

    private AssistantProperties properties;
    private LlmProvider local;
    private LlmProvider cloud;
    private CloudBudgetService budget;
    private ModelRouter router;

    @BeforeEach
    void setUp() {
        properties = new AssistantProperties();
        local = new FakeChatProvider("ok");
        cloud = new FakeChatProvider("ok", "fake-cloud", "fake-cloud-model", "CLOUD", 5_000);
        budget = mock(CloudBudgetService.class);
        when(budget.status()).thenReturn(new CloudBudgetService.Status(
                true, "OK", 0, 1_000_000, 0, 10_000_000, 0, 0));
        AssistantProviderRegistry registry = new AssistantProviderRegistry(local, cloud);
        router = new ModelRouter(registry, budget, properties);
    }

    /** 已脱敏（cloudSafe=true）。 */
    private static SanitizationResult safe() {
        return new SanitizationResult("已脱敏文本", true, Set.of("PHONE"), false, 1,
                PiiSanitizer.STRATEGY_VERSION);
    }

    /** 无法可靠脱敏（cloudSafe=false）。 */
    private static SanitizationResult unsafe() {
        return new SanitizationResult("原始文本 13812345678", false, Set.of("PHONE", "UNCLASSIFIED_ID"),
                true, 0, PiiSanitizer.STRATEGY_VERSION);
    }

    private void enableCloud(boolean fallback, int autoThreshold) {
        properties.getProvider().getCloud().setEnabled(true);
        properties.getProvider().getCloud().setModel("fake-cloud-model");
        properties.getRouting().setAllowedModes(java.util.List.of("LOCAL_ONLY", "CLOUD_ONLY", "AUTO"));
        properties.getRouting().setAllowCloudFallback(fallback);
        properties.getRouting().setAutoCloudContextChars(autoThreshold);
    }

    @Test
    @DisplayName("LOCAL_ONLY：本地、无降级、cloudAuthorized=false")
    void localOnlyNeverTouchesCloud() {
        RouteDecision decision = router.decide(RoutingMode.LOCAL_ONLY, 100, safe(), true);
        assertThat(decision.primary()).isSameAs(local);
        assertThat(decision.fallback()).isNull();
        assertThat(decision.cloudAuthorized()).isFalse();
        assertThat(decision.reason()).isEqualTo(ModelRouter.LOCAL_ONLY);
    }

    @Test
    @DisplayName("CLOUD_ONLY 未授权 → 503（不偷偷回落本地）")
    void cloudOnlyWithoutAuthorizationFails() {
        properties.getRouting().setAllowedModes(java.util.List.of("LOCAL_ONLY", "CLOUD_ONLY"));
        assertThatThrownBy(() -> router.decide(RoutingMode.CLOUD_ONLY, 100, safe(), true))
                .isInstanceOf(AssistantCloudUnavailableException.class);
    }

    @Test
    @DisplayName("CLOUD_ONLY 已授权 → 云端，且标记 cloudAuthorized")
    void cloudOnlyWithAuthorization() {
        enableCloud(false, 0);
        RouteDecision decision = router.decide(RoutingMode.CLOUD_ONLY, 100, safe(), true);
        assertThat(decision.primary()).isSameAs(cloud);
        assertThat(decision.cloudAuthorized()).isTrue();
    }

    @Test
    @DisplayName("CLOUD_ONLY 预算超限 → 4704 业务拒绝")
    void cloudOnlyBudgetExceeded() {
        enableCloud(false, 0);
        when(budget.status()).thenReturn(new CloudBudgetService.Status(false, "DAILY_BUDGET_EXCEEDED",
                1_000_000, 1_000_000, 1_000_000, 10_000_000, 0, 0));
        assertThatThrownBy(() -> router.decide(RoutingMode.CLOUD_ONLY, 100, safe(), true))
                .isInstanceOf(AssistantBudgetExceededException.class);
    }

    @Test
    @DisplayName("数据未脱敏 → 拒绝云端（即使是 AUTO）")
    void cloudRequiresDesensitizedData() {
        enableCloud(true, 0);
        RouteDecision decision = router.decide(RoutingMode.AUTO, 100, unsafe(), true);
        assertThat(decision.primary()).isSameAs(local);
        assertThat(decision.fallback()).isNull();
        assertThat(decision.reason()).isEqualTo(ModelRouter.AUTO_CLOUD_DISABLED);
    }

    @Test
    @DisplayName("CLOUD_ONLY + 脱敏未通过 → 503+4703（绝不带原文出站）")
    void cloudOnlyRejectsUnsafeSanitization() {
        enableCloud(false, 0);
        assertThatThrownBy(() -> router.decide(RoutingMode.CLOUD_ONLY, 100, unsafe(), true))
                .isInstanceOf(AssistantCloudUnavailableException.class)
                .hasMessageContaining(ModelRouter.DATA_NOT_DESENSITIZED);
    }

    @Test
    @DisplayName("脱敏结果为 null → 拒绝云端（不存在默认放行）")
    void nullSanitizationIsRejected() {
        enableCloud(false, 0);
        assertThatThrownBy(() -> router.decide(RoutingMode.CLOUD_ONLY, 100, null, true))
                .isInstanceOf(AssistantCloudUnavailableException.class);
    }

    @Test
    @DisplayName("工单权限不成立 → 拒绝云端")
    void cloudRequiresOrderAuthorization() {
        enableCloud(false, 0);
        assertThatThrownBy(() -> router.decide(RoutingMode.CLOUD_ONLY, 100, safe(), false))
                .isInstanceOf(AssistantCloudUnavailableException.class)
                .hasMessageContaining(ModelRouter.ORDER_NOT_AUTHORIZED);
    }

    @Test
    @DisplayName("AUTO 默认本地；未开降级则 fallback=null")
    void autoDefaultsLocalWithoutFallback() {
        enableCloud(false, 0);
        RouteDecision decision = router.decide(RoutingMode.AUTO, 100, safe(), true);
        assertThat(decision.primary()).isSameAs(local);
        assertThat(decision.fallback()).isNull();
        assertThat(decision.reason()).isEqualTo(ModelRouter.AUTO_FALLBACK_DISABLED);
    }

    @Test
    @DisplayName("AUTO + 管理员开启降级 → 本地优先、云端兜底")
    void autoWithFallback() {
        enableCloud(true, 0);
        RouteDecision decision = router.decide(RoutingMode.AUTO, 100, safe(), true);
        assertThat(decision.primary()).isSameAs(local);
        assertThat(decision.fallback()).isSameAs(cloud);
        assertThat(decision.cloudAuthorized()).isTrue();
    }

    @Test
    @DisplayName("AUTO + 允许降级但脱敏未通过 → 不配置云端兜底")
    void autoFallbackRequiresSafeData() {
        enableCloud(true, 0);
        RouteDecision decision = router.decide(RoutingMode.AUTO, 100, unsafe(), true);
        assertThat(decision.primary()).isSameAs(local);
        assertThat(decision.fallback()).isNull();
    }

    @Test
    @DisplayName("AUTO 长上下文阈值命中 → 云端优先、本地兜底（阈值 0 时不生效）")
    void autoLongContextPrefersCloud() {
        enableCloud(false, 8000);
        RouteDecision small = router.decide(RoutingMode.AUTO, 100, safe(), true);
        assertThat(small.primary()).isSameAs(local);

        RouteDecision large = router.decide(RoutingMode.AUTO, 9000, safe(), true);
        assertThat(large.primary()).isSameAs(cloud);
        assertThat(large.fallback()).isSameAs(local);
        assertThat(large.reason()).isEqualTo(ModelRouter.AUTO_CLOUD_LONG_CONTEXT);
    }

    @Test
    @DisplayName("请求未开放的模式 → 400（不静默改成别的模式）")
    void rejectsModeNotAllowed() {
        assertThatThrownBy(() -> router.decide(RoutingMode.AUTO, 100, safe(), true))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("云端模型不在允许列表 → 拒绝")
    void rejectsModelNotAllowed() {
        enableCloud(false, 0);
        properties.getProvider().getCloud().setAllowedModels(java.util.List.of("another-model"));
        RouteDecision decision = router.decide(RoutingMode.AUTO, 100, safe(), true);
        assertThat(decision.fallback()).isNull();
        assertThat(decision.reason()).isEqualTo(ModelRouter.AUTO_CLOUD_DISABLED);
    }
}
