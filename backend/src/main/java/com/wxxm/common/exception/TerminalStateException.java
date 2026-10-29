package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 终态被写：`S70` / `S80` 收到任何 `action` → **真实 HTTP 400** + `code=4102`。
 *
 * <p>与 {@link IllegalTransitionException} 同样**直接继承** {@link ApiException}（理由见该类的类注释）。
 * 判定**先于权限**（`07 §3.3 A5`）：无权限者打终态单也得到 `400`/`4102` 而不是 `403`。
 *
 * <p>响应 `data`：{@code {currentStatus, currentStatusLabel, action, allowedActions=[], terminal=true}}。
 */
public class TerminalStateException extends ApiException {

    private final Object data;

    /**
     * @param currentStatus      当前状态码（必为 70 或 80）
     * @param currentStatusLabel 当前状态字符串码
     * @param action             被拒绝的动作码（可为 null）
     */
    public TerminalStateException(int currentStatus, String currentStatusLabel, String action) {
        super(ApiCode.TERMINAL_STATE,
                "订单已处于终态 " + currentStatus + "，不允许任何动作" + (action == null ? "" : "：" + action));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("currentStatus", currentStatus);
        payload.put("currentStatusLabel", currentStatusLabel);
        payload.put("action", action);
        payload.put("allowedActions", List.of());
        payload.put("terminal", true);
        this.data = Collections.unmodifiableMap(payload);
    }

    /** 响应体 `data`（不可变）。 */
    public Object getData() {
        return data;
    }
}
