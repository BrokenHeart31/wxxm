package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 幂等键已用于不同请求体：HTTP 422 + 4202 + data.reason=IDEMPOTENCY_KEY_REUSED。
 *
 * <p>语义是"客户端缺陷、不应重试"（ADR-0044），因此用 422 而不是 409。
 */
public class KeyReusedException extends ApiException {

    public static final String REASON = "IDEMPOTENCY_KEY_REUSED";

    public KeyReusedException(String message) {
        super(ApiCode.DUPLICATE_OPERATION, message);
    }
}
