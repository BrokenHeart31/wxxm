package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 非法状态迁移：`(action, 当前 status)` 不构成任何合法边 → **真实 HTTP 400** + `code=4101`。
 *
 * <p>刻意**直接继承** {@link ApiException} 而不是 {@link BusinessException}：
 * `BusinessException` 被 `GlobalExceptionHandler` 统一翻成 HTTP 200（`ADR-0044` 的业务拒绝语义），
 * 而 `ADR-0052` 已把 `/actions` 上的非法迁移划分为真实 400。若继承 `BusinessException`，
 * 本类会先被 200 的 handler 命中，400 语义静默失效。
 *
 * <p>响应 `data`（`api-spec §3.1` 信封）：
 * {@code {currentStatus, currentStatusLabel, action, allowedActions[], terminal=false}}。
 *
 * <p>**抛出点唯一**：`com.wxxm.service.order.OrderActionService`（经 `OrderStateMachine.resolve`）。
 */
public class IllegalTransitionException extends ApiException {

    private final Object data;

    /**
     * @param currentStatus      当前状态码（10/20/…/80）
     * @param currentStatusLabel 当前状态字符串码（如 `RECEIVED`）
     * @param action             被拒绝的动作码
     * @param allowedActions     当前状态允许的动作码（只允许 13 码闭集，终态为空列表）
     */
    public IllegalTransitionException(int currentStatus, String currentStatusLabel, String action,
                                      List<String> allowedActions) {
        super(ApiCode.ILLEGAL_TRANSITION,
                "当前状态 " + currentStatus + " 不允许动作 " + action);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("currentStatus", currentStatus);
        payload.put("currentStatusLabel", currentStatusLabel);
        payload.put("action", action);
        payload.put("allowedActions", allowedActions == null ? List.of() : List.copyOf(allowedActions));
        payload.put("terminal", false);
        this.data = Collections.unmodifiableMap(payload);
    }

    /** 响应体 `data`（不可变），供 `GlobalExceptionHandler` 原样透出。 */
    public Object getData() {
        return data;
    }
}
