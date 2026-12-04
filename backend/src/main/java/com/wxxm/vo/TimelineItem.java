package com.wxxm.vo;

import java.util.List;

/**
 * 时间线条目（`endpoints-order.md §4 ⑩`）。
 *
 * <p>排序固定 `operated_at ASC, id ASC`（契约**唯一**的时间线排序例外）。
 * `requestId` 是审计关联（任务书要求返回），客户视图会裁掉 `operator` 实名与 `fieldDiff`。
 *
 * @param id            流水 id
 * @param eventType     1 正向 / 2 退回 / 3 回退 / 4 异常 / 5 售后 / 6 字段变更
 * @param eventTypeLabel 事件类型中文名
 * @param action        动作码字符串（建单为 `ORDER_CREATE`）
 * @param fromStatus    变更前状态码（可空）
 * @param toStatus      变更后状态码
 * @param reason        原因（回退/退回/异常/取消必填）
 * @param operator      操作人稳定主体（`ptype:id`，**落库原值，永不被姓名替换**）
 * @param operatorName  操作人**当前**显示名（`ADR-0065`：读取时关联，非历史快照；查不到为 null）
 * @param operatorActive 该员工当前是否启用（false=已停用/已软删；null=非员工或查不到）
 * @param operatedAt    操作时间
 * @param requestId     请求关联标识
 */
public record TimelineItem(long id,
                           int eventType,
                           String eventTypeLabel,
                           String action,
                           Integer fromStatus,
                           Integer toStatus,
                           String reason,
                           String operator,
                           String operatorName,
                           Boolean operatorActive,
                           String operatedAt,
                           String requestId,
                           WarrantyChange warrantyChange) {
    public record WarrantyChange(int from, int to, List<Long> evidenceAttachmentIds) { }
}
