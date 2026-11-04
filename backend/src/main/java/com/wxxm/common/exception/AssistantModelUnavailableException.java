package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 生成模型服务不可用（`4701` / `ADR-0073`）→ **HTTP 503**。
 *
 * <p>覆盖：连不上 / 5xx / 模型未安装（`ModelNotFound`）。与"没有相关资料"严格区分——
 * 后者是 `200 + answerType=NO_RELEVANT_KNOWLEDGE`，不是错误。
 * **绝不把生成失败伪装成成功回答**。
 */
public class AssistantModelUnavailableException extends ApiException {

    public AssistantModelUnavailableException(String message) {
        super(ApiCode.ASSISTANT_MODEL_UNAVAILABLE, message);
    }
}
