package com.wxxm.common;

/**
 * 统一响应体：code / msg / data 三段（api-spec 第 1 节）。
 *
 * <p>code = 0 表示成功；安全层失败用真实 HTTP 401/403，不用 200 + code 冒充（AGENTS 6.2）。
 * 业务规则拒绝是 HTTP 200 + code != 0（ADR-0044）。
 */
public record R<T>(int code, String msg, T data) {

    public static <T> R<T> ok(T data) {
        return new R<>(ApiCode.OK, "success", data);
    }

    public static R<Void> ok() {
        return new R<>(ApiCode.OK, "success", null);
    }

    public static <T> R<T> error(int code, String msg, T data) {
        return new R<>(code, msg, data);
    }
}
