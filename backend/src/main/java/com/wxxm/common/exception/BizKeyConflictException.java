package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 业务唯一键已用于**不同参数**的写入：HTTP 422 + `4202` + `data.reason=BIZ_KEY_CONFLICT`。
 *
 * <p>与 {@link KeyReusedException} 的区别：那个是 **HTTP 幂等键**（`Idempotency-Key`）被复用到不同请求体；
 * 这个是**数据库业务键**（如 `part_stock_txn.biz_key = orderId:partId:TYPE:requestId`）被复用到不同数量/原因。
 * 两者的 HTTP 状态与 `code` 相同（`422` / `4202`），靠 `data.reason` 区分（`api-spec §3.2`）。
 *
 * <p>**不可重试**：同参数重放是幂等成功（服务层直接跳过），同键不同参数说明客户端把同一个
 * `requestId` 用在了两次不同的业务写入上，重试只会继续失败。
 */
public class BizKeyConflictException extends ApiException {

    public static final String REASON = "BIZ_KEY_CONFLICT";

    public BizKeyConflictException(String message) {
        super(ApiCode.DUPLICATE_OPERATION, message);
    }
}
