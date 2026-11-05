package com.wxxm.service.model;

import java.util.function.Consumer;

/**
 * 生成模型接入层（`T-P501` / `ADR-0073`；P5 二轮扩展，`ADR-0074`）。
 *
 * <p><b>契约纪律</b>：
 * <ul>
 *   <li>模型不可用必须抛 {@link LlmException.Unavailable} / {@link LlmException.ModelNotFound}，
 *       <b>绝不返回"看起来成功"的空文本</b>——那是最危险的静默失败；</li>
 *   <li>超时必须抛 {@link LlmException.Timeout}，由 Provider 强制，不依赖调用方；</li>
 *   <li>结构化输出（{@code jsonSchema} 非空）返回的文本<b>不保证</b>合法 JSON——
 *       解析与 schema 校验是调用方（`RepairAssistantService`）的职责；
 *       Provider 只负责把约束传给模型（Ollama `format` / OpenAI `response_format`）；</li>
 *   <li>流式是<b>可选能力</b>：默认实现退化为"一次性返回完整文本"（一次 delta），
 *       调用方必须依据 {@link LlmCapabilities#streaming()} 区分"真流式"与"伪流式"，
 *       不得把单次 delta 说成逐 token 输出；</li>
 *   <li><b>凭据永不进入本层之外</b>：Provider 只持有内存中的 key，不写日志、不进异常消息。</li>
 * </ul>
 *
 * <p>实现：{@link OllamaChatProvider}（本地）/ {@link OpenAiCompatibleChatProvider}（云端）/
 * {@link FakeChatProvider}（仅开发测试）。
 */
public interface LlmProvider {

    /** 实现标识（`ollama` / `openai-compatible` / `fake`；落 `model_call_log.provider`）。 */
    String providerId();

    /** 模型标识（如 `qwen3:4b-instruct`；禁止只记会漂移的 `latest`，digest 另见 {@link #modelRevision()}）。 */
    String modelId();

    /** 模型构建标识（Ollama digest；云端返回的 model 快照；取不到返回 null，如实呈现为"版本未知"）。 */
    String modelRevision();

    /** 模型能力与限制（上下文窗口 / 结构化输出 / 流式）。 */
    LlmCapabilities capabilities();

    /** 该 Provider 是否已具备调用条件（云端：key + baseUrl + model 齐备；本地：恒 true）。 */
    default boolean configured() {
        return true;
    }

    /**
     * Provider 类型（`LOCAL` / `CLOUD`），用于路由与成本口径。
     *
     * <p>不用类名判断：`FakeChatProvider` 同时用于本地与云端测试装配。
     */
    default String providerKind() {
        return "LOCAL";
    }

    /**
     * 该 Provider 的默认单次超时（毫秒）。
     *
     * <p>本地 CPU 推理 30~90s 是常态，云端通常 10~60s；由 Provider 自己声明，
     * 业务层不再到处读某一家的配置。
     */
    default int defaultTimeoutMs() {
        return 180_000;
    }

    /**
     * 同步生成。
     *
     * @param request 请求（含消息、可选结构化约束、大小与超时限制）
     * @return 生成结果
     * @throws LlmException 见 {@link LlmException} 的闭集
     */
    ChatResult generate(ChatRequest request);

    /**
     * 流式生成（默认退化为同步生成 + 一次性回调）。
     *
     * <p><b>默认实现是诚实的降级</b>：不把整段文本拆成假 token 逐字发送。
     * 真流式由 {@link OllamaChatProvider} / {@link OpenAiCompatibleChatProvider} 覆盖。
     *
     * @param request 请求
     * @param onDelta 增量文本回调（可能被调用 1 次；调用方负责线程安全与断连处理）
     * @return 与同步口径一致的最终结果（含完整文本与 usage）
     */
    default ChatResult generateStream(ChatRequest request, Consumer<String> onDelta) {
        ChatResult result = generate(request);
        if (onDelta != null && result.text() != null && !result.text().isEmpty()) {
            onDelta.accept(result.text());
        }
        return result;
    }
}
