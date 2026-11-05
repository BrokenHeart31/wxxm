package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 助手请求频率超限（`4705` / `ADR-0074`）→ **HTTP 429 + `Retry-After`**。
 *
 * <p>与 503 的区别：服务是好的，是你发得太快；按 `Retry-After` 等待后重发应当成功。
 * 这是项目里第三个使用 `Retry-After` 的错误（前两个：扫描超时 4503、生成超时 4702）。
 */
public class AssistantRateLimitedException extends ApiException {

    private final long retryAfterSeconds;

    public AssistantRateLimitedException(String message, long retryAfterSeconds) {
        super(ApiCode.ASSISTANT_RATE_LIMITED, message);
        this.retryAfterSeconds = Math.max(1L, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
