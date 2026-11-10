package com.wxxm.service.model;

import com.wxxm.common.exception.AssistantBudgetExceededException;
import com.wxxm.common.exception.AssistantCloudUnavailableException;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.config.AssistantProperties;
import com.wxxm.service.assistant.CloudBudgetService;
import com.wxxm.service.assistant.pii.SanitizationResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 模型路由器（`T-P502` / `ADR-0074`）。
 *
 * <p><b>只管三件事</b>：选谁、能不能降级、为什么。业务层拿到 {@link RouteDecision} 后
 * 只按 `primary` 调用、失败时按 `fallback` 决定是否重试——不再自己读配置做判断。
 *
 * <p><b>云端六道闸（缺一不可，且逐条留原因）</b>：
 * <ol>
 *   <li>Provider 已装配且配置完整（baseUrl/model/key）；</li>
 *   <li>管理员显式授权（`cloud.enabled = true`）；</li>
 *   <li>数据已脱敏（调用方在路由前完成；未脱敏一律拒绝）；</li>
 *   <li>工单访问权成立（服务层已校验；路由层只接收结论，不重复查库）；</li>
 *   <li>预算未超（日/月；查询失败 fail-closed）；</li>
 *   <li>模型在允许列表内（空列表 = 只允许配置的那个模型）。</li>
 * </ol>
 *
 * <p><b>默认不降级</b>：`AUTO` 且 `allow-cloud-fallback=false` 时，本地失败就是失败；
 * 绝不因为"本地超时"就默认把工单内容发给第三方。
 */
public class ModelRouter {

    private static final Logger log = LoggerFactory.getLogger(ModelRouter.class);

    /** 决策原因闭集（落 `model_call_log.fallback_reason` 或用于诊断）。 */
    public static final String LOCAL_ONLY = "LOCAL_ONLY";
    public static final String CLOUD_ONLY = "CLOUD_ONLY";
    public static final String AUTO_LOCAL_DEFAULT = "AUTO_LOCAL_DEFAULT";
    public static final String AUTO_CLOUD_LONG_CONTEXT = "AUTO_CLOUD_LONG_CONTEXT";
    public static final String AUTO_CLOUD_DISABLED = "AUTO_CLOUD_DISABLED";
    public static final String AUTO_FALLBACK_DISABLED = "AUTO_FALLBACK_DISABLED";
    public static final String CLOUD_NOT_CONFIGURED = "CLOUD_NOT_CONFIGURED";
    public static final String CLOUD_NOT_AUTHORIZED = "CLOUD_NOT_AUTHORIZED";
    public static final String CLOUD_MODEL_NOT_ALLOWED = "CLOUD_MODEL_NOT_ALLOWED";
    public static final String DATA_NOT_DESENSITIZED = "DATA_NOT_DESENSITIZED";
    public static final String ORDER_NOT_AUTHORIZED = "ORDER_NOT_AUTHORIZED";

    private final AssistantProviderRegistry registry;
    private final CloudBudgetService budgetService;
    private final AssistantProperties properties;

    public ModelRouter(AssistantProviderRegistry registry, CloudBudgetService budgetService,
                       AssistantProperties properties) {
        this.registry = registry;
        this.budgetService = budgetService;
        this.properties = properties;
    }

    /** 配置里的默认模式（非法配置在启动时已拦截；这里兜底 LOCAL_ONLY）。 */
    public RoutingMode defaultMode() {
        RoutingMode mode = RoutingMode.parse(properties.getRouting().getMode());
        return mode == null ? RoutingMode.LOCAL_ONLY : mode;
    }

    /** 是否允许云端降级（接口回显用；不暴露凭据）。 */
    public boolean cloudFallbackEnabled() {
        return properties.getRouting().isAllowCloudFallback();
    }

    /** 当前部署允许的模式集合（用于接口回显与 400 文案）。 */
    public Set<RoutingMode> allowedModes() {
        Set<RoutingMode> modes = new LinkedHashSet<>();
        for (String raw : properties.getRouting().getAllowedModes()) {
            RoutingMode mode = RoutingMode.parse(raw);
            if (mode != null) {
                modes.add(mode);
            }
        }
        if (modes.isEmpty()) {
            modes.add(RoutingMode.LOCAL_ONLY);
        }
        return modes;
    }

    /**
     * **新会话**的推荐默认模式（`ROUND-2` / 三 / 3.5）。
     *
     * <p>规则：云端已就绪且部署允许 → 云端；否则本地。这与"页面默认选中 DeepSeek"同源，
     * 但不改变服务端对显式请求的解释（`decide` / `resolveRequested` 完全不变）：
     * 它只用于告诉前端"打开助手时该选哪个"，以及解释"为什么这个选项不可用"。
     *
     * @return 推荐模式（必在 {@link #allowedModes()} 内）
     */
    public RoutingMode newConversationDefault() {
        Set<RoutingMode> allowed = allowedModes();
        if (registry.cloudReady() && allowed.contains(RoutingMode.CLOUD_ONLY)) {
            return RoutingMode.CLOUD_ONLY;
        }
        if (allowed.contains(RoutingMode.LOCAL_ONLY)) {
            return RoutingMode.LOCAL_ONLY;
        }
        return defaultMode();
    }

    /**
     * 解析并校验请求的模式（只做白名单，不碰任何数据闸门）。
     *
     * <p>用于"检索之前就要 400"的场景：模式不合法属于参数错误，
     * 不该等到检索完才告诉用户。脱敏/授权/预算等闸门仍由 {@link #decide} 负责。
     *
     * @param requested 请求模式（null = 配置默认）
     * @return 生效的请求模式
     * @throws BadRequestException 该模式未开放
     */
    public RoutingMode resolveRequested(RoutingMode requested) {
        RoutingMode mode = requested == null ? defaultMode() : requested;
        Set<RoutingMode> allowed = allowedModes();
        if (!allowed.contains(mode)) {
            throw new BadRequestException("当前部署未开放路由模式 " + mode + "（允许：" + allowed + "）");
        }
        return mode;
    }

    /**
     * 做出路由决策。
     *
     * @param requested       用户请求的模式（null = 配置默认）
     * @param contextChars    本次上下文总字符（AUTO 的长上下文规则用）
     * @param sanitization    出站脱敏结果（云端闸门 3；**必须是真实计算结果**，
     *                        其 {@code sanitizedText} 就是随后发出去的文本）
     * @param orderAuthorized 工单访问权是否成立（云端闸门 4；由服务层真实判定后传入）
     * @return 决策（primary 必非空）
     * @throws BadRequestException                 请求了未开放的模式（400）
     * @throws AssistantCloudUnavailableException  云端通道不可用/未授权（503+4703）
     * @throws AssistantBudgetExceededException    云端预算超限且模式为 CLOUD_ONLY（200+4704）
     */
    public RouteDecision decide(RoutingMode requested, int contextChars,
                                SanitizationResult sanitization, boolean orderAuthorized) {
        RoutingMode requestedMode = requested == null ? defaultMode() : requested;
        Set<RoutingMode> allowed = allowedModes();
        if (!allowed.contains(requestedMode)) {
            throw new BadRequestException("当前部署未开放路由模式 " + requestedMode
                    + "（允许：" + allowed + "）");
        }

        CloudCheck cloud = checkCloud(sanitization, orderAuthorized);
        return switch (requestedMode) {
            case LOCAL_ONLY -> new RouteDecision(requestedMode, RoutingMode.LOCAL_ONLY,
                    registry.local(), null, false, LOCAL_ONLY);
            case CLOUD_ONLY -> {
                if (!cloud.allowed()) {
                    throw cloudRejection(cloud.reason());
                }
                yield new RouteDecision(requestedMode, RoutingMode.CLOUD_ONLY,
                        registry.cloud(), null, true, CLOUD_ONLY);
            }
            case AUTO -> autoDecision(requestedMode, contextChars, cloud);
        };
    }

    private RouteDecision autoDecision(RoutingMode requestedMode, int contextChars, CloudCheck cloud) {
        int threshold = properties.getRouting().getAutoCloudContextChars();
        boolean longContext = threshold > 0 && contextChars >= threshold;
        if (longContext) {
            if (cloud.allowed()) {
                // 云端优先：本地作为兜底（数据已经过脱敏；失败回落不产生额外外发）
                return new RouteDecision(requestedMode, RoutingMode.AUTO,
                        registry.cloud(), registry.local(), true, AUTO_CLOUD_LONG_CONTEXT);
            }
            log.info("AUTO 长上下文规则命中但云端不可用（{}），使用本地", cloud.reason());
        }
        boolean fallback = properties.getRouting().isAllowCloudFallback() && cloud.allowed();
        if (!fallback && properties.getRouting().isAllowCloudFallback() && !cloud.allowed()) {
            log.info("AUTO 允许降级但云端不可用（{}），仅本地", cloud.reason());
        }
        String reason = fallback ? AUTO_LOCAL_DEFAULT
                : (cloud.allowed() ? AUTO_FALLBACK_DISABLED : AUTO_CLOUD_DISABLED);
        return new RouteDecision(requestedMode, RoutingMode.AUTO, registry.local(),
                fallback ? registry.cloud() : null, fallback, reason);
    }

    /** CLOUD_ONLY 的拒绝语义：预算 → 4704（业务拒绝）；其余 → 4703（通道不可用）。 */
    private RuntimeException cloudRejection(String reason) {
        boolean budgetExceeded = "BUDGET_ZERO".equals(reason)
                || "DAILY_BUDGET_EXCEEDED".equals(reason)
                || "MONTHLY_BUDGET_EXCEEDED".equals(reason);
        if (budgetExceeded) {
            return new AssistantBudgetExceededException(
                    "云端预算已用尽（" + reason + "），当前模式要求云端生成，已拒绝本次请求", reason);
        }
        return new AssistantCloudUnavailableException("云端生成通道不可用：" + reason);
    }

    private CloudCheck checkCloud(SanitizationResult sanitization, boolean orderAuthorized) {
        if (!registry.cloudReady()) {
            return CloudCheck.deny(CLOUD_NOT_CONFIGURED);
        }
        if (!properties.getProvider().getCloud().isEnabled()) {
            return CloudCheck.deny(CLOUD_NOT_AUTHORIZED);
        }
        // 闸门 3：脱敏结果必须真实可用。null / cloudSafe=false 一律拒绝，绝无默认放行。
        if (sanitization == null || !sanitization.cloudSafe()) {
            return CloudCheck.deny(DATA_NOT_DESENSITIZED);
        }
        if (!orderAuthorized) {
            return CloudCheck.deny(ORDER_NOT_AUTHORIZED);
        }
        if (!modelAllowed()) {
            return CloudCheck.deny(CLOUD_MODEL_NOT_ALLOWED);
        }
        CloudBudgetService.Status budget = budgetService.status();
        if (!budget.allowed()) {
            return CloudCheck.deny(budget.reason());
        }
        return CloudCheck.ALLOW;
    }

    private boolean modelAllowed() {
        AssistantProperties.Cloud cloud = properties.getProvider().getCloud();
        List<String> allowed = new ArrayList<>(cloud.getAllowedModels());
        if (allowed.isEmpty()) {
            // 空列表 = 只允许当前配置的模型本身（不是"允许任意模型"）
            return cloud.getModel() != null && !cloud.getModel().isBlank();
        }
        String model = cloud.getModel() == null ? "" : cloud.getModel().trim().toLowerCase(Locale.ROOT);
        for (String item : allowed) {
            if (item != null && item.trim().toLowerCase(Locale.ROOT).equals(model)) {
                return true;
            }
        }
        return false;
    }

    /** 云端六闸的检查结果（原因闭集）。 */
    private record CloudCheck(boolean allowed, String reason) {

        static final CloudCheck ALLOW = new CloudCheck(true, "OK");

        static CloudCheck deny(String reason) {
            return new CloudCheck(false, reason);
        }
    }
}
