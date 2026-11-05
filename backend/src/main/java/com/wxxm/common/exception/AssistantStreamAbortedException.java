package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 流式生成被中断（`4706` / `ADR-0075`）→ **HTTP 503**。
 *
 * <p>与"模型失败"区分：中断时模型可能已经产出了一部分，但**没有完整、未校验的输出**，
 * 因此不能记成完成，也不该伪装成普通超时。落库为 `failure_category=STREAM_ABORTED`。
 */
public class AssistantStreamAbortedException extends ApiException {

    public AssistantStreamAbortedException(String message) {
        super(ApiCode.ASSISTANT_STREAM_ABORTED, message);
    }
}
