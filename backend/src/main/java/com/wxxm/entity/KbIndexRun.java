package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `kb_index_run` 映射（`V11__kb_index_run.sql`）。
 *
 * <p>一行 = 一次批量重建任务。`status=0` 的行**不一定**是中断：可能正在跑。
 * 判定依据是 `heartbeat_at` 是否超过租约（`V12` 起），而不是"存在即中断"——
 * 后者会把并发时的正常任务误判为中断（审测 `P1-05` 的根因）。
 */
public class KbIndexRun {

    public Long id;
    public String modelId;
    public String modelRevision;
    public Integer dimension;
    /** ALL / BRAND / DOC_TYPE / STALE。 */
    public String scope;
    public String scopeValue;
    public Integer forceRebuild;
    public Integer totalDocs;
    public Integer succeededDocs;
    public Integer failedDocs;
    public Integer skippedDocs;
    public Integer chunksIndexed;
    /** 0 进行中 / 1 全部成功 / 2 部分失败 / 3 失败或中断。 */
    public Integer status;
    /** 最后心跳（`V12`）：租约判定用，只有心跳停了才算中断。 */
    public LocalDateTime heartbeatAt;
    /** 已处理到的文档 id（`V12`）：`scope=ALL` 的断点续做游标。 */
    public Long lastDocumentId;
    /** 持有租约的实例标识（`V12`）。 */
    public String leaseOwner;
    public String error;
    public LocalDateTime startedAt;
    public LocalDateTime finishedAt;
    public String createdBy;
}
