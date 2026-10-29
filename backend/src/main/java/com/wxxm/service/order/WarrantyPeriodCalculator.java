package com.wxxm.service.order;

import java.time.LocalDate;

/**
 * 维修后质保期计算（`T-P206`；`docs/api/endpoints-order.md §10` 第 6 行 `DELIVER`）。
 *
 * <p><b>⚠️ 这是首版假设，必须写明白：</b>
 * <ul>
 *   <li>全库**没有任何质保政策表**（`V1`~`V9` 无 `warranty_policy`），因此"维修后保多久"无表可查。
 *       首版用**服务端常量** {@link #REPAIR_WARRANTY_MONTHS} = **3 个月**；</li>
 *   <li>**客户端任何入口都不得提供质保月数**（`DELIVER` 的 `payload` 白名单里没有它，
 *       传了就是 `400`）——否则等于让调用方自己决定保修责任期限；</li>
 *   <li>将来接质保政策表时，**只改这一个类**：把常量换成"按 `nff` / 配件类型 / 网点政策查表"，
 *       调用方（`OrderActionService#deliver`）签名不变。</li>
 * </ul>
 *
 * <p>与 `device.warranty_months`（**购机**原厂保修）是两个不同的东西，不要混用：
 * 本类是**本次维修**的质保承诺，落 `repair_order.warranty_months` / `warranty_end_at`；
 * `device.warranty_months` 只参与"是否在保"的判定（`WarrantyEngine`）。
 */
public final class WarrantyPeriodCalculator {

    /**
     * 维修后质保月数（**首版假设：3 个月**，无政策表；见类注释）。
     */
    public static final int REPAIR_WARRANTY_MONTHS = 3;

    private WarrantyPeriodCalculator() {
    }

    /**
     * 质保到期日 = 交付日 + {@link #REPAIR_WARRANTY_MONTHS} 个月。
     *
     * <p>月末边界由 `java.time` 自然处理：`2026-01-31 + 3 月 = 2026-04-30`（不是 05-01）。
     *
     * @param deliveredOn 交付日（`delivered_at` 的日期部分，非空）
     * @return 质保到期日（`repair_order.warranty_end_at`，`status=70` 时不可为空，`ck_ro_warranty_end`）
     * @throws IllegalArgumentException 交付日为空（属调用方缺陷，不允许静默返回 null）
     */
    public static LocalDate endOfWarranty(LocalDate deliveredOn) {
        if (deliveredOn == null) {
            throw new IllegalArgumentException("交付日不可为空，无法计算质保到期日");
        }
        return deliveredOn.plusMonths(REPAIR_WARRANTY_MONTHS);
    }
}
