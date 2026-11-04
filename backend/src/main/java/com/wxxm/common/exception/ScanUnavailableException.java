package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 扫描服务不可用 → **HTTP 503 + 4502**（`T-P316` / `ADR-0069`）。
 *
 * <p>包含三种现实情形：clamd 未启动、socket/端口连不上、病毒库未加载。
 * 对客户端一律同一句话——**不回传**是哪种，因为那属于内部拓扑信息。
 *
 * <p>与 {@link ScanTimeoutException} 的区别只在"是否值得原样重试"，两者都是 503。
 */
public class ScanUnavailableException extends AttachmentScanRejectionException {

    /** 机器可判别的原因值。 */
    public static final String REASON = "SCAN_UNAVAILABLE";

    public ScanUnavailableException() {
        super(ApiCode.SCAN_UNAVAILABLE, "安全扫描服务暂不可用，附件未保存，请稍后重试",
                REASON, "UNAVAILABLE", true);
    }
}
