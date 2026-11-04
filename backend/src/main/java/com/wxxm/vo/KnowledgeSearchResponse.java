package com.wxxm.vo;

import java.util.List;

/**
 * 检索响应（`T-P403` / `T-P405`）。
 *
 * <p>四个字段承担"可解释性"：
 * <ul>
 *   <li>{@code matched=false}：**搜索成功但没有足够相关的内容**——与"检索失败"（HTTP 5xx）严格区分；</li>
 *   <li>{@code disclaimer}：由**后端**下发，前端漏渲染也有兜底（`T-P405`）；</li>
 *   <li>{@code semantic}：当前索引是否是语义向量（{@code false} = 词法基线，不能宣称语义检索）；</li>
 *   <li>{@code embeddingModel}：回答"这批结果是用哪个模型索引的"。</li>
 * </ul>
 *
 * <p>二轮新增 {@code embeddingRevision} 与 {@code index}：回答"用的哪个模型的哪个构建、
 * 这个索引里现在到底有多少知识"。换模型期间未重建的文档**按设计**检索不到，
 * 必须让调用方看得见（`ADR-0071`），而不是把覆盖度下降解释成"没有相关内容"。
 *
 * @param query             原始问题
 * @param matched           是否有达到阈值的结果
 * @param disclaimer        "仅供参考"声明（后端权威）
 * @param semantic          索引是否来自语义模型
 * @param embeddingModel    索引模型标识
 * @param embeddingRevision 模型构建标识（可空）
 * @param candidates        参与打分的候选块数
 * @param index             索引状态摘要（模型/维度/覆盖度/告警）
 * @param hits              命中的片段（按融合得分降序）
 */
public record KnowledgeSearchResponse(String query, boolean matched, String disclaimer, boolean semantic,
                                      String embeddingModel, String embeddingRevision, int candidates,
                                      KnowledgeIndexStatusVO.Brief index, List<KnowledgeHitVO> hits) {

    /** 后端权威声明：前端漏渲染也成立（`T-P405`）。 */
    public static final String DEFAULT_DISCLAIMER =
            "以下内容由知识库检索产生，仅供参考；不构成保修判定、报价或质检结论，最终以维修工程师现场判断与系统规则为准。";
}
