package com.wxxm.vo;

import java.util.List;

/**
 * `POST /api/after-sales-cases/{id}/actions` 的成功响应（契约 §7 ⑩）。
 *
 * @param caseId        事件 id
 * @param status        变更后的状态字符串码
 * @param statusLabel   状态中文名
 * @param closedAt      关闭/拒绝时间（未终结为 null）
 * @param newOrderId    `REWORK` 的 `CLOSE` 派生出的新单 id（其余为 null）
 * @param approvalId    `REFUND` 的 `CLOSE` 消费的审批 id（其余为 null）
 * @param allowedActions 变更后仍允许的动作码（终态为空数组 —— 前端据此禁用按钮，**不是**安全边界）
 */
public record CaseActionVO(Long caseId,
                           String status,
                           String statusLabel,
                           String closedAt,
                           Long newOrderId,
                           Long approvalId,
                           List<String> allowedActions) {
}
