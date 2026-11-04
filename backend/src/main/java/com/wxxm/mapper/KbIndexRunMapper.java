package com.wxxm.mapper;

import com.wxxm.entity.KbIndexRun;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * `kb_index_run` 访问（`V11` / `V12` / `P4` 四轮）。
 *
 * <p><b>互斥不再靠"先查再写"</b>：审测 `P1-05` 实测三并发全部 200、互相把对方标记成
 * "上次进程中断"。现在由 `V12` 的 `uk_kb_run_single`（`status=0` 时 `running_flag=1`，
 * 否则 NULL）保证"同一时刻最多一条运行中记录"——插入成功即完成**原子认领**，
 * 插入冲突（`DuplicateKeyException`）即"已有任务在跑"。数据库负责互斥，多实例同样成立。
 *
 * <p><b>租约</b>：`heartbeat_at` 由执行线程逐篇刷新。只有心跳超期的 `status=0` 记录才允许被
 * 判定为中断（{@link #expireStale}），因此"正在跑的任务"不会被别的请求误标。
 */
@Mapper
public interface KbIndexRunMapper {

    @Insert("""
            INSERT INTO kb_index_run (model_id, model_revision, dimension, scope, scope_value,
                                      force_rebuild, total_docs, status, heartbeat_at, lease_owner, created_by)
            VALUES (#{modelId}, #{modelRevision}, #{dimension}, #{scope}, #{scopeValue},
                    #{forceRebuild}, #{totalDocs}, 0, #{heartbeatAt}, #{leaseOwner}, #{createdBy})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KbIndexRun run);

    @Select("""
            SELECT id, model_id, model_revision, dimension, scope, scope_value, force_rebuild,
                   total_docs, succeeded_docs, failed_docs, skipped_docs, chunks_indexed,
                   status, heartbeat_at, last_document_id, lease_owner, error,
                   started_at, finished_at, created_by
              FROM kb_index_run WHERE id = #{id}
            """)
    KbIndexRun findById(@Param("id") Long id);

    @Select("""
            SELECT id, model_id, model_revision, dimension, scope, scope_value, force_rebuild,
                   total_docs, succeeded_docs, failed_docs, skipped_docs, chunks_indexed,
                   status, heartbeat_at, last_document_id, lease_owner, error,
                   started_at, finished_at, created_by
              FROM kb_index_run ORDER BY id DESC LIMIT 1
            """)
    KbIndexRun findLatest();

    /** 是否已有任务在跑（口径与 `uk_kb_run_single` 一致）。 */
    @Select("SELECT COUNT(*) FROM kb_index_run WHERE status = 0")
    long countRunning();

    /**
     * 把**心跳超期**的运行中任务标记为中断。
     *
     * <p>与旧 `abandonRunning()` 的区别：旧版无条件把所有 `status=0` 改成中断，
     * 于是并发时后到的请求会把正在跑的同伴判死（伪造审计）。现在只有心跳停了才判定。
     *
     * @param cutoff 心跳早于此刻视为失效
     * @param reason 写入的失败原因
     * @return 被回收的任务数
     */
    @Update("""
            UPDATE kb_index_run
               SET status = 3, error = #{reason}, finished_at = NOW(3)
             WHERE status = 0 AND (heartbeat_at IS NULL OR heartbeat_at < #{cutoff})
            """)
    int expireStale(@Param("cutoff") LocalDateTime cutoff, @Param("reason") String reason);

    /**
     * 心跳 + 进度 + 游标（一次 UPDATE）。
     *
     * <p>只对仍在运行的任务生效（`status = 0`）：若任务已被判定中断，后续心跳不会把它"复活"。
     *
     * @param id              任务 id
     * @param succeeded       成功篇数
     * @param failed          失败篇数
     * @param skipped         跳过篇数
     * @param chunks          累计片段数
     * @param lastDocumentId  已处理到的文档 id（断点续做用）
     * @return 受影响行数（0 = 任务已不在运行态）
     */
    @Update("""
            UPDATE kb_index_run
               SET succeeded_docs = #{succeeded}, failed_docs = #{failed}, skipped_docs = #{skipped},
                   chunks_indexed = #{chunks}, last_document_id = #{lastDocumentId}, heartbeat_at = NOW(3)
             WHERE id = #{id} AND status = 0
            """)
    int heartbeat(@Param("id") Long id, @Param("succeeded") int succeeded, @Param("failed") int failed,
                  @Param("skipped") int skipped, @Param("chunks") int chunks,
                  @Param("lastDocumentId") Long lastDocumentId);

    /** 结束任务：`status` 只允许 1/2/3（由调用方判定），并写结束时间。 */
    @Update("""
            UPDATE kb_index_run
               SET status = #{status}, error = #{error},
                   succeeded_docs = #{succeeded}, failed_docs = #{failed}, skipped_docs = #{skipped},
                   chunks_indexed = #{chunks}, finished_at = NOW(3), heartbeat_at = NOW(3)
             WHERE id = #{id}
            """)
    int finish(@Param("id") Long id, @Param("status") int status, @Param("error") String error,
               @Param("succeeded") int succeeded, @Param("failed") int failed,
               @Param("skipped") int skipped, @Param("chunks") int chunks);

    /** 最近若干次任务（状态页展示）。 */
    @Select("""
            SELECT id, model_id, model_revision, dimension, scope, scope_value, force_rebuild,
                   total_docs, succeeded_docs, failed_docs, skipped_docs, chunks_indexed,
                   status, heartbeat_at, last_document_id, lease_owner, error,
                   started_at, finished_at, created_by
              FROM kb_index_run ORDER BY id DESC LIMIT #{limit}
            """)
    List<KbIndexRun> recent(@Param("limit") int limit);
}
