package com.wxxm.service.report;

/**
 * 报告模板码与模板版本（`docs/api/endpoints-qc-report.md §2 ④` / `⑭`）。
 *
 * <p>规则写死两条，**客户端传值一律忽略**：
 * <ul>
 *   <li>`repair_order.nff = 1` → {@link #CODE_NFF}，且 `quote_version_id` / `qc_check_id` 必须为 NULL；
 *       否则 → {@link #CODE_NORMAL}；</li>
 *   <li>`template_version` 首版是**常量** {@link #VERSION}——库里没有模板表，
 *       所以版本号不能从任何地方推导，只能写死；将来有模板表时只改这里。</li>
 * </ul>
 */
public final class ReportTemplates {

    /** 普通维修报告模板。 */
    public static final String CODE_NORMAL = "NORMAL";
    /** NFF（无故障发现）报告模板：无报价、无质检。 */
    public static final String CODE_NFF = "NFF";
    /** 首版模板版本（常量，无模板表）。 */
    public static final String VERSION = "v1";

    private ReportTemplates() {
    }

    /**
     * 按 `repair_order.nff` 决定模板码（服务端唯一判定）。
     *
     * @param nff `repair_order.nff`（1 = NFF 单；null / 0 = 普通单）
     * @return `NFF` 或 `NORMAL`
     */
    public static String codeOf(Integer nff) {
        return nff != null && nff == 1 ? CODE_NFF : CODE_NORMAL;
    }

    /**
     * 是否 NFF 单（NFF 单无报价、无质检，两个追溯列必须 NULL）。
     *
     * @param nff `repair_order.nff`
     * @return 是否 NFF
     */
    public static boolean isNff(Integer nff) {
        return nff != null && nff == 1;
    }
}
