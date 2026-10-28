package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 业务规则拒绝：HTTP 200 + code != 0（ADR-0044 两层语义）。
 *
 * <p>用于终态、非法边、前置不满足、库存不足等"请求合法但业务不同意"的场景。
 */
public class BusinessException extends ApiException {

    private final Object data;

    public BusinessException(int code, String message) {
        this(code, message, null);
    }

    public BusinessException(int code, String message, Object data) {
        super(code, message);
        this.data = data;
    }

    /** 业务失败时返回的 data（可为 null；机器可判别字段放这里，如 reason）。 */
    public Object getData() {
        return data;
    }

    public static BusinessException of(int code, String message) {
        return new BusinessException(code, message);
    }

    public static BusinessException illegalTransition(String message) {
        return new BusinessException(ApiCode.ILLEGAL_TRANSITION, message);
    }
}
