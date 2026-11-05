package com.wxxm.vo;

/**
 * 一次追问的结果（`POST /assistant/conversations/{id}/messages`）。
 *
 * @param conversation   会话（含更新后的消息计数）
 * @param userMessage    已持久化的用户消息
 * @param assistantMessage 已持久化的助手消息（生成失败时为 null——**不伪造回答**）
 * @param analysis       本次分析（与 assistantMessage.analysis 相同；失败时为失败的 VO）
 */
public record AssistantAskVO(AssistantConversationVO conversation, AssistantMessageVO userMessage,
                             AssistantMessageVO assistantMessage, AssistantAnalyzeVO analysis) {
}
