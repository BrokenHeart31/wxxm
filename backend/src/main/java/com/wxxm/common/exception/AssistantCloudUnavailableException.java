package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 云端助手不可用 / 未授权（`4703` / `ADR-0074`）→ **HTTP 503**。
 *
 * <p>覆盖六种"不该发出去却差点发出去"的情形：云端未配置、管理员未授权、
 * 数据未通过脱敏、工单权限不成立、模型不在允许列表、预算策略拒绝（CLOUD_ONLY 下）。
 *
 * <p>为什么是 503 而不是 403：这不是"你没有这个权限"，而是"当前部署没有可用的云端通道"，
 * 客户端重试或换人操作都不该成功；为什么不回落本地：CLOUD_ONLY 的语义就是
 * "**不要**把数据发给第三方以外的路径"，静默回落会让用户以为走的是云端。
 */
public class AssistantCloudUnavailableException extends ApiException {

    public AssistantCloudUnavailableException(String message) {
        super(ApiCode.ASSISTANT_CLOUD_UNAVAILABLE, message);
    }
}
