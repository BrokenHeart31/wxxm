package com.wxxm.vo;

import java.time.LocalDateTime;

/**
 * 助手会话（`V14` / `ADR-0075`）。
 *
 * <p>列表与详情共用：`mine=true` 表示当前用户创建（前端可显示"我的对话"），
 * 但**同网点有工单读权限的人都能看**（审计与交接需要）——归属不是访问控制。
 */
public record AssistantConversationVO(Long id, Long orderId, Long ownerStaffId, String ownerName,
                                      Long branchId, String title, String status, String statusLabel,
                                      int messageCount, LocalDateTime lastMessageAt, LocalDateTime createdAt,
                                      boolean mine) {
}
