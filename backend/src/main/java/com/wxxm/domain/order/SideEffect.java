package com.wxxm.domain.order;

/**
 * 状态迁移的**同事务副作用**闭集（`docs/api/endpoints-order.md` §10 ⑦ / §12.1）。
 *
 * <p>副作用必须与状态迁移、流水写入在**同一本地事务**内完成（`api-spec §6.2`、`P-I1`），
 * 否则会出现"状态已变但报价仍有效 / 预留未释放"的窗口。
 *
 * <p>本枚举只是**声明**：具体 SQL 落点由 `OrderActionService` 按 {@link Transition#sideEffects()} 逐项执行。
 */
public enum SideEffect {

    /** 作废**草稿**报价（`status=5` + `void_reason=1`），清空指针、`quote_status=0`（B2）。 */
    VOID_DRAFT_QUOTE,

    /** 作废**已确认**报价（`status=5` + `void_reason=4`），清空指针、`quote_status=1`（B3）。 */
    VOID_CONFIRMED_QUOTE,

    /** 释放本单未结预留（台账口径聚合，`txn_type=3 RELEASE`，不写 `part_usage`）。 */
    RELEASE_RESERVATION,

    /** 作废本单报告草稿（`status=1 → 3`，B5）。 */
    VOID_REPORT_DRAFT,

    /** 需要 `payload.secondConfirm=true`，缺失 → `4108`（**仅 B3 已耗件时**，全仓唯一使用点）。 */
    REQUIRE_SECOND_CONFIRM,

    /** 写服务端常量检测费 `INSPECTION_FEE`（`REFUSE_REPAIR`；客户端不得提供）。 */
    WRITE_INSPECTION_FEE,

    /** 需要 `approval_record(decision=1)` 凭据（`NFF_CLOSE`）。 */
    REQUIRE_APPROVAL
}
