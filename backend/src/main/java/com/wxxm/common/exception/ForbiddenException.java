package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 已认证但无权限 / 数据范围越权：**真实 HTTP 403** + body.code=403（api-spec §3.1、ADR-0044 ③）。
 *
 * <p>刻意**不继承** {@link BusinessException}：业务拒绝是 HTTP 200 + code≠0，而越权必须是 4xx
 * （`AGENTS 6.2`）。若继承 BusinessException，本类会先被 200 的 handler 命中，越权会伪装成"成功"。
 */
public class ForbiddenException extends ApiException {

    public ForbiddenException(String message) {
        super(ApiCode.FORBIDDEN, message);
    }
}
