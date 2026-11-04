package com.wxxm.service.knowledge.embed;

import java.util.ArrayList;
import java.util.List;

/**
 * Embedding 抽象（`T-P403` / `ADR-0070`）。
 *
 * <p>三个实现约束：
 * <ol>
 *   <li><b>维度稳定</b>：同一索引里的向量必须同模型、同维度；换模型 = 全量重建（见
 *       {@link com.wxxm.service.knowledge.KnowledgeDocumentService#reindex}）；</li>
 *   <li><b>可判别失败</b>：不可用 / 超时 / 维度不符 / 响应不可解析，分别抛
 *       {@link EmbeddingException} 的子类，**不返回零向量**（零向量会让余弦恒为 0，
 *       静默变成"检索不到"而不是"索引失败"）；</li>
 *   <li><b>批量有界</b>：单次批量由 {@code maxBatch} 控制，默认 16，避免一次请求打爆模型服务。</li>
 * </ol>
 */
public interface EmbeddingProvider {

    /** 模型标识（写进 `kb_document.embedding_model` / `kb_chunk.embedding_model`）。 */
    String modelId();

    /** 向量维度（写进 `embedding_dim`，检索时不一致即跳过）。 */
    int dimension();

    /**
     * 模型版本 / 构建标识（如 Ollama 的 `sha256:…` digest）。
     *
     * <p>为什么需要它：`bge-m3` 是**可变标签**，同一个名字可能对应不同构建。
     * 只记名字无法证明"索引是用哪个构建算的"，换构建时也就无法判断要不要重建。
     * 取不到时返回 {@code null}（不阻断索引，但状态接口会显示"版本未知"）。
     *
     * @return 版本标识或 null
     */
    default String revision() {
        return null;
    }

    /**
     * 是否具备语义能力。
     *
     * <p>{@code false} 表示"确定性词法向量"（离线特征哈希），只能做字面相似；
     * 该值会写进日志与导入响应，**不允许**在 UI 上宣称"语义检索"。
     */
    boolean semantic();

    /**
     * 单条向量化。
     *
     * @param text 文本（非空；超长由实现截断）
     * @return 单位向量（已 L2 归一化前也可，调用方会再算范数）
     * @throws EmbeddingException 不可用 / 超时 / 维度不符 / 响应异常
     */
    float[] embed(String text);

    /**
     * 批量向量化（默认实现：顺序调用，受 {@code maxBatch} 约束）。
     *
     * @param texts    文本列表
     * @param maxBatch 单批上限（<=0 视为 16）
     * @return 与输入同序的向量
     */
    default List<float[]> embedBatch(List<String> texts, int maxBatch) {
        int batch = maxBatch <= 0 ? 16 : maxBatch;
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (int start = 0; start < texts.size(); start += batch) {
            int end = Math.min(texts.size(), start + batch);
            for (int i = start; i < end; i++) {
                vectors.add(embed(texts.get(i)));
            }
        }
        return vectors;
    }
}
