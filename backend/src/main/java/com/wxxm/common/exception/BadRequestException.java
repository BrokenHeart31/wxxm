package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/** 协议 / 参数错误（含契约禁止字段、JSR-303 失败、未知字段）：HTTP 400 + 400。 */
public class BadRequestException extends ApiException {

    /** 可选的响应 `data`（如 `{"reason":"CUSTOMER_CONFLICT"}`）；null 表示不带 data。 */
    private final Object data;

    public BadRequestException(String message) {
        this(message, null);
    }

    public BadRequestException(String message, Object data) {
        super(ApiCode.BAD_REQUEST, message);
        this.data = data;
    }

    /** 响应体 `data`（可为 null）。 */
    public Object getData() {
        return data;
    }
}
