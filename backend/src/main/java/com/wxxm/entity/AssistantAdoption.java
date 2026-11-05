package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `assistant_adoption` 映射（`V14` / `ADR-0075`）。
 *
 * <p>一行 = "某位技师把某条 AI 建议转成了诊断草稿"。这张表**不触发任何业务动作**：
 * 工单状态、质保结论、报价、库存、QC、退款、报告都不因它改变。
 *
 * <p>证据链：`messageId`（原始回答）→ `suggestionKind/Index`（具体建议）→
 * `chunkIds`（真实检索块）→ `orderId` / `adoptedBy` / `adoptedAt`。
 */
public class AssistantAdoption {

    /** 建议类别闭集。 */
    public static final int KIND_INSPECTION_STEP = 1;
    public static final int KIND_REPAIR_SUGGESTION = 2;

    /** 状态闭集。 */
    public static final int STATUS_DRAFT = 1;
    public static final int STATUS_APPLIED = 2;

    public Long id;
    public Long orderId;
    public Long conversationId;
    public Long messageId;
    /** 1 检查步骤 / 2 维修建议。 */
    public Integer suggestionKind;
    public Integer suggestionIndex;
    /** 采纳时的建议原文（不可变快照）。 */
    public String suggestionText;
    /** 可编辑草稿（初始 = 原文）。 */
    public String draftText;
    /** 展示用 K 标签（逗号分隔）。 */
    public String refs;
    /** 真实检索块 id（逗号分隔，证据链）。 */
    public String chunkIds;
    public String provider;
    public String model;
    public String requestId;
    /** 1 草稿 / 2 已用于诊断。 */
    public Integer status;
    public Long adoptedBy;
    public LocalDateTime adoptedAt;
    public Long appliedRevisionId;
    public LocalDateTime appliedAt;
    public LocalDateTime deletedAt;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
