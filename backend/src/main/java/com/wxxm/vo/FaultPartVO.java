package com.wxxm.vo;

/**
 * 工单故障部件视图（`ROUND-2` / 2.1）。
 *
 * @param partId     3D 结构部件稳定标识
 * @param partName   部件名（标记时的快照）
 * @param deviceKind 设备形态
 * @param note       补充说明（可为空）
 * @param createdBy  标记人
 * @param createdAt  标记时间
 */
public record FaultPartVO(String partId, String partName, String deviceKind, String note,
                          String createdBy, String createdAt) {
}
