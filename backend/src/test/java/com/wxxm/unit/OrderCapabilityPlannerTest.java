package com.wxxm.unit;

import com.wxxm.domain.order.OrderStatus;
import com.wxxm.service.order.OrderCapabilityPlanner;
import com.wxxm.vo.ActionCapabilityVO;
import com.wxxm.vo.OrderCapabilityVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 操作能力计划（`ROUND-2` / 七）。
 *
 * <p>这一组断言的价值不在"代码是否跑通"，而在钉死三条产品规则：
 * <ol>
 *   <li><b>一个阶段只有一个主操作</b>——不是把 13 个动作平铺出来；</li>
 *   <li><b>不能点的按钮必须说清原因</b>——而不是点了才报错；</li>
 *   <li><b>权限是硬门</b>——没有权限的动作即使前置满足也不可执行。</li>
 * </ol>
 */
class OrderCapabilityPlannerTest {

    private static final Set<String> ALL_PERMS = Set.of(
            "diagnosis:write", "quote:confirm", "repair:write", "qc:inspect", "qc:return",
            "order:deliver", "order:rollback", "order:cancel");

    private static OrderCapabilityPlanner.Facts facts(OrderStatus status) {
        OrderCapabilityPlanner.Facts facts = new OrderCapabilityPlanner.Facts();
        facts.status = status;
        facts.hasDeviceSn = true;
        return facts;
    }

    private static ActionCapabilityVO find(OrderCapabilityVO plan, String code) {
        return plan.actions().stream().filter(item -> item.code.equals(code)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("已受理：主操作是开始检测，撤单收在异常分支")
    void receivedStage() {
        OrderCapabilityVO plan = OrderCapabilityPlanner.plan(facts(OrderStatus.RECEIVED), ALL_PERMS);

        assertThat(plan.stageLabel()).isEqualTo("受理");
        assertThat(plan.primaryAction()).isEqualTo("START_DIAGNOSIS");
        assertThat(find(plan, "START_DIAGNOSIS").prominence).isEqualTo("PRIMARY");
        assertThat(find(plan, "CANCEL_EARLY").prominence).isEqualTo("EXCEPTION");
        assertThat(find(plan, "CANCEL_EARLY").requireReason).isTrue();
    }

    @Test
    @DisplayName("待客户确认：报价不是已发送时，确认开工被阻断并给出人话原因")
    void confirmQuoteBlockedWithoutSentQuote() {
        OrderCapabilityPlanner.Facts facts = facts(OrderStatus.PENDING_APPROVAL);
        facts.hasDiagnosis = true;
        facts.quoteStatus = 1; // 草稿

        OrderCapabilityVO plan = OrderCapabilityPlanner.plan(facts, ALL_PERMS);
        ActionCapabilityVO confirm = find(plan, "CONFIRM_QUOTE");

        assertThat(confirm.enabled).isFalse();
        assertThat(confirm.blockers).contains("没有已发送给客户的报价");
        // 主操作不可用时，页面不能一片死按钮：退而给出可执行的下一步
        assertThat(plan.primaryAction()).isNotEqualTo("CONFIRM_QUOTE");
    }

    @Test
    @DisplayName("待客户确认：报价已发送 + 保修已定 → 确认开工可用且是主操作")
    void confirmQuoteEnabled() {
        OrderCapabilityPlanner.Facts facts = facts(OrderStatus.PENDING_APPROVAL);
        facts.hasDiagnosis = true;
        facts.quoteStatus = 2;
        facts.warrantyPending = false;

        OrderCapabilityVO plan = OrderCapabilityPlanner.plan(facts, ALL_PERMS);

        assertThat(find(plan, "CONFIRM_QUOTE").enabled).isTrue();
        assertThat(plan.primaryAction()).isEqualTo("CONFIRM_QUOTE");
        assertThat(plan.stageHint()).contains("等待客户确认");
    }

    @Test
    @DisplayName("维修中：有未结预留时完成维修被阻断")
    void completeRepairBlockedByReservation() {
        OrderCapabilityPlanner.Facts facts = facts(OrderStatus.REPAIRING);
        facts.hasOutstandingReservation = true;

        OrderCapabilityVO plan = OrderCapabilityPlanner.plan(facts, ALL_PERMS);

        assertThat(find(plan, "COMPLETE_REPAIR").blockers).contains("还有未结的配件预留，请先消耗或退回");
        assertThat(plan.primaryAction()).isNull();
    }

    @Test
    @DisplayName("待质检：最近一轮未通过 / 有未判定项时，质检通过不可用")
    void passQcBlocked() {
        OrderCapabilityPlanner.Facts facts = facts(OrderStatus.QC_PENDING);
        facts.latestQcCheckId = 9L;
        facts.latestQcResult = 2;
        facts.latestQcHasPendingItem = true;

        ActionCapabilityVO pass = find(OrderCapabilityPlanner.plan(facts, ALL_PERMS), "PASS_QC");

        assertThat(pass.enabled).isFalse();
        assertThat(pass.blockers).contains("最近一轮质检尚未判定通过", "存在待判定的质检项");
    }

    @Test
    @DisplayName("待交付：缺签名件或收款不足时交付不可用")
    void deliverBlocked() {
        OrderCapabilityPlanner.Facts facts = facts(OrderStatus.READY);
        facts.receivable = new BigDecimal("380.00");
        facts.paid = new BigDecimal("300.00");

        ActionCapabilityVO deliver = find(OrderCapabilityPlanner.plan(facts, ALL_PERMS), "DELIVER");

        assertThat(deliver.enabled).isFalse();
        assertThat(deliver.blockers).contains("还没有上传客户签收凭证", "实收金额小于应收");
    }

    @Test
    @DisplayName("NFF 结案：诊断不是未发现故障、缺证据、缺审批 —— 三条都要列出来")
    void nffBlockers() {
        OrderCapabilityPlanner.Facts facts = facts(OrderStatus.PENDING_APPROVAL);
        facts.diagnosisResult = "电池鼓包";
        facts.quoteStatus = 0;
        facts.qcRequired = 1;
        facts.evidenceCount = 0;

        ActionCapabilityVO nff = find(OrderCapabilityPlanner.plan(facts, ALL_PERMS), "NFF_CLOSE");

        assertThat(nff.enabled).isFalse();
        assertThat(nff.blockers)
                .contains("当前诊断结论不是「未发现故障」", "缺少故障证据照片",
                        "当前诊断要求质检，不能按未发现故障结案", "缺少主管审批");
    }

    @Test
    @DisplayName("权限是硬门：没有质检权限时，即使轮次通过也不可执行")
    void permissionGate() {
        OrderCapabilityPlanner.Facts facts = facts(OrderStatus.QC_PENDING);
        facts.latestQcCheckId = 1L;
        facts.latestQcResult = 1;

        OrderCapabilityVO plan = OrderCapabilityPlanner.plan(facts, Set.of("diagnosis:write"));
        ActionCapabilityVO pass = find(plan, "PASS_QC");

        assertThat(pass.allowed).isTrue();
        assertThat(pass.permitted).isFalse();
        assertThat(pass.enabled).isFalse();
        assertThat(plan.primaryAction()).isNull();
    }

    @Test
    @DisplayName("终态没有任何动作")
    void terminalHasNoActions() {
        for (OrderStatus status : List.of(OrderStatus.DELIVERED, OrderStatus.CANCELLED)) {
            OrderCapabilityVO plan = OrderCapabilityPlanner.plan(facts(status), ALL_PERMS);
            assertThat(plan.actions()).isEmpty();
            assertThat(plan.primaryAction()).isNull();
        }
    }

    @Test
    @DisplayName("回退是例外分支，且必须写原因、带风险提示")
    void rollbackIsExceptionWithRisk() {
        OrderCapabilityPlanner.Facts facts = facts(OrderStatus.REPAIRING);
        facts.hasConsumedPart = true;

        ActionCapabilityVO rollback = find(OrderCapabilityPlanner.plan(facts, ALL_PERMS), "ROLLBACK_STEP");

        assertThat(rollback.prominence).isEqualTo("EXCEPTION");
        assertThat(rollback.requireReason).isTrue();
        assertThat(rollback.riskHint).contains("二次确认");
        // 它是可执行的（人是可以决定退回的），只是不该出现在主位置
        assertThat(rollback.enabled).isTrue();
    }
}
