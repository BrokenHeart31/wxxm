package com.wxxm.service.knowledge;

/**
 * 知识导入元数据（`T-P401`）。
 *
 * @param title        文档名称（必填）
 * @param docType      1 手册 / 2 案例 / 3 SOP / 4 故障码 / 5 质检规范 / 6 政策
 * @param brand        品牌（可空 = 通用）
 * @param deviceModel  适用型号（可空 = 通用）
 * @param docVersion   版本（默认 v1）
 * @param source       来源（必填：不允许"无来源的知识"）
 * @param desensitized 案例类文档是否已人工脱敏（仅 `docType=2` 必填 true）
 */
public record KnowledgeImportMeta(String title, Integer docType, String brand, String deviceModel,
                                  String docVersion, String source, Boolean desensitized) {
}
