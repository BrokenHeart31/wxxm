package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 检出恶意内容 → **HTTP 422 + 4501**（`T-P316` / `ADR-0069`）。
 *
 * <p>不写"请删除后重试"这类含糊提示：对用户唯一有意义的动作是"换一个文件"。
 * 响应体**不回传签名名**（`threatName` 只进服务端日志）——签名名会暴露引擎版本与检测能力，
 * 对攻击者是有用的情报，对用户没有价值。
 */
public class AttachmentInfectedException extends AttachmentScanRejectionException {

    /** 机器可判别的原因值。 */
    public static final String REASON = "ATTACHMENT_INFECTED";

    private final String threatName;

    /**
     * @param threatName 引擎报出的签名名（**仅日志**，不出网）
     */
    public AttachmentInfectedException(String threatName) {
        super(ApiCode.ATTACHMENT_INFECTED, "文件未通过安全扫描，已拒绝上传", REASON, "INFECTED", false);
        this.threatName = threatName;
    }

    /** 签名名（仅用于服务端日志与审计）。 */
    public String getThreatName() {
        return threatName;
    }
}
