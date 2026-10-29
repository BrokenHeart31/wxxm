package com.wxxm.vo;

import java.util.List;
import java.util.Map;

/**
 * `POST /api/orders/{id}/actions` 的成功响应（`endpoints-order.md §10 ⑩`）。
 *
 * <p>`version` = 本次更新后的 `repair_order.version`（同键回放时返回**首次**的版本号，`§10 ⑨`）。
 * `effects` 只在产生副作用时出现（`quoteVoided` / `releasedParts` / `reportDraftId` / `newOrderId` /
 * `inspectionFee`）；`inspectionFee` 仅供前端展示，**不是入参**。
 *
 * <p>用 `public` 字段而非 record：`effects` 为空时也要保持 JSON 键存在（前端拦截器按键读，不判 undefined）。
 */
public class OrderActionResponse {

    public long orderId;
    public int statusCode;
    public String statusLabel;
    public int version;
    public List<String> allowedActions;
    public Map<String, Object> effects;

    /** 供 Jackson 反序列化（幂等回放把 `response_body` 转回本类型时需要无参构造）。 */
    public OrderActionResponse() {
    }

    /**
     * 全量构造。
     *
     * @param orderId        工单 id
     * @param statusCode     新状态码
     * @param statusLabel    新状态字符串码
     * @param version        更新后版本
     * @param allowedActions 新状态允许的动作码
     * @param effects        副作用摘要（可为 null）
     */
    public OrderActionResponse(long orderId, int statusCode, String statusLabel, int version,
                               List<String> allowedActions, Map<String, Object> effects) {
        this.orderId = orderId;
        this.statusCode = statusCode;
        this.statusLabel = statusLabel;
        this.version = version;
        this.allowedActions = allowedActions;
        this.effects = effects;
    }
}
