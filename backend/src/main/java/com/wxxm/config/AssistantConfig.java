package com.wxxm.config;

import com.wxxm.service.ai.AiProviderService;
import com.wxxm.service.assistant.CloudBudgetService;
import com.wxxm.service.model.AssistantCostCalculator;
import com.wxxm.service.model.AssistantProviderRegistry;
import com.wxxm.service.model.FakeChatProvider;
import com.wxxm.service.model.LlmProvider;
import com.wxxm.service.model.ModelRouter;
import com.wxxm.service.model.OllamaChatProvider;
import com.wxxm.service.model.OpenAiCompatibleChatProvider;
import com.wxxm.service.model.ReloadableCloudChatProvider;
import com.wxxm.service.model.ReloadableLocalChatProvider;
import com.wxxm.service.model.RoutingMode;
import jakarta.annotation.PostConstruct;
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
    public LlmProvider llmProvider(AssistantProperties properties, Environment environment,
                                   AiProviderService aiSettings) {
        return buildLocal(properties, environment, aiSettings);
    }

    /**
     * Provider 注册表（本地 + 云端），路由层的唯一数据源。
     *
     * <p><b>本轮的改变</b>（`ROUND-2` / 三）：云端不再"配了环境变量才有实例"，
     * 而是**恒装配一个可热更新的外壳**。这样才能支持"管理员在页面上填 Key → 立刻可用"。
     * 未配置时外壳如实返回 `configured()=false`，路由与预算闸门照旧拒绝，
     * 因此不会因为"多了一个实例"就出现任何未经授权的云端调用。
     *
     * <p>`cloud.chat=fake` 仍然只用于测试装配（假云端冒充真实外部调用是禁止的）。
     */
    @Bean
    public AssistantProviderRegistry assistantProviderRegistry(AssistantProperties properties,
                                                              Environment environment,
                                                              LlmProvider llmProvider,
                                                              AiProviderService aiSettings) {
        AssistantProperties.Cloud cloud = properties.getProvider().getCloud();
        String chat = normalize(cloud.getChat());
        boolean production = isProduction(environment);
        LlmProvider cloudProvider = switch (chat) {
            case "fake" -> {
                if (production) {
                    throw new IllegalStateException("云端 Provider=fake 不能用于生产：假云端会冒充真实外部调用");
                }
                log.warn("云端 Provider 使用 FakeChatProvider（providerId=fake-cloud）：仅限开发/测试");
                yield new FakeChatProvider(properties.getProvider().getFakeMode(),
                        "fake-cloud", "fake-cloud-model", "CLOUD", 5_000);
            }
            // none / openai / deepseek / 未填：一律装配可热更新外壳（未配置时 configured()=false）
            default -> new ReloadableCloudChatProvider(aiSettings);
        };
        AssistantProviderRegistry registry = new AssistantProviderRegistry(llmProvider, cloudProvider);
        // 配置写入后立即重建底层 Provider：页面点"保存"即可用，不需要重启
        aiSettings.onRuntimeReload(() -> {
            if (llmProvider instanceof ReloadableLocalChatProvider local) {
                local.refresh();
            }
            if (cloudProvider instanceof ReloadableCloudChatProvider remote) {
                remote.refresh();
            }
            aiSettings.evictCache();
        });
        return registry;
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
        // 只判"默认模式与降级开关"这两个**现在就生效**的配置。
        // `allowed-modes` 里列出 CLOUD_ONLY 不算"要求云端"——它只是"允许用户选"，
        // 真正选择时仍要过六道闸（未配置会得到 4703 的明确拒绝，而不是启动失败）。
        // 这条区分是本轮双模型切换的前提：否则"还没填 Key"就等于"服务起不来"。
        boolean needsCloud = mode.mayUseCloud() || routing.isAllowCloudFallback();
        if (needsCloud && !registry.cloudReady()) {
            throw new IllegalStateException(
                    "路由配置要求云端（mode=" + routing.getMode() + " / allow-cloud-fallback="
                            + routing.isAllowCloudFallback() + "），但云端通道未就绪。"
                            + "请在系统管理 → AI 配置中填写 DeepSeek API Key 并启用，或把模式改回 LOCAL_ONLY");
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

    private LlmProvider buildLocal(AssistantProperties properties, Environment environment,
                                   AiProviderService aiSettings) {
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
                // 地址与模型来自在线配置（未接管时对齐部署值），因此换模型不必重启
                yield new ReloadableLocalChatProvider(aiSettings);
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
