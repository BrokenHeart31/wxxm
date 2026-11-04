package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

/**
 * 检索依赖不可用（`4603` / `ADR-0070`）→ **HTTP 503**。
 *
 * <p>用于"embedding 服务连不上 / 超时"这一类**检索本身无法进行**的情况。
 * 与"没有搜到相关内容"严格区分：后者是 `200 + matched=false`，不是错误。
 */
public class KnowledgeIndexUnavailableException extends ApiException {

    public KnowledgeIndexUnavailableException(String message) {
        super(ApiCode.KNOWLEDGE_INDEX_FAILED, message);
    }
}
