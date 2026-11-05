package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `model_call_log` 映射（`V13__assistant_model_call_log.sql` / `T-P503`）。
 *
 * <p>一行 = 一次助手请求（含**未调用模型**的拒答行，`modelCalled=0`）。
 * 只追加：没有任何更新语义，`failureCategory` 定格在发生时。
 *
 * <p><b>表里没有的东西</b>：prompt 正文、客户姓名/手机号/序列号、知识片段原文——
 * 它们都在 prompt 里，落库等于把隐私与知识库复制进日志（`ADR-0073` §6 明令禁止）。
 */
public class ModelCallLog {

    public Long id;
    public String requestId;
    public Long orderId;
    /** 发起人 `sys_user.id`（审计主体标识；不是发往模型的内容）。 */
    public Long userId;
    /** `ollama` / `fake`。 */
    public String provider;
    /** 模型 tag（如 `qwen3:4b-instruct`）。 */
    public String model;
    /** 模型构建标识（digest；null = 版本未知，如实呈现）。 */
    public String modelRevision;
    /** 调用用途闭集：当前只有 `ORDER_ASSIST`。 */
    public String purpose;
    /** 1 = 真实调用了模型；0 = 第一层拒答（无命中），没有发生模型调用。 */
    public Integer modelCalled;
    /** 本次检索候选片段数。 */
    public Integer retrievalCandidates;
    /** 实际进入上下文的片段数。 */
    public Integer contextChunks;
    /** 上下文总字符数（token ≈ chars/1.5）。 */
    public Integer contextChars;
    /** 有效引用数（通过候选集校验）。 */
    public Integer citationCount;
    /** 被剔除的引用数（伪造标签 / 失效）。 */
    public Integer rejectedCitationCount;
    /** 本次请求总耗时（含检索，毫秒）。 */
    public Long elapsedMs;
    /** 输入 token（provider 不报告为 null，不估算冒充）。 */
    public Integer promptTokens;
    /** 输出 token（同上）。 */
    public Integer completionTokens;
    /** 回答类型：`ANSWERED / PARTIALLY_ANSWERED / INSUFFICIENT_EVIDENCE / NO_RELEVANT_KNOWLEDGE / GENERATION_FAILED`。 */
    public String resultCategory;
    /** 失败类别：`MODEL_OFFLINE / MODEL_TIMEOUT / MODEL_NOT_FOUND / BAD_RESPONSE / STRUCTURE_INVALID`。 */
    public String failureCategory;
    /** 失败摘要（脱敏截断 300 字）。 */
    public String errorBrief;
    public LocalDateTime createdAt;

    // ---- P5 二轮（V14）：路由审计与成本 ----

    /** 关联对话（一次性分析为 null）。 */
    public Long conversationId;
    /** 用户请求的路由模式（LOCAL_ONLY / CLOUD_ONLY / AUTO）。 */
    public String requestedMode;
    /** 最终生效的路由模式。 */
    public String routingMode;
    /** 是否发生降级（1=是）。 */
    public Integer fallbackUsed;
    /** 降级原因类别（LOCAL_MODEL_TIMEOUT / LOCAL_MODEL_OFFLINE / ...）。 */
    public String fallbackReason;
    /** 本次是否经管理员授权访问云端（1=是）。 */
    public Integer cloudAuthorized;
    /** 实际 Provider 调用次数（含失败重试/降级）。 */
    public Integer providerAttempts;
    /** 模型结束原因（stop/length/content_filter/...）。 */
    public String finishReason;
    /** token/成本是否估算（1=估算，不是账单数字）。 */
    public Integer usageEstimated;
    /** 估算成本（货币 1e-6 单位；本地模型为 null）。 */
    public Long estimatedCostMicros;
    /** 成本币种。 */
    public String costCurrency;
    /** 价格配置版本（复算依据）。 */
    public String priceVersion;
    /** 是否流式返回（1=是）。 */
    public Integer streamed;

    // ---- P5 四轮（V15）：脱敏审计 + 多次尝试审计 ----

    /** 本次业务请求内的第几次真实调用（1..n；单次调用恒为 1）。 */
    public Integer attemptNo;
    /** 父请求标识（同一次业务请求的多次尝试共享）。 */
    public String parentRequestId;
    /** 出站脱敏策略版本（如 `pii-v1`）。 */
    public String piiStrategy;
    /** 出站脱敏命中类别（只记类别，不记值）。 */
    public String piiCategories;
    /** 出站文本是否通过脱敏判定（1=是；本地调用为 null）。 */
    public Integer cloudSafe;
}
