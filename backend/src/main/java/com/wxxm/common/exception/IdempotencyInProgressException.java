package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 同键首次请求仍在处理中：HTTP 409 + 4202 + data.reason=IDEMPOTENCY_IN_PROGRESS
 * + Retry-After: 1（可退避重试，ADR-0044）。
 */
public class IdempotencyInProgressException extends ApiException {

    public static final String REASON = "IDEMPOTENCY_IN_PROGRESS";

    public IdempotencyInProgressException(String message) {
        super(ApiCode.DUPLICATE_OPERATION, message);
    }
}
