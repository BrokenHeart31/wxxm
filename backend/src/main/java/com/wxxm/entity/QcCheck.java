package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `qc_check` 映射（DDL `V6__qc_report.sql` §3.18，**只插入，已提交轮次只读**）。
 *
 * <p>两条与本表有关的硬约束：
 * <ol>
 *   <li>`ck_qc_checked`：`result <> 0` 时 `inspector` 与 `checked_at` **必须同时非空** → INSERT 时一次写全，
 *       **不许**先插 `result=0` 再 UPDATE（`endpoints-qc-report.md §1 ⑧`）；</li>
 *   <li>`uk_qc_order_round(order_id, round_no)`：`round_no` 必须 `COALESCE(MAX(round_no),0)+1` 且同事务内查，
 *       撞键 → 重试 1 次，仍冲突 → `409`+`4202`+`CONCURRENT_INSERT_CONFLICT`。</li>
 * </ol>
 *
 * <p>**历史轮次绝对不 UPDATE**（`07 §3.5`）：第一次不合格的结论是事实，退回后开新一轮新行。
 * 因此本实体没有 `updated*` 的写路径用途——只用于 INSERT 与读取投影。
 */
public class QcCheck {

    public Long id;
    public Long orderId;
    /** 轮次（1 起，`uk_qc_order_round`）。 */
    public Integer roundNo;
    /** 派生值：0 进行中 / 1 通过 / 2 不通过（见 `QcResultDeriver`）。 */
    public Integer result;
    /** 质检员 username（= 令牌主体，不由客户端给）。 */
    public String inspector;
    /** 质检完成时间（服务端赋值）。 */
    public LocalDateTime checkedAt;
    public String remark;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
