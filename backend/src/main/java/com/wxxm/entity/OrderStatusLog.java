package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `order_status_log` 映射（DDL `V3__order_core.sql` §3.12）。
 *
 * <p>**只追加表**：`updated_by/at` 恒等于 `created_by/at`，服务层禁止 `UPDATE`/`DELETE`
 * （因此 {@link com.wxxm.mapper.OrderStatusLogMapper} 只有 `INSERT` 与只读查询，没有任何写历史的方法）。
 *
 * <p>字段用 `public`：MyBatis 的 `Reflector` 支持公有字段直连（`SetFieldInvoker`），
 * 省掉纯样板访问器又不牺牲映射正确性。
 */
public class OrderStatusLog {

    public Long id;
    public Long orderId;
    /** 1 正向 / 2 退回 / 3 回退 / 4 异常 / 5 售后 / 6 字段变更（DDL `V3:111`）。 */
    public Integer eventType;
    /** 动作码字符串；建单流水为 `ORDER_CREATE`，字段变更为 `FIELD_UPDATE` / `WARRANTY_DECISION`。 */
    public String action;
    /** 变更前状态；建单流水为 `NULL`。 */
    public Integer fromStatus;
    /** 变更后状态；`event_type=6` 与 `from` 相同。 */
    public Integer toStatus;
    /** 回退 / 退回 / 异常 / 取消必填（服务层校验）。 */
    public String reason;
    /** `event_type=6` 的单字段 diff：`{"field":"x","from":…,"to":…}`（`JSON` 列）。 */
    public String fieldDiff;
    /** 操作人 username（服务端判定，不接受客户端输入）。 */
    public String operator;
    public LocalDateTime operatedAt;
    /** 请求关联标识（审计用，不做幂等载体，`V3:102` 注释）。 */
    public String requestId;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
