package com.wxxm.service.knowledge.embed;

import com.wxxm.service.knowledge.retrieval.KnowledgeTokenizer;

import java.util.List;

/**
 * 离线确定性向量（`T-P403`）：**特征哈希词袋**，不是语义模型。
 *
 * <p>用途只有两个：① 本机没有 embedding 模型时让整条索引/检索链路可运行、可测试；
 * ② 作为"零依赖基线"与真实模型做对照。它**不理解同义词**（"花屏"与"显示异常"不相似），
 * 因此 {@link #semantic()} 返回 {@code false}，导入响应与日志都会明确标注，
 * **禁止**在 UI 上把它描述为"语义检索"。
 *
 * <p>算法：词元（中文二元组 + 英文词）→ 非负哈希取模定桶 → 用哈希高位定符号 →
 * L2 归一化。维度 384，足够区分本项目的千级片段，且 BLOB 仅 1.5KB。
 *
 * <p>生产禁用：`AttachmentScanConfig` 的同款守卫在 `KnowledgeConfig` 里——`prod` profile
 * 装配本类直接启动失败。
 */
public class HashingEmbeddingProvider implements EmbeddingProvider {

    /** 模型标识（写库；换它 = 重建索引）。 */
    public static final String MODEL_ID = "hashing-ngram-384-v1";

    /** 维度。 */
    public static final int DIMENSION = 384;

    @Override
    public String modelId() {
        return MODEL_ID;
    }

    @Override
    public int dimension() {
        return DIMENSION;
    }

    @Override
    public boolean semantic() {
        return false;
    }

    @Override
    public float[] embed(String text) {
        float[] vector = new float[DIMENSION];
        List<String> tokens = KnowledgeTokenizer.distinctTokens(text);
        for (String token : tokens) {
            int hash = token.hashCode();
            // 正哈希（掩掉符号位）决定桶，高位决定符号：同一词元恒定落在同一维同一方向
            int bucket = (hash & 0x7FFFFFFF) % DIMENSION;
            float sign = ((hash >>> 16) & 1) == 0 ? 1f : -1f;
            vector[bucket] += sign;
        }
        EmbeddingVector.normalize(vector);
        return vector;
    }
}
