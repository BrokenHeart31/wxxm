package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/** 协议 / 参数错误（含契约禁止字段、JSR-303 失败、未知字段）：HTTP 400 + 400。 */
public class BadRequestException extends ApiException {

    public BadRequestException(String message) {
        super(ApiCode.BAD_REQUEST, message);
    }
}
