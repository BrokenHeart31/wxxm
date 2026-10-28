package com.wxxm.vo;

/** 刷新响应（api-spec 第 2.1 节 refresh 第 10 项）：只返回新令牌对，不返回 perms（由 /auth/me 取）。 */
public record TokenPairResponse(String accessToken, String refreshToken, long expiresIn) {
}
