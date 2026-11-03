# ADR-0034 正文归档（现行约束见 `DECISIONS.md`）

> 归档原因：规模预算（`AGENTS.md §3.4`）。**状态仍为 Accepted**，现行约束一行摘要保留在
> `DECISIONS.md`；本文保存原始完整表述。实现与验证：`OrderStateMachine`（`E1 NFF_CLOSE`）、
> `NffCloseIT` 15 条（1 正例 + 六前置逐条反例 + 审批三类反例 + 权限 2 + 状态 1 + 参数 1）。

## ADR-0034 · NFF 属异常结案：六条前置 + 主管审批

- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: v1 写了 `S30→S60` 快通道，但白名单没有该边（文档自相矛盾）。
- **Decision**: 在 `EXCEPTION` 表定义 `E1 NFF_CLOSE`；前置：状态 30 / `result=NFF` / 证据≥1 / `qc_required=false` / 无已耗件 / 报价未确认；需 `order:exception_close` 审批；否则 4104/4105/4107。
- **Consequences**: 正反例可测；NFF 不收费、不质检、不生成维修记录；重复报修以 `related_order_id` 关联并展示 NFF 历史。
- **排除**: 并入 VALID（任何代码可跳）、无证据 NFF（滥用）。
