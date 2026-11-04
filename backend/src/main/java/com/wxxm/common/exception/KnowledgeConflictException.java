package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 知识库状态冲突（`ADR-0070`）→ **HTTP 409**。
 *
 * <p>两种触发：同内容 + 同版本重复导入（`4601`，附已存在文档 id）；
 * 对已停用/未索引文档执行不适用操作（`4604`）。
 * 409 而不是 400：请求本身合法，是**当前资源状态**不允许，客户端改参数也没用。
 */
public class KnowledgeConflictException extends ApiException {

    private final Object data;

    private KnowledgeConflictException(int code, String message, Object data) {
        super(code, message);
        this.data = data;
    }

    /** 重复文档（返回已存在 id，便于前端跳转）。 */
    public static KnowledgeConflictException duplicate(long existingId) {
        return new KnowledgeConflictException(ApiCode.KNOWLEDGE_DUPLICATE,
                "同一文件与版本已存在（文档 id=" + existingId + "），未重复导入",
                java.util.Map.of("existingDocumentId", existingId));
    }

    /** 状态冲突（如对已停用文档重建索引）。 */
    public static KnowledgeConflictException state(String message) {
        return new KnowledgeConflictException(ApiCode.KNOWLEDGE_STATE_CONFLICT, message, null);
    }

    public Object getData() {
        return data;
    }
}
