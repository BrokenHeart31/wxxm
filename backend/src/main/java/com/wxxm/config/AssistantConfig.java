package com.wxxm.config;

import com.wxxm.service.assistant.CloudBudgetService;
import com.wxxm.service.model.AssistantCostCalculator;
import com.wxxm.service.model.AssistantProviderRegistry;
import com.wxxm.service.model.FakeChatProvider;
import com.wxxm.service.model.LlmProvider;
import com.wxxm.service.model.ModelRouter;
import com.wxxm.service.model.OllamaChatProvider;
import com.wxxm.service.model.OpenAiCompatibleChatProvider;
import com.wxxm.service.model.RoutingMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.util.List;
import java.util.Locale;

/**
 * 智能维修助手装配（`T-P501` / `ADR-0073`；P5 二轮：本地 + 云端 + 路由，`ADR-0074`）。
 *
 * <p><b>装配纪律</b>：
 * <ul>
 *   <li>本地 Provider 默认 `ollama`（不配置 = 预期真实模型）；`fake` 仅开发/测试；</li>
 *   <li>云端 Provider 默认 `none`（不装配）；`openai` 需凭据；`fake` 仅测试；</li>
 *   <li>**配置矛盾必须在启动时失败**，不能等到第一次点击才报错：
 *       要求云端（CLOUD_ONLY / AUTO / 降级）却没装配或未授权 → 启动失败；</li>
 *   <li>`LlmProvider` Bean 仍然只暴露**本地**实现（向后兼容既有测试与调用方）；
 *       两个 Provider 由 {@link AssistantProviderRegistry} 统一持有。</li>
 * </ul>
 */
@Configuration
@EnableConfigurationProperties(AssistantProperties.class)
public class AssistantConfig {

    private static final Logger log = LoggerFactory.getLogger(AssistantConfig.class);

    /** 本地 Provider（默认 ollama；fake 仅非生产）。 */
    @Bean
    public LlmProvider llmProvider(AssistantProperties properties, Environment environment) {
        return buildLocal(properties, environment);
    }

    /** Provider 注册表（本地 + 可选云端），路由层的唯一数据源。 */
    @Bean
    public AssistantProviderRegistry assistantProviderRegistry(AssistantProperties properties,
                                                              Environment environment,
                                                              LlmProvider llmProvider) {
        AssistantProperties.Cloud cloud = properties.getProvider().getCloud();
        String chat = normalize(cloud.getChat());
        boolean production = isProduction(environment);
        LlmProvider cloudProvider = switch (chat) {
            case "none", "" -> null;
            case "openai" -> {
                if (cloud.isEnabled() && !hasText(cloud.getApiKey())) {
                    throw new IllegalStateException(
                            "wxxm.assistant.provider.cloud.enabled=true 但未提供 WXXM_ASSISTANT_CLOUD_API_KEY："
                                    + "凭据只能来自环境变量，不得写入配置文件");
                }
                if (cloud.isEnabled() && (!hasText(cloud.getBaseUrl()) || !hasText(cloud.getModel()))) {
                    throw new IllegalStateException(
                            "云端 Provider 已启用但 base-url / model 为空：请配置 "
                                    + "WXXM_ASSISTANT_CLOUD_BASE_URL 与 WXXM_ASSISTANT_CLOUD_MODEL");
                }
                if (!cloud.isEnabled()) {
                    log.warn("云端 Provider 已装配但未授权（cloud.enabled=false）：任何模式都不会访问云端");
                }
                yield new OpenAiCompatibleChatProvider(cloud.getBaseUrl(), cloud.getModel(), cloud.getApiKey(),
                        cloud.getContextTokens(), cloud.getTimeoutMs(), cloud.getMaxOutputTokens(),
                        cloud.getStructuredOutput(), cloud.isStreamIncludeUsage(), cloud.getProviderId(),
                        cloud.getStreamIdleTimeoutMs());
            }
            case "fake" -> {
                if (production) {
                    throw new IllegalStateException("云端 Provider=fake 不能用于生产：假云端会冒充真实外部调用");
                }
                log.warn("云端 Provider 使用 FakeChatProvider（providerId=fake-cloud）：仅限开发/测试");
                yield new FakeChatProvider(properties.getProvider().getFakeMode(),
                        "fake-cloud", "fake-cloud-model", "CLOUD", 5_000);
            }
            default -> throw new IllegalStateException(
                    "未知的云端 provider：" + cloud.getChat() + "。只支持 none / openai / fake（后者仅开发测试）");
        };
        return new AssistantProviderRegistry(llmProvider, cloudProvider);
    }

    /** 成本计算器（价格来自配置，见 {@link AssistantProperties.Price}）。 */
    @Bean
    public AssistantCostCalculator assistantCostCalculator(AssistantProperties properties) {
        return new AssistantCostCalculator(properties.getProvider().getCloud().getPrice());
    }

    /** 路由器（决策本身只读配置与预算，不调用模型）。 */
    @Bean
    public ModelRouter modelRouter(AssistantProviderRegistry registry, CloudBudgetService budgetService,
                                   AssistantProperties properties) {
        validateRouting(properties, registry);
        return new ModelRouter(registry, budgetService, properties);
    }

    /**
     * 路由配置一致性校验（启动即失败，避免"配了却永远不生效"）。
     */
    private void validateRouting(AssistantProperties properties, AssistantProviderRegistry registry) {
        AssistantProperties.Routing routing = properties.getRouting();
        RoutingMode mode = RoutingMode.parse(routing.getMode());
        if (mode == null) {
            throw new IllegalStateException("wxxm.assistant.routing.mode 非法：" + routing.getMode()
                    + "（只支持 LOCAL_ONLY / CLOUD_ONLY / AUTO）");
        }
        if (routing.getAutoCloudContextChars() < 0) {
            throw new IllegalStateException("wxxm.assistant.routing.auto-cloud-context-chars 不能为负数");
        }
        List<String> rawModes = routing.getAllowedModes();
        for (String raw : rawModes) {
            if (RoutingMode.parse(raw) == null) {
                throw new IllegalStateException("wxxm.assistant.routing.allowed-modes 含非法值：" + raw);
            }
        }
        boolean needsCloud = mode.mayUseCloud() || routing.isAllowCloudFallback()
                || rawModes.stream().anyMatch(raw -> RoutingMode.parse(raw) != null
                        && RoutingMode.parse(raw).mayUseCloud());
        if (needsCloud && !registry.cloudReady()) {
            throw new IllegalStateException(
                    "路由配置要求云端（mode=" + routing.getMode() + " / allow-cloud-fallback="
                            + routing.isAllowCloudFallback() + "），但云端 Provider 未装配或配置不完整。"
                            + "请配置 wxxm.assistant.provider.cloud.* 或把模式改回 LOCAL_ONLY");
        }
        if (needsCloud && !properties.getProvider().getCloud().isEnabled()) {
            throw new IllegalStateException(
                    "路由配置要求云端，但管理员授权开关 cloud.enabled=false（不得自动开启）");
        }
        AssistantProperties.Cloud cloud = properties.getProvider().getCloud();
        if (cloud.isEnabled() && !"none".equals(normalize(cloud.getChat()))) {
            List<String> allowedModels = cloud.getAllowedModels();
            if (!allowedModels.isEmpty()) {
                String model = cloud.getModel() == null ? "" : cloud.getModel().trim();
                boolean found = allowedModels.stream().anyMatch(item -> item != null
                        && item.trim().equalsIgnoreCase(model));
                if (!found) {
                    throw new IllegalStateException("云端模型 " + model + " 不在 allowed-models 列表内");
                }
            }
            if (cloud.getPrice().getCurrency() == null || cloud.getPrice().getCurrency().isBlank()) {
                throw new IllegalStateException("云端价格必须声明币种（price.currency）");
            }
        }
    }

    private LlmProvider buildLocal(AssistantProperties properties, Environment environment) {
        AssistantProperties.Provider provider = properties.getProvider();
        String raw = provider.getChat();
        String chat = normalize(raw);
        boolean production = isProduction(environment);
        return switch (chat) {
            case "ollama" -> {
                AssistantProperties.Ollama ollama = provider.getOllama();
                if (ollama.getContextTokens() < 1024) {
                    throw new IllegalStateException("wxxm.assistant.provider.ollama.context-tokens 必须 ≥ 1024");
                }
                if (ollama.getTimeoutMs() < 1000) {
                    throw new IllegalStateException("wxxm.assistant.provider.ollama.timeout-ms 必须 ≥ 1000");
                }
                yield new OllamaChatProvider(ollama.getBaseUrl(), ollama.getModel(),
                        ollama.getContextTokens(), ollama.getTimeoutMs(), ollama.getMaxOutputTokens(),
                        ollama.getStreamIdleTimeoutMs());
            }
            case "fake" -> {
                if (production) {
                    throw new IllegalStateException(
                            "wxxm.assistant.provider.chat=fake 不能用于生产：假回答会冒充真实生成"
                                    + "（引用与结论都不可信）。生产请配置 Ollama 生成模型（ADR-0073）");
                }
                log.warn("智能维修助手使用 FakeChatProvider（确定性假回答）：仅限开发/测试");
                yield new FakeChatProvider(provider.getFakeMode());
            }
            default -> throw new IllegalStateException(
                    "未知的生成 provider：" + raw + "。只支持 ollama / fake（后者仅开发测试）");
        };
    }

    private static boolean isProduction(Environment environment) {
        return environment.acceptsProfiles(Profiles.of("prod", "production"));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String normalize(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }
}
