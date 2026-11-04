package com.wxxm.vo;

import com.wxxm.entity.KbIndexRun;

import java.time.LocalDateTime;

/**
 * 一次重建任务的对外视图（`T-P403` 二轮 / `P4` 四轮新增租约与剩余量）。
 *
 * <p>管理端要回答的三个问题：<b>现在在跑吗、跑到哪了、失败了什么</b>。
 * 因此除计数外还给出 {@code remainingDocs}（剩余）与 {@code heartbeatAt}（最后心跳）——
 * 只有心跳能区分"还在跑"与"进程已经死了但记录没结清"。
 *
 * @param runId          任务 id
 * @param modelId        模型标识
 * @param modelRevision  模型构建标识（null = 取不到，界面上显示"版本未知"）
 * @param dimension      维度
 * @param scope          范围（STALE/ALL/BRAND/DOC_TYPE）
 * @param scopeValue     范围参数
 * @param totalDocs      计划篇数
 * @param succeededDocs  成功篇数
 * @param failedDocs     失败篇数
 * @param skippedDocs    跳过篇数
 * @param remainingDocs  剩余篇数（total - 已处理，不会出现负数）
 * @param chunksIndexed  累计写入片段数
 * @param status         0 进行中 / 1 全成功 / 2 部分失败 / 3 失败或中断
 * @param statusLabel    状态标签
 * @param error          整体失败原因
 * @param lastDocumentId 已处理到的文档 id（断点续做游标）
 * @param leaseOwner     持有租约的实例
 * @param heartbeatAt    最后心跳时间
 * @param startedAt      开始时间
 * @param finishedAt     结束时间（null = 还在跑）
 * @param createdBy      发起人
 */
public record KnowledgeIndexRunVO(Long runId, String modelId, String modelRevision, Integer dimension,
                                  String scope, String scopeValue, Integer totalDocs, Integer succeededDocs,
                                  Integer failedDocs, Integer skippedDocs, Integer remainingDocs,
                                  Integer chunksIndexed, Integer status, String statusLabel, String error,
                                  Long lastDocumentId, String leaseOwner, LocalDateTime heartbeatAt,
                                  LocalDateTime startedAt, LocalDateTime finishedAt, String createdBy) {

    /** 从实体转换（`status` 为空按进行中处理，避免 null 传播到前端）。 */
    public static KnowledgeIndexRunVO of(KbIndexRun run) {
        if (run == null) {
            return null;
        }
        int status = run.status == null ? 0 : run.status;
        int total = run.totalDocs == null ? 0 : run.totalDocs;
        int done = (run.succeededDocs == null ? 0 : run.succeededDocs)
                + (run.failedDocs == null ? 0 : run.failedDocs)
                + (run.skippedDocs == null ? 0 : run.skippedDocs);
        int remaining = Math.max(0, total - done);
        return new KnowledgeIndexRunVO(run.id, run.modelId, run.modelRevision, run.dimension, run.scope,
                run.scopeValue, run.totalDocs, run.succeededDocs, run.failedDocs, run.skippedDocs,
                remaining, run.chunksIndexed, status, label(status), run.error, run.lastDocumentId,
                run.leaseOwner, run.heartbeatAt, run.startedAt, run.finishedAt, run.createdBy);
    }

    private static String label(int status) {
        return switch (status) {
            case 0 -> "进行中";
            case 1 -> "全部成功";
            case 2 -> "部分失败";
            default -> "失败或中断";
        };
    }
}
