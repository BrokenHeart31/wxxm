package com.wxxm.service.qc;

import java.util.List;

/**
 * 必检项**闭集**（`docs/api/endpoints-qc-report.md §1 ⑤③` 的"必检项覆盖度"）。
 *
 * <p><b>⚠️ 这是首版闭集假设，必须知道的边界（`AGENTS §7.2`、`api-spec §11.2 V9-2`）：</b>
 * <ul>
 *   <li>**全库没有任何表定义 `check_code` 闭集**——`V6` 只有 `qc_item.check_code VARCHAR(32)`，
 *       没有 `qc_template` 表。因此"必检项齐全"**只能在服务层校验，不是数据库保证**；</li>
 *   <li>契约 `endpoints-qc-report.md §1` 写的是 **6 项**首版闭集，本轮按主理人裁决实现
 *       **4 项**（`APPEARANCE` / `FUNCTION` / `BATTERY` / `SCREEN`）——这 4 项是首版可交付的闭集，
 *       缺的 2 项在 `V9-2`（是否建 `qc_template` 表）落地时补齐；
 *   <li>改动本常量会影响"缺项 → `4103` + `data.missingCodes[]`"的判定结果，属于**契约变更**
 *       （必须先改文档，再改本类），不要在测试里另建一份闭集副本。</li>
 * </ul>
 *
 * <p>闭集顺序即"缺项提示"的输出顺序，**不要**改成 `Set`（`HashSet` 迭代顺序不稳定，会让
 * `data.missingCodes[]` 的顺序随机漂移）。
 */
public final class CheckCodes {

    /** 外观检查。 */
    public static final String APPEARANCE = "APPEARANCE";
    /** 功能检查。 */
    public static final String FUNCTION = "FUNCTION";
    /** 电池检查。 */
    public static final String BATTERY = "BATTERY";
    /** 屏幕检查。 */
    public static final String SCREEN = "SCREEN";

    /**
     * 首版必检项闭集（**4 项**，顺序即输出顺序）。
     *
     * <p>不可变；调用方只读。
     */
    public static final List<String> ALL = List.of(APPEARANCE, FUNCTION, BATTERY, SCREEN);

    private CheckCodes() {
    }

    /**
     * 是否为闭集内的检查项码。
     *
     * @param code 检查项码（可空）
     * @return 是否属于闭集
     */
    public static boolean contains(String code) {
        return code != null && ALL.contains(code);
    }

    /**
     * 请求里缺失的必检项（按 {@link #ALL} 的顺序）。
     *
     * @param requestedCodes 本次提交出现的检查项码集合（可空按"全缺"处理）
     * @return 缺失项列表；空列表表示覆盖完整
     */
    public static List<String> missingFrom(Iterable<String> requestedCodes) {
        java.util.Set<String> provided = new java.util.LinkedHashSet<>();
        if (requestedCodes != null) {
            for (String code : requestedCodes) {
                if (code != null) {
                    provided.add(code);
                }
            }
        }
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (String required : ALL) {
            if (!provided.contains(required)) {
                missing.add(required);
            }
        }
        return List.copyOf(missing);
    }
}
