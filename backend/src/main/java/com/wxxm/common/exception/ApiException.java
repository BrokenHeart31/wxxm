package com.wxxm.common.exception;

/** 所有可判别异常的基类：携带契约业务码，由 GlobalExceptionHandler 单点翻译成 HTTP 响应。 */
public class ApiException extends RuntimeException {

    private final int code;

    public ApiException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int getCode() {
        return code;
    }
}
