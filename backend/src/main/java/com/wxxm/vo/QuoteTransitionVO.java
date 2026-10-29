package com.wxxm.vo;

/**
 * 发送 / 拒绝报价的响应（`endpoints-quote-part.md §3 ⑩` / `§4 ⑩`）。
 *
 * @param versionId      版本 id
 * @param status         版本状态字符串码
 * @param sentAt         发送时间（`send` 时非空）
 * @param quoteStatusCode 订单 `quote_status`（send → 2 / reject → 4）
 */
public record QuoteTransitionVO(long versionId,
                                String status,
                                String sentAt,
                                int quoteStatusCode) {
}
