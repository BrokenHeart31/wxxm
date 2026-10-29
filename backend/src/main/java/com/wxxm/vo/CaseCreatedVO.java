package com.wxxm.vo;

import java.math.BigDecimal;

/**
 * `POST /api/after-sales-cases` 的成功响应（契约 §6 ⑩）。
 *
 * @param caseId       新建事件 id
 * @param caseNo       事件号
 * @param orderId      原单 id
 * @param type         类型字符串码
 * @param typeLabel    类型中文名
 * @param status       状态字符串码（恒 `OPEN`）
 * @param statusLabel  状态中文名
 * @param refundAmount 退款金额（2 位小数字符串；非退款为 null）
 * @param openedAt     开启时间
 */
public record CaseCreatedVO(Long caseId,
                            String caseNo,
                            Long orderId,
                            String type,
                            String typeLabel,
                            String status,
                            String statusLabel,
                            String refundAmount,
                            String openedAt) {

    /** 金额 → 2 位小数字符串（口径同 {@link CaseView#amount}）。 */
    public static String amount(BigDecimal value) {
        return CaseView.amount(value);
    }
}
