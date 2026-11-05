package com.wxxm.vo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * AI 建议采纳草稿（`V14` / `ADR-0075`）。
 *
 * <p>**它不是正式诊断**：只是"从哪条建议来、引用了哪些真实块、谁在什么时候采纳"的追溯记录。
 * 正式诊断仍由 `POST /orders/{id}/diagnoses` 提交，成功后才回填 `appliedRevisionId`。
 *
 * @param id               草稿 id
 * @param orderId          工单
 * @param conversationId   来源对话
 * @param messageId        来源助手消息
 * @param kind             `INSPECTION_STEP` / `REPAIR_SUGGESTION`
 * @param index            建议在该节内的下标
 * @param suggestionText   采纳时的建议原文（不可变快照）
 * @param draftText        可编辑草稿（技师可改）
 * @param refs             展示用 K 标签
 * @param chunkIds         真实检索块 id（证据链）
 * @param provider         生成该建议的 Provider
 * @param model            生成该建议的模型
 * @param requestId        生成该建议的请求标识
 * @param status           `DRAFT` / `APPLIED`
 * @param statusLabel      中文状态
 * @param adoptedBy        采纳人
 * @param adoptedAt        采纳时间
 * @param appliedRevisionId 回填：使用该草稿提交的诊断版本 id
 * @param appliedAt        回填时间
 */
public record AssistantAdoptionVO(Long id, Long orderId, Long conversationId, Long messageId,
                                  String kind, int index, String suggestionText, String draftText,
                                  List<String> refs, List<Long> chunkIds, String provider, String model,
                                  String requestId, String status, String statusLabel,
                                  Long adoptedBy, LocalDateTime adoptedAt,
                                  Long appliedRevisionId, LocalDateTime appliedAt) {
}
