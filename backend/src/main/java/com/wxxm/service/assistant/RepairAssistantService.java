package com.wxxm.service.assistant;

import com.wxxm.common.JsonSupport;
import com.wxxm.common.exception.AssistantBudgetExceededException;
import com.wxxm.common.exception.AssistantCloudUnavailableException;
import com.wxxm.common.exception.AssistantModelTimeoutException;
import com.wxxm.common.exception.AssistantModelUnavailableException;
import com.wxxm.common.exception.AssistantRateLimitedException;
import com.wxxm.common.exception.AssistantStreamAbortedException;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.config.AssistantProperties;
import com.wxxm.entity.Customer;
import com.wxxm.entity.Device;
import com.wxxm.entity.DiagnosisRevision;
import com.wxxm.entity.ModelCallLog;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.CustomerMapper;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.mapper.DiagnosisRevisionMapper;
import com.wxxm.mapper.ModelCallLogMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.assistant.pii.PiiSanitizer;
import com.wxxm.service.assistant.pii.SanitizationResult;
import com.wxxm.service.assistant.pii.StructuredPii;
import com.wxxm.service.knowledge.Desensitizer;
import com.wxxm.service.knowledge.KnowledgeSearchService;
import com.wxxm.service.model.AssistantCostCalculator;
import com.wxxm.service.model.ChatMessage;
import com.wxxm.service.model.ChatRequest;
import com.wxxm.service.model.ChatResult;
import com.wxxm.service.model.CostEstimate;
import com.wxxm.service.model.LlmException;
import com.wxxm.service.model.LlmProvider;
import com.wxxm.service.model.ModelRouter;
import com.wxxm.service.model.RouteDecision;
import com.wxxm.service.model.RoutingMode;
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
import java.util.function.Consumer;

/**
 * 生成式维修助手编排（`T-P504` / `ADR-0073`；P5 二轮路由/成本/多轮/流式 `ADR-0074`/`ADR-0075`；
 * **P5 四轮出站脱敏闭环 + 真实六闸 + 预算预留** `ADR-0077`/`ADR-0078`）。
 *
 * <p><b>业务边界（硬约束）</b>：本服务只读工单与知识库，产出**参考建议**——
 * 不判在保、不改质保结论、不提交报价、不改金额、不扣库存、不改工单状态、
 * 不做质检、不批退款、不签发报告、不关单。`needsTechnicianReview` 恒 true。
 *
 * <p><b>出站纪律（P5 四轮最重要的一条）</b>：
 * <ol>
 *   <li>先把"历史 + 工单 + 知识 + 问题"拼成**一份**待出站文本（{@link AssistantPrompt#userContent}）；</li>
 *   <li>用 {@link PiiSanitizer} 对这份文本做一次脱敏，得到 {@link SanitizationResult}；</li>
 *   <li>路由闸门消费该结果，Provider **只发送** `sanitization.sanitizedText()`。</li>
 * </ol>
 * 因此"检查 A 文本、发送 B 文本"在结构上不可能发生；历史里的原文（旧消息未脱敏）
 * 也会在出站这一步被重新处理，不存在"从数据库出来就默认可信"的旁路。
 *
 * <p><b>路由与降级</b>：Provider 选择交给 {@link ModelRouter}；本类只按决策调用，
 * 在首次调用失败且**尚未产生任何增量输出**时才允许降级。降级不等于"默认走云端"：
 * 默认配置 `LOCAL_ONLY + allow-cloud-fallback=false`。
 *
 * <p><b>预算</b>：每次**云端** Provider 调用前先做原子预留（{@link CloudBudgetService#reserve}），
 * 出站后再结算/释放。预留失败即拒绝出站——不是"先查余额再祈祷没有并发"。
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
    static final String BUDGET_EXCEEDED = "BUDGET_EXCEEDED";

    private final RepairOrderMapper orderMapper;
    private final CustomerMapper customerMapper;
    private final DeviceMapper deviceMapper;
    private final DiagnosisRevisionMapper diagnosisMapper;
    private final ModelCallLogMapper callLogMapper;
    private final OrderAccessGuard accessGuard;
    private final KnowledgeSearchService searchService;
    private final Desensitizer desensitizer;
    private final PiiSanitizer piiSanitizer;
    private final AssistantProperties properties;
    private final ModelRouter router;
    private final AssistantCostCalculator costCalculator;
    private final AssistantRateLimiter rateLimiter;
    private final CloudBudgetService budgetService;
    private final RagContextBuilder contextBuilder;

    public RepairAssistantService(RepairOrderMapper orderMapper, CustomerMapper customerMapper,
                                  DeviceMapper deviceMapper, DiagnosisRevisionMapper diagnosisMapper,
                                  ModelCallLogMapper callLogMapper, OrderAccessGuard accessGuard,
                                  KnowledgeSearchService searchService, Desensitizer desensitizer,
                                  PiiSanitizer piiSanitizer, AssistantProperties properties,
                                  ModelRouter router, AssistantCostCalculator costCalculator,
                                  AssistantRateLimiter rateLimiter, CloudBudgetService budgetService) {
        this.orderMapper = orderMapper;
        this.customerMapper = customerMapper;
        this.deviceMapper = deviceMapper;
        this.diagnosisMapper = diagnosisMapper;
        this.callLogMapper = callLogMapper;
        this.accessGuard = accessGuard;
        this.searchService = searchService;
        this.desensitizer = desensitizer;
        this.piiSanitizer = piiSanitizer;
        this.properties = properties;
        this.router = router;
        this.costCalculator = costCalculator;
        this.rateLimiter = rateLimiter;
        this.budgetService = budgetService;
        AssistantProperties.Context ctx = properties.getContext();
        this.contextBuilder = new RagContextBuilder(ctx.getKnowledgeChars(), ctx.getSingleChunkMaxChars(),
                ctx.getMaxChunksPerDoc(), ctx.getOrderChars());
    }

    /**
     * 一次生成请求（一次性分析或多轮对话共用）。
     *
     * @param command 请求参数
     * @return 结果（含可持久化的结构化回答 JSON）
     * @throws NotFoundException                    工单不存在
     * @throws com.wxxm.common.exception.ForbiddenException 工单不可读
     * @throws AssistantRateLimitedException        频率超限（429）
     * @throws AssistantModelUnavailableException   生成服务不可用（503+4701）
     * @throws AssistantModelTimeoutException       生成超时（503+4702）
     * @throws AssistantBudgetExceededException     云端预算不足（200+4704）
     */
    public AssistantResult run(Command command) {
        long startedAt = System.nanoTime();
        String requestId = requestId();
        AuthPrincipal principal = command.principal();

        RepairOrder order = orderMapper.findById(command.orderId());
        if (order == null) {
            throw new NotFoundException("工单不存在");
        }
        accessGuard.requireRead(order, principal);
        // 闸门 4 的**真实结论**（不是硬编码 true）：canRead 与 requireRead 同口径
        boolean orderAuthorized = accessGuard.canRead(order, principal);

        AssistantRateLimiter.Result limit = rateLimiter.acquire(principal == null ? null : principal.id());
        if (!limit.allowed()) {
            throw new AssistantRateLimitedException("助手请求过于频繁", limit.retryAfterSeconds());
        }

        Device device = order.deviceId == null ? null : deviceMapper.findActiveById(order.deviceId);
        DiagnosisRevision diagnosis = order.currentDiagnosisRevisionId == null
                ? null : diagnosisMapper.findById(order.currentDiagnosisRevisionId);
        Customer customer = order.customerId == null ? null : customerMapper.findEntityById(order.customerId);

        String brand = blankToNull(device == null ? null : device.brand);
        String model = blankToNull(device == null ? null : device.model);
        String faultType = diagnosis == null ? null : blankToNull(diagnosis.faultType);
        // 展示用（前端/日志）：先过一遍既有 Desensitizer，避免把原文回显给界面
        String faultDesc = mask(blankToNull(order.faultDesc), "faultDesc", order.id);
        String diagnosisText = mask(diagnosisText(diagnosis), "diagnosis", order.id);

        // 出站用：保留原文，交给 PiiSanitizer 统一处理（避免"两套脱敏各做一半"）
        String rawFaultDesc = blankToNull(order.faultDesc);
        String rawDiagnosisText = diagnosisText(diagnosis);

        String effectiveQuestion = effectiveQuestion(command.question(), brand, model, faultType,
                rawFaultDesc, rawDiagnosisText);
        // 检索用问题：先做一次模式脱敏，避免把手机号当检索词（检索结果不落库）
        String searchQuestion = desensitizer.mask(effectiveQuestion).text();

        AssistantAnalyzeVO.ContextView contextView = new AssistantAnalyzeVO.ContextView(
                brand, model, label(brand, model), faultType, faultDesc, diagnosisText);

        // 模式白名单快速失败（不含脱敏闸门——脱敏要等文本组装完才有结果）
        RoutingMode requested = router.resolveRequested(command.requestedMode());

        AssistantProperties.Context ctx = properties.getContext();
        int effectiveTopK = clampTopK(command.topK(), ctx);
        KnowledgeSearchResponse search = searchService.search(searchQuestion, brand, model,
                command.docTypes(), effectiveTopK);
        boolean genericOnly = KnowledgeSearchResponse.SCOPE_GENERIC.equals(search.scopeMatch());

        // ---- 第一层拒答：无命中不调模型（零模型调用可断言） ----
        if (!search.matched() || search.hits() == null || search.hits().isEmpty()) {
            return noRelevantKnowledge(command, order.id, searchQuestion, contextView, search, genericOnly,
                    requestId, startedAt, requested, null);
        }

        RagContextBuilder.OrderContext orderContext = new RagContextBuilder.OrderContext(
                brand, model, faultType, rawFaultDesc, rawDiagnosisText);
        RagContextBuilder.BuiltContext built = contextBuilder.build(orderContext, search.hits());
        if (built.fragments().isEmpty()) {
            return noRelevantKnowledge(command, order.id, searchQuestion, contextView, search, genericOnly,
                    requestId, startedAt, requested, null);
        }

        // ---- 出站文本：一次组装、一次脱敏，之后只发这一份 ----
        String outbound = AssistantPrompt.userContent(command.historyBlock(), built.orderBlock(),
                built.knowledgeBlock(), effectiveQuestion);
        SanitizationResult sanitization = piiSanitizer.sanitize(outbound, structuredPii(customer, device, order));

        int inputChars = sanitization.sanitizedText().length();
        if (inputChars > properties.getLimits().getMaxInputChars()) {
            throw new BadRequestException("本次上下文 " + inputChars + " 字符超过上限 "
                    + properties.getLimits().getMaxInputChars() + "，请缩短问题或减少历史对话");
        }

        RouteDecision decision = decideOrLog(command, order.id, requestId, startedAt, requested,
                inputChars, sanitization, orderAuthorized);

        if ("CLOUD".equals(decision.primary().providerKind()) && !sanitization.cloudSafe()) {
            // 理论上 router 已拦住；这里再兜一次，保证"绝不会带着未通过判定的文本出站"
            throw new AssistantCloudUnavailableException("出站脱敏未通过，已拒绝云端生成");
        }

        // ---- 生成（Provider 降级 + 结构化重试 + 每次调用单独预留/结算） ----
        Generation generation = generate(command, decision, sanitization, requestId, order.id);

        if (generation.parsed == null) {
            return generationFailed(command, order.id, searchQuestion, contextView, search, genericOnly,
                    requestId, startedAt, decision, generation, sanitization);
        }

        // ---- 引用绑定 + answerType 确定性判定 ----
        CitationBinder.Bound bound = CitationBinder.bind(generation.parsed, built.fragments());
        String answerType = classify(generation.parsed, bound);
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
        CostEstimate cost = costCalculator.estimate(generation.used, generation.request, generation.result);

        logSuperseded(requestId, order.id, command.conversationId(), userId(principal), decision,
                generation, sanitization, command.stream(), startedAt,
                search.candidates(), built.fragments().size(), built.totalChars());
        logCall(new Trace(requestId, order.id, command.conversationId(), userId(principal), decision,
                generation.used, true, generation.attempts, generation.fallbackUsed, generation.fallbackReason,
                generation.result == null ? null : generation.result.finishReason(),
                search.candidates(), built.fragments().size(), built.totalChars(),
                bound.citations().size(), bound.rejectedCitationCount(), startedAt,
                generation.result == null ? null : generation.result.promptTokens(),
                generation.result == null ? null : generation.result.completionTokens(),
                cost, command.stream(), answerType, null, null, sanitization));
        if (bound.rejectedCitationCount() > 0) {
            log.warn("助手剔除无效引用 {} 处 orderId={} answerType={}",
                    bound.rejectedCitationCount(), order.id, answerType);
        }

        AssistantAnalyzeVO.GenerationView generationView = generationView(requestId, generation, decision,
                elapsedMs, built.fragments().size(), built.totalChars(), search.candidates(),
                bound.citations().size(), bound.rejectedCitationCount(), answerType, null, cost,
                command.stream());

        AssistantAnalyzeVO vo = new AssistantAnalyzeVO(order.id, searchQuestion, answerType, labelOf(answerType),
                generation.parsed.summary(), toItems(bound.possibleCauses()), toItems(bound.inspectionSteps()),
                toItems(bound.repairSuggestions()), toItems(bound.warnings()),
                generation.parsed.missingInformation(), generation.parsed.notes(), generation.parsed.confidence(),
                true, AssistantAnalyzeVO.DISCLAIMER, genericOnly, contextView,
                toCitations(bound.citations()), generationView, null, null);
        return new AssistantResult(vo, requestId, JsonSupport.toJson(vo), true);
    }

    /**
     * 路由决策；被拒绝时**先写审计行再抛出**。
     *
     * <p>未授权云端、预算超限都是"用户看得到的业务结果"，必须能在 `model_call_log` 里查到；
     * 只在异常消息里体现等于没有审计。
     */
    private RouteDecision decideOrLog(Command command, Long orderId, String requestId, long startedAt,
                                      RoutingMode requested, int contextChars,
                                      SanitizationResult sanitization, boolean orderAuthorized) {
        try {
            return router.decide(requested, contextChars, sanitization, orderAuthorized);
        } catch (AssistantBudgetExceededException ex) {
            logCall(new Trace(requestId, orderId, command.conversationId(), userId(command.principal()), null,
                    null, false, 0, false, null, null, 0, 0, 0, 0, 0, startedAt, null, null,
                    CostEstimate.localUsage(), command.stream(), GENERATION_FAILED, BUDGET_EXCEEDED,
                    brief(ex.getMessage()), sanitization));
            throw ex;
        } catch (com.wxxm.common.exception.AssistantCloudUnavailableException ex) {
            logCall(new Trace(requestId, orderId, command.conversationId(), userId(command.principal()), null,
                    null, false, 0, false, null, null, 0, 0, 0, 0, 0, startedAt, null, null,
                    CostEstimate.localUsage(), command.stream(), GENERATION_FAILED, "CLOUD_UNAVAILABLE",
                    brief(ex.getMessage()), sanitization));
            throw ex;
        }
    }

    /**
     * 生成阶段（降级 + 结构化重试 + 每次真实调用单独预留/结算）。
     *
     * <p>降级条件（全部满足）：决策给了 fallback、尚未降级过、失败类别可降级
     * （超时/不可用/模型不存在）、**流式尚未发出任何增量**。
     *
     * <p>预算：每次**云端**调用前 reserve、调用后 settle/release；预留失败时
     * `CLOUD_ONLY` 直接拒绝，`AUTO` 回落本地（不产生云端出站）。
     */
    private Generation generate(Command command, RouteDecision decision, SanitizationResult sanitization,
                                String requestId, Long orderId) {
        LlmProvider used = decision.primary();
        boolean fallbackUsed = false;
        String fallbackReason = null;
        int attempts = 0;
        int[] deltas = {0};
        ChatResult result = null;
        AssistantAnswer.Parsed parsed = null;
        ChatRequest lastRequest = null;
        String failureCategory = null;
        String errorBrief = null;
        List<AttemptTrace> traces = new ArrayList<>();

        int structureAttempts = command.stream() ? 1
                : 1 + Math.max(0, properties.getGeneration().getStructureRetries());
        for (int attempt = 1; attempt <= structureAttempts; attempt++) {
            List<ChatMessage> messages = AssistantPrompt.messagesOf(sanitization.sanitizedText());
            ChatRequest request = new ChatRequest(messages, AssistantAnswer.jsonSchema(),
                    properties.getGeneration().getMaxResponseChars(), used.defaultTimeoutMs());
            long attemptStart = System.nanoTime();
            CloudBudgetService.Reservation reservation = null;
            try {
                if ("CLOUD".equals(used.providerKind())) {
                    long estimate = costCalculator.conservativeUpperBoundMicros(
                            sanitization.sanitizedText().length(),
                            properties.getProvider().getCloud().getMaxOutputTokens());
                    reservation = budgetService.reserve(estimate, requestId, attempts + 1,
                            used.providerId(), used.modelId());
                }
                attempts++;
                lastRequest = request;
                if (command.stream()) {
                    Consumer<String> sink = delta -> {
                        deltas[0]++;
                        if (command.onDelta() != null) {
                            command.onDelta().accept(delta);
                        }
                    };
                    result = used.generateStream(request, sink);
                } else {
                    result = used.generate(request);
                }
                // 先结算再校验：schema 不合法也已经是"发生过、可能已计费"的真实调用
                settleSuccess(reservation, used, request, result);
                parsed = AssistantAnswer.parse(result.text());
                failureCategory = null;
                errorBrief = null;
                traces.add(AttemptTrace.of(used, attempts, attemptStart, result, null, null,
                        false, null, costCalculator));
                break;
            } catch (AssistantBudgetExceededException ex) {
                // 预留失败：没有发生任何出站
                failureCategory = BUDGET_EXCEEDED;
                errorBrief = brief(ex.getMessage());
                traces.add(AttemptTrace.rejected(used, attempts + 1, attemptStart, BUDGET_EXCEEDED,
                        errorBrief, false, null));
                if (decision.fallback() != null && !fallbackUsed) {
                    log.warn("云端预算不足，AUTO 回落本地 orderId={} reason={}", orderId, ex.getBudgetReason());
                    used = decision.fallback();
                    fallbackUsed = true;
                    fallbackReason = "CLOUD_BUDGET_EXCEEDED";
                    attempt--;
                    continue;
                }
                return new Generation(used, attempts, fallbackUsed, fallbackReason, null, null, lastRequest,
                        failureCategory, errorBrief, false, traces);
            } catch (LlmException ex) {
                failureCategory = ex.category();
                errorBrief = brief(ex.getMessage());
                finishFailure(reservation, used, request, ex);
                traces.add(AttemptTrace.of(used, attempts, attemptStart, null, failureCategory, errorBrief,
                        false, null, costCalculator));
                if (ex instanceof LlmException.StreamAborted) {
                    // 流中断：已经发出去的增量不算"完成"，也不再换 Provider 拼接输出
                    return new Generation(used, attempts, fallbackUsed, fallbackReason, result, null,
                            lastRequest, failureCategory, errorBrief, true, traces);
                }
                boolean eligible = ex instanceof LlmException.Timeout
                        || ex instanceof LlmException.Unavailable
                        || ex instanceof LlmException.ModelNotFound;
                boolean canFallback = decision.fallback() != null && !fallbackUsed && eligible && deltas[0] == 0;
                if (canFallback) {
                    fallbackReason = ("LOCAL".equals(used.providerKind()) ? "LOCAL_" : "CLOUD_") + ex.category();
                    log.warn("助手降级：{} -> {}（{}）orderId={}",
                            used.providerId(), decision.fallback().providerId(), fallbackReason, orderId);
                    LlmProvider from = used;
                    used = decision.fallback();
                    fallbackUsed = true;
                    attempt--;
                    // 把"这是一次降级"记在刚失败的那条尝试上
                    traces.set(traces.size() - 1, AttemptTrace.of(from, traces.get(traces.size() - 1).attemptNo(),
                            attemptStart, null, failureCategory, errorBrief, true, fallbackReason, costCalculator));
                    continue;
                }
                if (eligible) {
                    // 不可恢复：交给上层映射 503（不伪装成正常回答）
                    return new Generation(used, attempts, fallbackUsed, fallbackReason, result, null,
                            lastRequest, failureCategory, errorBrief, false, traces);
                }
                // BadResponse / Blocked：不再重试，返回 GENERATION_FAILED
                break;
            } catch (AssistantAnswer.StructureInvalidException ex) {
                failureCategory = "STRUCTURE_INVALID";
                errorBrief = brief(ex.getMessage());
                // 调用本身已成功并已结算：这是一次真实的、有费用的调用
                traces.add(AttemptTrace.of(used, attempts, attemptStart, result, failureCategory, errorBrief,
                        false, null, costCalculator));
                // 结构化输出偶发不合 schema：重试（最后一次仍无效 → GENERATION_FAILED）
            }
        }
        return new Generation(used, attempts, fallbackUsed, fallbackReason, result, parsed, lastRequest,
                failureCategory, errorBrief, false, traces);
    }

    /** 调用成功：按真实 usage 结算（`estimated` 由成本计算器判定）。 */
    private void settleSuccess(CloudBudgetService.Reservation reservation, LlmProvider provider,
                               ChatRequest request, ChatResult result) {
        if (reservation == null) {
            return;
        }
        CostEstimate cost = costCalculator.estimate(provider, request, result);
        budgetService.settle(reservation, cost.amountMicros() == null ? 0L : cost.amountMicros(),
                cost.usageEstimated());
    }

    /**
     * 调用失败：区分"确定没计费"与"结果不确定"。
     *
     * <p>4xx / 结构错误 = 服务端明确拒绝，释放预留；超时 / 连接断开 / 流中断 = 可能已计费，
     * 按预留上限保守结算（宁可账面略高，也不能出现"实际已扣费但预算显示还有余额"）。
     */
    private void finishFailure(CloudBudgetService.Reservation reservation, LlmProvider provider,
                               ChatRequest request, LlmException ex) {
        if (reservation == null) {
            return;
        }
        boolean uncertain = ex instanceof LlmException.Timeout
                || ex instanceof LlmException.Unavailable
                || ex instanceof LlmException.StreamAborted;
        if (uncertain) {
            budgetService.settle(reservation, reservation.reservedMicros(), true);
        } else {
            budgetService.release(reservation);
        }
    }

    private AssistantResult noRelevantKnowledge(Command command, Long orderId, String question,
                                                AssistantAnalyzeVO.ContextView context,
                                                KnowledgeSearchResponse search, boolean genericOnly,
                                                String requestId, long startedAt,
                                                RoutingMode requested, SanitizationResult sanitization) {
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
        logCall(new Trace(requestId, orderId, command.conversationId(), userId(command.principal()), null,
                null, false, 0, false, null, null, search.candidates(), 0, 0, 0, 0,
                startedAt, null, null, CostEstimate.localUsage(), command.stream(),
                NO_RELEVANT_KNOWLEDGE, null, null, sanitization));
        List<String> missing = List.of(
                "知识库中没有检索到与该问题相关的资料（该型号的专属手册可能尚未导入）",
                "建议人工检查：核对设备实际型号与故障复现条件，或向知识库管理员申请导入对应手册");
        AssistantAnalyzeVO.GenerationView generation = new AssistantAnalyzeVO.GenerationView(
                requestId, null, null, null, false, elapsedMs, null, null,
                0, 0, search.candidates(), 0, 0, NO_RELEVANT_KNOWLEDGE, null,
                requested == null ? RoutingMode.LOCAL_ONLY.name() : requested.name(),
                requested == null ? RoutingMode.LOCAL_ONLY.name() : requested.name(),
                false, null, false, 0, null,
                null, null, null, false, false);
        AssistantAnalyzeVO vo = new AssistantAnalyzeVO(orderId, question, NO_RELEVANT_KNOWLEDGE,
                labelOf(NO_RELEVANT_KNOWLEDGE), null, List.of(), List.of(), List.of(), List.of(), missing, "",
                null, true, AssistantAnalyzeVO.DISCLAIMER, genericOnly, context, List.of(), generation, null, null);
        return new AssistantResult(vo, requestId, JsonSupport.toJson(vo), true);
    }

    /** 生成失败：诚实报告失败类别，不伪装成正常回答；**不持久化为助手消息**。 */
    private AssistantResult generationFailed(Command command, Long orderId, String question,
                                             AssistantAnalyzeVO.ContextView context,
                                             KnowledgeSearchResponse search, boolean genericOnly,
                                             String requestId, long startedAt, RouteDecision decision,
                                             Generation generation, SanitizationResult sanitization) {
        // 不可恢复的模型故障：503（在写日志之后抛，保证失败也有审计行）
        if (!generation.modelProducedResponse()) {
            CostEstimate cost = costCalculator.estimate(generation.used, generation.request, null);
            logSuperseded(requestId, orderId, command.conversationId(), userId(command.principal()),
                    decision, generation, sanitization, command.stream(), startedAt,
                    search.candidates(), 0, 0);
            logCall(new Trace(requestId, orderId, command.conversationId(), userId(command.principal()),
                    decision, generation.used, true, generation.attempts, generation.fallbackUsed,
                    generation.fallbackReason, null, search.candidates(), 0, 0, 0, 0, startedAt,
                    null, null, cost, command.stream(), GENERATION_FAILED,
                    generation.failureCategory, generation.errorBrief, sanitization));
            if (BUDGET_EXCEEDED.equals(generation.failureCategory)) {
                throw new AssistantBudgetExceededException(
                        "云端预算不足，已拒绝本次云端生成", "DAILY_BUDGET_EXCEEDED");
            }
            if ("STREAM_ABORTED".equals(generation.failureCategory)) {
                throw new AssistantStreamAbortedException("流式生成被中断");
            }
            if ("MODEL_TIMEOUT".equals(generation.failureCategory)) {
                throw new AssistantModelTimeoutException("生成超时");
            }
            throw new AssistantModelUnavailableException("生成服务不可用");
        }

        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
        CostEstimate cost = costCalculator.estimate(generation.used, generation.request, generation.result);
        logSuperseded(requestId, orderId, command.conversationId(), userId(command.principal()),
                decision, generation, sanitization, command.stream(), startedAt,
                search.candidates(), 0, 0);
        logCall(new Trace(requestId, orderId, command.conversationId(), userId(command.principal()), decision,
                generation.used, true, generation.attempts, generation.fallbackUsed, generation.fallbackReason,
                generation.result == null ? null : generation.result.finishReason(), search.candidates(), 0, 0,
                0, 0, startedAt,
                generation.result == null ? null : generation.result.promptTokens(),
                generation.result == null ? null : generation.result.completionTokens(),
                cost, command.stream(), GENERATION_FAILED, generation.failureCategory, generation.errorBrief,
                sanitization));
        AssistantAnalyzeVO.GenerationView generationView = generationView(requestId, generation, decision,
                elapsedMs, 0, 0, search.candidates(), 0, 0, GENERATION_FAILED,
                generation.failureCategory, cost, command.stream());
        AssistantAnalyzeVO vo = new AssistantAnalyzeVO(orderId, question, GENERATION_FAILED,
                labelOf(GENERATION_FAILED), null, List.of(), List.of(), List.of(), List.of(),
                List.of("本次生成未产生可用结果，可稍后重试"), "", null,
                true, AssistantAnalyzeVO.DISCLAIMER, genericOnly, context, List.of(), generationView,
                generation.failureCategory, generation.errorBrief);
        return new AssistantResult(vo, requestId, JsonSupport.toJson(vo), false);
    }

    private AssistantAnalyzeVO.GenerationView generationView(String requestId, Generation generation,
                                                             RouteDecision decision, long elapsedMs,
                                                             int contextChunks, int contextChars,
                                                             int candidates, int citationCount,
                                                             int rejectedCount, String answerType,
                                                             String failureCategory, CostEstimate cost,
                                                             boolean streamed) {
        LlmProvider used = generation.used;
        return new AssistantAnalyzeVO.GenerationView(
                requestId, providerId(used), modelOf(used),
                generation.result == null ? null : generation.result.modelRevision(),
                true, elapsedMs,
                generation.result == null ? null : generation.result.promptTokens(),
                generation.result == null ? null : generation.result.completionTokens(),
                contextChunks, contextChars, candidates, citationCount, rejectedCount, answerType, failureCategory,
                requestedModeName(decision, RoutingMode.LOCAL_ONLY),
                effectiveModeName(decision, RoutingMode.LOCAL_ONLY),
                generation.fallbackUsed, generation.fallbackReason,
                decision != null && decision.cloudAuthorized(), generation.attempts,
                generation.result == null ? null : generation.result.finishReason(),
                cost == null ? null : cost.amountMicros(), cost == null ? null : cost.currency(),
                cost == null ? null : cost.priceVersion(), cost != null && cost.usageEstimated(),
                streamed && generation.used != null && generation.used.capabilities().streaming());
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

    /** 追踪行落库（不存 prompt、不存 PII；含拒答行）。 */
    private void logCall(Trace trace) {
        try {
            RouteDecision route = trace.route();
            LlmProvider used = trace.used();
            CostEstimate cost = trace.cost() == null ? CostEstimate.localUsage() : trace.cost();
            SanitizationResult sanitization = trace.sanitization();
            ModelCallLog row = new ModelCallLog();
            row.requestId = trace.requestId();
            row.parentRequestId = trace.requestId();
            row.attemptNo = Math.max(1, trace.attempts());
            row.orderId = trace.orderId();
            row.conversationId = trace.conversationId();
            row.userId = trace.userId();
            row.provider = providerId(used == null ? (route == null ? null : route.primary()) : used);
            row.model = modelOf(used == null ? (route == null ? null : route.primary()) : used);
            row.modelRevision = used == null ? null : used.modelRevision();
            row.purpose = "ORDER_ASSIST";
            row.modelCalled = trace.modelCalled() ? 1 : 0;
            row.retrievalCandidates = trace.retrievalCandidates();
            row.contextChunks = trace.contextChunks();
            row.contextChars = trace.contextChars();
            row.citationCount = trace.citationCount();
            row.rejectedCitationCount = trace.rejectedCitationCount();
            row.elapsedMs = (System.nanoTime() - trace.startedAt()) / 1_000_000;
            row.promptTokens = trace.promptTokens();
            row.completionTokens = trace.completionTokens();
            row.resultCategory = trace.resultCategory();
            row.failureCategory = trace.failureCategory();
            row.errorBrief = trace.errorBrief();
            row.requestedMode = requestedModeName(route, RoutingMode.LOCAL_ONLY);
            row.routingMode = effectiveModeName(route, RoutingMode.LOCAL_ONLY);
            row.fallbackUsed = trace.fallbackUsed() ? 1 : 0;
            row.fallbackReason = trace.fallbackReason();
            row.cloudAuthorized = route != null && route.cloudAuthorized() ? 1 : 0;
            row.providerAttempts = trace.attempts();
            row.finishReason = trace.finishReason();
            row.usageEstimated = cost.usageEstimated() ? 1 : 0;
            row.estimatedCostMicros = cost.amountMicros();
            row.costCurrency = cost.currency();
            row.priceVersion = cost.priceVersion();
            row.streamed = trace.streamed() ? 1 : 0;
            applyPii(row, sanitization, trace.used() != null
                    && "CLOUD".equals(trace.used().providerKind()));
            callLogMapper.insert(row);
            log.info("助手调用落库 orderId={} requestId={} category={} modelCalled={} provider={} fallback={}",
                    trace.orderId(), trace.requestId(), trace.resultCategory(), trace.modelCalled(),
                    row.provider, row.fallbackUsed);
        } catch (RuntimeException ex) {
            // 追踪失败不阻断业务回答（分析与回答本身已完成）；如实打日志
            log.error("model_call_log 写入失败 orderId={} requestId={}", trace.orderId(), trace.requestId(), ex);
        }
    }

    /**
     * 被重试/降级替换掉的**历次真实调用**单独落行（同一 `parent_request_id`、不同 `attempt_no`）。
     *
     * <p>没有这一步，`structure-retries=1` 时第一次真实消耗完全不入账，
     * 预算与统计都会偏低（审测 P2-2）。
     */
    private void logSuperseded(String requestId, Long orderId, Long conversationId, Long userId,
                               RouteDecision decision, Generation generation, SanitizationResult sanitization,
                               boolean streamed, long startedAt, int retrievalCandidates,
                               int contextChunks, int contextChars) {
        List<AttemptTrace> traces = generation.traces();
        if (traces.size() <= 1) {
            return;
        }
        for (int i = 0; i < traces.size() - 1; i++) {
            AttemptTrace attempt = traces.get(i);
            try {
                ModelCallLog row = new ModelCallLog();
                row.requestId = requestId + "#" + attempt.attemptNo();
                row.parentRequestId = requestId;
                row.attemptNo = attempt.attemptNo();
                row.orderId = orderId;
                row.conversationId = conversationId;
                row.userId = userId;
                row.provider = attempt.provider();
                row.model = attempt.model();
                row.modelRevision = attempt.modelRevision();
                row.purpose = "ORDER_ASSIST";
                row.modelCalled = 1;
                row.retrievalCandidates = retrievalCandidates;
                row.contextChunks = contextChunks;
                row.contextChars = contextChars;
                row.citationCount = 0;
                row.rejectedCitationCount = 0;
                row.elapsedMs = attempt.elapsedMs();
                row.promptTokens = attempt.promptTokens();
                row.completionTokens = attempt.completionTokens();
                row.resultCategory = GENERATION_FAILED;
                row.failureCategory = attempt.failureCategory();
                row.errorBrief = attempt.errorBrief();
                row.requestedMode = requestedModeName(decision, RoutingMode.LOCAL_ONLY);
                row.routingMode = effectiveModeName(decision, RoutingMode.LOCAL_ONLY);
                row.fallbackUsed = attempt.fallbackUsed() ? 1 : 0;
                row.fallbackReason = attempt.fallbackReason();
                row.cloudAuthorized = decision != null && decision.cloudAuthorized() ? 1 : 0;
                row.providerAttempts = traces.size();
                row.usageEstimated = attempt.cost() != null && attempt.cost().usageEstimated() ? 1 : 0;
                row.estimatedCostMicros = attempt.cost() == null ? null : attempt.cost().amountMicros();
                row.costCurrency = attempt.cost() == null ? null : attempt.cost().currency();
                row.priceVersion = attempt.cost() == null ? null : attempt.cost().priceVersion();
                row.streamed = streamed ? 1 : 0;
                applyPii(row, sanitization, attempt.cloud());
                callLogMapper.insert(row);
            } catch (RuntimeException ex) {
                log.error("model_call_log（历史尝试）写入失败 requestId={} attempt={}",
                        requestId, attempt.attemptNo(), ex);
            }
        }
    }

    /**
     * 写入脱敏审计列（`P6` 第一轮 / P5 遗留 3.1）。
     *
     * <p><b>判据是"实际出站的那个 Provider"</b>，不是 `route.primary()`：
     * AUTO 模式的 primary 是本地，真正发出去的可能是一次 fallback 云端调用；
     * 用 primary 判定会把这类调用的 `cloud_safe` 记成 NULL（审测 P2-1 实测复现）。
     *
     * <p>没有真正调用任何模型（路由被拒 / 六闸拦截）时保持 NULL——**没有出站就不该有"是否安全"的结论**，
     * 拒绝原因由 `failure_category` / `fallback_reason` 承担。
     */
    private void applyPii(ModelCallLog row, SanitizationResult sanitization, boolean cloud) {
        if (sanitization != null) {
            row.piiStrategy = sanitization.strategyVersion();
            row.piiCategories = sanitization.categoriesCsv();
        }
        row.cloudSafe = cloud ? (sanitization != null && sanitization.cloudSafe() ? 1 : 0) : null;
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

    /**
     * 本工单可见的结构化个人资料（只取本工单关联客户/设备/收货人，不跨工单查询）。
     *
     * @param customer 客户（可空）
     * @param device   设备（可空）
     * @param order    工单
     * @return 结构化 PII 集合
     */
    private static StructuredPii structuredPii(Customer customer, Device device, RepairOrder order) {
        List<String> names = new ArrayList<>(2);
        List<String> phones = new ArrayList<>(2);
        List<String> serials = new ArrayList<>(1);
        if (customer != null) {
            names.add(customer.name);
            phones.add(customer.phone);
        }
        if (device != null) {
            serials.add(device.sn);
        }
        names.add(order.receiverName);
        phones.add(order.receiverPhone);
        return new StructuredPii(names, phones, serials, List.of(), List.of());
    }

    private String mask(String text, String field, Long orderId) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        Desensitizer.Result result = desensitizer.mask(text);
        if (result.count() > 0) {
            log.info("助手工单上下文含个人信息特征，已脱敏 {} 处 field={} orderId={}", result.count(), field, orderId);
        }
        return result.text();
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

    private static Long userId(AuthPrincipal principal) {
        return principal == null ? null : principal.id();
    }

    private static String providerId(LlmProvider provider) {
        return provider == null ? "unknown" : provider.providerId();
    }

    private static String modelOf(LlmProvider provider) {
        return provider == null ? "unknown" : provider.modelId();
    }

    private static String requestedModeName(RouteDecision decision, RoutingMode fallback) {
        if (decision == null) {
            return fallback.name();
        }
        return decision.requestedMode() == null ? fallback.name() : decision.requestedMode().name();
    }

    private static String effectiveModeName(RouteDecision decision, RoutingMode fallback) {
        if (decision == null) {
            return fallback.name();
        }
        return decision.effectiveMode() == null ? fallback.name() : decision.effectiveMode().name();
    }

    /**
     * 一次生成命令。
     *
     * @param orderId       工单
     * @param conversationId 对话（一次性分析为 null）
     * @param question      用户问题（可空 = 按工单背景分析）
     * @param docTypes      知识类型过滤
     * @param topK          检索条数
     * @param requestedMode 请求的路由模式（null = 配置默认）
     * @param historyBlock  历史对话文本块（可为空串）
     * @param stream        是否流式
     * @param onDelta       增量回调（stream=false 时可为 null）
     * @param principal     已认证主体
     */
    public record Command(Long orderId, Long conversationId, String question, List<Integer> docTypes,
                          Integer topK, RoutingMode requestedMode, String historyBlock,
                          boolean stream, Consumer<String> onDelta, AuthPrincipal principal) {
    }

    /**
     * 生成结果。
     *
     * @param vo         响应
     * @param requestId  请求标识（落 model_call_log）
     * @param answerJson 可持久化的结构化回答 JSON
     * @param persistable 是否应写成一条助手消息（GENERATION_FAILED 不写，避免把失败伪装成回答）
     */
    public record AssistantResult(AssistantAnalyzeVO vo, String requestId, String answerJson,
                                  boolean persistable) {
    }

    /** 生成阶段的内部状态。 */
    private record Generation(LlmProvider used, int attempts, boolean fallbackUsed, String fallbackReason,
                              ChatResult result, AssistantAnswer.Parsed parsed, ChatRequest request,
                              String failureCategory, String errorBrief, boolean streamAborted,
                              List<AttemptTrace> traces) {

        /** 模型是否产出了可解析的响应（用于区分"模型失败"与"结构失败"）。 */
        boolean modelProducedResponse() {
            return !streamAborted && (result != null && result.text() != null && !result.text().isBlank());
        }
    }

    /** 单次真实调用的审计快照（每次调用一行，含被重试/降级替换掉的调用）。 */
    private record AttemptTrace(boolean cloud, String provider, String model, String modelRevision, int attemptNo,
                                long elapsedMs, Integer promptTokens, Integer completionTokens,
                                CostEstimate cost, String failureCategory, String errorBrief,
                                boolean fallbackUsed, String fallbackReason) {

        static AttemptTrace of(LlmProvider provider, int attemptNo, long startedAtNanos, ChatResult result,
                               String failureCategory, String errorBrief, boolean fallbackUsed,
                               String fallbackReason, AssistantCostCalculator calculator) {
            return new AttemptTrace("CLOUD".equals(provider.providerKind()),
                    provider.providerId(), provider.modelId(),
                    result == null ? provider.modelRevision() : result.modelRevision(),
                    attemptNo, (System.nanoTime() - startedAtNanos) / 1_000_000,
                    result == null ? null : result.promptTokens(),
                    result == null ? null : result.completionTokens(),
                    result == null ? CostEstimate.localUsage()
                            : calculator.estimate(provider, null, result),
                    failureCategory, errorBrief, fallbackUsed, fallbackReason);
        }

        /** 预留阶段就被拒（没有发生任何 HTTP 出站）。 */
        static AttemptTrace rejected(LlmProvider provider, int attemptNo, long startedAtNanos,
                                     String failureCategory, String errorBrief, boolean fallbackUsed,
                                     String fallbackReason) {
            return new AttemptTrace("CLOUD".equals(provider.providerKind()),
                    provider.providerId(), provider.modelId(), provider.modelRevision(),
                    attemptNo, (System.nanoTime() - startedAtNanos) / 1_000_000, null, null,
                    CostEstimate.localUsage(), failureCategory, errorBrief, fallbackUsed, fallbackReason);
        }
    }

    /** 落库追踪（字段与 V13+V14+V15 列一一对应）。 */
    private record Trace(String requestId, Long orderId, Long conversationId, Long userId,
                         RouteDecision route, LlmProvider used, boolean modelCalled, int attempts,
                         boolean fallbackUsed, String fallbackReason, String finishReason,
                         int retrievalCandidates, int contextChunks, int contextChars, int citationCount,
                         int rejectedCitationCount, long startedAt, Integer promptTokens,
                         Integer completionTokens, CostEstimate cost, boolean streamed,
                         String resultCategory, String failureCategory, String errorBrief,
                         SanitizationResult sanitization) {
    }
}
