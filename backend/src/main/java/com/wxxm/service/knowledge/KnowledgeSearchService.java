package com.wxxm.service.knowledge;

import com.wxxm.common.exception.BadRequestException;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import com.wxxm.service.knowledge.retrieval.DeviceModelNormalizer;
import com.wxxm.service.knowledge.retrieval.KnowledgeRetriever;
import com.wxxm.vo.KnowledgeDocumentVO;
import com.wxxm.vo.KnowledgeHitVO;
import com.wxxm.vo.KnowledgeIndexStatusVO;
import com.wxxm.vo.KnowledgeSearchResponse;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 知识检索服务（`T-P403` / `T-P405`；`P4` 四轮改造）。
 *
 * <p>职责只有三件：参数规整、调检索器、装配"可解释"的响应（声明、模型、扫描量、型号范围、注入风险）。
 * 排序与阈值在 {@link KnowledgeRetriever}；这里不重复实现打分，避免两处口径漂移。
 *
 * <p>**没有 LLM 调用**：本轮只返回片段与来源，生成式回答属于 P5（模型接入层）。
 *
 * <p><b>P4 四轮的三处变化</b>：
 * <ol>
 *   <li>不再在每次检索里现算索引状态（那是一次 5 万行 JOIN 的 COUNT，审测实测 0.1~1.0 s），
 *       改为读 {@link KnowledgeIndexStatusService#brief()} 的短缓存；</li>
 *   <li>响应新增 {@code truncated}：安全阀触发时结果可能不完整，必须可见；</li>
 *   <li>响应新增 {@code scopeMatch} / 每条命中的 {@code scopeMatch}：
 *       区分"命中具体型号资料"与"只命中通用资料"——审测 `P1-03` 的根因就是
 *       通用资料被当成"已经匹配到该型号"返回，技师无从分辨。</li>
 * </ol>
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
     * @param deviceModel 型号（可空；与文档侧共用同一套规范化规则）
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

        String modelNorm = DeviceModelNormalizer.normalize(deviceModel);
        List<KnowledgeHitVO> hits = outcome.hits().stream()
                .map(scored -> new KnowledgeHitVO(
                        scored.row.chunkId, scored.row.documentId, scored.row.docTitle, scored.row.docType,
                        KnowledgeDocumentVO.typeLabel(scored.row.docType), scored.row.docVersion,
                        scored.row.brand, scored.row.deviceModel, scored.row.source,
                        scored.row.heading, scored.row.sectionPath, scored.row.pageNo, scored.row.content,
                        round(scored.fused), round(scored.similarity), round(scored.lexical),
                        round(scored.coverage), scopeOf(scored.row, modelNorm),
                        "UNTRUSTED_DOCUMENT", injectionDetector.risky(scored.row.content)))
                .toList();
        return new KnowledgeSearchResponse(trimmed, !hits.isEmpty(),
                KnowledgeSearchResponse.DEFAULT_DISCLAIMER, embeddingProvider.semantic(),
                embeddingProvider.modelId(), embeddingProvider.revision(), outcome.scanned(),
                outcome.truncated(), scopeMatchOf(hits, modelNorm), index, hits);
    }

    /**
     * 单条命中的型号范围：文档的规范化型号键与查询一致 → 具体型号资料，否则通用资料。
     *
     * @param row       候选行
     * @param modelNorm 查询型号的规范化键（可空）
     * @return `MODEL` / `GENERIC`
     */
    private static String scopeOf(com.wxxm.vo.KbChunkRow row, String modelNorm) {
        boolean sameModel = modelNorm != null && modelNorm.equals(row.deviceModelNorm);
        return sameModel ? KnowledgeSearchResponse.SCOPE_MODEL : KnowledgeSearchResponse.SCOPE_GENERIC;
    }

    /**
     * 整体范围判定：只要能确认"全部命中都来自通用文档"，就必须显式告诉调用方，
     * 不能让它把通用 SOP 当成该机型的专属手册。
     */
    private static String scopeMatchOf(List<KnowledgeHitVO> hits, String modelNorm) {
        if (hits.isEmpty()) {
            return KnowledgeSearchResponse.SCOPE_NONE;
        }
        if (modelNorm == null) {
            return KnowledgeSearchResponse.SCOPE_UNSCOPED;
        }
        boolean anyModel = hits.stream()
                .anyMatch(hit -> KnowledgeSearchResponse.SCOPE_MODEL.equals(hit.scopeMatch()));
        return anyModel ? KnowledgeSearchResponse.SCOPE_MODEL : KnowledgeSearchResponse.SCOPE_GENERIC;
    }

    private static double round(double value) {
        return Math.round(value * 10000d) / 10000d;
    }
}
