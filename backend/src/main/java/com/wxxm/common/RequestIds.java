package com.wxxm.common;

import com.wxxm.common.exception.BadRequestException;

import java.util.regex.Pattern;

/**
 * `requestId` 口径（`api-spec §1`）：所有"必幂等"的写端点必填，长度 **8~32**，字符集 `[A-Za-z0-9_-]`。
 *
 * <p>与 `Idempotency-Key`（8~64）**是两个东西，不得互替**：`requestId` 标识"这一次业务请求"
 * （进 DB、可审计、可作 `part_stock_txn.biz_key` 第 4 段），`Idempotency-Key` 只做 HTTP 层去重。
 */
public final class RequestIds {

    private static final Pattern PATTERN = Pattern.compile("^[A-Za-z0-9_-]{8,32}$");

    private RequestIds() {
    }

    /**
     * 校验 `requestId`。
     *
     * @param requestId 请求体里的 `requestId`
     * @return 原值（已 trim）
     * @throws BadRequestException 缺失 / 长度或字符集不合规
     */
    public static String require(String requestId) {
        if (requestId == null || requestId.isBlank()) {
            throw new BadRequestException("requestId 必填");
        }
        String trimmed = requestId.trim();
        if (!PATTERN.matcher(trimmed).matches()) {
            throw new BadRequestException("requestId 必须为 8~32 位，且只含 [A-Za-z0-9_-]");
        }
        return trimmed;
    }
}
