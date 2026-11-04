package com.wxxm.service.model;

/**
 * 生成模型接入层（`T-P501` / `ADR-0073` / 设计 35 §3）。
 *
 * <p><b>契约纪律</b>：
 * <ul>
 *   <li>模型不可用必须抛 {@link LlmException.Unavailable} / {@link LlmException.ModelNotFound}，
 *       <b>绝不返回"看起来成功"的空文本</b>——那是最危险的静默失败；</li>
 *   <li>超时必须抛 {@link LlmException.Timeout}，由 Provider 强制，不依赖调用方；</li>
 *   <li>结构化输出（{@code jsonSchema} 非空）返回的文本<b>不保证</b>合法 JSON——
 *       解析与 schema 校验是调用方（`RepairAssistantService`）的职责；
 *       Provider 只负责把约束传给模型（Ollama `format` / OpenAI `response_format`）；</li>
 *   <li>流式扩展是<b>增量接口</b>：第一轮不建空壳（`ADR-0073`），第二轮需要时再加
 *       `generateStream(...)`，不破坏本接口既有实现。</li>
 * </ul>
 *
 * <p>实现：{@link OllamaChatProvider}（本地，默认）/ {@link FakeChatProvider}（仅开发测试）。
 * 云端 OpenAI 兼容 Provider 属 P5 第二轮。
 */
public interface LlmProvider {

    /** 实现标识（`ollama` / `fake`；落 `model_call_log.provider`）。 */
    String providerId();

    /** 模型标识（如 `qwen3:4b-instruct`；禁止只记会漂移的 `latest`，digest 另见 {@link #modelRevision()}）。 */
    String modelId();

    /** 模型构建标识（Ollama digest；取不到返回 null，如实呈现为"版本未知"）。 */
    String modelRevision();

    /** 模型能力与限制（上下文窗口 / 结构化输出 / 流式）。 */
    LlmCapabilities capabilities();

    /**
     * 同步生成。
     *
     * @param request 请求（含消息、可选结构化约束、大小与超时限制）
     * @return 生成结果
     * @throws LlmException 见 {@link LlmException} 的四类闭集
     */
    ChatResult generate(ChatRequest request);
}
