package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 云端预算超限（`4704` / `ADR-0074`）→ **HTTP 200 + code**（业务规则拒绝，不是服务故障）。
 *
 * <p>两种处置必须区分：
 * <ul>
 *   <li>`CLOUD_ONLY`：明确拒绝生成（不偷偷换成本地模型，否则用户以为走的是云端）；</li>
 *   <li>`AUTO`：回退本地并记 `fallback_reason=CLOUD_BUDGET`（成本策略优先于体验）。</li>
 * </ul>
 */
public class AssistantBudgetExceededException extends ApiException {

    private final String budgetReason;

    public AssistantBudgetExceededException(String message, String budgetReason) {
        super(ApiCode.ASSISTANT_BUDGET_EXCEEDED, message);
        this.budgetReason = budgetReason;
    }

    /** 预算原因闭集（BUDGET_ZERO / DAILY_BUDGET_EXCEEDED / MONTHLY_BUDGET_EXCEEDED / BUDGET_UNAVAILABLE）。 */
    public String getBudgetReason() {
        return budgetReason;
    }
}
