package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 扫描结论不可信 → **HTTP 503 + 4504**（`T-P316` / `ADR-0069`）。
 *
 * <p>覆盖：空响应、缺少 NUL 终止符、响应无法解析、检出却没有签名名、扫描中途连接断开。
 * 这些情况**看起来像失败**，但只要有人写一句 `catch (Exception e) { return CLEAN; }`
 * 就会变成"未扫描文件正常入库"。本类存在的目的，是让那条路在类型层面就走不通：
 * 它只会被映射成拒绝。
 *
 * <p>不可重试的语义是"重试也不会好"——需要运维看日志修配置/换引擎；
 * 但客户端重复提交同一文件也不会产生副作用（数据库无行、存储无对象）。
 */
public class ScanProtocolException extends AttachmentScanRejectionException {

    /** 机器可判别的原因值。 */
    public static final String REASON = "SCAN_PROTOCOL_ERROR";

    public ScanProtocolException() {
        super(ApiCode.SCAN_PROTOCOL_ERROR, "安全扫描未返回可信结论，附件未保存", REASON, "ERROR", false);
    }
}
