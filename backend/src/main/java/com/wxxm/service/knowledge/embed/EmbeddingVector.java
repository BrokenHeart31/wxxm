package com.wxxm.service.knowledge.embed;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 向量编解码与相似度（`T-P403` / `ADR-0070`）。
 *
 * <p>存储格式：**float32 小端**，长度 = `dim * 4`。选它而不是 JSON 的理由：
 * 一条 384 维向量 JSON 约 3~4KB，BLOB 固定 1536B；几千条 chunk 时差异是"能全量载入内存"与"不能"。
 *
 * <p>余弦相似度只用点积 / 范数：向量入库前统一 L2 归一化（{@link HashingEmbeddingProvider} 与
 * {@link OllamaEmbeddingProvider} 都做），因此余弦 = 点积，范数仅用于校验与容错。
 */
public final class EmbeddingVector {

    private EmbeddingVector() {
    }

    /**
     * 编码为 BLOB。
     *
     * @param values 向量
     * @return float32 小端字节
     */
    public static byte[] encode(float[] values) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : values) {
            buffer.putFloat(value);
        }
        return buffer.array();
    }

    /**
     * 解码。
     *
     * @param bytes 字节
     * @param dim   维度（用于校验）
     * @return 向量
     * @throws IllegalArgumentException 长度与维度不符
     */
    public static float[] decode(byte[] bytes, int dim) {
        if (bytes == null || bytes.length != dim * Float.BYTES) {
            throw new IllegalArgumentException("向量长度与维度不一致");
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        float[] values = new float[dim];
        for (int i = 0; i < dim; i++) {
            values[i] = buffer.getFloat();
        }
        return values;
    }

    /** L2 范数。 */
    public static double norm(float[] values) {
        double sum = 0;
        for (float value : values) {
            sum += (double) value * value;
        }
        return Math.sqrt(sum);
    }

    /**
     * 余弦相似度（调用方保证维度一致）。
     *
     * @param a     查询向量
     * @param normA a 的范数
     * @param b     文档向量
     * @param normB b 的范数
     * @return -1~1；任一范数为 0 时返回 0
     */
    public static double cosine(float[] a, double normA, float[] b, double normB) {
        if (normA <= 0 || normB <= 0 || a.length != b.length) {
            return 0;
        }
        double dot = 0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
        }
        return dot / (normA * normB);
    }

    /**
     * L2 归一化（原地）。
     *
     * @param values 向量
     * @return 归一化后的范数（归一化前）
     */
    public static double normalize(float[] values) {
        double norm = norm(values);
        if (norm > 0) {
            for (int i = 0; i < values.length; i++) {
                values[i] = (float) (values[i] / norm);
            }
        }
        return norm;
    }
}
