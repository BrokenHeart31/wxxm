package com.wxxm.unit;

import com.wxxm.common.exception.IllegalTransitionException;
import com.wxxm.common.exception.TerminalStateException;
import com.wxxm.domain.order.OrderAction;
import com.wxxm.domain.order.OrderStateMachine;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.domain.order.SideEffect;
import com.wxxm.domain.order.Transition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 状态机的**唯一权威映射**单测（`T-P214`；口径 `docs/design/11-p2-core-loop-arch.md §2.2/§2.3`）。
 *
 * <p>六条断言分别钉住六件"以后一定会被改错"的事：边数/码数、`event_type` 单键唯一、
 * 不产生 `5`/`6`、非法边被拒、终态先于权限、每态 `allowedActions` 与 `07 §3.1` 对齐。
 */
class OrderStateMachineTest {

    @Test
    @DisplayName("17 条边 / 13 个动作码（VALID 6 + RETURN 2 + ROLLBACK 5 + EXCEPTION 4）")
    void shouldHave17EdgesAnd13Actions() {
        assertThat(OrderStateMachine.EDGE_COUNT).isEqualTo(17);
        assertThat(OrderStateMachine.edgeCount()).isEqualTo(17);
        assertThat(OrderAction.actionCount()).isEqualTo(13);
        assertThat(OrderStateMachine.actionCount()).isEqualTo(13);
        // 动作码字符串全局唯一（A2：编译期由枚举约束，这里再做一次运行期断言）
        assertThat(new HashSet<>(OrderAction.allCodes())).hasSize(13);
    }

    @Test
    @DisplayName("每个动作码恰好映射 1 个 event_type，且值 ∈ {1,2,3,4}")
    void shouldMapEachActionToSingleEventType() {
        Set<Integer> seen = new HashSet<>();
        for (OrderAction action : OrderAction.values()) {
            int eventType = OrderStateMachine.eventTypeOf(action);
            assertThat(eventType).as("动作 %s 的 event_type", action.getCode()).isBetween(1, 4);
            assertThat(action.getEventType()).isEqualTo(eventType);
            seen.add(eventType);
        }
        // 13 码恰好覆盖 4 个值（不是 5，不是 6）
        assertThat(seen).containsExactlyInAnyOrder(1, 2, 3, 4);
    }

    @Test
    @DisplayName("任何动作码都不得产出 event_type 5（售后）或 6（字段变更）")
    void shouldNeverEmitEventType5Or6FromAction() {
        for (OrderAction action : OrderAction.values()) {
            int eventType = OrderStateMachine.eventTypeOf(action);
            assertThat(eventType).as("动作 %s 不得产出 5/6", action.getCode()).isNotIn(5, 6);
        }
        // 只有 event_type=1（正向）的动作不要求 reason；其余（2/3/4）必须要求
        for (OrderAction action : OrderAction.values()) {
            assertThat(action.isReasonRequired()).isEqualTo(action.getEventType() != 1);
        }
    }

    @Test
    @DisplayName("(action, from) 无匹配边 -> IllegalTransitionException，且 allowedActions 只含动作码")
    void shouldRejectIllegalEdge() {
        // S10 上 PASS_QC：跳阶段
        assertThatThrownBy(() -> OrderStateMachine.resolve(OrderAction.PASS_QC, OrderStatus.RECEIVED))
                .isInstanceOf(IllegalTransitionException.class)
                .satisfies(ex -> {
                    IllegalTransitionException ite = (IllegalTransitionException) ex;
                    assertThat(ite.getCode()).isEqualTo(4101);
                    @SuppressWarnings("unchecked")
                    java.util.Map<String, Object> data = (java.util.Map<String, Object>) ite.getData();
                    assertThat(data.get("currentStatus")).isEqualTo(10);
                    assertThat(data.get("currentStatusLabel")).isEqualTo("RECEIVED");
                    assertThat(data.get("action")).isEqualTo("PASS_QC");
                    assertThat(data.get("terminal")).isEqualTo(false);
                    assertThat((List<Object>) data.get("allowedActions"))
                            .containsExactly("START_DIAGNOSIS", "CANCEL_EARLY");
                });

        // S50 上用正向动作做退回：COMPLETE_REPAIR 在 50 无匹配边
        assertThatThrownBy(() -> OrderStateMachine.resolve(OrderAction.COMPLETE_REPAIR, OrderStatus.QC_PENDING))
                .isInstanceOf(IllegalTransitionException.class);
        // S20 上重复 START_DIAGNOSIS
        assertThatThrownBy(() -> OrderStateMachine.resolve(OrderAction.START_DIAGNOSIS, OrderStatus.DIAGNOSING))
                .isInstanceOf(IllegalTransitionException.class);
    }

    @Test
    @DisplayName("终态断言先于一切：S70/S80 抛 TerminalStateException（terminal=true、allowedActions=[]）")
    void shouldRejectTerminalStateFirst() {
        for (OrderStatus terminal : List.of(OrderStatus.DELIVERED, OrderStatus.CANCELLED)) {
            assertThatThrownBy(() -> OrderStateMachine.assertNotTerminal(terminal, OrderAction.QC_RETURN))
                    .isInstanceOf(TerminalStateException.class)
                    .satisfies(ex -> {
                        TerminalStateException tse = (TerminalStateException) ex;
                        assertThat(tse.getCode()).isEqualTo(4102);
                        @SuppressWarnings("unchecked")
                        java.util.Map<String, Object> data = (java.util.Map<String, Object>) tse.getData();
                        assertThat(data.get("terminal")).isEqualTo(true);
                        assertThat((List<?>) data.get("allowedActions")).isEmpty();
                    });
            assertThat(OrderStateMachine.allowedActionCodes(terminal)).isEmpty();
        }
        // 非终态不抛
        OrderStateMachine.assertNotTerminal(OrderStatus.RECEIVED, OrderAction.START_DIAGNOSIS);
    }

    @Test
    @DisplayName("八态 allowedActions 与 07 §3.1 对齐（顺序即契约，M-ACT-24/27 逐项断言）")
    void shouldReturnAllowedActionsPerStatus() {
        assertThat(OrderStateMachine.allowedActionCodes(OrderStatus.RECEIVED))
                .containsExactly("START_DIAGNOSIS", "CANCEL_EARLY");
        assertThat(OrderStateMachine.allowedActionCodes(OrderStatus.DIAGNOSING))
                .containsExactly("SUBMIT_DIAGNOSIS", "ROLLBACK_STEP", "CANCEL_DIAGNOSING");
        assertThat(OrderStateMachine.allowedActionCodes(OrderStatus.PENDING_APPROVAL))
                .containsExactly("CONFIRM_QUOTE", "REQUEST_MORE_DIAGNOSIS", "ROLLBACK_STEP",
                        "NFF_CLOSE", "REFUSE_REPAIR");
        assertThat(OrderStateMachine.allowedActionCodes(OrderStatus.REPAIRING))
                .containsExactly("COMPLETE_REPAIR", "ROLLBACK_STEP");
        assertThat(OrderStateMachine.allowedActionCodes(OrderStatus.QC_PENDING))
                .containsExactly("PASS_QC", "QC_RETURN", "ROLLBACK_STEP");
        assertThat(OrderStateMachine.allowedActionCodes(OrderStatus.READY))
                .containsExactly("DELIVER", "ROLLBACK_STEP");
        assertThat(OrderStateMachine.allowedActionCodes(OrderStatus.DELIVERED)).isEmpty();
        assertThat(OrderStateMachine.allowedActionCodes(OrderStatus.CANCELLED)).isEmpty();
    }

    @Test
    @DisplayName("ROLLBACK_STEP 一码五边；B3 声明二次确认、B5 声明报告作废（副作用在边上而非码上）")
    void shouldDeclareSideEffectsPerEdge() {
        Transition b1 = OrderStateMachine.resolve(OrderAction.ROLLBACK_STEP, OrderStatus.DIAGNOSING);
        assertThat(b1.to()).isEqualTo(OrderStatus.RECEIVED);
        assertThat(b1.sideEffects()).isEmpty();

        Transition b2 = OrderStateMachine.resolve(OrderAction.ROLLBACK_STEP, OrderStatus.PENDING_APPROVAL);
        assertThat(b2.to()).isEqualTo(OrderStatus.DIAGNOSING);
        assertThat(b2.sideEffects()).containsExactlyInAnyOrder(
                SideEffect.VOID_DRAFT_QUOTE, SideEffect.RELEASE_RESERVATION);

        Transition b3 = OrderStateMachine.resolve(OrderAction.ROLLBACK_STEP, OrderStatus.REPAIRING);
        assertThat(b3.to()).isEqualTo(OrderStatus.PENDING_APPROVAL);
        assertThat(b3.has(SideEffect.REQUIRE_SECOND_CONFIRM)).isTrue();
        assertThat(b3.has(SideEffect.VOID_CONFIRMED_QUOTE)).isTrue();

        Transition b5 = OrderStateMachine.resolve(OrderAction.ROLLBACK_STEP, OrderStatus.READY);
        assertThat(b5.to()).isEqualTo(OrderStatus.QC_PENDING);
        assertThat(b5.has(SideEffect.VOID_REPORT_DRAFT)).isTrue();
    }

    @Test
    @DisplayName("REFUSE_REPAIR 声明写检测费；NFF_CLOSE 声明需要审批（客户端不得自带金额/原因）")
    void shouldDeclareFeeAndApprovalSideEffects() {
        Transition refuse = OrderStateMachine.resolve(OrderAction.REFUSE_REPAIR, OrderStatus.PENDING_APPROVAL);
        assertThat(refuse.has(SideEffect.WRITE_INSPECTION_FEE)).isTrue();
        assertThat(refuse.to()).isEqualTo(OrderStatus.CANCELLED);

        Transition nff = OrderStateMachine.resolve(OrderAction.NFF_CLOSE, OrderStatus.PENDING_APPROVAL);
        assertThat(nff.has(SideEffect.REQUIRE_APPROVAL)).isTrue();
        assertThat(nff.to()).isEqualTo(OrderStatus.READY);
    }
}
