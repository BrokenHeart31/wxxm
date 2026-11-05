package com.wxxm.vo;

import java.util.List;

/**
 * 智能维修助手分析响应（`T-P504` 生成侧 / 契约 `v2.8` / 设计 35 §5）。
 *
 * <p>四个"诚实字段"：
 * <ul>
 *   <li>{@code answerType}：后端确定性判定（不信模型自评），闭集五值；</li>
 *   <li>{@code needsTechnicianReview}：**后端常量恒 true**——模型建议必须由技师审阅，
 *       不接受模型输出值（`AGENTS §7.3`）；</li>
 *   <li>{@code disclaimer}：后端权威下发，前端漏渲染也有兜底（沿用 `T-P405` 口径）；</li>
 *   <li>{@code unverified}（每条建议）：refs 全被剔除 → 该条无有效来源支撑，必须明示。</li>
 * </ul>
 *
 * @param orderId               工单 id
 * @param question              实际用于分析的问题（已脱敏、超长已截断）
 * @param answerType            ANSWERED / PARTIALLY_ANSWERED / INSUFFICIENT_EVIDENCE /
 *                              NO_RELEVANT_KNOWLEDGE / GENERATION_FAILED
 * @param answerTypeLabel       中文标签
 * @param summary               故障分析摘要（NO_RELEVANT_KNOWLEDGE / GENERATION_FAILED 为 null）
 * @param possibleCauses        可能原因
 * @param inspectionSteps       检查步骤
 * @param repairSuggestions     维修建议
 * @param warnings              安全提示
 * @param missingInformation    缺失信息 / 建议人工补充检查项
 * @param notes                 补充说明（资料冲突提示等）
 * @param confidence            模型置信度（low/medium/high）
 * @param needsTechnicianReview 恒 true（后端常量）
 * @param disclaimer            后端权威免责声明
 * @param genericOnly           本次只命中通用资料（该型号无专属手册）
 * @param context               工单上下文回显（脱敏后）
 * @param citations             引用卡（全部由后端从检索命中构造）
 * @param generation            生成追踪（与 `model_call_log` 同口径；不含 prompt 与 PII）
 * @param failureCategory       失败类别（非 GENERATION_FAILED 为 null）
 * @param errorBrief            失败摘要（截断 300 字）
 */
public record AssistantAnalyzeVO(Long orderId, String question, String answerType, String answerTypeLabel,
                                 String summary, List<ItemVO> possibleCauses, List<ItemVO> inspectionSteps,
                                 List<ItemVO> repairSuggestions, List<ItemVO> warnings,
                                 List<String> missingInformation, String notes, String confidence,
                                 boolean needsTechnicianReview, String disclaimer, boolean genericOnly,
                                 ContextView context, List<CitationVO> citations, GenerationView generation,
                                 String failureCategory, String errorBrief) {

    /** 后端权威声明。 */
    public static final String DISCLAIMER =
            "以下内容由生成式模型（本地模型或经管理员授权的云端模型）结合知识库检索产生，属于维修参考建议，"
                    + "不构成保修判定、报价或质检结论；引用仅证明知识来源真实，不代表结论正确；"
                    + "最终以维修工程师现场判断与系统规则为准。";

    /** 单条建议。{@code unverified=true} 表示模型给的引用全部无效，该条无来源支撑。 */
    public record ItemVO(String text, List<String> refs, boolean unverified) {
    }

    /** 工单上下文回显（与工单检索面板同结构，已脱敏）。 */
    public record ContextView(String brand, String deviceModel, String deviceLabel, String faultType,
                              String faultDescription, String diagnosis) {
    }

    /** 引用卡：后端从检索命中构造，模型无权提供这些字段。 */
    public record CitationVO(String label, Long chunkId, Long documentId, String title, String docVersion,
                             String docTypeLabel, String sectionPath, Integer pageNo, String content,
                             double similarity, String scopeMatch, String source) {
    }

    /** 生成追踪（与 `model_call_log` 一行同口径）。 */
    public record GenerationView(String requestId, String provider, String model, String modelRevision,
                                 boolean modelCalled, long elapsedMs, Integer promptTokens,
                                 Integer completionTokens, int contextChunks, int contextChars,
                                 int candidates, int citationCount, int rejectedCitationCount,
                                 String answerType, String failureCategory,
                                 String requestedMode, String routingMode, boolean fallbackUsed,
                                 String fallbackReason, boolean cloudAuthorized, int providerAttempts,
                                 String finishReason, Long estimatedCostMicros, String costCurrency,
                                 String priceVersion, boolean usageEstimated, boolean streamed) {
    }
}
