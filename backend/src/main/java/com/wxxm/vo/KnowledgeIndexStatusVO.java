package com.wxxm.vo;

import java.util.List;

/**
 * 索引状态（`T-P403` 二轮）：回答"现在检索用的是哪个模型、库里有多少知识还不在这个索引里"。
 *
 * <p>为什么必须对外暴露：换 embedding 模型时，未重建的文档**按设计**检索不到
 * （模型过滤在 SQL 层）。如果界面只显示"共 25 篇"，运维会以为检索坏了。
 * 这里把 `staleDocs` 与 `warning` 明写出来，让"覆盖度暂时下降"变成可见状态，
 * 而不是一个安静的错误。
 *
 * @param modelId          当前模型标识
 * @param modelRevision    模型构建标识（可空）
 * @param dimension        维度
 * @param semantic         是否具备语义能力
 * @param totalDocs        可用文档总数
 * @param indexedDocs      已按当前模型索引的篇数
 * @param staleDocs        已索引但用的是别的模型（重建前不可检索）
 * @param failedDocs       索引失败的篇数
 * @param pendingDocs      待索引/索引中
 * @param searchableChunks 当前模型下可检索的片段数
 * @param consistent       是否所有可用文档都在当前模型索引里
 * @param warning          不一致时的可读提示（一致时为 null）
 * @param retrieval        当前生效的检索参数（评测报告要能自证口径，不靠 CLI 字符串）
 * @param lastRun          最近一次重建任务（可空）
 */
public record KnowledgeIndexStatusVO(String modelId, String modelRevision, int dimension, boolean semantic,
                                     int totalDocs, int indexedDocs, int staleDocs, int failedDocs,
                                     int pendingDocs, long searchableChunks, boolean consistent, String warning,
                                     RetrievalConfig retrieval, KnowledgeIndexRunVO lastRun) {

    /**
     * 装配状态视图。
     *
     * @param stats           统计
     * @param chunks          当前模型可检索片段数
     * @param modelId         模型标识
     * @param revision        模型构建标识
     * @param dimension       维度
     * @param semantic        是否语义
     * @param lastRun         最近任务
     * @return 视图
     */
    public static KnowledgeIndexStatusVO of(KbIndexStats stats, long chunks, String modelId, String revision,
                                            int dimension, boolean semantic, RetrievalConfig retrieval,
                                            KnowledgeIndexRunVO lastRun) {
        boolean consistent = stats != null && stats.total > 0 && stats.stale == 0 && stats.failed == 0
                && stats.pending == 0;
        String warning = null;
        if (stats != null && stats.total > 0) {
            if (stats.stale > 0) {
                warning = stats.stale + " 篇文档仍用旧模型索引，重建前不会出现在检索结果中";
            } else if (stats.failed > 0) {
                warning = stats.failed + " 篇文档索引失败，检索不可见（可在管理页查看原因并重建）";
            } else if (stats.pending > 0) {
                warning = stats.pending + " 篇文档尚未完成索引";
            }
        }
        return new KnowledgeIndexStatusVO(modelId, revision, dimension, semantic,
                stats == null ? 0 : stats.total, stats == null ? 0 : stats.indexed,
                stats == null ? 0 : stats.stale, stats == null ? 0 : stats.failed,
                stats == null ? 0 : stats.pending, chunks, consistent, warning, retrieval, lastRun);
    }

    /**
     * 检索响应里携带的精简索引信息（只带"影响解读结果"的字段）。
     *
     * @param modelId       模型标识
     * @param dimension     维度
     * @param semantic      是否语义
     * @param indexedDocs   已按当前模型索引的篇数
     * @param staleDocs     旧模型篇数
     * @param warning       提示（可空）
     */
    public record Brief(String modelId, int dimension, boolean semantic, int indexedDocs, int staleDocs,
                        String warning) {
    }

    /** 供检索响应使用：只保留与本次结果解读相关的字段。 */
    public Brief brief() {
        return new Brief(modelId, dimension, semantic, indexedDocs, staleDocs, warning);
    }

    /**
     * 当前生效的检索参数（只读快照）。
     *
     * <p>为什么放进状态接口：二轮评测报告把阈值写成 CLI 参数字符串，事后无法证明服务端到底用了什么
     * （审测 `P2` 记录过这一点）。现在由服务端自报，评测脚本原样抄进报告，口径可复现。
     *
     * @param minSimilarity  余弦下限
     * @param minCoverage    IDF 覆盖率下限
     * @param rrfK           RRF 常数
     * @param topK           默认返回条数
     * @param batchSize      流式扫描单批行数
     * @param maxScanChunks  安全阀（最大扫描块数）
     */
    public record RetrievalConfig(double minSimilarity, double minCoverage, int rrfK, int topK,
                                  int batchSize, int maxScanChunks) {
    }

    /** 兼容：状态页也返回历史任务列表时用。 */
    public record WithHistory(KnowledgeIndexStatusVO status, List<KnowledgeIndexRunVO> recentRuns) {
    }
}
