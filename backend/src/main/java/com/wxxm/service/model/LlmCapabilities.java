package com.wxxm.service.model;

/**
 * 生成模型能力与限制（`T-P501`）。
 *
 * <p>调用方（上下文预算）据此决定装多少知识片段；换模型只改配置与这里，
 * 不改业务代码（"切换只改配置"的验收口径）。
 *
 * @param contextTokens      模型上下文窗口（token；Ollama 里由 `num_ctx` 控制）
 * @param structuredOutput   是否支持结构化 JSON 输出约束
 * @param streaming          是否支持流式（第一轮未用，如实报 false）
 */
public record LlmCapabilities(int contextTokens, boolean structuredOutput, boolean streaming) {
}
