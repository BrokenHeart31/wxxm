package com.wxxm.dto;

/**
 * 追问请求（`POST /assistant/conversations/{id}/messages` 与流式端点共用）。
 *
 * @param question 问题（可空 = 按工单背景分析）
 * @param docTypes 知识类型过滤（1~6）
 * @param topK     检索条数（服务端限幅）
 * @param mode     路由模式（可空 = 配置默认；只允许部署开放的模式）
 */
public record AssistantAskRequest(String question, java.util.List<Integer> docTypes, Integer topK, String mode) {
}
