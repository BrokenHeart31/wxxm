package com.wxxm.domain.order;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 13 个动作码闭集（`docs/design/11-p2-core-loop-arch.md` §2.2 的**唯一权威映射表**）。
 *
 * <p>三条硬约束（单测钉死）：
 * <ol>
 *   <li>`event_type` 是 `action` 的**单值函数**：13 码 → 恰好 4 个值 `1/2/3/4`（§2.3 唯一性论证）；</li>
 *   <li>值域只能是 `1..6`（DDL `V3:111`），且 `/actions` **永不产生 `5`（售后）与 `6`（字段变更）**，
 *       两者分别来自售后事件与 `PATCH` / `warranty-decisions`；</li>
 *   <li>`ORDER_CREATE` **不是**动作码（它是建单流水专用字符串，见 `OrderStatusLogWriter`），
 *       否则"13 码"口径与四张边表的一致性会被破坏。</li>
 * </ol>
 *
 * <p>**纯 Java，无 Spring 依赖**。声明顺序即 {@link OrderStateMachine#allowedActions} 的输出顺序，
 * 因此顺序本身是契约的一部分（`M-ACT-24` / `M-ACT-27` 逐项断言 `allowedActions[]`）。
 */
public enum OrderAction {

    /** V1 10→20 技师接单，`event_type=1`。 */
    START_DIAGNOSIS("START_DIAGNOSIS", "diagnosis:write", 1),

    /** V2 20→30 提交诊断与保修结论，`event_type=1`。 */
    SUBMIT_DIAGNOSIS("SUBMIT_DIAGNOSIS", "diagnosis:write", 1),

    /** V3 30→40 客户确认报价后开工，`event_type=1`。 */
    CONFIRM_QUOTE("CONFIRM_QUOTE", "quote:confirm", 1),

    /** V4 40→50 维修完成，`event_type=1`。 */
    COMPLETE_REPAIR("COMPLETE_REPAIR", "repair:write", 1),

    /** V5 50→60 质检通过，`event_type=1`。 */
    PASS_QC("PASS_QC", "qc:inspect", 1),

    /** V6 60→70 交付签收，`event_type=1`。 */
    DELIVER("DELIVER", "order:deliver", 1),

    /** R1 50→40 质检不合格退回，`event_type=2`。 */
    QC_RETURN("QC_RETURN", "qc:return", 2),

    /** R2 30→20 要求补充诊断，`event_type=2`。 */
    REQUEST_MORE_DIAGNOSIS("REQUEST_MORE_DIAGNOSIS", "diagnosis:write", 2),

    /** B1~B5 逐级回退（一码五边），`event_type=3`。 */
    ROLLBACK_STEP("ROLLBACK_STEP", "order:rollback", 3),

    /** E1 30→60 NFF 异常结案，`event_type=4`。 */
    NFF_CLOSE("NFF_CLOSE", "diagnosis:write", 4),

    /** E2 30→80 客户拒修 / 不可维修，`event_type=4`。 */
    REFUSE_REPAIR("REFUSE_REPAIR", "order:cancel", 4),

    /** E3 10→80 撤单 / 重复单，`event_type=4`。 */
    CANCEL_EARLY("CANCEL_EARLY", "order:cancel", 4),

    /** E4 20→80 诊断阶段撤单，`event_type=4`。 */
    CANCEL_DIAGNOSING("CANCEL_DIAGNOSING", "order:cancel", 4);

    /** 动作码原字符串（落 `order_status_log.action`，`VARCHAR(32)`，最长 23 字符未溢出）。 */
    private final String code;

    /** 执行该动作所需的**最小权限码**（`api-spec §4.1` 注册表内的码）。 */
    private final String permissionCode;

    /** 该动作写流水时的 `event_type`（1 正向 / 2 退回 / 3 回退 / 4 异常）。 */
    private final int eventType;

    OrderAction(String code, String permissionCode, int eventType) {
        this.code = code;
        this.permissionCode = permissionCode;
        this.eventType = eventType;
    }

    /** 动作码原字符串。 */
    public String getCode() {
        return code;
    }

    /** 最小权限码。 */
    public String getPermissionCode() {
        return permissionCode;
    }

    /** 流水 `event_type`（1/2/3/4）。 */
    public int getEventType() {
        return eventType;
    }

    /**
     * 该动作是否要求非空 `reason`（回退 / 退回 / 异常结案 / 取消，`V3:98` 注释口径）。
     *
     * <p>以 `event_type` 单键推导，避免每个动作各写一份布尔值而产生第二真相源。
     */
    public boolean isReasonRequired() {
        return eventType != 1;
    }

    /**
     * 动作码闭集总数（= 13，`07 §3.3 A2` / `api-spec §11.1 ③`）。
     *
     * @return 动作码数量
     */
    public static int actionCount() {
        return values().length;
    }

    /**
     * 全部动作码字符串（按声明顺序）。
     *
     * @return 不可变列表
     */
    public static List<String> allCodes() {
        return java.util.Arrays.stream(values()).map(OrderAction::getCode).toList();
    }

    /**
     * 非空副作用集合。
     *
     * @param sideEffects 副作用（可为空）
     * @return 不可变副本；参数为 null 时返回空集
     */
    static Set<SideEffect> copyOf(SideEffect... sideEffects) {
        if (sideEffects == null || sideEffects.length == 0) {
            return Set.of();
        }
        EnumSet<SideEffect> set = EnumSet.noneOf(SideEffect.class);
        set.addAll(List.of(sideEffects));
        return java.util.Collections.unmodifiableSet(set);
    }
}
