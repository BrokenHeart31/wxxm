package com.wxxm.unit;

import com.wxxm.service.qc.QcResultDeriver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * `qc_check.result` 派生规则的单测（`T-P205`；契约 `docs/api/endpoints-qc-report.md §1` 派生表、
 * `09 §3.18`）。
 *
 * <p>覆盖契约要求的 3 个分支 + 空清单：
 * <ol>
 *   <li>任一项 `FAIL(2)` → `2 FAILED`（**优先于待判定**）；</li>
 *   <li>无 `FAIL` 且存在 `PENDING(3)` → `0 ONGOING`（否则 `trg_qc_check_bu` 会拒绝）；</li>
 *   <li>全部 `PASS(1)` → `1 PASSED`；</li>
 *   <li>空清单 → 抛错（不允许静默返回"通过"）。</li>
 * </ol>
 */
class QcResultDeriverTest {

    @Test
    @DisplayName("全部 PASS -> 1 PASSED")
    void shouldDerivePassedWhenAllConclusionPass() {
        int result = QcResultDeriver.derive(List.of(
                QcResultDeriver.CONCLUSION_PASS,
                QcResultDeriver.CONCLUSION_PASS,
                QcResultDeriver.CONCLUSION_PASS,
                QcResultDeriver.CONCLUSION_PASS));
        assertThat(result).isEqualTo(QcResultDeriver.PASSED);
        assertThat(QcResultDeriver.label(result)).isEqualTo("PASSED");
    }

    @Test
    @DisplayName("任一项 FAIL -> 2 FAILED")
    void shouldDeriveFailedWhenAnyFail() {
        int result = QcResultDeriver.derive(List.of(
                QcResultDeriver.CONCLUSION_PASS,
                QcResultDeriver.CONCLUSION_FAIL,
                QcResultDeriver.CONCLUSION_PASS,
                QcResultDeriver.CONCLUSION_PASS));
        assertThat(result).isEqualTo(QcResultDeriver.FAILED);
        assertThat(QcResultDeriver.label(result)).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("无 FAIL 但有 PENDING -> 0 ONGOING（不得当成通过）")
    void shouldDeriveOngoingWhenAnyPendingAndNoFail() {
        int result = QcResultDeriver.derive(List.of(
                QcResultDeriver.CONCLUSION_PASS,
                QcResultDeriver.CONCLUSION_PENDING,
                QcResultDeriver.CONCLUSION_PASS));
        assertThat(result).isEqualTo(QcResultDeriver.ONGOING);
        assertThat(QcResultDeriver.label(result)).isEqualTo("ONGOING");
    }

    @Test
    @DisplayName("FAIL 与 PENDING 并存 -> FAILED（合格/进行中都让位于明确不合格）")
    void shouldPreferFailedOverPending() {
        int result = QcResultDeriver.derive(List.of(
                QcResultDeriver.CONCLUSION_FAIL,
                QcResultDeriver.CONCLUSION_PENDING));
        assertThat(result).isEqualTo(QcResultDeriver.FAILED);
    }

    @Test
    @DisplayName("空清单 -> 抛错（覆盖度校验在前，走到这里属调用方缺陷）")
    void shouldRejectEmptyConclusionList() {
        assertThatThrownBy(() -> QcResultDeriver.derive(List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不能为空");
        assertThatThrownBy(() -> QcResultDeriver.derive(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("闭集外结论值 -> 抛错")
    void shouldRejectUnknownConclusion() {
        assertThatThrownBy(() -> QcResultDeriver.derive(List.of(1, 4)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不在闭集");
    }

    @Test
    @DisplayName("conclusion 出网字符串码映射")
    void shouldMapConclusionLabels() {
        assertThat(QcResultDeriver.conclusionLabel(1)).isEqualTo("PASS");
        assertThat(QcResultDeriver.conclusionLabel(2)).isEqualTo("FAIL");
        assertThat(QcResultDeriver.conclusionLabel(3)).isEqualTo("PENDING");
    }
}
