package com.wxxm.vo;

import java.util.List;

/**
 * 质检轮次提交回执（`docs/api/endpoints-qc-report.md §1 ⑩`）。
 *
 * @param qcCheckId    轮次 id
 * @param roundNo      轮次号（`COALESCE(MAX(round_no),0)+1`）
 * @param result       派生结果 0/1/2（**不是客户端传的**）
 * @param resultLabel  `ONGOING`/`PASSED`/`FAILED`
 * @param failedItems  不合格项（`checkCode` + `remark`）
 * @param pendingItems 待判定项（仅 `checkCode`）
 */
public record QcSubmittedVO(Long qcCheckId,
                            int roundNo,
                            int result,
                            String resultLabel,
                            List<FailedItem> failedItems,
                            List<PendingItem> pendingItems) {

    /**
     * 不合格项。
     *
     * @param checkCode 检查项码
     * @param remark    不合格说明（`ck_qci_fail_remark` 保证非空）
     */
    public record FailedItem(String checkCode, String remark) {
    }

    /**
     * 待判定项。
     *
     * @param checkCode 检查项码
     */
    public record PendingItem(String checkCode) {
    }
}
