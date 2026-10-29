package com.wxxm.service.rule;

/**
 * 保修结论三态 + 特批（`endpoints-order.md:10` 出网枚举；DDL `ck_ro_warranty_status` `0..3`）。
 *
 * <p>**三态严格区分**（`docs/design/11-p2-core-loop-arch.md §4.2` 硬要求 ②）：
 * <ul>
 *   <li>{@link #PENDING}（未录入 / 待判定）—— 缺输入或需人工裁决，**阻断进 S40**；</li>
 *   <li>{@link #OUT_OF_WARRANTY}（不合格结论）；</li>
 *   <li>{@link #IN_WARRANTY} / {@link #WAIVED}（可收费为 0）。</li>
 * </ul>
 * 把"缺输入"静默判成 {@code OUT_OF_WARRANTY} 是**缺陷**，不是保守估计。
 */
public enum WarrantyStatus {

    /** 0 待判定（缺输入或已交由人工裁决）。 */
    PENDING(0, "PENDING"),
    /** 1 在保。 */
    IN_WARRANTY(1, "IN_WARRANTY"),
    /** 2 已超保。 */
    OUT_OF_WARRANTY(2, "OUT_OF_WARRANTY"),
    /** 3 特批（超保但经正式授权例外）。 */
    WAIVED(3, "WAIVED");

    private final int code;
    private final String label;

    WarrantyStatus(int code, String label) {
        this.code = code;
        this.label = label;
    }

    /** 落库码（`repair_order.warranty_status`）。 */
    public int getCode() {
        return code;
    }

    /** 出网字符串码。 */
    public String getLabel() {
        return label;
    }

    /** 是否"客户应付 0 元"（在保或特批，`C-34`：`warranty_status IN (1,3)`）。 */
    public boolean isFreeOfCharge() {
        return this == IN_WARRANTY || this == WAIVED;
    }

    /**
     * 按落库码查枚举。
     *
     * @param code 落库码 0~3
     * @return 枚举
     * @throws IllegalArgumentException 码值越界
     */
    public static WarrantyStatus of(int code) {
        for (WarrantyStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        throw new IllegalArgumentException("未知保修状态码：" + code);
    }

    /**
     * 按可空落库码查枚举。
     *
     * @param code 落库码（可空）
     * @return 枚举；null 输入返回 null
     */
    public static WarrantyStatus ofNullable(Integer code) {
        return code == null ? null : of(code);
    }
}
