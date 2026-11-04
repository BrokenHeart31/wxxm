package com.wxxm.vo;

/**
 * 单条检索命中（`T-P403` / `T-P405`）。
 *
 * <p>可追溯字段：文档 id/标题/版本/类型/品牌/型号/来源 + 章节路径 + 页码 + 字符区间。
 * 没有这些，"引用"就只是"一段不知道从哪来的文字"。
 *
 * @param chunkId        片段 id
 * @param documentId     文档 id
 * @param title          文档标题
 * @param docType        文档类型（1~6）
 * @param docTypeLabel   类型标签
 * @param docVersion     文档版本
 * @param brand          品牌（可空）
 * @param deviceModel    型号（可空）
 * @param source         来源说明
 * @param heading        最近标题
 * @param sectionPath    章节路径
 * @param pageNo         页码（可空）
 * @param content        片段正文
 * @param score          RRF 融合得分（仅用于排序，不是概率）
 * @param similarity     向量余弦（0~1；无向量通道时为 0）
 * @param lexicalScore   BM25 归一化得分（0~1；相对本轮最高分，不能跨查询比较）
 * @param lexicalCoverage IDF 加权查询覆盖率（0~1）：查询里的实词有多少真的在这个片段里。
 *                        它才是"字面到底像不像"的绝对量，也是词法门控的依据（`ADR-0071`）
 * @param scopeMatch     该命中是"具体型号资料"（`MODEL`）还是"通用资料"（`GENERIC`）
 * @param trustLevel     信任级别：固定 `UNTRUSTED_DOCUMENT`（文档正文不是系统指令）
 * @param instructionRisk 是否命中提示词注入特征（命中仍返回，但明确标注）
 */
public record KnowledgeHitVO(Long chunkId, Long documentId, String title, Integer docType, String docTypeLabel,
                             String docVersion, String brand, String deviceModel, String source,
                             String heading, String sectionPath, Integer pageNo, String content,
                             double score, double similarity, double lexicalScore, double lexicalCoverage,
                             String scopeMatch, String trustLevel, boolean instructionRisk) {
}
