# 已落地 ADR 正文归档：ADR-0037

> 归档日期：2026-11-02（`DECISIONS.md` 触及 300 行预算，按 `AGENTS.md §3.4` 归档**已完全落地**的决策正文）
> 现行约束摘要仍保留在 `DECISIONS.md`，本文件只保存原文以便追溯。
> 落地证据：`OrderStateMachineTest`（非法边必须被拒绝）、`POST /api/orders/{id}/actions` 的 `4101/4102` 真实 400。

---

## ADR-0037 · 已交付工单为绝对终态：删除 B6，REOPEN 降级为建单语义

- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `07 §3.1` 标 `S70` 为终态，同表又给"敏感回退→S60"且 `§3.2` 有 `B6 70→60`、`api-spec` 配了 `order:rollback:delivered`——与 `ADR-0021`「交付后走 `after_sales_case`，不复活工单」直接冲突。`S80` 写的 `REOPEN` 又不在四张边表任何一条里，违反 `ADR-0031`。
- **Decision**: ① 删除 `B6`，`ROLLBACK` 降为 B1~B5，`S70` 无任何业务出边；② 删除权限 `order:rollback:delivered`；③ `REOPEN` 改为**建单语义**（`POST /api/orders` 带 `sourceOrderId`，原单须 `S80`、同客户、24h 内），**不属于** `/orders/{id}/actions`；④ 交付后纠错三档：返修→`after_sales_case.REWORK` 新单，退款→`REFUND`，纯录入错误→管理员直线修正 + 双人审批 + `approval_record` + 流水，**不进状态机、无 HTTP 动作**。
- **Consequences**: `S70`/`S80` 的 `4102` 回到"绝对拒绝"；`07 §7` 合法边 12→11 条。代价："交付后发现签收人录错"只能走运维通道。
- **排除**: 保留 `B6` + 双人确认（解决操作风险、不解决语义错误）；`REOPEN` 进 `EXCEPTION`（80→10 会摧毁 `S80` 终态性）；新建 `order_correction` 表（`approval_record` 已够）。
