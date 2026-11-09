# 归档：ADR-0076（迁移账号增加 ALTER，已实施并冻结）

> 归档原因：`DECISIONS.md` 触及 300 行预算。本决策已全量落地在
> `db/scripts/provision-migrator.sh`（9 项权限）与 `verify-migrator-denials.sh`（拒绝项断言）中，
> 正文冻结于此，`DECISIONS.md` 保留 ID + 一行索引。

## ADR-0076 · 迁移账号增加 `ALTER`（仅本 schema；仍无 `DROP`/全局权限）
- **Status**: Accepted · **Date**: 2026-11-05 · 替代 `ADR-0056` 的"8 项权限"为"9 项权限"
- **Context**: V14 需给 `model_call_log` 增 13 列；V1~V13 从未使用 `ALTER`，`wxxm_migrator` 未被授予该权限。另有两种规避方案（新开扩展表 / 重建表）都会破坏"一次调用一行自证"的审计口径或造成数据丢失。
- **Decision**: 迁移账号在**原 schema 白名单**内增加 `ALTER`（`provision-migrator.sh` 的 `PRIVILEGES` 由 8 项改 9 项）；仍**无** `DROP`、`TRUNCATE`、`CREATE VIEW`、无 `ON *.*`、无 `GRANT OPTION`。`verify-migrator-denials.sh` 不再断言 ALTER 被拒，改为继续断言 `DROP`/`TRUNCATE`/`CREATE VIEW` 被拒。存量账号必须由管理员**显式重跑** `provision-migrator.sh`；未扩权时 V14 以 `1142` fail-loud。
- **补充（同日实施）**：`migrate.sh` / `provision-migrator.sh` 的库名白名单按前缀增加 **`wxxm_e2e_*`**（`T-P321` 浏览器 E2E 专用隔离 schema），并要求显式 `WXXM_ALLOW_ISOLATED=1`；`wxxm`/`lims`/`mysql`/`sys` 及任何其它名字仍一律拒绝。起因：E2E 隔离库停在 V13 时无法用受控账号迁移，只能靠 root 旁路，等于在 E2E 场景绕过了 `ADR-0056`。本轮 V14 在 `wxxm_e2e_2026110402` 已由 `wxxm_migrator` 在 `UNLOCK → migrate → LOCK` 窗口内完成（31 表 / 7 触发器）。
- **Consequences**: 迁移面扩大一项（可改表结构，但仍不能跨 schema、不能删表/删库）；多一个受控白名单前缀（仍非通配、仍需显式开关）；变更可审计性依赖 Flyway 历史与 `db/migrations/` 版本文件，不依赖账号权限本身。
- **排除**: 用 root 执行 V14（违反 `ADR-0056`）；新建 `assistant_call_route` 扩展表（拆散单行审计、统计需 join）；`CREATE TABLE ... LIKE` + 拷贝重建（丢历史行且同样需要 DROP）；把任意库名加入白名单。
