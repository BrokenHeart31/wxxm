package com.wxxm.dto;

/**
 * 采纳请求（`POST /assistant/messages/{messageId}/adoptions`）。
 *
 * @param kind  `INSPECTION_STEP` / `REPAIR_SUGGESTION`（必填；不接受"第 n 条"这种含糊口径）
 * @param index 建议在该节内的下标（从 0 起）
 */
public record AssistantAdoptionRequest(String kind, Integer index) {
}
