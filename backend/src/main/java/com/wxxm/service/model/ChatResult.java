package com.wxxm.service.model;

/**
 * 生成调用结果（`T-P501`）。
 *
 * @param text                模型输出文本（结构化输出时是 JSON 文本，由上层解析校验）
 * @param promptTokens        输入 token 数（provider 不报告则为 null——**不估算冒充**）
 * @param completionTokens    输出 token 数（同上）
 * @param elapsedMs           本次调用耗时（毫秒）
 * @param modelRevision       实际使用的模型构建标识（digest；取不到为 null）
 */
public record ChatResult(String text, Integer promptTokens, Integer completionTokens,
                         long elapsedMs, String modelRevision) {
}
