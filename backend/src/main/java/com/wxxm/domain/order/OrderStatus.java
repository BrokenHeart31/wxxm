package com.wxxm.domain.order;

import com.baomidou.mybatisplus.annotation.EnumValue;

/**
 * 工单八态（`docs/design/07-domain-arch.md` §3.1；DDL `V3:73` 的 `ck_ro_status`）。
 *
 * <p>**纯 Java，无 Spring 依赖**（`AGENTS §7.2.5`）：可脱离 Spring 上下文直接单测。
 * DB 侧落 `TINYINT`（`@EnumValue` 标注在 {@link #code} 上），出网一律字符串码（`api-spec §1` 枚举约定）。
 *
 * <p>终态闭集：{@link #DELIVERED} / {@link #CANCELLED}。二者**无任何业务出边**
 * （`07 §3.1` 终态语义 + `ADR-0037` 删除 B6 敏感回退）。
 */
public enum OrderStatus {

    /** 10 已受理（建单即此态）。 */
    RECEIVED(10, "已受理"),
    /** 20 诊断中。 */
    DIAGNOSING(20, "诊断中"),
    /** 30 待客户确认（诊断已提交，报价待确认）。 */
    PENDING_APPROVAL(30, "待客户确认"),
    /** 40 维修中（报价已确认）。 */
    REPAIRING(40, "维修中"),
    /** 50 待质检（维修完成）。 */
    QC_PENDING(50, "待质检"),
    /** 60 待交付（质检通过或 NFF 关闭）。 */
    READY(60, "待交付"),
    /** 70 已交付（终态）。 */
    DELIVERED(70, "已交付"),
    /** 80 已取消（终态）。 */
    CANCELLED(80, "已取消");

    /** 落库码（`repair_order.status`，`TINYINT`）。 */
    @EnumValue
    private final int code;

    /** 中文展示名（出网 `statusLabel`；**不参与任何判定**）。 */
    private final String displayName;

    OrderStatus(int code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    /** 落库码。 */
    public int getCode() {
        return code;
    }

    /** 出网字符串码（与枚举名同形，契约 `endpoints-order.md:10`）。 */
    public String getLabel() {
        return name();
    }

    /** 中文展示名（`statusLabel`）。 */
    public String getDisplayName() {
        return displayName;
    }

    /** 是否终态（`70` / `80`）：终态收到任何 `action` 一律 `4102`。 */
    public boolean isTerminal() {
        return this == DELIVERED || this == CANCELLED;
    }

    /**
     * 按落库码查枚举。
     *
     * @param code 落库码（10/20/30/40/50/60/70/80）
     * @return 对应枚举
     * @throws IllegalArgumentException 码值不在八态闭集内（DDL 已 `CHECK`，走到这里说明代码缺陷）
     */
    public static OrderStatus of(int code) {
        for (OrderStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        throw new IllegalArgumentException("未知工单状态码：" + code);
    }

    /**
     * 按可空落库码查枚举（读库路径用）。
     *
     * @param code 落库码，可为 null
     * @return 对应枚举；null 输入返回 null（调用方自行处理"无状态"语义）
     */
    public static OrderStatus ofNullable(Integer code) {
        return code == null ? null : of(code);
    }
}
