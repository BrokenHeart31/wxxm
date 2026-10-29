package com.wxxm.service.rule;

import java.time.LocalDate;
import java.util.List;

/**
 * 保修规则引擎（`T-P106`）：**纯函数，无 Spring 依赖**，可脱离上下文单测。
 *
 * <p>七组规则严格照 `docs/design/11-p2-core-loop-arch.md §4.2 T-P215` 表（唯一权威），
 * 测试矩阵见 `docs/design/12-p2-contract-deltas.md §8`。
 *
 * <p>**三条硬约束（违反即缺陷）**：
 * <ol>
 *   <li>到期日 = {@code purchaseDate.plusMonths(warrantyMonths)} —— **日历月**语义。
 *       **禁止** {@code ChronoUnit.DAYS.between(...) / 30} 之类的近似：月末与闰年会漂移
 *       （1 月 31 日 + 1 月 ≠ 3 月 3 日，天数近似会算成 2 月 28/29 日附近的两个不同答案）；</li>
 *   <li>比较一律 {@code isAfter} / {@code isEqual}：`end_date == today` **算在保**（`W-02`），
 *       写成 `today.isBefore(end)` 取反会把到期当日判成超保；</li>
 *   <li>三态严格区分：「未录入（阻断进 S40）」{@code PENDING} ≠ 「不合格（结论）」{@code OUT_OF_WARRANTY}。
 *       缺输入时**不得**静默判超保。</li>
 * </ol>
 *
 * <p>本类**不读库、不写库**：`hasWaiverApproval` 由调用方（`WarrantyService`）查
 * `approval_record(biz_type=4, decision=1)` 后传入，从而让 `W-01`~`W-06` 六组完全离线可测。
 */
public final class WarrantyEngine {

    private WarrantyEngine() {
    }

    /**
     * 判定保修状态。
     *
     * @param input 判定输入（`today` 必须显式注入，引擎内不读系统时钟）
     * @return 判定结果（含规则码、人话依据、缺失项、到期日）
     * @throws IllegalArgumentException `warrantyMonths < 0`（DDL `ck_device_warranty` 已禁止，属代码缺陷）
     */
    public static WarrantyVerdict evaluate(WarrantyInput input) {
        LocalDate purchaseDate = input.purchaseDate();
        LocalDate today = input.today();

        // W-04：购买日期未录入 → 待判定（不可计算到期日）
        if (purchaseDate == null) {
            return new WarrantyVerdict(WarrantyStatus.PENDING, WarrantyRuleCode.W_04,
                    WarrantyRuleCode.W_04.getMeaning() + "，无法计算质保到期日，需人工裁决",
                    List.of("purchaseDate"), null);
        }

        // W-05：质保月数未录入 → 待判定
        Integer months = input.warrantyMonths();
        if (months == null) {
            return new WarrantyVerdict(WarrantyStatus.PENDING, WarrantyRuleCode.W_05,
                    WarrantyRuleCode.W_05.getMeaning() + "，无法计算质保到期日，需人工裁决",
                    List.of("warrantyMonths"), null);
        }
        if (months < 0) {
            throw new IllegalArgumentException("warrantyMonths 不得为负：" + months);
        }

        // 日历月语义：LocalDate.plusMonths（月末/闰年由 JDK 按日历规则处理，禁天数近似）
        LocalDate expiresAt = purchaseDate.plusMonths(months);

        // W-06：购买渠道未核验 → 待判定（渠道缺失时不判超保，避免"未录入"被当成"不合格"）
        if (input.purchaseChannel() == null || input.purchaseChannel().isBlank()) {
            return new WarrantyVerdict(WarrantyStatus.PENDING, WarrantyRuleCode.W_06,
                    WarrantyRuleCode.W_06.getMeaning() + "（质保到期日 " + expiresAt + "），需人工裁决",
                    List.of("purchaseChannel"), expiresAt);
        }

        // W-01：未到期（到期日严格晚于今天）
        if (expiresAt.isAfter(today)) {
            return new WarrantyVerdict(WarrantyStatus.IN_WARRANTY, WarrantyRuleCode.W_01,
                    WarrantyRuleCode.W_01.getMeaning() + "：质保到期日 " + expiresAt
                            + "，基准日 " + today + " 未超过到期日",
                    List.of(), expiresAt);
        }

        // W-02：到期当日（含当日 → 仍在保）
        if (expiresAt.isEqual(today)) {
            return new WarrantyVerdict(WarrantyStatus.IN_WARRANTY, WarrantyRuleCode.W_02,
                    WarrantyRuleCode.W_02.getMeaning() + "：质保到期日 " + expiresAt
                            + " 与基准日 " + today + " 同一日",
                    List.of(), expiresAt);
        }

        // 已超保：先按 W-07 查正式授权例外，无授权则结论为超保（W-03）
        if (input.hasWaiverApproval()) {
            return new WarrantyVerdict(WarrantyStatus.WAIVED, WarrantyRuleCode.W_07,
                    WarrantyRuleCode.W_07.getMeaning() + "：质保到期日 " + expiresAt
                            + " 早于基准日 " + today + "，且存在 biz_type=4 的通过审批",
                    List.of(), expiresAt);
        }
        return new WarrantyVerdict(WarrantyStatus.OUT_OF_WARRANTY, WarrantyRuleCode.W_03,
                WarrantyRuleCode.W_03.getMeaning() + "：质保到期日 " + expiresAt
                        + " 早于基准日 " + today,
                List.of(), expiresAt);
    }

    /**
     * 便捷入口（省掉构造 {@link WarrantyInput} 的样板，参数语义同 {@link #evaluate(WarrantyInput)}）。
     *
     * @param purchaseDate       购买日期（可空）
     * @param warrantyMonths     质保月数（可空）
     * @param purchaseChannel    购买渠道（可空）
     * @param today              判定基准日（必填）
     * @param hasWaiverApproval  是否存在 `biz_type=4, decision=1` 审批
     * @return 判定结果
     */
    public static WarrantyVerdict evaluate(LocalDate purchaseDate, Integer warrantyMonths, String purchaseChannel,
                                          LocalDate today, boolean hasWaiverApproval) {
        return evaluate(new WarrantyInput(purchaseDate, warrantyMonths, purchaseChannel, today, hasWaiverApproval));
    }

    /**
     * 质保到期日（供 `DELIVER` 落 `warranty_end_at` 复用同一口径）。
     *
     * @param purchaseDate   购买日期（可空）
     * @param warrantyMonths 质保月数（可空）
     * @return 到期日；任一输入缺失返回 null
     */
    public static LocalDate expiresAt(LocalDate purchaseDate, Integer warrantyMonths) {
        if (purchaseDate == null || warrantyMonths == null || warrantyMonths < 0) {
            return null;
        }
        return purchaseDate.plusMonths(warrantyMonths);
    }
}
