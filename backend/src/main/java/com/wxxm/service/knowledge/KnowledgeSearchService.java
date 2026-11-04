package com.wxxm.service.knowledge;

import com.wxxm.common.exception.BadRequestException;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import com.wxxm.service.knowledge.retrieval.KnowledgeRetriever;
import com.wxxm.vo.KnowledgeDocumentVO;
import com.wxxm.vo.KnowledgeHitVO;
import com.wxxm.vo.KnowledgeIndexStatusVO;
import com.wxxm.vo.KnowledgeSearchResponse;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 知识检索服务（`T-P403` / `T-P405`）。
 *
 * <p>职责只有三件：参数规整、调检索器、装配"可解释"的响应（声明、模型、候选数、注入风险）。
 * 排序与阈值在 {@link KnowledgeRetriever}；这里不重复实现打分，避免两处口径漂移。
 *
 * <p>**没有 LLM 调用**：本轮只返回片段与来源，生成式回答属于 P5（模型接入层）。
 * 因此这里的"上下文"是给下一轮用的原始材料，不是最终答案。
 */
@Service
public class KnowledgeSearchService {

    private static final int MAX_QUERY_CHARS = 500;

    private final KnowledgeRetriever retriever;
    private final EmbeddingProvider embeddingProvider;
    private final PromptInjectionDetector injectionDetector;
    private final KnowledgeIndexStatusService indexStatusService;
    private final com.wxxm.config.KnowledgeProperties properties;

    public KnowledgeSearchService(KnowledgeRetriever retriever, EmbeddingProvider embeddingProvider,
                                  PromptInjectionDetector injectionDetector,
                                  KnowledgeIndexStatusService indexStatusService,
                                  com.wxxm.config.KnowledgeProperties properties) {
        this.retriever = retriever;
        this.embeddingProvider = embeddingProvider;
        this.injectionDetector = injectionDetector;
        this.indexStatusService = indexStatusService;
        this.properties = properties;
    }

    /**
     * 检索。
     *
     * @param query       问题
     * @param brand       品牌（可空）
     * @param deviceModel 型号（可空）
     * @param docTypes    类型（可空）
     * @param topK        条数（可空）
     * @return 检索响应（`matched=false` 表示"确实没有相关内容"）
     */
    public KnowledgeSearchResponse search(String query, String brand, String deviceModel,
                                          List<Integer> docTypes, Integer topK) {
        if (query == null || query.isBlank()) {
            throw new BadRequestException("query 必填");
        }
        String trimmed = query.trim();
        if (trimmed.length() > MAX_QUERY_CHARS) {
            throw new BadRequestException("query 不能超过 " + MAX_QUERY_CHARS + " 字");
        }
        if (docTypes != null) {
            for (Integer type : docTypes) {
                if (type == null || type < 1 || type > 6) {
                    throw new BadRequestException("docTypes 只能是 1~6");
                }
            }
        }
        int requested = topK == null ? properties.getRetrieval().getTopK() : topK;
        int limit = Math.max(1, Math.min(requested, properties.getRetrieval().getMaxTopK()));

        KnowledgeIndexStatusVO.Brief index = indexStatusService.brief();
        KnowledgeRetriever.Outcome outcome = retriever.search(trimmed, brand, deviceModel, docTypes, limit);
        List<KnowledgeHitVO> hits = outcome.hits().stream()
                .map(scored -> new KnowledgeHitVO(
                        scored.row.chunkId, scored.row.documentId, scored.row.docTitle, scored.row.docType,
                        KnowledgeDocumentVO.typeLabel(scored.row.docType), scored.row.docVersion,
                        scored.row.brand, scored.row.deviceModel, scored.row.source,
                        scored.row.heading, scored.row.sectionPath, scored.row.pageNo, scored.row.content,
                        round(scored.fused), round(scored.similarity), round(scored.lexical),
                        round(scored.coverage),
                        "UNTRUSTED_DOCUMENT", injectionDetector.risky(scored.row.content)))
                .toList();
        return new KnowledgeSearchResponse(trimmed, !hits.isEmpty(),
                KnowledgeSearchResponse.DEFAULT_DISCLAIMER, embeddingProvider.semantic(),
                embeddingProvider.modelId(), embeddingProvider.revision(), outcome.candidates(), index, hits);
    }

    private static double round(double value) {
        return Math.round(value * 10000d) / 10000d;
    }
}
