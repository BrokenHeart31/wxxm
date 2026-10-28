package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 认证失败（用户不存在 / 口令错 / 停用 / 令牌失效）：HTTP 401，文案统一、不泄露用户是否存在。
 */
public class UnauthorizedException extends ApiException {

    public static final String GENERIC_MESSAGE = "用户名或密码错误";

    public UnauthorizedException() {
        this(GENERIC_MESSAGE);
    }

    public UnauthorizedException(String message) {
        super(ApiCode.UNAUTHORIZED, message);
    }
}
