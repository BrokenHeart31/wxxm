package com.wxxm.vo;

import java.math.BigDecimal;

/**
 * 售后事件列表/详情的**出网**形态（契约 `docs/api/endpoints-qc-report.md §8 ⑩`，字段名逐字对照）。
 *
 * @param caseId       事件 id
 * @param caseNo       事件号（`SH{yyyyMMdd}{6位}`）
 * @param orderId      原单 id（**只读**：本事件的任何动作都不改原单，`A-I1`）
 * @param type         类型字符串码：`REWORK`/`REFUND`/`COMPLAINT`/`DISPUTE`
 * @param typeLabel    类型中文名
 * @param status       状态字符串码：`OPEN`/`PROCESSING`/`WAIT_CUSTOMER`/`CLOSED`/`REJECTED`
 * @param statusLabel  状态中文名
 * @param reason       开启原因
 * @param refundAmount 退款金额（2 位小数字符串；非退款事件为 null）
 * @param openedAt     开启时间（ISO-8601 带毫秒与 `+08:00`）
 * @param closedAt     关闭时间（未关闭为 null）
 * @param newOrderId   返修派生出的新单 id（未派生为 null）
 * @param isActive     是否活跃（`status IN (1,2,3)`，来自生成列 `active_case`）
 */
public record CaseView(Long caseId,
                       String caseNo,
                       Long orderId,
                       String type,
                       String typeLabel,
                       String status,
                       String statusLabel,
                       String reason,
                       String refundAmount,
                       String openedAt,
                       String closedAt,
                       Long newOrderId,
                       boolean isActive,
                       Long approvedRefundId,
                       String refundApprovalDecision,
                       boolean canDecideRefund) {

    /**
     * 金额 → 2 位小数字符串（与 `PartItem.refPrice` 同口径，不用 `double`）。
     *
     * @param value 金额（可空）
     * @return 2 位小数串；null 返回 null
     */
    public static String amount(BigDecimal value) {
        return value == null ? null : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
