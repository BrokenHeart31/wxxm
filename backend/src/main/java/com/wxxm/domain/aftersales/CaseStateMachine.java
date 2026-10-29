package com.wxxm.domain.aftersales;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 售后事件小状态机（`T-P211`；边表口径 `docs/design/09-db-schema.md §4.9`）。
 *
 * <p>**纯 Java，无 Spring 依赖**：不读库、不读请求、无状态，可脱离上下文单测（`AGENTS §7.2.5`）。
 *
 * <p>边表（7 条边 / 5 个动作）：
 * <pre>
 *   START  OPEN          → PROCESSING
 *   WAIT   PROCESSING    → WAIT_CUSTOMER
 *   RESUME WAIT_CUSTOMER → PROCESSING
 *   CLOSE  PROCESSING    → CLOSED
 *   CLOSE  WAIT_CUSTOMER → CLOSED
 *   REJECT OPEN          → REJECTED
 *   REJECT PROCESSING    → REJECTED
 * </pre>
 *
 * <p><b>为什么不用一张 `from→to` 集合表</b>：`CLOSE` 与 `REJECT` 都是一码两边，若只存 `(from,to)` 集合，
 * 就无法回答"这条边是哪个动作"，日志与权限判定（`REFUND` 的 `CLOSE` 需额外权限）都会失去依据
 * —— 与 `ADR-0031` 对工单状态机的裁决同一条理由。
 *
 * <p><b>本类只判"这条迁移合法吗"</b>（`ADR-0052` 判据：只需 `(action, 当前 status)`）。
 * 需要读业务数据才能判定的前置（退款审批、实收金额、`order:create` 权限）**不在这里**，
 * 由 `AfterSalesCaseService` 抛 `BusinessException`（HTTP 200 + `code`）。
 */
public final class CaseStateMachine {

    /** 边数（`CLOSE` 2 + `REJECT` 2 + 其余各 1）。 */
    public static final int EDGE_COUNT = 7;

    /** `action → (from → to)` 两层表。 */
    private static final Map<CaseAction, Map<CaseStatus, CaseStatus>> EDGES = buildEdges();

    /** `status → 允许的动作码`（声明顺序即契约顺序，前端按钮按它渲染）。 */
    private static final Map<CaseStatus, List<CaseAction>> ALLOWED = buildAllowed();

    private CaseStateMachine() {
    }

    private static Map<CaseAction, Map<CaseStatus, CaseStatus>> buildEdges() {
        Map<CaseAction, Map<CaseStatus, CaseStatus>> table = new EnumMap<>(CaseAction.class);
        put(table, CaseAction.START, CaseStatus.OPEN, CaseStatus.PROCESSING);
        put(table, CaseAction.WAIT, CaseStatus.PROCESSING, CaseStatus.WAIT_CUSTOMER);
        put(table, CaseAction.RESUME, CaseStatus.WAIT_CUSTOMER, CaseStatus.PROCESSING);
        put(table, CaseAction.CLOSE, CaseStatus.PROCESSING, CaseStatus.CLOSED);
        put(table, CaseAction.CLOSE, CaseStatus.WAIT_CUSTOMER, CaseStatus.CLOSED);
        put(table, CaseAction.REJECT, CaseStatus.OPEN, CaseStatus.REJECTED);
        put(table, CaseAction.REJECT, CaseStatus.PROCESSING, CaseStatus.REJECTED);
        return Collections.unmodifiableMap(table);
    }

    private static void put(Map<CaseAction, Map<CaseStatus, CaseStatus>> table, CaseAction action,
                            CaseStatus from, CaseStatus to) {
        table.computeIfAbsent(action, key -> new EnumMap<>(CaseStatus.class)).put(from, to);
    }

    private static Map<CaseStatus, List<CaseAction>> buildAllowed() {
        Map<CaseStatus, List<CaseAction>> table = new EnumMap<>(CaseStatus.class);
        for (CaseStatus status : CaseStatus.values()) {
            List<CaseAction> actions = new ArrayList<>();
            for (CaseAction action : CaseAction.values()) {
                Map<CaseStatus, CaseStatus> edges = EDGES.get(action);
                if (edges != null && edges.containsKey(status)) {
                    actions.add(action);
                }
            }
            table.put(status, List.copyOf(actions));
        }
        return Collections.unmodifiableMap(table);
    }

    /**
     * 解析迁移目标态。
     *
     * @param action 动作码（非空）
     * @param from   当前状态（非空）
     * @return 目标态；`(action, from)` 不构成任何合法边时返回 {@link Optional#empty()}
     */
    public static Optional<CaseStatus> resolve(CaseAction action, CaseStatus from) {
        if (action == null || from == null) {
            return Optional.empty();
        }
        Map<CaseStatus, CaseStatus> edges = EDGES.get(action);
        if (edges == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(edges.get(from));
    }

    /**
     * 某状态下允许的动作码（声明顺序，契约 §7 ⑩ 的 `allowedActions` 来源）。
     *
     * @param status 当前状态（可空 → 空列表）
     * @return 不可变列表；终态返回空列表
     */
    public static List<CaseAction> allowedActions(CaseStatus status) {
        if (status == null) {
            return List.of();
        }
        return ALLOWED.getOrDefault(status, List.of());
    }

    /**
     * 某状态下允许的动作码串（出网用）。
     *
     * @param status 当前状态（可空 → 空列表）
     * @return 动作码列表
     */
    public static List<String> allowedActionCodes(CaseStatus status) {
        List<CaseAction> actions = allowedActions(status);
        List<String> codes = new ArrayList<>(actions.size());
        for (CaseAction action : actions) {
            codes.add(action.getCode());
        }
        return List.copyOf(codes);
    }
}
