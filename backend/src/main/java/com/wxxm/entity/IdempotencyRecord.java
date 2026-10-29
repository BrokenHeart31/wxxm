package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `idempotency_record` 映射（DDL `V8__idempotency.sql` §3.24）。
 *
 * <p>唯一载体是 `uk_idem_scope_key(scope, idem_key)`（`ADR-0040`）；`order_status_log` **不承担**幂等职责
 * （其 `UNIQUE(order_id, request_id)` 已在 `08 §10 S2` 删除）。
 *
 * <p>状态只落两种：`1 PROCESSING`（事务开头插入）与 `2 SUCCEEDED`（业务成功后同事务更新）。
 * **业务失败不写 `SUCCEEDED`**（`ADR-0040`「只落成功」）：异常导致事务回滚时，幂等行一并消失，
 * 客户端可用同一 `Idempotency-Key` 安全重试。
 */
public class IdempotencyRecord {

    public Long id;
    /** 接口域（服务端按路由固定，客户端不得传），如 `order:action` / `order:create`。 */
    public String scope;
    /** 客户端 `Idempotency-Key`（8~64，`[A-Za-z0-9_-]`）。 */
    public String idemKey;
    /** `SHA-256(method \n path \n 规范化 body)` 小写 hex。 */
    public String requestHash;
    /** 1 PROCESSING / 2 SUCCEEDED / 3 FAILED（本设计从不写 3）。 */
    public Integer status;
    /** 首次响应的业务 code（`status=2` 时非空，`ck_idem_succeeded`）。 */
    public Integer responseCode;
    /** 首次响应的 `data` JSON（用于回放）。 */
    public String responseBody;
    public String resourceType;
    public Long resourceId;
    public LocalDateTime lockedAt;
    /** `locked_at + 24h` 去重窗口；命中记录且已过期 → 视作全新请求（`api-spec §5.4` 第 4 行）。 */
    public LocalDateTime expiresAt;
    /**
     * 派生列（非表列）：`expires_at < NOW(3)` 时由 SQL 直接算出，避免应用时钟与库时钟不一致。
     */
    public Boolean expired;
    /** 创建人 username（服务端判定，写入 `created_by` / `updated_by`）。 */
    public String createdBy;
}
