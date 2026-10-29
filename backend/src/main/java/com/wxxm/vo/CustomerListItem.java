package com.wxxm.vo;

/**
 * `GET /api/customers` 的列表项（`endpoints-quote-part.md §10 ⑩`）。
 *
 * <p>`phoneMasked` 是**唯一**可出网的手机号形态（`138****8000`）；明文字段不得出现在任何 VO 里。
 *
 * @param customerId  客户 id
 * @param name        姓名 / 企业名
 * @param phoneMasked 脱敏手机号
 * @param type        1 个人 / 2 企业
 * @param createdAt   创建时间（`yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`）
 */
public record CustomerListItem(long customerId, String name, String phoneMasked, Integer type, String createdAt) {
}
