package com.wxxm.vo;

/**
 * `GET /api/orders` 的列表项（`endpoints-order.md §2 ⑩`）。
 *
 * <p>`customerPhoneMasked` 是**唯一**可出网的手机号形态；本 record 里没有任何明文字段。
 *
 * @param orderId              工单 id
 * @param orderNo              业务单号
 * @param statusCode           状态落库码
 * @param statusLabel          状态字符串码
 * @param customerName         客户姓名
 * @param customerPhoneMasked  脱敏手机号（`138****8000`）
 * @param deviceBrand          品牌
 * @param deviceModel          型号
 * @param deviceSn             序列号
 * @param branchId             网点
 * @param createdAt            创建时间（`yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`）
 * @param deliveredAt          交付时间（可空）
 * @param warrantyStatus       保修状态码（0~3）
 */
public record OrderListItem(long orderId,
                            String orderNo,
                            int statusCode,
                            String statusLabel,
                            String customerName,
                            String customerPhoneMasked,
                            String deviceBrand,
                            String deviceModel,
                            String deviceSn,
                            Long branchId,
                            String createdAt,
                            String deliveredAt,
                            Integer warrantyStatus) {
}
