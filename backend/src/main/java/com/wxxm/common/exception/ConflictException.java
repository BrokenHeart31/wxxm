package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/** 并发冲突（expectedVersion 不匹配 / 条件更新影响 0 行）：HTTP 409 + 4106。 */
public class ConflictException extends ApiException {

    public ConflictException(String message) {
        super(ApiCode.VERSION_CONFLICT, message);
    }
}
