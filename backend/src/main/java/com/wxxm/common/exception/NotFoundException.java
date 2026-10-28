package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/** 资源不存在：HTTP 404，返回 JSON 而不是 HTML（api-spec 第 3.1 节）。 */
public class NotFoundException extends ApiException {

    public NotFoundException(String message) {
        super(ApiCode.NOT_FOUND, message);
    }
}
