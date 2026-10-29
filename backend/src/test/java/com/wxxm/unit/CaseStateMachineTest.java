package com.wxxm.unit;

import com.wxxm.domain.aftersales.CaseAction;
import com.wxxm.domain.aftersales.CaseStateMachine;
import com.wxxm.domain.aftersales.CaseStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 售后事件小状态机的纯函数验收（`T-P211`；`AGENTS §7.2.5`：可脱离 Spring 上下文单测）。
 *
 * <p>固化的三件事：
 * <ol>
 *   <li>**7 条边逐条正确**（`09 §4.9`）：一次 `CsvSource` 覆盖全部边，漏一条就少一行；</li>
 *   <li>**非法组合必须被拒绝**：终态无出边、跳阶段（`OPEN` 直接 `CLOSE`）、用错动作（`PROCESSING` 再 `START`）
 *       —— 这些是"改了边表却没改测试"时最容易悄悄放行的路径；</li>
 *   <li>**`allowedActions` 与边表同源**：前端按钮按它渲染，若它与 `resolve` 不同源，会渲染出点了必失败的按钮。</li>
 * </ol>
 */
class CaseStateMachineTest {

    @ParameterizedTest(name = "{0}: {1} -> {2}")
    @CsvSource({
            "START,  OPEN,          PROCESSING",
            "WAIT,   PROCESSING,    WAIT_CUSTOMER",
            "RESUME, WAIT_CUSTOMER, PROCESSING",
            "CLOSE,  PROCESSING,    CLOSED",
            "CLOSE,  WAIT_CUSTOMER, CLOSED",
            "REJECT, OPEN,          REJECTED",
            "REJECT, PROCESSING,    REJECTED"
    })
    @DisplayName("7 条合法边逐条解析")
    void shouldResolveEveryLegalEdge(CaseAction action, CaseStatus from, CaseStatus to) {
        assertThat(CaseStateMachine.resolve(action, from)).contains(to);
    }

    @ParameterizedTest(name = "非法：{0} on {1}")
    @CsvSource({
            // 跳阶段：未受理就关闭/转待客户
            "CLOSE,  OPEN",
            "WAIT,   OPEN",
            "RESUME, OPEN",
            // 重复动作：已在处理中不能再受理
            "START,  PROCESSING",
            "START,  WAIT_CUSTOMER",
            // 终态无出边
            "START,  CLOSED",
            "CLOSE,  CLOSED",
            "REJECT, CLOSED",
            "START,  REJECTED",
            "RESUME, REJECTED",
            // WAIT 只在处理中可用
            "WAIT,   WAIT_CUSTOMER"
    })
    @DisplayName("非法组合一律不解析（服务层翻成 4402）")
    void shouldRejectIllegalEdges(CaseAction action, CaseStatus from) {
        assertThat(CaseStateMachine.resolve(action, from)).isEmpty();
    }

    @Test
    @DisplayName("终态 allowedActions 为空；活跃态的允许集合与边表一致")
    void shouldExposeAllowedActionsConsistently() {
        assertThat(CaseStateMachine.allowedActionCodes(CaseStatus.CLOSED)).isEmpty();
        assertThat(CaseStateMachine.allowedActionCodes(CaseStatus.REJECTED)).isEmpty();

        assertThat(CaseStateMachine.allowedActionCodes(CaseStatus.OPEN))
                .containsExactly("START", "REJECT");
        assertThat(CaseStateMachine.allowedActionCodes(CaseStatus.PROCESSING))
                .containsExactly("WAIT", "CLOSE", "REJECT");
        assertThat(CaseStateMachine.allowedActionCodes(CaseStatus.WAIT_CUSTOMER))
                .containsExactly("RESUME", "CLOSE");

        // 与边表同源：allowedActions 里每个动作都必须能解析出目标态
        for (CaseStatus status : CaseStatus.values()) {
            for (CaseAction action : CaseStateMachine.allowedActions(status)) {
                assertThat(CaseStateMachine.resolve(action, status))
                        .as("%s 允许 %s 但解析不出目标态", status, action).isPresent();
            }
        }
    }

    @Test
    @DisplayName("边数常量为 7，与逐条枚举出的边数一致（防新增边忘记改常量）")
    void shouldKeepEdgeCountInSync() {
        int counted = 0;
        for (CaseAction action : CaseAction.values()) {
            for (CaseStatus status : CaseStatus.values()) {
                if (CaseStateMachine.resolve(action, status).isPresent()) {
                    counted++;
                }
            }
        }
        assertThat(counted).isEqualTo(CaseStateMachine.EDGE_COUNT);
    }

    @Test
    @DisplayName("空参数不抛异常，返回空（防御 null 不变成 500）")
    void shouldTolerateNullInput() {
        assertThat(CaseStateMachine.resolve(null, CaseStatus.OPEN)).isEmpty();
        assertThat(CaseStateMachine.resolve(CaseAction.START, null)).isEmpty();
        assertThat(CaseStateMachine.allowedActions(null)).isEqualTo(List.of());
        assertThat(CaseStateMachine.allowedActionCodes(null)).isEmpty();
    }

    @Test
    @DisplayName("状态码反查对闭集外取值 fail-loud，不静默映射成默认态")
    void shouldFailLoudOnUnknownStatusCode() {
        assertThat(CaseStatus.of(1)).isEqualTo(CaseStatus.OPEN);
        assertThat(CaseStatus.of(5)).isEqualTo(CaseStatus.REJECTED);
        assertThatThrownBy(() -> CaseStatus.of(6)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CaseStatus.of(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("动作码解析：大小写不敏感，闭集外抛 IllegalArgumentException")
    void shouldParseActionCodes() {
        assertThat(CaseAction.parse("start")).isEqualTo(CaseAction.START);
        assertThat(CaseAction.parse(" CLOSE ")).isEqualTo(CaseAction.CLOSE);
        assertThatThrownBy(() -> CaseAction.parse("REOPEN")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CaseAction.parse(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("活跃态集合与 DDL 生成列 active_case 的 IF(status IN (1,2,3)) 逐值一致")
    void shouldMatchActiveFlagSemantics() {
        assertThat(CaseStatus.OPEN.isActive()).isTrue();
        assertThat(CaseStatus.PROCESSING.isActive()).isTrue();
        assertThat(CaseStatus.WAIT_CUSTOMER.isActive()).isTrue();
        assertThat(CaseStatus.CLOSED.isActive()).isFalse();
        assertThat(CaseStatus.REJECTED.isActive()).isFalse();
        assertThat(CaseStatus.CLOSED.isTerminal()).isTrue();
        assertThat(CaseStatus.REJECTED.isTerminal()).isTrue();
        assertThat(Optional.of(CaseStatus.OPEN).map(CaseStatus::isTerminal)).contains(false);
    }
}
