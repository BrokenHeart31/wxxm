package com.wxxm.service.model;

import java.util.List;

/**
 * 生成模型调用请求（`T-P501` / `ADR-0073`）。
 *
 * <p>只用 `system/user/assistant` 文本子集（设计 04 §4 v2 的归一化决定）：
 * 不携带任何 provider 专有字段，云端 Provider（第二轮）实现同一结构。
 *
 * @param messages   对话消息（第一条通常是 system；没有 system 也可以）
 * @param jsonSchema 结构化输出约束（Ollama `format` / OpenAI `response_format`）；
 *                   为 null 表示自由文本生成
 * @param maxChars   响应字符上限（超限判 BadResponse；防"超长结果"占满内存）
 * @param timeoutMs  单次调用超时（毫秒；由 Provider 强制，不依赖调用方自觉）
 */
public record ChatRequest(List<ChatMessage> messages, String jsonSchema, int maxChars, long timeoutMs) {

    public ChatRequest {
        messages = messages == null ? List.of() : List.copyOf(messages);
    }

    /** 拼装全部消息的字符数（近似 token 预算的输入量：中文 token ≈ chars/1.5）。 */
    public int totalChars() {
        int total = 0;
        for (ChatMessage message : messages) {
            total += message.content() == null ? 0 : message.content().length();
        }
        return total;
    }
}
