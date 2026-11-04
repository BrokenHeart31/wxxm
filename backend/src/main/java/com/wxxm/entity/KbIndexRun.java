package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `kb_index_run` 映射（`V11__kb_index_run.sql`）。
 *
 * <p>一行 = 一次批量重建任务。`status=0` 且 `finished_at IS NULL` 的行如果在新进程里还出现，
 * 说明上次进程中断了——启动新任务时会被标记为 3（失败/中断），不假装成功。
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
    public String error;
    public LocalDateTime startedAt;
    public LocalDateTime finishedAt;
    public String createdBy;
}
