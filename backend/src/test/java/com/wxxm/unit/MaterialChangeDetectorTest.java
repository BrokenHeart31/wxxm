package com.wxxm.unit;

import com.wxxm.service.diagnosis.MaterialChangeDetector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * `material_change` 纯函数（`T-P202`/`T-P213`；口径 `07 §4.1 D-I3`）。
 *
 * <p>比对字段 = `fault_type` / `result` / `suggested_action` / `parts_plan_json`；
 * 任一变化即实质变更；首版恒 `0`；`parts_plan_json` **先规范化再比对**。
 */
class MaterialChangeDetectorTest {

    private static final String PLAN_A = "[{\"partId\":11,\"qty\":1},{\"partId\":12,\"qty\":2}]";
    private static final String PLAN_A_REORDERED = "[{\"partId\":12,\"qty\":2},{\"partId\":11,\"qty\":1}]";
    private static final String PLAN_B = "[{\"partId\":11,\"qty\":3}]";

    @Test
    @DisplayName("首版恒非实质变更（无可比对对象）")
    void shouldReturnFalseForFirstRevision() {
        assertThat(MaterialChangeDetector.isMaterialChange(null, null, null, null,
                "SCREEN", 1, "换屏", PLAN_A)).isFalse();
    }

    @Test
    @DisplayName("只改现象/描述（四个实质字段不变）-> 非实质变更")
    void shouldNotMarkMaterialChangeWhenSymptomOnlyChanged() {
        assertThat(MaterialChangeDetector.isMaterialChange("SCREEN", 1, "换屏", PLAN_A,
                "SCREEN", 1, "换屏", PLAN_A)).isFalse();
    }

    @Test
    @DisplayName("计划件只是顺序变化 -> 非实质变更（规范化防误判）")
    void shouldNotMarkMaterialChangeWhenPlanOrderChanges() {
        assertThat(MaterialChangeDetector.isMaterialChange("SCREEN", 1, "换屏", PLAN_A,
                "SCREEN", 1, "换屏", PLAN_A_REORDERED)).isFalse();
        // 规范化后的字符串本身也应当一致
        assertThat(MaterialChangeDetector.canonicalizePartsPlan(PLAN_A))
                .isEqualTo(MaterialChangeDetector.canonicalizePartsPlan(PLAN_A_REORDERED));
    }

    @Test
    @DisplayName("result 变化 -> 实质变更")
    void shouldMarkMaterialChangeOnResultChange() {
        assertThat(MaterialChangeDetector.isMaterialChange("SCREEN", 1, "换屏", PLAN_A,
                "SCREEN", 2, "换屏", PLAN_A)).isTrue();
    }

    @Test
    @DisplayName("fault_type 变化 -> 实质变更")
    void shouldMarkMaterialChangeOnFaultTypeChange() {
        assertThat(MaterialChangeDetector.isMaterialChange("SCREEN", 1, "换屏", PLAN_A,
                "BATTERY", 1, "换屏", PLAN_A)).isTrue();
    }

    @Test
    @DisplayName("suggested_action 变化 -> 实质变更")
    void shouldMarkMaterialChangeOnSuggestedActionChange() {
        assertThat(MaterialChangeDetector.isMaterialChange("SCREEN", 1, "换屏", PLAN_A,
                "SCREEN", 1, "换屏+换电池", PLAN_A)).isTrue();
    }

    @Test
    @DisplayName("计划件内容变化（数量不同）-> 实质变更")
    void shouldMarkMaterialChangeOnPlanContentChange() {
        assertThat(MaterialChangeDetector.isMaterialChange("SCREEN", 1, "换屏", PLAN_A,
                "SCREEN", 1, "换屏", PLAN_B)).isTrue();
    }

    @Test
    @DisplayName("空计划与无计划等价；缺失与空串等价（不制造伪变更）")
    void shouldTreatBlankPlanAsEmpty() {
        assertThat(MaterialChangeDetector.canonicalizePartsPlan(null)).isEmpty();
        assertThat(MaterialChangeDetector.canonicalizePartsPlan("  ")).isEmpty();
        assertThat(MaterialChangeDetector.isMaterialChange("SCREEN", 1, "换屏", null,
                "SCREEN", 1, "换屏", "")).isFalse();
    }
}
