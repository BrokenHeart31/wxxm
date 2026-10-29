package com.wxxm.domain.order;

import com.wxxm.common.exception.IllegalTransitionException;
import com.wxxm.common.exception.TerminalStateException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 统一状态机入口（`T-P214`）：17 条边 / 13 个动作码 / 唯一 `event_type` 查表。
 *
 * <p>结构是**两层**（`docs/design/11-p2-core-loop-arch.md` §2.3）：
 * <ol>
 *   <li>{@code Map<OrderAction, Integer> EVENT_TYPE}（静态常量，单键查表）；</li>
 *   <li>{@code Map<OrderAction, Map<OrderStatus, Transition>> EDGES}（`ROLLBACK_STEP` 一码五边，
 *       靠 `from` 才能确定 `to` 与副作用）。</li>
 * </ol>
 *
 * <p>**纯 Java，无 Spring 依赖**；不读库、不读请求、无状态，可脱离上下文单测（`AGENTS §7.2.5`）。
 *
 * <p>本类**只做"这条迁移合法吗"**（`ADR-0052` 判据：只需 `(action, 当前 status)`）。
 * 需要读其它表/字段才能判定的前置（报价是否 `SENT`、保修是否 `PENDING`、NFF 证据是否足够…）
 * **一律不在这里**，由 `OrderActionService` 抛 `BusinessException`（HTTP 200 + `code`）。
 */
public final class OrderStateMachine {

    /** 边表规模（`07 §3.3 A2`）：VALID 6 + RETURN 2 + ROLLBACK 5 + EXCEPTION 4。 */
    public static final int EDGE_COUNT = 17;

    /** `(action, from) -> Transition` 两层表。 */
    private static final Map<OrderAction, Map<OrderStatus, Transition>> EDGES = buildEdges();

    /** `status -> 允许的动作码`（声明顺序，是契约的一部分）。 */
    private static final Map<OrderStatus, List<OrderAction>> ALLOWED = buildAllowed();

    private OrderStateMachine() {
    }

    // ------------------------------------------------------------------ 构建

    private static Map<OrderAction, Map<OrderStatus, Transition>> buildEdges() {
        Map<OrderAction, Map<OrderStatus, Transition>> table = new EnumMap<>(OrderAction.class);

        // ---------------- VALID 6 条：event_type = 1
        put(table, OrderAction.START_DIAGNOSIS, OrderStatus.RECEIVED, OrderStatus.DIAGNOSING);
        put(table, OrderAction.SUBMIT_DIAGNOSIS, OrderStatus.DIAGNOSING, OrderStatus.PENDING_APPROVAL);
        put(table, OrderAction.CONFIRM_QUOTE, OrderStatus.PENDING_APPROVAL, OrderStatus.REPAIRING);
        put(table, OrderAction.COMPLETE_REPAIR, OrderStatus.REPAIRING, OrderStatus.QC_PENDING);
        put(table, OrderAction.PASS_QC, OrderStatus.QC_PENDING, OrderStatus.READY);
        put(table, OrderAction.DELIVER, OrderStatus.READY, OrderStatus.DELIVERED);

        // ---------------- RETURN 2 条：event_type = 2
        put(table, OrderAction.QC_RETURN, OrderStatus.QC_PENDING, OrderStatus.REPAIRING);
        put(table, OrderAction.REQUEST_MORE_DIAGNOSIS, OrderStatus.PENDING_APPROVAL, OrderStatus.DIAGNOSING);

        // ---------------- ROLLBACK 5 条：event_type = 3
        // B1 20→10：无副作用
        put(table, OrderAction.ROLLBACK_STEP, OrderStatus.DIAGNOSING, OrderStatus.RECEIVED);
        // B2 30→20：草稿报价作废（void_reason=1）+ 释放预留
        put(table, OrderAction.ROLLBACK_STEP, OrderStatus.PENDING_APPROVAL, OrderStatus.DIAGNOSING,
                SideEffect.VOID_DRAFT_QUOTE, SideEffect.RELEASE_RESERVATION);
        // B3 40→30：已确认报价作废（void_reason=4）+ 释放预留 + 已耗件时需二次确认
        put(table, OrderAction.ROLLBACK_STEP, OrderStatus.REPAIRING, OrderStatus.PENDING_APPROVAL,
                SideEffect.VOID_CONFIRMED_QUOTE, SideEffect.RELEASE_RESERVATION, SideEffect.REQUIRE_SECOND_CONFIRM);
        // B4 50→40：保留质检轮次，无副作用
        put(table, OrderAction.ROLLBACK_STEP, OrderStatus.QC_PENDING, OrderStatus.REPAIRING);
        // B5 60→50：报告草稿作废（1→3）
        put(table, OrderAction.ROLLBACK_STEP, OrderStatus.READY, OrderStatus.QC_PENDING,
                SideEffect.VOID_REPORT_DRAFT);

        // ---------------- EXCEPTION 4 条：event_type = 4
        // E1 30→60：NFF 结案，需审批 + 作废未确认报价 + 释放预留
        put(table, OrderAction.NFF_CLOSE, OrderStatus.PENDING_APPROVAL, OrderStatus.READY,
                SideEffect.REQUIRE_APPROVAL, SideEffect.VOID_DRAFT_QUOTE, SideEffect.RELEASE_RESERVATION);
        // E2 30→80：拒修，写检测费 + 作废未确认报价 + 释放预留
        put(table, OrderAction.REFUSE_REPAIR, OrderStatus.PENDING_APPROVAL, OrderStatus.CANCELLED,
                SideEffect.WRITE_INSPECTION_FEE, SideEffect.VOID_DRAFT_QUOTE, SideEffect.RELEASE_RESERVATION);
        // E3 10→80：早期撤单
        put(table, OrderAction.CANCEL_EARLY, OrderStatus.RECEIVED, OrderStatus.CANCELLED);
        // E4 20→80：诊断阶段撤单，作废草稿报价 + 释放预留
        put(table, OrderAction.CANCEL_DIAGNOSING, OrderStatus.DIAGNOSING, OrderStatus.CANCELLED,
                SideEffect.VOID_DRAFT_QUOTE, SideEffect.RELEASE_RESERVATION);

        return Collections.unmodifiableMap(table);
    }

    private static void put(Map<OrderAction, Map<OrderStatus, Transition>> table,
                            OrderAction action, OrderStatus from, OrderStatus to, SideEffect... effects) {
        Map<OrderStatus, Transition> byFrom = table.computeIfAbsent(action,
                key -> new EnumMap<>(OrderStatus.class));
        Transition previous = byFrom.put(from, new Transition(action, from, to, OrderAction.copyOf(effects)));
        if (previous != null) {
            throw new IllegalStateException("边表重复定义：" + action + " from " + from);
        }
    }

    private static Map<OrderStatus, List<OrderAction>> buildAllowed() {
        Map<OrderStatus, List<OrderAction>> allowed = new EnumMap<>(OrderStatus.class);
        for (OrderStatus status : OrderStatus.values()) {
            List<OrderAction> actions = new ArrayList<>();
            if (!status.isTerminal()) {
                for (OrderAction action : OrderAction.values()) {
                    Map<OrderStatus, Transition> byFrom = EDGES.get(action);
                    if (byFrom != null && byFrom.containsKey(status)) {
                        actions.add(action);
                    }
                }
            }
            allowed.put(status, List.copyOf(actions));
        }
        return Collections.unmodifiableMap(allowed);
    }

    // ------------------------------------------------------------------ 查询

    /**
     * 解析一条迁移。
     *
     * @param action 动作码（客户端传入并已校验在 13 码闭集内）
     * @param status 当前状态（服务端读库得到，客户端不得传）
     * @return 合法边（含 `to` 与副作用）
     * @throws IllegalTransitionException `(action, from)` 无匹配边 → HTTP 400 + `4101` + `allowedActions[]`
     */
    public static Transition resolve(OrderAction action, OrderStatus status) {
        Map<OrderStatus, Transition> byFrom = EDGES.get(action);
        Transition transition = byFrom == null ? null : byFrom.get(status);
        if (transition == null) {
            throw new IllegalTransitionException(status.getCode(), status.getLabel(), action.getCode(),
                    allowedActionCodes(status));
        }
        return transition;
    }

    /**
     * 某状态下全部合法动作码（按 {@link OrderAction} 声明顺序）。
     *
     * @param status 当前状态
     * @return 不可变动作码列表；终态返回空列表（`4102` 时 `allowedActions=[]`）
     */
    public static List<String> allowedActionCodes(OrderStatus status) {
        return ALLOWED.getOrDefault(status, List.of()).stream().map(OrderAction::getCode).toList();
    }

    /**
     * 某状态下全部合法动作（枚举形态，供服务端二次校验用）。
     *
     * @param status 当前状态
     * @return 不可变动作列表
     */
    public static List<OrderAction> allowedActions(OrderStatus status) {
        return ALLOWED.getOrDefault(status, List.of());
    }

    /**
     * 动作码的流水 `event_type`（**单键查表**，禁止按 `from` 分支猜语义）。
     *
     * @param action 动作码
     * @return 1 正向 / 2 退回 / 3 回退 / 4 异常
     */
    public static int eventTypeOf(OrderAction action) {
        return action.getEventType();
    }

    /**
     * 终态断言：`70`/`80` 收到任何动作 → HTTP 400 + `4102`（**先于权限判定**，`07 §3.3 A5`）。
     *
     * @param status 当前状态
     * @param action 动作码（进入响应 `data.action`，可为 null）
     * @throws TerminalStateException 当前状态是终态
     */
    public static void assertNotTerminal(OrderStatus status, OrderAction action) {
        if (status.isTerminal()) {
            throw new TerminalStateException(status.getCode(), status.getLabel(),
                    action == null ? null : action.getCode());
        }
    }

    /**
     * 终态断言（无动作码形态，行为同 {@link #assertNotTerminal(OrderStatus, OrderAction)}）。
     *
     * @param status 当前状态
     * @throws TerminalStateException 当前状态是终态
     */
    public static void assertNotTerminal(OrderStatus status) {
        assertNotTerminal(status, null);
    }

    /**
     * 边表规模（单测断言 `17`）。
     *
     * @return 边数
     */
    public static int edgeCount() {
        int count = 0;
        for (Map<OrderStatus, Transition> byFrom : EDGES.values()) {
            count += byFrom.size();
        }
        return count;
    }

    /**
     * 动作码数量（单测断言 `13`）。
     *
     * @return 去重后的动作码数量
     */
    public static int actionCount() {
        return EDGES.size();
    }
}
