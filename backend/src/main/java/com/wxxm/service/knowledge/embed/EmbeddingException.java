package com.wxxm.service.knowledge.embed;

/**
 * Embedding 失败（`T-P403`）。
 *
 * <p>四种语义，分别对应不同的运维动作：
 * <ul>
 *   <li>{@link Unavailable}：连不上模型服务 → `503`，导入失败但不产生索引；</li>
 *   <li>{@link Timeout}：超时 → `503`，可重试；</li>
 *   <li>{@link DimensionMismatch}：模型维度与索引不一致 → **必须重建索引**，不能混写；</li>
 *   <li>{@link BadResponse}：响应不可解析 / 空向量 → 视为失败，**不得**用零向量兜底。</li>
 * </ul>
 */
public class EmbeddingException extends RuntimeException {

    public EmbeddingException(String message) {
        super(message);
    }

    public EmbeddingException(String message, Throwable cause) {
        super(message, cause);
    }

    /** 模型服务不可用。 */
    public static class Unavailable extends EmbeddingException {
        public Unavailable(String message) {
            super(message);
        }

        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 模型服务超时。 */
    public static class Timeout extends EmbeddingException {
        public Timeout(String message) {
            super(message);
        }

        public Timeout(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 维度与索引/配置不一致。 */
    public static class DimensionMismatch extends EmbeddingException {
        public DimensionMismatch(String message) {
            super(message);
        }
    }

    /** 响应不可解析 / 空向量 / 数量不符 / 数值非法。 */
    public static class BadResponse extends EmbeddingException {
        public BadResponse(String message) {
            super(message);
        }
    }

    /**
     * 模型不存在（`T-P403 二轮`）。
     *
     * <p>与 {@link Unavailable} 分开：服务是活的、只是没有这个模型，运维动作是
     * `ollama pull <model>` 而不是"检查服务是否启动"。两者都让索引失败，
     * 但把"模型没拉"报成"服务挂了"会让人查错方向。
     */
    public static class ModelNotFound extends EmbeddingException {
        public ModelNotFound(String message) {
            super(message);
        }
    }
}
