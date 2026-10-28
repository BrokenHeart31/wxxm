package com.wxxm.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 刷新请求（api-spec 第 2.1 节 refresh 第 4 项）：只认 refreshToken。
 * 禁止 username —— 身份只从令牌取。
 */
public class RefreshTokenRequest {

    @NotBlank(message = "refreshToken 不能为空")
    private String refreshToken;

    public String getRefreshToken() {
        return refreshToken;
    }

    public void setRefreshToken(String refreshToken) {
        this.refreshToken = refreshToken;
    }
}
