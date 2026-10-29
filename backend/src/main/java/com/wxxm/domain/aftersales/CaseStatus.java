package com.wxxm.domain.aftersales;

import com.baomidou.mybatisplus.annotation.EnumValue;

/**
 * 售后事件五态（`docs/design/09-db-schema.md §4.9`；DDL `V7:81` 的 `ck_asc_status`）。
 *
 * <p>**独立于工单状态机**：售后事件挂在已交付/已取消单上，其流转**永不改原单状态**（`A-I1`、
 * `ADR-0021`「已交付后的问题走 `after_sales_case`，不复活工单」）。因此本枚举**不得**与
 * {@link com.wxxm.domain.order.OrderStatus} 合并，也不得复用 `OrderStateMachine` 的边表。
 *
 * <p>纯 Java，无 Spring 依赖（可脱离上下文单测）。DB 落 `TINYINT`（`@EnumValue` 标在 {@link #code}）。
 */
public enum CaseStatus {

    /** 1 待处理。 */
    OPEN(1, "待处理"),
    /** 2 处理中。 */
    PROCESSING(2, "处理中"),
    /** 3 待客户。 */
    WAIT_CUSTOMER(3, "待客户"),
    /** 4 已关闭（终态；`closed_at` + `close_note` 必填，`ck_asc_closed`）。 */
    CLOSED(4, "已关闭"),
    /** 5 已拒绝（终态）。 */
    REJECTED(5, "已拒绝");

    /** 落库码（`after_sales_case.status`）。 */
    @EnumValue
    private final int code;

    /** 中文展示名（`statusLabel`；不参与任何判定）。 */
    private final String displayName;

    CaseStatus(int code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    /** 落库码。 */
    public int getCode() {
        return code;
    }

    /** 出网字符串码（与枚举名同形，契约 §7 ⑩ `status`）。 */
    public String getLabel() {
        return name();
    }

    /** 中文展示名。 */
    public String getDisplayName() {
        return displayName;
    }

    /**
     * 是否终态（`CLOSED` / `REJECTED`）。
     *
     * <p>终态收任何动作 → `4402`（契约 §7 ⑥）；DB 侧 `trg_after_sales_case_bu` 同时冻结内容列
     * —— 「服务层拒绝」与「库层冻结」是两道独立防线，不得只留一道。
     */
    public boolean isTerminal() {
        return this == CLOSED || this == REJECTED;
    }

    /**
     * 是否活跃（`active_case` 生成列的同一集合：`status IN (1,2,3)`）。
     *
     * <p>`uk_asc_active` 用它表达"同单同类型活跃事件唯一"；这里的集合必须与 DDL 的
     * `IF(status IN (1,2,3),1,NULL)` **逐字一致**，否则服务层预检与库约束会不同步。
     */
    public boolean isActive() {
        return this == OPEN || this == PROCESSING || this == WAIT_CUSTOMER;
    }

    /**
     * 由落库码反查（库内数据异常时 `fail-loud`，不静默映射成某个默认态）。
     *
     * @param code 落库码
     * @return 枚举
     * @throws IllegalArgumentException 码不在闭集内（数据被绕过写坏）
     */
    public static CaseStatus of(Integer code) {
        if (code != null) {
            for (CaseStatus status : values()) {
                if (status.code == code) {
                    return status;
                }
            }
        }
        throw new IllegalArgumentException("after_sales_case.status 非法：" + code);
    }
}
