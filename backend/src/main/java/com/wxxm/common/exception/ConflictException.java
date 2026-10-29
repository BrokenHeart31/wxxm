package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

import java.util.Map;

/**
 * 并发冲突（`expectedVersion` 不匹配 / 条件更新影响 0 行）：**HTTP 409 + `4106`**。
 *
 * <p>响应 `data` 必须带 `currentVersion`（`api-spec §3.2` 示例 B / `endpoints-order §5 ⑪`），
 * 前端据此刷新详情后让人工再操作——**不要把 4106 当 400 或 500**（`ADR-0052`：并发不属迁移）。
 */
public class ConflictException extends ApiException {

    private final Object data;

    public ConflictException(String message) {
        this(message, null);
    }

    public ConflictException(String message, Object data) {
        super(ApiCode.VERSION_CONFLICT, message);
        this.data = data;
    }

    /** 响应体 `data`（可为 null）。 */
    public Object getData() {
        return data;
    }

    /**
     * 版本过期（`4106`）的标准构造：带上库内**真实**当前版本，供前端刷新。
     *
     * @param currentVersion 库内当前 `repair_order.version`
     * @return 异常
     */
    public static ConflictException staleVersion(int currentVersion) {
        return new ConflictException("订单已被其他操作修改，请刷新后重试",
                Map.of("currentVersion", currentVersion));
    }
}
