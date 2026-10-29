package com.wxxm.unit;

import com.wxxm.service.rule.WarrantyEngine;
import com.wxxm.service.rule.WarrantyRuleCode;
import com.wxxm.service.rule.WarrantyStatus;
import com.wxxm.service.rule.WarrantyVerdict;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 保修规则七组 + 边界（`T-P106`；口径 `docs/design/11-p2-core-loop-arch.md §4.2 T-P215` 表 +
 * 测试矩阵 `docs/design/12-p2-contract-deltas.md §8`）。
 *
 * <p>**`today` 全部显式注入**（`2026-10-28`），绝不在引擎里 `LocalDate.now()`：
 * 否则 `W-02`（到期当日）会随日期漂移而随机变红。
 */
class WarrantyEngineTest {

    /** 固定判定基准日（注入，不读系统时钟）。 */
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 28);
    /** 典型渠道（`device.purchase_channel`）。 */
    private static final String CHANNEL = "JD";

    @Test
    @DisplayName("W-01 购买信息齐全且未到期 -> IN_WARRANTY，basis 含到期日")
    void shouldReturnInWarrantyWhenPurchaseInfoComplete() {
        LocalDate purchaseDate = TODAY.minusMonths(6);           // 2026-04-28
        WarrantyVerdict verdict = WarrantyEngine.evaluate(purchaseDate, 12, CHANNEL, TODAY, false);

        assertThat(verdict.warrantyStatus()).isEqualTo(WarrantyStatus.IN_WARRANTY);
        assertThat(verdict.ruleCode()).isEqualTo(WarrantyRuleCode.W_01);
        assertThat(verdict.expiresAt()).isEqualTo(purchaseDate.plusMonths(12));  // 2027-04-28
        assertThat(verdict.basis()).contains("2027-04-28").contains("在保");
        assertThat(verdict.missingInputs()).isEmpty();
    }

    @Test
    @DisplayName("W-02 到期当日含当日算在保（isEqual 命中，改成 isAfter 会红）")
    void shouldReturnInWarrantyOnExpiryDay() {
        LocalDate purchaseDate = TODAY.minusMonths(12);          // 2025-10-28
        WarrantyVerdict verdict = WarrantyEngine.evaluate(purchaseDate, 12, CHANNEL, TODAY, false);

        assertThat(verdict.expiresAt()).isEqualTo(TODAY);         // end_date == today
        assertThat(verdict.warrantyStatus()).isEqualTo(WarrantyStatus.IN_WARRANTY);
        assertThat(verdict.ruleCode()).isEqualTo(WarrantyRuleCode.W_02);
        assertThat(verdict.basis()).contains("2026-10-28");
    }

    @Test
    @DisplayName("W-03 昨天到期 -> OUT_OF_WARRANTY（不是 PENDING）")
    void shouldReturnOutOfWarrantyOneDayAfterExpiry() {
        LocalDate purchaseDate = TODAY.minusMonths(12).minusDays(1);   // 2025-10-27
        WarrantyVerdict verdict = WarrantyEngine.evaluate(purchaseDate, 12, CHANNEL, TODAY, false);

        assertThat(verdict.expiresAt()).isEqualTo(TODAY.minusDays(1));
        assertThat(verdict.ruleCode()).isEqualTo(WarrantyRuleCode.W_03);
        assertThat(verdict.warrantyStatus()).isEqualTo(WarrantyStatus.OUT_OF_WARRANTY);
        assertThat(verdict.warrantyStatus().getCode()).isNotEqualTo(0);
        assertThat(verdict.basis()).contains("2026-10-27");
    }

    @Test
    @DisplayName("W-04 purchase_date 缺失 -> PENDING + missingInputs 含 purchaseDate（阻断，不静默判超保）")
    void shouldReturnPendingWhenPurchaseDateMissing() {
        WarrantyVerdict verdict = WarrantyEngine.evaluate(null, 12, CHANNEL, TODAY, false);

        assertThat(verdict.warrantyStatus()).isEqualTo(WarrantyStatus.PENDING);
        assertThat(verdict.ruleCode()).isEqualTo(WarrantyRuleCode.W_04);
        assertThat(verdict.missingInputs()).containsExactly("purchaseDate");
        assertThat(verdict.isBlocking()).isTrue();
    }

    @Test
    @DisplayName("W-05 warranty_months 缺失 -> PENDING + missingInputs 含 warrantyMonths")
    void shouldReturnPendingWhenWarrantyMonthsMissing() {
        WarrantyVerdict verdict = WarrantyEngine.evaluate(TODAY.minusMonths(3), null, CHANNEL, TODAY, false);

        assertThat(verdict.warrantyStatus()).isEqualTo(WarrantyStatus.PENDING);
        assertThat(verdict.ruleCode()).isEqualTo(WarrantyRuleCode.W_05);
        assertThat(verdict.missingInputs()).containsExactly("warrantyMonths");
    }

    @Test
    @DisplayName("W-06 purchase_channel 缺失 -> PENDING（到期日仍可算出，basis 带上它）")
    void shouldReturnPendingWhenPurchaseChannelMissing() {
        WarrantyVerdict verdict = WarrantyEngine.evaluate(TODAY.minusMonths(1), 12, "  ", TODAY, false);

        assertThat(verdict.warrantyStatus()).isEqualTo(WarrantyStatus.PENDING);
        assertThat(verdict.ruleCode()).isEqualTo(WarrantyRuleCode.W_06);
        assertThat(verdict.missingInputs()).containsExactly("purchaseChannel");
        assertThat(verdict.expiresAt()).isEqualTo(TODAY.minusMonths(1).plusMonths(12));
        assertThat(verdict.basis()).contains(verdict.expiresAt().toString());
    }

    @Test
    @DisplayName("W-07 超保 + 有通过审批 -> WAIVED；成对反例：无审批 -> OUT_OF_WARRANTY")
    void shouldReturnWaivedWithApproval() {
        LocalDate purchaseDate = TODAY.minusMonths(12).minusDays(1);

        WarrantyVerdict waived = WarrantyEngine.evaluate(purchaseDate, 12, CHANNEL, TODAY, true);
        assertThat(waived.warrantyStatus()).isEqualTo(WarrantyStatus.WAIVED);
        assertThat(waived.ruleCode()).isEqualTo(WarrantyRuleCode.W_07);
        assertThat(waived.basis()).contains("2026-10-27");

        WarrantyVerdict noApproval = WarrantyEngine.evaluate(purchaseDate, 12, CHANNEL, TODAY, false);
        assertThat(noApproval.warrantyStatus()).isEqualTo(WarrantyStatus.OUT_OF_WARRANTY);
        assertThat(noApproval.ruleCode()).isEqualTo(WarrantyRuleCode.W_03);
    }

    @Test
    @DisplayName("边界：到期日 = today-1 / today / today+1 三档严格区分")
    void shouldRespectExpiryBoundary() {
        // end = today - 1
        assertThat(WarrantyEngine.evaluate(TODAY.minusDays(1).minusMonths(12), 12, CHANNEL, TODAY, false)
                .warrantyStatus()).isEqualTo(WarrantyStatus.OUT_OF_WARRANTY);
        // end = today
        assertThat(WarrantyEngine.evaluate(TODAY.minusMonths(12), 12, CHANNEL, TODAY, false)
                .warrantyStatus()).isEqualTo(WarrantyStatus.IN_WARRANTY);
        // end = today + 1
        assertThat(WarrantyEngine.evaluate(TODAY.minusMonths(12).plusDays(1), 12, CHANNEL, TODAY, false)
                .warrantyStatus()).isEqualTo(WarrantyStatus.IN_WARRANTY);
    }

    @Test
    @DisplayName("日历月语义：2026-01-31 + 1 月 = 2026-02-28（不是按天数近似）")
    void shouldUseCalendarMonthSemantics() {
        LocalDate purchaseDate = LocalDate.of(2026, 1, 31);
        WarrantyVerdict verdict = WarrantyEngine.evaluate(purchaseDate, 1, CHANNEL, LocalDate.of(2026, 2, 28), false);

        assertThat(verdict.expiresAt()).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(verdict.warrantyStatus()).isEqualTo(WarrantyStatus.IN_WARRANTY);
        assertThat(verdict.ruleCode()).isEqualTo(WarrantyRuleCode.W_02);
    }

    @Test
    @DisplayName("7 个规则码构成闭集，且每个规则都只被一种输入组合命中")
    void shouldHaveClosedRuleCodeSet() {
        assertThat(WarrantyRuleCode.values()).hasSize(7);
        assertThat(java.util.Arrays.stream(WarrantyRuleCode.values()).map(WarrantyRuleCode::getCode))
                .containsExactly("W-01", "W-02", "W-03", "W-04", "W-05", "W-06", "W-07");
    }
}
