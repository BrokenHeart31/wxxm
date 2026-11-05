package com.wxxm.dto;

/**
 * 编辑采纳草稿（`PATCH /assistant/adoptions/{id}`）。
 *
 * @param draftText 新草稿文本（1~1000 字；只允许草稿态修改）
 */
public record AssistantAdoptionUpdateRequest(String draftText) {
}
