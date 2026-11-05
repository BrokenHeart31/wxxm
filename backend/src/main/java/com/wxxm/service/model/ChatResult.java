package com.wxxm.service.model;

/**
 * 生成调用结果（`T-P501`；P5 二轮增加 {@code finishReason}）。
 *
 * @param text                模型输出文本（结构化输出时是 JSON 文本，由上层解析校验）
 * @param promptTokens        输入 token 数（provider 不报告则为 null——**不估算冒充**）
 * @param completionTokens    输出 token 数（同上）
 * @param elapsedMs           本次调用耗时（毫秒）
 * @param modelRevision       实际使用的模型构建标识（Ollama digest / 云端返回的 model 快照；取不到为 null）
 * @param finishReason        结束原因（`stop` / `length` / `content_filter` / null=provider 未报告）
 */
public record ChatResult(String text, Integer promptTokens, Integer completionTokens,
                         long elapsedMs, String modelRevision, String finishReason) {

    /** 兼容 P5 一轮的构造口径（无 finishReason）。 */
    public ChatResult(String text, Integer promptTokens, Integer completionTokens,
                      long elapsedMs, String modelRevision) {
        this(text, promptTokens, completionTokens, elapsedMs, modelRevision, null);
    }

    /** 输出是否因长度上限被截断（截断的结构化 JSON 一定不完整，上层必须按失败处理）。 */
    public boolean truncated() {
        return "length".equalsIgnoreCase(finishReason);
    }
}
