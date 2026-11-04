package com.wxxm.mapper;

import com.wxxm.entity.KbIndexRun;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * `kb_index_run` 访问（`V11` / `T-P403` 二轮）。
 *
 * <p>写入是**增量**的：每处理完一篇就更新一次计数。这样进程被杀掉时，
 * 表里留下的是"已经完成到第几篇"的真实进度，而不是一个全 0 的假记录。
 */
@Mapper
public interface KbIndexRunMapper {

    @Insert("""
            INSERT INTO kb_index_run (model_id, model_revision, dimension, scope, scope_value,
                                      force_rebuild, total_docs, status, created_by)
            VALUES (#{modelId}, #{modelRevision}, #{dimension}, #{scope}, #{scopeValue},
                    #{forceRebuild}, #{totalDocs}, 0, #{createdBy})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KbIndexRun run);

    @Select("""
            SELECT id, model_id, model_revision, dimension, scope, scope_value, force_rebuild,
                   total_docs, succeeded_docs, failed_docs, skipped_docs, chunks_indexed,
                   status, error, started_at, finished_at, created_by
              FROM kb_index_run WHERE id = #{id}
            """)
    KbIndexRun findById(@Param("id") Long id);

    @Select("""
            SELECT id, model_id, model_revision, dimension, scope, scope_value, force_rebuild,
                   total_docs, succeeded_docs, failed_docs, skipped_docs, chunks_indexed,
                   status, error, started_at, finished_at, created_by
              FROM kb_index_run ORDER BY id DESC LIMIT 1
            """)
    KbIndexRun findLatest();

    /** 是否已有任务在跑（单飞：同一时刻只允许一个重建任务，避免重复写入同一批片段）。 */
    @Select("SELECT COUNT(*) FROM kb_index_run WHERE status = 0")
    long countRunning();

    /**
     * 把"上次进程留下的进行中任务"标记为中断。
     *
     * <p>没有这一步，服务重启后表里会永远留着 `status=0` 的幽灵任务，
     * 而且单飞检查会永远拒绝新任务。
     */
    @Update("""
            UPDATE kb_index_run
               SET status = 3, error = '上次进程中断（服务重启或崩溃），请重新发起重建',
                   finished_at = NOW(3)
             WHERE status = 0
            """)
    int abandonRunning();

    @Update("""
            UPDATE kb_index_run
               SET succeeded_docs = #{succeeded}, failed_docs = #{failed}, skipped_docs = #{skipped},
                   chunks_indexed = #{chunks}
             WHERE id = #{id} AND status = 0
            """)
    int updateProgress(@Param("id") Long id, @Param("succeeded") int succeeded,
                       @Param("failed") int failed, @Param("skipped") int skipped,
                       @Param("chunks") int chunks);

    /** 结束任务：`status` 只允许 1/2/3（由调用方判定），并写结束时间。 */
    @Update("""
            UPDATE kb_index_run
               SET status = #{status}, error = #{error},
                   succeeded_docs = #{succeeded}, failed_docs = #{failed}, skipped_docs = #{skipped},
                   chunks_indexed = #{chunks}, finished_at = NOW(3)
             WHERE id = #{id}
            """)
    int finish(@Param("id") Long id, @Param("status") int status, @Param("error") String error,
               @Param("succeeded") int succeeded, @Param("failed") int failed,
               @Param("skipped") int skipped, @Param("chunks") int chunks);

    /** 最近若干次任务（状态页展示）。 */
    @Select("""
            SELECT id, model_id, model_revision, dimension, scope, scope_value, force_rebuild,
                   total_docs, succeeded_docs, failed_docs, skipped_docs, chunks_indexed,
                   status, error, started_at, finished_at, created_by
              FROM kb_index_run ORDER BY id DESC LIMIT #{limit}
            """)
    List<KbIndexRun> recent(@Param("limit") int limit);
}
