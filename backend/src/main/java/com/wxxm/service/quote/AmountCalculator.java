package com.wxxm.service.quote;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * 报价金额计算（**纯函数**，`docs/api/endpoints-quote-part.md §1` 的六步写死顺序）。
 *
 * <p>顺序不可交换（税基 = **折后**实收额）：
 * <pre>
 * ① amount_i        = HALF_UP(unit_price_i × qty_i, 2)     行级 DECIMAL(12,2)
 * ② amount_net_raw  = Σ amount_i
 * ③ discount_amount = discountPct>0 ? HALF_UP(net_raw × pct/100, 2) : 请求值
 * ④ amount_net      = net_raw − discount_amount             (&lt;0 → 拒绝)
 * ⑤ tax_amount      = HALF_UP(amount_net × tax_rate, 2)
 * ⑥ amount_gross    = amount_net + tax_amount              (ck_qv_gross 兜底)
 * </pre>
 *
 * <p>全 `BigDecimal` + {@link RoundingMode#HALF_UP}，比较用 `compareTo`，**禁 `float` / `double`**
 * （`09 §1.5`：浮点尾差会让 `ck_qv_gross` 随机报错）。
 */
public final class AmountCalculator {

    /** 金额精度（行级与汇总级都 2 位小数）。 */
    public static final int SCALE = 2;

    private AmountCalculator() {
    }

    /**
     * 计算前的一行（`name`/`unit` 已由服务端按配件主数据覆盖）。
     *
     * @param lineNo    行号（1 起连续）
     * @param itemType  1 工时 / 2 配件 / 3 其他
     * @param partId    配件 id（`itemType=2` 必填）
     * @param name      名称快照
     * @param unit      单位快照
     * @param unitPrice 单价（`DECIMAL(12,2)`）
     * @param qty       数量（`> 0`）
     */
    public record InputLine(int lineNo, int itemType, Long partId, String name, String unit,
                            BigDecimal unitPrice, BigDecimal qty) {
    }

    /**
     * 计算后的一行。
     *
     * @param lineNo    行号
     * @param itemType  1 工时 / 2 配件 / 3 其他
     * @param partId    配件 id（可空）
     * @param name      名称快照
     * @param unit      单位快照
     * @param unitPrice 单价
     * @param qty       数量
     * @param amount    行金额 `HALF_UP(unit_price × qty, 2)`
     */
    public record LineAmount(int lineNo, int itemType, Long partId, String name, String unit,
                             BigDecimal unitPrice, BigDecimal qty, BigDecimal amount) {
    }

    /**
     * 计算结果。
     *
     * @param lines          行明细（保持入参顺序）
     * @param amountNetRaw   折前合计
     * @param discountAmount 折扣金额
     * @param amountNet      折后净额
     * @param taxAmount      税额
     * @param amountGross    总额（= net + tax，`ck_qv_gross`）
     * @param taxRate        税率
     * @param discountPct    折扣百分比
     */
    public record Totals(List<LineAmount> lines, BigDecimal amountNetRaw, BigDecimal discountAmount,
                         BigDecimal amountNet, BigDecimal taxAmount, BigDecimal amountGross,
                         BigDecimal taxRate, BigDecimal discountPct) {
    }

    /**
     * 按六步顺序计算。
     *
     * @param lines          行（非空，≤100）
     * @param taxRate        税率 `[0,1]`
     * @param discountPct    折扣百分比 `[0,100]`（可为 0）
     * @param discountAmount 折扣金额（可为 0；与 `discountPct` 互斥）
     * @return 结果
     * @throws IllegalArgumentException 入参不满足金额口径（调用方应先给出 400 的友好消息）
     */
    public static Totals compute(List<InputLine> lines, BigDecimal taxRate,
                                 BigDecimal discountPct, BigDecimal discountAmount) {
        if (lines == null || lines.isEmpty()) {
            throw new IllegalArgumentException("items 不能为空");
        }
        BigDecimal rate = nullSafe(taxRate);
        BigDecimal pct = nullSafe(discountPct);
        BigDecimal explicitDiscount = nullSafe(discountAmount);
        if (rate.compareTo(BigDecimal.ZERO) < 0 || rate.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("taxRate 必须在 0 ~ 1 之间");
        }
        if (pct.compareTo(BigDecimal.ZERO) < 0 || pct.compareTo(new BigDecimal("100")) > 0) {
            throw new IllegalArgumentException("discountPct 必须在 0 ~ 100 之间");
        }
        if (pct.compareTo(BigDecimal.ZERO) > 0 && explicitDiscount.compareTo(BigDecimal.ZERO) > 0) {
            throw new IllegalArgumentException("discountPct 与 discountAmount 只能二选一");
        }

        List<LineAmount> computed = new ArrayList<>(lines.size());
        BigDecimal netRaw = BigDecimal.ZERO;
        for (InputLine line : lines) {
            // ① 行金额：先乘再 HALF_UP 到 2 位（不是先舍入单价/数量）
            BigDecimal amount = nullSafe(line.unitPrice()).multiply(nullSafe(line.qty()))
                    .setScale(SCALE, RoundingMode.HALF_UP);
            netRaw = netRaw.add(amount);
            computed.add(new LineAmount(line.lineNo(), line.itemType(), line.partId(), line.name(), line.unit(),
                    nullSafe(line.unitPrice()).setScale(SCALE, RoundingMode.HALF_UP),
                    nullSafe(line.qty()).setScale(SCALE, RoundingMode.HALF_UP), amount));
        }
        // ② net_raw 汇总（保持 2 位，避免 DECIMAL(14,2) 隐式进位差异）
        netRaw = netRaw.setScale(SCALE, RoundingMode.HALF_UP);

        // ③ 折扣：pct>0 时由服务端算（客户端不得同时给金额）
        BigDecimal discount = pct.compareTo(BigDecimal.ZERO) > 0
                ? netRaw.multiply(pct).divide(new BigDecimal("100"), SCALE, RoundingMode.HALF_UP)
                : explicitDiscount.setScale(SCALE, RoundingMode.HALF_UP);

        // ④ 净额：不能为负（amount_net >= 0 是 ck_qv_amount 的前提）
        BigDecimal net = netRaw.subtract(discount);
        if (net.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("折扣金额超过折前合计，净额不能为负");
        }
        net = net.setScale(SCALE, RoundingMode.HALF_UP);

        // ⑤ 税：税基是折后净额
        BigDecimal tax = net.multiply(rate).setScale(SCALE, RoundingMode.HALF_UP);

        // ⑥ 总额：net + tax（与 ck_qv_gross 完全同式，避免"Java 算的与 CHECK 判的不一致"）
        BigDecimal gross = net.add(tax).setScale(SCALE, RoundingMode.HALF_UP);

        return new Totals(List.copyOf(computed), netRaw, discount, net, tax, gross,
                rate.setScale(4, RoundingMode.HALF_UP), pct.setScale(SCALE, RoundingMode.HALF_UP));
    }

    /**
     * 金额 → 2 位小数字符串（出网与快照统一口径，`api-spec §1`）。
     *
     * @param value 金额（可空）
     * @return `"x.xx"`；null 返回 `"0.00"`
     */
    public static String money(BigDecimal value) {
        return nullSafe(value).setScale(SCALE, RoundingMode.HALF_UP).toPlainString();
    }

    /**
     * 税率 → 4 位小数字符串（快照口径，`endpoints-quote-part §1`）。
     *
     * @param value 税率
     * @return `"0.1300"`
     */
    public static String rate4(BigDecimal value) {
        return nullSafe(value).setScale(4, RoundingMode.HALF_UP).toPlainString();
    }

    private static BigDecimal nullSafe(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
