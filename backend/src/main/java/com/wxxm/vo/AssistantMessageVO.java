package com.wxxm.vo;

import java.time.LocalDateTime;

/**
 * 助手消息（`V14` / `ADR-0075`）。
 *
 * @param id            消息 id
 * @param conversationId 所属对话
 * @param sequence      对话内序号（唯一）
 * @param role          `USER` / `ASSISTANT`
 * @param content       用户问题（脱敏后）或助手摘要
 * @param answerType    回答类型（用户消息为 null）
 * @param provider      实际 Provider（用户消息为 null）
 * @param model         实际模型（用户消息为 null）
 * @param requestId     关联调用追踪
 * @param citationCount 有效引用数
 * @param createdAt     创建时间
 * @param analysis      结构化回答（仅助手消息；由持久化的 answer_json 还原，含真实 chunkId 引用卡）
 */
public record AssistantMessageVO(Long id, Long conversationId, int sequence, String role, String content,
                                 String answerType, String provider, String model, String requestId,
                                 int citationCount, LocalDateTime createdAt, AssistantAnalyzeVO analysis) {

    public static final String ROLE_USER = "USER";
    public static final String ROLE_ASSISTANT = "ASSISTANT";
}
