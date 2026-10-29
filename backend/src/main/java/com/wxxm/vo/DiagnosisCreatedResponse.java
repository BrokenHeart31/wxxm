package com.wxxm.vo;

/**
 * 提交诊断的响应（`endpoints-order.md §6 ⑩`）。
 *
 * <p>`orderStatusCode` **不变**：诊断不改订单状态（`D-I5` / `07 §4.1` 写死"实质性变更不自动改状态"），
 * 把它放进响应就是为了向客户端证明这件事。
 *
 * @param revisionId            新版本 id
 * @param revisionNo            版本号
 * @param materialChange        是否实质变更（0/1）
 * @param quoteVoided           是否因实质变更作废了当前报价
 * @param orderStatusCode       订单状态码（不变）
 * @param currentQuoteVersionId 作废后为 null
 */
public record DiagnosisCreatedResponse(long revisionId,
                                       int revisionNo,
                                       int materialChange,
                                       boolean quoteVoided,
                                       int orderStatusCode,
                                       Long currentQuoteVersionId) {
}
