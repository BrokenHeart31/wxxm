package com.wxxm.service.model;

import com.wxxm.service.ai.AiProviderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * 可热更新的本地 Provider 外壳（`ROUND-2` / 三 / 3.3）。
 *
 * <p><b>为什么本地也需要它</b>：任务要求"本地模型可刷新、可切换模型、可连接测试"。
 * 如果模型名写死在启动参数里，管理员在页面上换模型就必须重启——那不是产品功能。
 * 这一层只替换 {@link OllamaChatProvider} 的地址与模型，**复用既有实现**，
 * 不改任何推理协议细节。
 *
 * <p>本地不可用时仍然抛 {@link LlmException.Unavailable}，由上层按"离线"呈现；
 * 绝不在本地失败时私自改用云端（数据出网必须由用户显式选择）。
 */
public class ReloadableLocalChatProvider implements LlmProvider {

    private static final Logger log = LoggerFactory.getLogger(ReloadableLocalChatProvider.class);

    private final AiProviderService settings;
    private volatile AiProviderService.RuntimeSpec current;
    private volatile LlmProvider delegate;

    public ReloadableLocalChatProvider(AiProviderService settings) {
        this.settings = settings;
        refresh();
    }

    /** 重新读取配置并按需重建（规格未变时不做任何构造）。 */
    public synchronized void refresh() {
        AiProviderService.RuntimeSpec spec;
        try {
            spec = settings.localRuntime();
        } catch (RuntimeException ex) {
            log.warn("读取本地 Provider 配置失败，沿用当前实现", ex);
            return;
        }
        if (spec == null) {
            return;
        }
        if (Objects.equals(spec, current) && delegate != null) {
            return;
        }
        this.delegate = new OllamaChatProvider(spec.baseUrl(), spec.model(), spec.contextTokens(),
                spec.timeoutMs(), spec.maxOutputTokens(), spec.streamIdleTimeoutMs());
        this.current = spec;
        log.info("本地 Provider 已装配 model={} baseUrl={}", spec.model(), spec.baseUrl());
    }

    @Override
    public String providerId() {
        return AiProviderService.OLLAMA;
    }

    @Override
    public String modelId() {
        AiProviderService.RuntimeSpec spec = current;
        return spec == null ? "" : spec.model();
    }

    @Override
    public String modelRevision() {
        LlmProvider target = delegate;
        return target == null ? null : target.modelRevision();
    }

    @Override
    public LlmCapabilities capabilities() {
        LlmProvider target = delegate;
        return target == null ? new LlmCapabilities(8_192, true, true) : target.capabilities();
    }

    @Override
    public boolean configured() {
        return delegate != null;
    }

    @Override
    public String providerKind() {
        return "LOCAL";
    }

    @Override
    public int defaultTimeoutMs() {
        LlmProvider target = delegate;
        return target == null ? 180_000 : target.defaultTimeoutMs();
    }

    @Override
    public ChatResult generate(ChatRequest request) {
        return require().generate(request);
    }

    @Override
    public ChatResult generateStream(ChatRequest request, Consumer<String> onDelta) {
        return require().generateStream(request, onDelta);
    }

    private LlmProvider require() {
        LlmProvider target = delegate;
        if (target == null) {
            throw new LlmException.Unavailable("本地模型服务不可用：请确认 Ollama 已启动");
        }
        return target;
    }
}
