package com.wxxm.service.order;

import com.wxxm.common.JsonSupport;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.domain.order.OrderAction;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.entity.OrderStatusLog;
import com.wxxm.mapper.OrderStatusLogMapper;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * `order_status_log` 的**唯一写入口**（`T-P214`）。
 *
 * <p>为什么必须有这一层：流水的 `event_type` 是契约事实（`1 正向 / 2 退回 / 3 回退 / 4 异常 / 5 售后 /
 * 6 字段变更`），如果每个 business service 各写一遍 `int 常量`，迟早出现"`QC_RETURN` 被记成 3"这类缺陷
 * （`docs/design/11-p2-core-loop-arch.md` §7 风险 3）。因此：
 * <ul>
 *   <li>动作类流水一律用 {@link #writeAction} —— `event_type` 由 {@link OrderAction#getEventType()} **单键**给出；</li>
 *   <li>字段变更类流水用 {@link #writeFieldChange} —— 恒 `event_type=6`、`from_status=to_status=当前态`，
 *       **每个变更字段写 1 行**（`order_status_log` 无唯一键，N 行不会 `1062`）；</li>
 *   <li>建单首条流水用 {@link #writeOrderCreated} —— `from_status=NULL`、`action='ORDER_CREATE'`，
 *       且 `ORDER_CREATE` **不是**动作码（不进 {@link OrderAction}）。</li>
 * </ul>
 *
 * <p>本类不做权限/状态判定，只负责"把一条已确认为事实的流水落库"；判定在 `OrderActionService` 里。
 */
@Component
public class OrderStatusLogWriter {

    /** 建单流水动作串（**非动作码**，`11 §2.4 ①`）。 */
    public static final String ACTION_ORDER_CREATE = "ORDER_CREATE";
    /** 字段变更流水动作串（`PATCH`，`11 §2.4 ②`）。 */
    public static final String ACTION_FIELD_UPDATE = "FIELD_UPDATE";
    /** 保修人工裁决流水动作串（`warranty-decisions`）。 */
    public static final String ACTION_WARRANTY_DECISION = "WARRANTY_DECISION";
    /** 售后返修派生新单的建单流水动作串（`endpoints-qc-report.md §7 ⑫`，`T-P211`）。 */
    public static final String ACTION_CASE_REWORK_CREATE = "CASE_REWORK_CREATE";

    /** 1 正向。 */
    public static final int EVENT_VALID = 1;
    /** 2 退回。 */
    public static final int EVENT_RETURN = 2;
    /** 3 回退。 */
    public static final int EVENT_ROLLBACK = 3;
    /** 4 异常。 */
    public static final int EVENT_EXCEPTION = 4;
    /** 5 售后（P2 不由任何端点产生，`11 §2.4 ③`）。 */
    public static final int EVENT_AFTER_SALES = 5;
    /** 6 字段变更。 */
    public static final int EVENT_FIELD_CHANGE = 6;

    private final OrderStatusLogMapper orderStatusLogMapper;

    public OrderStatusLogWriter(OrderStatusLogMapper orderStatusLogMapper) {
        this.orderStatusLogMapper = orderStatusLogMapper;
    }

    /**
     * 建单首条流水：`event_type=1`、`action='ORDER_CREATE'`、`from_status=NULL`、`to_status=10`、
     * `reason=NULL`、`field_diff=NULL`（`endpoints-order.md` §1 ⑫）。
     *
     * @param orderId   新单 id
     * @param requestId 请求体 `requestId`（审计用）
     */
    public void writeOrderCreated(Long orderId, String requestId) {
        OrderStatusLog row = base(orderId);
        row.eventType = EVENT_VALID;
        row.action = ACTION_ORDER_CREATE;
        row.fromStatus = null;
        row.toStatus = OrderStatus.RECEIVED.getCode();
        row.requestId = requestId;
        orderStatusLogMapper.insert(row);
    }

    /**
     * 售后返修派生新单的建单流水：`event_type=1`、`action='CASE_REWORK_CREATE'`、`from_status=NULL`、
     * `to_status=10`（`endpoints-qc-report.md §7 ⑫`）。
     *
     * <p>**只写新单**：售后事件本身不写原单流水（`A-I1`），此处 `orderId` 必须是 `REWORK` 派生出的新单 id，
     * 传原单 id 就是数据污染。`requestId` 沿用触发派生的那次 `actions` 请求，便于两侧对齐。
     *
     * @param newOrderId 派生新单 id
     * @param requestId  请求体 `requestId`（审计用）
     */
    public void writeCaseReworkCreated(Long newOrderId, String requestId) {
        OrderStatusLog row = base(newOrderId);
        row.eventType = EVENT_VALID;
        row.action = ACTION_CASE_REWORK_CREATE;
        row.fromStatus = null;
        row.toStatus = OrderStatus.RECEIVED.getCode();
        row.requestId = requestId;
        orderStatusLogMapper.insert(row);
    }

    /**
     * 状态迁移流水：`event_type` 由动作码单键决定。
     *
     * @param orderId   工单 id
     * @param action    动作码
     * @param from      变更前状态（非空）
     * @param to        变更后状态（= `resolve(action, from).to()`）
     * @param reason    原因（`action.isReasonRequired()` 时必非空，由调用方保证）
     * @param requestId 请求体 `requestId`
     */
    public void writeAction(Long orderId, OrderAction action, OrderStatus from, OrderStatus to,
                            String reason, String requestId) {
        OrderStatusLog row = base(orderId);
        row.eventType = action.getEventType();
        row.action = action.getCode();
        row.fromStatus = from == null ? null : from.getCode();
        row.toStatus = to == null ? null : to.getCode();
        row.reason = reason;
        row.requestId = requestId;
        orderStatusLogMapper.insert(row);
    }

    /**
     * 字段变更流水：**每次调用写 1 行**（`event_type=6`，`from_status=to_status=当前状态`）。
     *
     * @param orderId       工单 id
     * @param action        动作串（`FIELD_UPDATE` / `WARRANTY_DECISION` / `QUOTE_SEND`...）
     * @param currentStatus 当前状态（`from` == `to`）
     * @param field         变更字段名（如 `device.sn`）
     * @param fromValue     旧值（null 时按 `09 §1.7` 省略该键）
     * @param toValue       新值（null 时同）
     * @param requestId     请求体 `requestId`（可空）
     */
    public void writeFieldChange(Long orderId, String action, OrderStatus currentStatus, String field,
                                 Object fromValue, Object toValue, String requestId) {
        writeFieldChange(orderId, action, currentStatus, field, fromValue, toValue, null, requestId, List.of());
    }

    public void writeWarrantyDecision(Long orderId, OrderStatus status, int from, int to,
                                      String reason, String requestId, List<Long> evidenceIds) {
        writeFieldChange(orderId, ACTION_WARRANTY_DECISION, status, "warrantyStatus", from, to, reason, requestId, evidenceIds);
    }

    private void writeFieldChange(Long orderId, String action, OrderStatus currentStatus, String field,
                                  Object fromValue, Object toValue, String reason, String requestId, List<Long> evidenceIds) {
        Map<String, Object> diff = new LinkedHashMap<>();
        diff.put("field", field);
        if (fromValue != null) {
            diff.put("from", fromValue);
        }
        if (toValue != null) {
            diff.put("to", toValue);
        }
        if (!evidenceIds.isEmpty()) {
            diff.put("evidenceAttachmentIds", evidenceIds);
        }
        OrderStatusLog row = base(orderId);
        row.eventType = EVENT_FIELD_CHANGE;
        row.action = action;
        row.fromStatus = currentStatus.getCode();
        row.toStatus = currentStatus.getCode();
        row.reason = reason;
        row.fieldDiff = JsonSupport.toJson(diff);
        row.requestId = requestId;
        orderStatusLogMapper.insert(row);
    }

    /** 公共骨架：`operator`/`created_by` 一律取服务端判定结果，绝不读请求体。 */
    private static OrderStatusLog base(Long orderId) {
        OrderStatusLog row = new OrderStatusLog();
        row.orderId = orderId;
        row.operator = AuditActor.current();
        return row;
    }
}
