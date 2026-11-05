package com.wxxm.service.model;

/**
 * 生成模型调用错误（闭集，`T-P501` / `ADR-0073`）。
 *
 * <p>四类语义必须能被上层（HTTP 语义 / `model_call_log.failure_category`）无歧义区分：
 * <ul>
 *   <li>{@link Unavailable}：服务连不上 / 5xx / 模型不存在（配置错误）——"生成服务不可用"；</li>
 *   <li>{@link Timeout}：单次调用超时——"这一次没来得及"，原样重发通常能过；</li>
 *   <li>{@link BadResponse}：响应非法（非 JSON / 截断 / 超限）——模型侧产出问题，重试可能过；</li>
 *   <li>{@link Blocked}：请求被上游拒绝（如内容策略）——重试无意义。</li>
 * </ul>
 * 与 `EmbeddingException` 同构（`T-P403` 的经验：错误分类错了，重试策略必然跟着错）。
 */
public abstract class LlmException extends RuntimeException {

    /** 失败类别（落 `model_call_log.failure_category` 的闭集值）。 */
    private final String category;

    protected LlmException(String category, String message) {
        super(message);
        this.category = category;
    }

    protected LlmException(String category, String message, Throwable cause) {
        super(message, cause);
        this.category = category;
    }

    public String category() {
        return category;
    }

    /** 生成服务不可用（连不上 / 5xx / 模型未安装）。 */
    public static class Unavailable extends LlmException {
        public Unavailable(String message) {
            super("MODEL_OFFLINE", message);
        }

        public Unavailable(String message, Throwable cause) {
            super("MODEL_OFFLINE", message, cause);
        }
    }

    /** 模型不存在（配置错误：未 pull / 名字写错）。明确点名模型，方便运维修。 */
    public static class ModelNotFound extends LlmException {
        public ModelNotFound(String message) {
            super("MODEL_NOT_FOUND", message);
        }
    }

    /** 单次生成超时。 */
    public static class Timeout extends LlmException {
        public Timeout(String message, Throwable cause) {
            super("MODEL_TIMEOUT", message, cause);
        }
    }

    /** 响应非法：非约定结构 / 截断 / 超长。 */
    public static class BadResponse extends LlmException {
        public BadResponse(String message) {
            super("BAD_RESPONSE", message);
        }

        public BadResponse(String message, Throwable cause) {
            super("BAD_RESPONSE", message, cause);
        }
    }

    /** 请求被上游拒绝（内容策略等）。 */
    public static class Blocked extends LlmException {
        public Blocked(String message) {
            super("MODEL_BLOCKED", message);
        }
    }

    /**
     * 流式输出被中途中断（客户端断连 / 写 SSE 失败）。
     *
     * <p>**必须与"模型失败"和"完成"都区分开**：中断时模型可能已经生成了一部分，
     * 把它记成 `GENERATION_FAILED` 会掩盖"没拿到完整答案"，记成成功则更糟。
     */
    public static class StreamAborted extends LlmException {
        public StreamAborted(String message, Throwable cause) {
            super("STREAM_ABORTED", message, cause);
        }
    }
}
