package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 生成模型超时（`4702` / `ADR-0073`）→ **HTTP 503 + `Retry-After: 1`**。
 *
 * <p>CPU 上本地生成 30~90s 是常态；超时是"这一次没来得及"，原样重发通常能过——
 * 与扫描超时（`4503`）同型，是本项目里第二个带 `Retry-After` 的错误。
 */
public class AssistantModelTimeoutException extends ApiException {

    public AssistantModelTimeoutException(String message) {
        super(ApiCode.ASSISTANT_MODEL_TIMEOUT, message);
    }
}
