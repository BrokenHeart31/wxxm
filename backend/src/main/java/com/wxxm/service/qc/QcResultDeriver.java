package com.wxxm.service.qc;

import java.util.List;

/**
 * `qc_check.result` 的**派生纯函数**（`docs/api/endpoints-qc-report.md §1` 的派生表、`09 §3.18`）。
 *
 * <p>**`result` 是派生值，绝不接受客户端输入**（契约 §1 ④ 把 `result` 列在"只读/禁止"里）。
 * 派生规则写死三条，顺序敏感：
 * <ol>
 *   <li>至少 1 项 `conclusion=2 FAIL` → `2 FAILED`（**优先于待判定**：有明确不合格就不该是"进行中"）；</li>
 *   <li>无 `FAIL`，且至少 1 项 `conclusion=3 PENDING` → `0 ONGOING`（存在待判定必须保持 0，
 *       否则 `trg_qc_check_bu` 会拒绝 `result=1` + 存在 `conclusion=3`）；</li>
 *   <li>全部 `conclusion=1 PASS` → `1 PASSED`。</li>
 * </ol>
 *
 * <p>**空清单直接拒绝**（抛 {@link IllegalArgumentException}）：`CHECK_CODES` 覆盖度校验在前，
 * 空清单永远不该走到这里；若走到，说明调用方漏了覆盖度校验——让它响，不要返回一个"看起来成功"的值。
 *
 * <p>纯 Java、无 Spring、无 IO，可脱离上下文单测（`AGENTS §7.2.5`）。
 */
public final class QcResultDeriver {

    /** `0 ONGOING` 进行中。 */
    public static final int ONGOING = 0;
    /** `1 PASSED` 通过。 */
    public static final int PASSED = 1;
    /** `2 FAILED` 不通过。 */
    public static final int FAILED = 2;

    /** `conclusion` 合格。 */
    public static final int CONCLUSION_PASS = 1;
    /** `conclusion` 不合格。 */
    public static final int CONCLUSION_FAIL = 2;
    /** `conclusion` 待判定。 */
    public static final int CONCLUSION_PENDING = 3;

    private QcResultDeriver() {
    }

    /**
     * 由明细结论派生轮次结果。
     *
     * @param conclusions 各明细的 `conclusion`（`1`/`2`/`3`，非空）
     * @return `0` 进行中 / `1` 通过 / `2` 不通过
     * @throws IllegalArgumentException 清单为空或含闭集外结论值
     */
    public static int derive(List<Integer> conclusions) {
        if (conclusions == null || conclusions.isEmpty()) {
            throw new IllegalArgumentException("质检明细不能为空，无法派生 qc_check.result");
        }
        boolean anyFail = false;
        boolean anyPending = false;
        for (Integer conclusion : conclusions) {
            if (conclusion == null) {
                throw new IllegalArgumentException("质检明细的 conclusion 不可为空");
            }
            switch (conclusion) {
                case CONCLUSION_PASS -> {
                    // 合格不改变任何标志位
                }
                case CONCLUSION_FAIL -> anyFail = true;
                case CONCLUSION_PENDING -> anyPending = true;
                default -> throw new IllegalArgumentException("conclusion 不在闭集 {1,2,3} 内：" + conclusion);
            }
        }
        // ① 有明确不合格 → FAILED（优先于"仍有待判定"）
        if (anyFail) {
            return FAILED;
        }
        // ② 无不合格但仍有待判定 → 保持 ONGOING（trg_qc_check_bu 拒绝 1 + conclusion=3）
        if (anyPending) {
            return ONGOING;
        }
        // ③ 全部合格
        return PASSED;
    }

    /**
     * 派生结果 → 出网字符串码（`qcResult` 枚举：`ONGOING`/`PASSED`/`FAILED`）。
     *
     * @param result 0/1/2
     * @return 字符串码
     */
    public static String label(Integer result) {
        if (result == null) {
            return null;
        }
        return switch (result) {
            case ONGOING -> "ONGOING";
            case PASSED -> "PASSED";
            case FAILED -> "FAILED";
            default -> String.valueOf(result);
        };
    }

    /**
     * `conclusion` 出网字符串码（`PASS`/`FAIL`/`PENDING`）。
     *
     * @param conclusion 1/2/3
     * @return 字符串码
     */
    public static String conclusionLabel(Integer conclusion) {
        if (conclusion == null) {
            return null;
        }
        return switch (conclusion) {
            case CONCLUSION_PASS -> "PASS";
            case CONCLUSION_FAIL -> "FAIL";
            case CONCLUSION_PENDING -> "PENDING";
            default -> String.valueOf(conclusion);
        };
    }
}
