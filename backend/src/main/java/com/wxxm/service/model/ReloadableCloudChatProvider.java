package com.wxxm.service.model;

import com.wxxm.service.ai.AiProviderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * 可热更新的云端 Provider 外壳（`ROUND-2` / 三 / `ADR-0088`）。
 *
 * <p><b>为什么需要这一层</b>：管理员在页面上改完 DeepSeek 的地址 / 模型 / Key 之后，
 * 如果必须重启服务才生效，那这个"在线配置"就是假的。真正要换的只有
 * {@link OpenAiCompatibleChatProvider} 的三个不可变字段（地址、模型、Key），
 * 因此用一个持有可变引用的外壳把它们换掉即可——**不重写协议实现**，
 * 也不碰检索、脱敏、预算、审计这些与 Provider 无关的部分。
 *
 * <p><b>换的是什么</b>：只换"底层推理实现"，不换"业务逻辑"。切换模型前后，
 * 对话历史、工单上下文、知识检索、权限校验、错误处理完全走同一条链路。
 *
 * <p><b>未配置时的语义</b>：{@link #configured()} 为 false，任何生成调用抛
 * {@link LlmException.Unavailable}。**绝不**悄悄改用本地模型——那会让用户以为
 * 自己在用云端，实际数据留在了本机（或反过来），是比失败更糟的结果。
 */
public class ReloadableCloudChatProvider implements LlmProvider {

    private static final Logger log = LoggerFactory.getLogger(ReloadableCloudChatProvider.class);

    private final AiProviderService settings;
    /** 当前生效的规格（用于判断"是否真的变了"）。 */
    private volatile AiProviderService.RuntimeSpec current;
    private volatile LlmProvider delegate;

    public ReloadableCloudChatProvider(AiProviderService settings) {
        this.settings = settings;
        refresh();
    }

    /**
     * 重新读取配置并按需重建底层 Provider。
     *
     * <p>幂等且廉价：规格未变化时直接返回，不做任何构造。
     */
    public synchronized void refresh() {
        AiProviderService.RuntimeSpec spec;
        try {
            spec = settings.cloudRuntime();
        } catch (RuntimeException ex) {
            log.warn("读取云端 Provider 配置失败，云端通道视为未配置", ex);
            spec = null;
        }
        if (spec == null) {
            if (delegate != null) {
                log.info("云端 Provider 配置已移除：云端通道关闭");
            }
            current = null;
            delegate = null;
            return;
        }
        if (Objects.equals(spec, current) && delegate != null) {
            return;
        }
        this.delegate = new OpenAiCompatibleChatProvider(spec.baseUrl(), spec.model(), spec.apiKey(),
                spec.contextTokens(), spec.timeoutMs(), spec.maxOutputTokens(), spec.structuredOutput(),
                spec.streamIncludeUsage(), spec.providerId(), spec.streamIdleTimeoutMs());
        this.current = spec;
        log.info("云端 Provider 已装配 provider={} model={} baseUrl={}",
                spec.providerId(), spec.model(), spec.baseUrl());
    }

    @Override
    public String providerId() {
        AiProviderService.RuntimeSpec spec = current;
        return spec == null ? AiProviderService.DEEPSEEK : spec.providerId();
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
        return target == null ? new LlmCapabilities(32_768, false, true) : target.capabilities();
    }

    @Override
    public boolean configured() {
        return delegate != null;
    }

    @Override
    public String providerKind() {
        return "CLOUD";
    }

    @Override
    public int defaultTimeoutMs() {
        LlmProvider target = delegate;
        return target == null ? 60_000 : target.defaultTimeoutMs();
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
            throw new LlmException.Unavailable("云端模型尚未配置：请在系统管理中填写 DeepSeek API Key 并启用");
        }
        return target;
    }
}
