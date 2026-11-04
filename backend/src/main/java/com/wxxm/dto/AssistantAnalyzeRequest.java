package com.wxxm.dto;

import java.util.List;

/**
 * 智能维修助手分析请求（`POST /api/assistant/orders/{orderId}/analyze`，契约 `v2.8`）。
 *
 * @param question 技师的问题（可空 → 用工单上下文自动生成；≤500 字，超长截断并明示）
 * @param docTypes 资料类型过滤（可空，1~6）
 * @param topK     进入上下文的检索条数（可空，默认取配置，上限 10）
 */
public record AssistantAnalyzeRequest(String question, List<Integer> docTypes, Integer topK) {
}
