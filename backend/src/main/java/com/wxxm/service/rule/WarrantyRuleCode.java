package com.wxxm.service.rule;

/**
 * 保修规则码闭集（`W-01`~`W-07`，`docs/design/11-p2-core-loop-arch.md §4.2 T-P215` 表 = 唯一权威）。
 *
 * <p>七组预期输出**互不重复**，且每一组都是"可解释"的：规则码进 `repair_order.warranty_rule_code`，
 * 人话依据进 `warranty_basis`（`AGENTS §7.2` 要求"判定结果可解释"）。
 */
public enum WarrantyRuleCode {

    /** W-01 购买信息齐全且未到期 → 在保。 */
    W_01("W-01", "在保：购买信息齐全且质保未到期"),
    /** W-02 到期当日（`end_date == today`）→ 在保（含当日边界）。 */
    W_02("W-02", "质保到期当日（含当日，仍在保）"),
    /** W-03 已超保（`end_date < today`）→ 超保。 */
    W_03("W-03", "已超过质保到期日"),
    /** W-04 `purchase_date` 缺失 → 待判定（阻断进 S40）。 */
    W_04("W-04", "购买日期未录入"),
    /** W-05 `warranty_months` 缺失 → 待判定。 */
    W_05("W-05", "质保月数未录入"),
    /** W-06 `purchase_channel` 缺失 → 待判定。 */
    W_06("W-06", "购买渠道未核验"),
    /** W-07 已超保但存在 `approval_record(biz_type=4, decision=1)` 正式授权 → 特批。 */
    W_07("W-07", "已超保但经正式授权特批（免收）");

    private final String code;
    private final String meaning;

    WarrantyRuleCode(String code, String meaning) {
        this.code = code;
        this.meaning = meaning;
    }

    /** 规则码字符串（`W-01` 形态，落 `warranty_rule_code`）。 */
    public String getCode() {
        return code;
    }

    /** 规则语义（写 `basis` 的前半句）。 */
    public String getMeaning() {
        return meaning;
    }
}
