package com.wxxm.dto;

import java.util.List;

/**
 * 知识检索请求（`POST /api/knowledge/search`）。
 *
 * @param query       用户问题（必填，≤500 字）
 * @param brand       品牌过滤（可空）
 * @param deviceModel 型号过滤（可空）
 * @param docTypes    文档类型过滤（可空，1~6）
 * @param topK        返回条数（可空，默认取配置；上限 20）
 */
public record KnowledgeSearchRequest(String query, String brand, String deviceModel,
                                     List<Integer> docTypes, Integer topK) {
}
