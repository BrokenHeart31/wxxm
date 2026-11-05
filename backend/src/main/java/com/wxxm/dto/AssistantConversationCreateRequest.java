package com.wxxm.dto;

/**
 * 新建会话请求（`POST /assistant/orders/{orderId}/conversations`）。
 *
 * @param title 标题（可空；服务端按工单号生成默认标题）
 */
public record AssistantConversationCreateRequest(String title) {
}
