package com.wxxm.mapper;

import com.wxxm.entity.IdempotencyRecord;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * `idempotency_record` 访问（`api-spec §5.4`；`ADR-0040`）。
 *
 * <p>时间比较一律用**库时钟** `NOW(3)`（不是应用时钟）：`expires_at` 由库算、过期判定也由库算，
 * 避免应用与 DB 时区/时钟漂移导致"刚插入就判过期"或"过期了还回放"。
 */
@Mapper
public interface IdempotencyMapper {

    /**
     * 事务开头插入 `PROCESSING` 占位（`status=1`，`expires_at = NOW(3) + 24h`）。
     *
     * <p>同键并发时第二个请求会在 `uk_idem_scope_key`（`V8:42`）上**阻塞等待**，首个事务提交后它才拿到
     * `1062`（`DuplicateKeyException`）→ 调用方回读后走 `REPLAY`。这正是契约 §5.3 记录的并发语义。
     *
     * @param record `scope` / `idemKey` / `requestHash` / `resourceType` 必填
     * @return 影响行数（恒 1）
     */
    @Insert("""
            INSERT INTO idempotency_record (scope, idem_key, request_hash, status, resource_type, resource_id,
                                            locked_at, expires_at, created_by, created_at, updated_by, updated_at)
            VALUES (#{scope}, #{idemKey}, #{requestHash}, 1, #{resourceType}, NULL,
                    NOW(3), DATE_ADD(NOW(3), INTERVAL 24 HOUR), #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertProcessing(IdempotencyRecord record);

    /**
     * 按 `(scope, idem_key)` 读记录（同事务读，`READ COMMITTED` 语义足够）。
     *
     * @param scope   接口域
     * @param idemKey 客户端幂等键
     * @return 记录；不存在返回 null
     */
    @Select("""
            SELECT id, scope, idem_key, request_hash, status, response_code, response_body,
                   resource_type, resource_id, locked_at, expires_at, created_by,
                   (expires_at < NOW(3)) AS expired
              FROM idempotency_record
             WHERE scope = #{scope}
               AND idem_key = #{idemKey}
             LIMIT 1
            """)
    IdempotencyRecord findByScopeAndKey(@Param("scope") String scope, @Param("idemKey") String idemKey);

    /**
     * 业务成功后**同事务**收口到 `SUCCEEDED`（`status=2`）。
     *
     * <p>`ck_idem_succeeded`（`V8:45`）要求 `status=2` 时 `response_code` 与 `response_body` 均非空，
     * 因此本方法一次写全四列，不拆两步。
     *
     * @param id           记录 id
     * @param responseCode 首次响应的业务 code
     * @param responseBody 首次响应的 `data` JSON
     * @param resourceType 资源类型（如 `repair_order`）
     * @param resourceId   资源 id
     * @return 影响行数（应为 1）
     */
    @Update("""
            UPDATE idempotency_record
               SET status = 2,
                   response_code = #{responseCode},
                   response_body = #{responseBody},
                   resource_type = #{resourceType},
                   resource_id = #{resourceId},
                   updated_by = #{updatedBy},
                   updated_at = NOW(3)
             WHERE id = #{id}
               AND status = 1
            """)
    int markSucceeded(@Param("id") Long id,
                      @Param("responseCode") Integer responseCode,
                      @Param("responseBody") String responseBody,
                      @Param("resourceType") String resourceType,
                      @Param("resourceId") Long resourceId,
                      @Param("updatedBy") String updatedBy);

    /**
     * 删除窗口已过的旧行（随后重新 `INSERT` 视作全新请求，`api-spec §5.4` 第 4 行）。
     *
     * @param id 记录 id
     * @return 影响行数
     */
    @Delete("DELETE FROM idempotency_record WHERE id = #{id}")
    int deleteById(@Param("id") Long id);
}
