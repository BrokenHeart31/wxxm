package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `assistant_message` 映射（`V14` / `ADR-0075`）。
 *
 * <p>只存"给用户看的问答"：用户问题（已脱敏）与助手最终回答（结构化 JSON，含真实 chunkId 的引用卡）。
 * **不存**模型原始输出、不存 prompt、不存检索候选集——那三样都不能当证据。
 */
public class AssistantMessage {

    /** 角色闭集。 */
    public static final int ROLE_USER = 1;
    public static final int ROLE_ASSISTANT = 2;

    public Long id;
    public Long conversationId;
    /** 对话内序号（从 1 递增；`uk_am_conv_seq`）。 */
    public Integer sequence;
    /** 1 用户 / 2 助手。 */
    public Integer role;
    /** 用户问题（已脱敏）或助手摘要（纯文本）。 */
    public String content;
    public String answerType;
    public String provider;
    public String model;
    public String requestId;
    /** 结构化回答 + 引用卡 JSON（仅助手消息；后端校验后写入）。 */
    public String answerJson;
    public Integer citationCount;
    public LocalDateTime deletedAt;
    public String createdBy;
    public LocalDateTime createdAt;
}
