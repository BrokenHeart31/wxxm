package com.wxxm.service.assistant;

import com.wxxm.common.exception.AssistantModelTimeoutException;
import com.wxxm.common.exception.AssistantModelUnavailableException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.config.AssistantProperties;
import com.wxxm.entity.Device;
import com.wxxm.entity.DiagnosisRevision;
import com.wxxm.entity.ModelCallLog;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.mapper.DiagnosisRevisionMapper;
import com.wxxm.mapper.ModelCallLogMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.knowledge.Desensitizer;
import com.wxxm.service.knowledge.KnowledgeSearchService;
import com.wxxm.service.model.ChatRequest;
import com.wxxm.service.model.ChatResult;
import com.wxxm.service.model.LlmException;
import com.wxxm.service.model.LlmProvider;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.vo.AssistantAnalyzeVO;
import com.wxxm.vo.KnowledgeHitVO;
import com.wxxm.vo.KnowledgeSearchResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 生成式维修助手编排（`T-P504` 生成侧 / `ADR-0073` / 设计 35 §2）。
 *
 * <p><b>业务边界（硬约束）</b>：本服务只读工单与知识库，产出**参考建议**——
 * 不判在保、不改质保结论、不提交报价、不改金额、不扣库存、不改工单状态、
 * 不做质检、不批退款、不签发报告、不关单。`needsTechnicianReview` 恒 true。
 *
 * <p><b>两层拒答</b>：第一层在调模型之前（无命中即拒，零模型调用可断言）；
 * 第二层是 Prompt 硬规则 + 后端确定性 answerType 判定。
 *
 * <p><b>隐私</b>：进上下文的只有设备与故障文本，且过 {@link Desensitizer} 兜底；
 * 客户姓名/手机号/地址/序列号不进 Prompt；`model_call_log` 不存 prompt 与 PII。
 */
@Service
public class RepairAssistantService {

    private static final Logger log = LoggerFactory.getLogger(RepairAssistantService.class);

    /** 回答类型闭集（后端确定性判定；不信模型自评）。 */
    public static final String ANSWERED = "ANSWERED";
    public static final String PARTIALLY_ANSWERED = "PARTIALLY_ANSWERED";
    public static final String INSUFFICIENT_EVIDENCE = "INSUFFICIENT_EVIDENCE";
    public static final String NO_RELEVANT_KNOWLEDGE = "NO_RELEVANT_KNOWLEDGE";
    public static final String GENERATION_FAILED = "GENERATION_FAILED";

    private static final int FAULT_PART = 120;
    private static final int SYMPTOM_PART = 100;

    private final RepairOrderMapper orderMapper;
    private final DeviceMapper deviceMapper;
    private final DiagnosisRevisionMapper diagnosisMapper;
    private final ModelCallLogMapper callLogMapper;
    private final OrderAccessGuard accessGuard;
    private final KnowledgeSearchService searchService;
    private final Desensitizer desensitizer;
    private final LlmProvider llmProvider;
    private final AssistantProperties properties;
    private final RagContextBuilder contextBuilder;

    public RepairAssistantService(RepairOrderMapper orderMapper, DeviceMapper deviceMapper,
                                  DiagnosisRevisionMapper diagnosisMapper, ModelCallLogMapper callLogMapper,
                                  OrderAccessGuard accessGuard, KnowledgeSearchService searchService,
                                  Desensitizer desensitizer, LlmProvider llmProvider,
                                  AssistantProperties properties) {
        this.orderMapper = orderMapper;
        this.deviceMapper = deviceMapper;
        this.diagnosisMapper = diagnosisMapper;
        this.callLogMapper = callLogMapper;
        this.accessGuard = accessGuard;
        this.searchService = searchService;
        this.desensitizer = desensitizer;
        this.llmProvider = llmProvider;
        this.properties = properties;
        AssistantProperties.Context ctx = properties.getContext();
        this.contextBuilder = new RagContextBuilder(ctx.getKnowledgeChars(), ctx.getSingleChunkMaxChars(),
                ctx.getMaxChunksPerDoc(), ctx.getOrderChars());
    }

    /**
     * 围绕一张工单生成结构化维修分析。
     *
     * @throws NotFoundException                工单不存在（404）
     * @throws com.wxxm.common.exception.ForbiddenException 工单不可读（403，来自 AccessGuard）
     * @throws AssistantModelUnavailableException 生成服务不可用（503+4701）
     * @throws AssistantModelTimeoutException    生成超时（503+4702）
     */
    public AssistantAnalyzeVO analyze(Long orderId, String question, List<Integer> docTypes,
                                      Integer topK, AuthPrincipal principal) {
        long startedAt = System.nanoTime();
        String requestId = requestId();

        RepairOrder order = orderMapper.findById(orderId);
        if (order == null) {
            throw new NotFoundException("工单不存在");
        }
        accessGuard.requireRead(order, principal);

        Device device = order.deviceId == null ? null : deviceMapper.findActiveById(order.deviceId);
        DiagnosisRevision diagnosis = order.currentDiagnosisRevisionId == null
                ? null : diagnosisMapper.findById(order.currentDiagnosisRevisionId);

        String brand = blankToNull(device == null ? null : device.brand);
        String model = blankToNull(device == null ? null : device.model);
        String faultType = diagnosis == null ? null : blankToNull(diagnosis.faultType);
        String faultDesc = blankToNull(order.faultDesc);
        String diagnosisText = diagnosisText(diagnosis);

        // 问题：用户问题优先；空则用工单上下文生成。自由文本统一脱敏（不依赖前端）
        String effectiveQuestion = effectiveQuestion(question, brand, model, faultType, faultDesc, diagnosisText);
        Desensitizer.Result masked = desensitizer.mask(effectiveQuestion);
        if (masked.count() > 0) {
            log.info("助手问题含个人信息特征，已脱敏 {} 处 orderId={}", masked.count(), orderId);
        }
        String safeQuestion = masked.text();

        // 检索：候选即引用候选集（P4 保证现行文档 + 模型一致 + 范围过滤）
        AssistantProperties.Context ctx = properties.getContext();
        int effectiveTopK = clampTopK(topK, ctx);
        KnowledgeSearchResponse search = searchService.search(safeQuestion, brand, model, docTypes, effectiveTopK);
        boolean genericOnly = KnowledgeSearchResponse.SCOPE_GENERIC.equals(search.scopeMatch());

        AssistantAnalyzeVO.ContextView contextView = new AssistantAnalyzeVO.ContextView(
                brand, model, label(brand, model), faultType, faultDesc, diagnosisText);

        // ---- 第一层拒答：无命中不调模型（构造空检索，断言零模型调用） ----
        if (!search.matched() || search.hits() == null || search.hits().isEmpty()) {
            return noRelevantKnowledge(orderId, safeQuestion, contextView, search, genericOnly,
                    requestId, startedAt, principal);
        }

        // ---- 上下文组装 ----
        RagContextBuilder.OrderContext orderContext = new RagContextBuilder.OrderContext(
                brand, model, faultType, faultDesc, diagnosisText);
        RagContextBuilder.BuiltContext built = contextBuilder.build(orderContext, search.hits());
        if (built.fragments().isEmpty()) {
            // 命中全部被预算/限额规则挡掉 = 实际没有可用证据，仍按无相关知识处理
            return noRelevantKnowledge(orderId, safeQuestion, contextView, search, genericOnly,
                    requestId, startedAt, principal);
        }
        if (log.isDebugEnabled()) {
            log.debug("助手上下文 orderId={} fragments={} chars={} droppedOversize={} droppedDocCap={} droppedBudget={}",
                    orderId, built.fragments().size(), built.totalChars(), built.droppedOversize(),
                    built.droppedDocCap(), built.droppedBudget());
        }

        // ---- 生成（结构化 + 失败重试） ----
        ChatResult result = null;
        AssistantAnswer.Parsed parsed = null;
        String failureCategory = null;
        String errorBrief = null;
        int structureAttempts = 1 + Math.max(0, properties.getGeneration().getStructureRetries());
        for (int attempt = 1; attempt <= structureAttempts; attempt++) {
            try {
                List<com.wxxm.service.model.ChatMessage> messages = AssistantPrompt.messages(
                        built.orderBlock(), built.knowledgeBlock(), safeQuestion);
                ChatRequest request = new ChatRequest(messages, AssistantAnswer.jsonSchema(),
                        properties.getGeneration().getMaxResponseChars(),
                        properties.getProvider().getOllama().getTimeoutMs());
                result = llmProvider.generate(request);
                parsed = AssistantAnswer.parse(result.text());
                failureCategory = null;
                errorBrief = null;
                break;
            } catch (LlmException.Unavailable | LlmException.ModelNotFound ex) {
                logCall(orderId, principal, requestId, search, built, 0, 0, startedAt,
                        GENERATION_FAILED, ex.category(), brief(ex.getMessage()), false);
                throw new AssistantModelUnavailableException("生成服务不可用");
            } catch (LlmException.Timeout ex) {
                logCall(orderId, principal, requestId, search, built, 0, 0, startedAt,
                        GENERATION_FAILED, ex.category(), brief(ex.getMessage()), false);
                throw new AssistantModelTimeoutException("生成超时");
            } catch (LlmException.BadResponse | LlmException.Blocked ex) {
                failureCategory = ex.category();
                errorBrief = brief(ex.getMessage());
                break;
            } catch (AssistantAnswer.StructureInvalidException ex) {
                failureCategory = "STRUCTURE_INVALID";
                errorBrief = brief(ex.getMessage());
                // 结构无效走重试（小模型偶发越出 schema）；最后一次仍无效 → GENERATION_FAILED
            }
        }

        // ---- 解析失败：诚实报告，不伪装成正常回答 ----
        if (parsed == null) {
            return generationFailed(orderId, safeQuestion, contextView, search, genericOnly, requestId,
                    startedAt, principal, built, failureCategory, errorBrief);
        }

        // ---- 引用绑定 + answerType 确定性判定 ----
        CitationBinder.Bound bound = CitationBinder.bind(parsed, built.fragments());
        String answerType = classify(parsed, bound);

        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
        logCall(orderId, principal, requestId, search, built,
                bound.citations().size(), bound.rejectedCitationCount(), startedAt,
                answerType, null, null, true,
                result.promptTokens(), result.completionTokens(), result.elapsedMs());
        if (bound.rejectedCitationCount() > 0) {
            log.warn("助手剔除无效引用 {} 处 orderId={} answerType={}",
                    bound.rejectedCitationCount(), orderId, answerType);
        }

        AssistantAnalyzeVO.GenerationView generation = new AssistantAnalyzeVO.GenerationView(
                requestId, llmProvider.providerId(), llmProvider.modelId(), result.modelRevision(),
                true, elapsedMs, result.promptTokens(), result.completionTokens(),
                built.fragments().size(), built.totalChars(), search.candidates(),
                bound.citations().size(), bound.rejectedCitationCount(), answerType, null);

        return new AssistantAnalyzeVO(orderId, safeQuestion, answerType, labelOf(answerType),
                parsed.summary(), toItems(bound.possibleCauses()), toItems(bound.inspectionSteps()),
                toItems(bound.repairSuggestions()), toItems(bound.warnings()),
                parsed.missingInformation(), parsed.notes(), parsed.confidence(),
                true, AssistantAnalyzeVO.DISCLAIMER, genericOnly, contextView,
                toCitations(bound.citations()), generation, null, null);
    }

    /**
     * answerType 判定（确定性规则；模型自评只是输入）。
     *
     * <p>规则见设计 35 §5 的表。
     */
    public static String classify(AssistantAnswer.Parsed answer, CitationBinder.Bound bound) {
        if ("insufficient".equals(answer.evidenceSufficiency())) {
            return INSUFFICIENT_EVIDENCE;
        }
        if (bound.contentEmpty()) {
            // 自评非 insufficient 但三个内容节全空：矛盾输入按证据不足处理（fail-loud）
            return INSUFFICIENT_EVIDENCE;
        }
        // 有效引用覆盖的节类别数：≥2 → ANSWERED；≤1 → PARTIALLY（引用被剔除/未覆盖）
        return bound.verifiedSectionCount() >= 2 ? ANSWERED : PARTIALLY_ANSWERED;
    }

    /** 第一层拒答：不调模型，仍写追踪行（model_called=0）。 */
    private AssistantAnalyzeVO noRelevantKnowledge(Long orderId, String question,
                                                   AssistantAnalyzeVO.ContextView context,
                                                   KnowledgeSearchResponse search, boolean genericOnly,
                                                   String requestId, long startedAt, AuthPrincipal principal) {
        logCall(orderId, principal, requestId, search, null, 0, 0, startedAt,
                NO_RELEVANT_KNOWLEDGE, null, null, false);
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
        List<String> missing = List.of(
                "知识库中没有检索到与该问题相关的资料（该型号的专属手册可能尚未导入）",
                "建议人工检查：核对设备实际型号与故障复现条件，或向知识库管理员申请导入对应手册");
        AssistantAnalyzeVO.GenerationView generation = new AssistantAnalyzeVO.GenerationView(
                requestId, llmProvider.providerId(), llmProvider.modelId(), null,
                false, elapsedMs, null, null, 0, 0, search.candidates(), 0, 0,
                NO_RELEVANT_KNOWLEDGE, null);
        return new AssistantAnalyzeVO(orderId, question, NO_RELEVANT_KNOWLEDGE, labelOf(NO_RELEVANT_KNOWLEDGE),
                null, List.of(), List.of(), List.of(), List.of(), missing, "", null,
                true, AssistantAnalyzeVO.DISCLAIMER, genericOnly, context, List.of(), generation, null, null);
    }

    /** 生成失败：诚实报告失败类别，不伪装成正常回答。 */
    private AssistantAnalyzeVO generationFailed(Long orderId, String question,
                                                AssistantAnalyzeVO.ContextView context,
                                                KnowledgeSearchResponse search, boolean genericOnly,
                                                String requestId, long startedAt, AuthPrincipal principal,
                                                RagContextBuilder.BuiltContext built,
                                                String failureCategory, String errorBrief) {
        logCall(orderId, principal, requestId, search, built, 0, 0, startedAt,
                GENERATION_FAILED, failureCategory, errorBrief, true);
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
        AssistantAnalyzeVO.GenerationView generation = new AssistantAnalyzeVO.GenerationView(
                requestId, llmProvider.providerId(), llmProvider.modelId(), null,
                true, elapsedMs, null, null,
                built == null ? 0 : built.fragments().size(), built == null ? 0 : built.totalChars(),
                search.candidates(), 0, 0, GENERATION_FAILED, failureCategory);
        return new AssistantAnalyzeVO(orderId, question, GENERATION_FAILED, labelOf(GENERATION_FAILED),
                null, List.of(), List.of(), List.of(), List.of(),
                List.of("本次生成未产生可用结果，可稍后重试"), "", null,
                true, AssistantAnalyzeVO.DISCLAIMER, genericOnly, context, List.of(), generation,
                failureCategory, errorBrief);
    }

    /** 追踪行落库（不存 prompt、不存 PII；含拒答行）。 */
    private void logCall(Long orderId, AuthPrincipal principal, String requestId,
                         KnowledgeSearchResponse search, RagContextBuilder.BuiltContext built,
                         int citationCount, int rejectedCount, long startedAt,
                         String resultCategory, String failureCategory, String errorBrief,
                         boolean modelCalled) {
        logCall(orderId, principal, requestId, search, built, citationCount, rejectedCount, startedAt,
                resultCategory, failureCategory, errorBrief, modelCalled, null, null, 0L);
    }

    private void logCall(Long orderId, AuthPrincipal principal, String requestId,
                         KnowledgeSearchResponse search, RagContextBuilder.BuiltContext built,
                         int citationCount, int rejectedCount, long startedAt,
                         String resultCategory, String failureCategory, String errorBrief,
                         boolean modelCalled, Integer promptTokens, Integer completionTokens,
                         long modelElapsedMs) {
        try {
            ModelCallLog row = new ModelCallLog();
            row.requestId = requestId;
            row.orderId = orderId;
            row.userId = principal == null ? null : principal.id();
            row.provider = llmProvider.providerId();
            row.model = llmProvider.modelId();
            row.modelRevision = llmProvider.modelRevision();
            row.purpose = "ORDER_ASSIST";
            row.modelCalled = modelCalled ? 1 : 0;
            row.retrievalCandidates = search == null ? 0 : search.candidates();
            row.contextChunks = built == null ? 0 : built.fragments().size();
            row.contextChars = built == null ? 0 : built.totalChars();
            row.citationCount = citationCount;
            row.rejectedCitationCount = rejectedCount;
            row.elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
            row.promptTokens = promptTokens;
            row.completionTokens = completionTokens;
            row.resultCategory = resultCategory;
            row.failureCategory = failureCategory;
            row.errorBrief = errorBrief;
            callLogMapper.insert(row);
            log.info("助手调用落库 orderId={} requestId={} category={} modelCalled={} modelElapsedMs={}",
                    orderId, requestId, resultCategory, modelCalled, modelElapsedMs);
        } catch (RuntimeException ex) {
            // 追踪失败不阻断业务回答（分析与回答本身已完成）；如实打日志
            log.error("model_call_log 写入失败 orderId={} requestId={}", orderId, requestId, ex);
        }
    }

    private static List<AssistantAnalyzeVO.ItemVO> toItems(List<CitationBinder.BoundItem> items) {
        List<AssistantAnalyzeVO.ItemVO> out = new ArrayList<>(items.size());
        for (CitationBinder.BoundItem item : items) {
            out.add(new AssistantAnalyzeVO.ItemVO(item.text(), item.validRefs(), item.unverified()));
        }
        return out;
    }

    private static List<AssistantAnalyzeVO.CitationVO> toCitations(List<CitationBinder.CitationCard> cards) {
        List<AssistantAnalyzeVO.CitationVO> out = new ArrayList<>(cards.size());
        for (CitationBinder.CitationCard card : cards) {
            out.add(new AssistantAnalyzeVO.CitationVO(card.label(), card.chunkId(), card.documentId(),
                    card.title(), card.docVersion(), card.docTypeLabel(), card.sectionPath(), card.pageNo(),
                    card.content(), card.similarity(), card.scopeMatch(), card.source()));
        }
        return out;
    }

    private static String labelOf(String answerType) {
        return switch (answerType) {
            case ANSWERED -> "已生成完整分析";
            case PARTIALLY_ANSWERED -> "部分回答（部分内容缺少来源支撑）";
            case INSUFFICIENT_EVIDENCE -> "现有资料不足以判断";
            case NO_RELEVANT_KNOWLEDGE -> "知识库无相关资料";
            case GENERATION_FAILED -> "生成失败";
            default -> answerType;
        };
    }

    private static String effectiveQuestion(String question, String brand, String model, String faultType,
                                            String faultDesc, String diagnosisText) {
        String effective;
        if (question == null || question.isBlank()) {
            List<String> parts = new ArrayList<>(5);
            if (brand != null) {
                parts.add(brand);
            }
            if (model != null) {
                parts.add(model);
            }
            if (faultType != null) {
                parts.add(faultType);
            }
            if (faultDesc != null) {
                parts.add(cut(faultDesc, FAULT_PART));
            }
            if (diagnosisText != null) {
                parts.add(cut(diagnosisText, SYMPTOM_PART));
            }
            effective = String.join(" ", parts).trim();
        } else {
            effective = question.trim();
        }
        return effective.isEmpty() ? "维修" : effective;
    }

    private static String diagnosisText(DiagnosisRevision diagnosis) {
        if (diagnosis == null) {
            return null;
        }
        List<String> parts = new ArrayList<>(3);
        if (diagnosis.symptom != null && !diagnosis.symptom.isBlank()) {
            parts.add(diagnosis.symptom.trim());
        }
        if (diagnosis.rootCause != null && !diagnosis.rootCause.isBlank()) {
            parts.add(diagnosis.rootCause.trim());
        }
        if (diagnosis.suggestedAction != null && !diagnosis.suggestedAction.isBlank()) {
            parts.add(diagnosis.suggestedAction.trim());
        }
        return parts.isEmpty() ? null : String.join("；", parts);
    }

    private static int clampTopK(Integer topK, AssistantProperties.Context ctx) {
        if (topK == null || topK <= 0) {
            return ctx.getTopK();
        }
        return Math.min(topK, ctx.getMaxTopK());
    }

    private static String requestId() {
        String traceId = MDC.get("traceId");
        return traceId != null && !traceId.isBlank() ? traceId : UUID.randomUUID().toString();
    }

    private static String brief(String message) {
        if (message == null) {
            return null;
        }
        return message.length() > 300 ? message.substring(0, 300) : message;
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static String label(String brand, String model) {
        if (brand == null && model == null) {
            return null;
        }
        if (brand == null) {
            return model;
        }
        return model == null ? brand : brand + " " + model;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
