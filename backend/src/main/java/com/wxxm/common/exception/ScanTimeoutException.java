package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 扫描超时 → **HTTP 503 + 4503 + `Retry-After: 1`**（`T-P316` / `ADR-0069`）。
 *
 * <p>超时是**唯一**明确标注"可原样重试"的扫描失败：请求本身没问题，
 * 只是这一次引擎没在时限内答复；退避一秒重发通常就能过。
 * 其它三种（恶意文件 / 不可用 / 协议异常）都不带 `Retry-After`。
 */
public class ScanTimeoutException extends AttachmentScanRejectionException {

    /** 机器可判别的原因值。 */
    public static final String REASON = "SCAN_TIMEOUT";

    public ScanTimeoutException() {
        super(ApiCode.SCAN_TIMEOUT, "安全扫描超时，附件未保存，请稍后重试", REASON, "TIMEOUT", true);
    }
}
