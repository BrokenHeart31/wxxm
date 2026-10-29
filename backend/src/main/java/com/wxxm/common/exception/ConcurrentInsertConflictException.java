package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

import java.util.Map;

/**
 * 并发插入撞业务唯一键：**HTTP 409** + `4202` + `data.reason="CONCURRENT_INSERT_CONFLICT"`。
 *
 * <p>契约出处（`api-spec §3.1` 的 `data.reason` 表、`endpoints-order §6 ⑨`、`endpoints-quote-part §1 ⑨`）：
 * `uk_dr_order_rev`（诊断版本号）/ `uk_qv_active` / `uk_qv_order_ver` 冲突 → 服务端**重试 1 次**，
 * 仍冲突才返回本异常。语义是"**可重试**"（先重读再决定），因此是 `409` 而不是 `422`。
 *
 * <p>刻意不复用 {@link BusinessException}（200）也不复用 {@link ConflictException}（那是 `4106` 版本过期）：
 * 三者是三种不同的前端处置方式（退避重试 / 刷新版本 / 重读后重试）。
 */
public class ConcurrentInsertConflictException extends ApiException {

    /** `data.reason` 枚举值（机器可判别，前端按它分支，不解析 msg）。 */
    public static final String REASON = "CONCURRENT_INSERT_CONFLICT";

    private final Object data = Map.of("reason", REASON);

    public ConcurrentInsertConflictException(String message) {
        super(ApiCode.DUPLICATE_OPERATION, message);
    }

    /** 响应体 `data`（固定 `{"reason":"CONCURRENT_INSERT_CONFLICT"}`）。 */
    public Object getData() {
        return data;
    }
}
