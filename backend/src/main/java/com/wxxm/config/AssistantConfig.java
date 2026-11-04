package com.wxxm.config;

import com.wxxm.service.model.FakeChatProvider;
import com.wxxm.service.model.LlmProvider;
import com.wxxm.service.model.OllamaChatProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.util.Locale;

/**
 * 智能维修助手装配（`T-P501` / `ADR-0073`）。
 *
 * <p>选择规则与 embedding/扫描同构：默认 `ollama`（不配置 = 预期真实模型）；
 * 未知值启动失败；`fake` 仅开发/测试——生产用假回答冒充真实生成，
 * 比"生成失败"更危险（没人会发现引用是编的）。
 */
@Configuration
@EnableConfigurationProperties(AssistantProperties.class)
public class AssistantConfig {

    private static final Logger log = LoggerFactory.getLogger(AssistantConfig.class);

    @Bean
    public LlmProvider llmProvider(AssistantProperties properties, Environment environment) {
        AssistantProperties.Provider provider = properties.getProvider();
        String raw = provider.getChat();
        String chat = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        boolean production = environment.acceptsProfiles(Profiles.of("prod", "production"));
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
                        ollama.getContextTokens(), ollama.getTimeoutMs());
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
}
