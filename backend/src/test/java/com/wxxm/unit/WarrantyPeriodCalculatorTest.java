package com.wxxm.unit;

import com.wxxm.service.order.WarrantyPeriodCalculator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 维修质保期的单测（`T-P206`；契约 `docs/api/endpoints-order.md §10` 第 6 行 `DELIVER`）。
 *
 * <p>重点在**月末边界**：`plusMonths` 必须得到"该月最后一天"，不能溢出到下个月
 * （`2026-01-31 + 3 月 = 2026-04-30`，不是 `05-01`）。这类边界一旦写错，
 * `warranty_end_at` 会多给或少给客户一天，属于可被投诉的对外承诺。
 */
class WarrantyPeriodCalculatorTest {

    @Test
    @DisplayName("首版常量：维修后质保 3 个月")
    void shouldUseThreeMonthsConstant() {
        assertThat(WarrantyPeriodCalculator.REPAIR_WARRANTY_MONTHS).isEqualTo(3);
    }

    @Test
    @DisplayName("月末边界：1/31 + 3 月 -> 4/30（不溢出到 5/1）")
    void shouldClampToEndOfMonth() {
        assertThat(WarrantyPeriodCalculator.endOfWarranty(LocalDate.of(2026, 1, 31)))
                .isEqualTo(LocalDate.of(2026, 4, 30));
    }

    @Test
    @DisplayName("闰年边界：2024-02-29 + 3 月 -> 2024-05-29")
    void shouldHandleLeapDay() {
        assertThat(WarrantyPeriodCalculator.endOfWarranty(LocalDate.of(2024, 2, 29)))
                .isEqualTo(LocalDate.of(2024, 5, 29));
    }

    @Test
    @DisplayName("跨年：11/30 + 3 月 -> 次年 2/28（非闰年）")
    void shouldCrossYear() {
        assertThat(WarrantyPeriodCalculator.endOfWarranty(LocalDate.of(2026, 11, 30)))
                .isEqualTo(LocalDate.of(2027, 2, 28));
    }

    @Test
    @DisplayName("普通日期：2026-10-28 + 3 月 -> 2027-01-28")
    void shouldAddThreeMonths() {
        assertThat(WarrantyPeriodCalculator.endOfWarranty(LocalDate.of(2026, 10, 28)))
                .isEqualTo(LocalDate.of(2027, 1, 28));
    }

    @Test
    @DisplayName("交付日为空 -> 抛错（不得静默返回 null 让 ck_ro_warranty_end 报 3819）")
    void shouldRejectNullDeliveredOn() {
        assertThatThrownBy(() -> WarrantyPeriodCalculator.endOfWarranty(null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
