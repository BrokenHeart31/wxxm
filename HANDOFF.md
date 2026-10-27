# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**T-P102 数据库 DDL 与单一迁移链（2026-10-27）**。

---

## 0. 三十秒版

`T-P102` 完成：**唯一迁移链 `db/migrations/V1..V8 + R__`（Flyway 12.4.0）落地 24 张表 / 7 触发器 / 6 生成列 / 65 `CHECK`，在隔离库 `wxxm_test` 首跑 9 条成功、二跑零变更；QA 61 条矩阵 55 ✅ / 3 ❌ / 3 `❌ 仅服务层`**。`wxxm_test` 已复位为 0 对象；`lims`（28 表 319 行）与 `wxxm`（0 表）全程零变化。
下一轮唯一任务：**`T-P103` API 契约首批（认证/报修/工单）**。

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | 一致性审查：9 处 C1~C9 + 15 条次要项裁决 + 6 条新 ADR | `docs/design/08-db-consistency-review.md`（617 行） |
| 2 | **数据字典唯一权威**：24 表列级定义 + 14 组枚举 + 36 条不变量映射 + 迁移清单 + 失败 runbook | `docs/design/09-db-schema.md`（1397 行） |
| 3 | 唯一迁移链 + 种子 + 工具 + 自验脚本 | `db/`（19 个文件，约 3300 行） |
| 4 | 61 条真库验收矩阵 + 执行证据 | `docs/test/2026-10-27-t-p102-test-plan.md`、`…-mysql-verification.md` |
| 5 | 治理：ADR-0037~0043、`AGENTS §4/§6.3/§9` 修订、3 条 Superseded ADR 归档 | `DECISIONS.md`（300 行，触顶）、`docs/archive/decisions/` |
| 6 | 可复用知识：7 个数据库不变量坑 + 守卫判据纪律 | `docs/knowledge/2026-10-27-db-invariant-guards.md` |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | `docs/p0-archaeology`（**已推送 GitHub**） |
| 已提交 | 本轮两个提交：领域修订 + 迁移链（见 `git log --oneline -3`） |
| 未提交 | 收尾时应为 0；以 `git status --short` 为准 |
| `_reference/lims` | **0 改动**，HEAD `f557e0c` |

## 3. 测试真实运行情况

| 项 | 结果 |
|---|---|
| 首次迁移 | ✅ `Successfully applied 9 migrations`（2.1s） |
| 二次迁移 | ✅ `up to date. No migration necessary.`，前后指纹 diff 为空 |
| 61 条矩阵 | ✅ 55 ✅ / 3 ❌ / 3 `❌ 仅服务层`（**`⏸=0`**，每条带错误码/`ROW_COUNT`/时间戳） |
| `migrate.sh` 退出码 | ✅ 正常 `0` / 篡改后 `1`（主理人实测三种路径） |
| `lims`/`wxxm` | ✅ **零变化**：28 表 / 319 行 / `columns_concat_len=20857` / `ddl_md5=b18677ad…` / `index_md5=d72c12b1…` 与迁移前基线完全一致 |
| Java 编译 / 单测 | N/A（本轮无业务代码，未伪称通过） |

## 4. 未解决问题与风险

1. **`wxxm_test` 归属约定**（本轮发生 2 次并发互踩）：同一时刻只允许一个 Agent 持有；操作前广播、复位必回查对象数并贴输出。
2. **`R__` 种子只在纯净库可重跑**：有业务数据后重跑即 `3819`（自检断言精确行数）。生产不加载 `db/seed`。
3. **无物理外键**：DB **不拒绝**非法关联，"非法外键被拒绝"只能在服务层验证 + 迁移 orphan 自检兜底（用户已裁决 `08 §13 N1`）。
4. **`lims` 指纹口径**：QA 与主理人各有一套自洽口径（QA `len=23150`、主理人 `len=20857`），**判据是 before≡after 而非等于某个数字**。
5. `bootstrap/reset-test-db.sh` 未做与 `migrate.sh` 同等的失败注入测试。
6. `09` 已 1397/1400 行：**再加内容必须等量压缩，否则按三册拆分**。
7. 本轮 4 次"自述状态与实测不符"（架构自检表、主理人基线、工程师 README、QA 复位声明）→ 已立规：**引用任何条数必须 `grep -c` 自数并贴输出**。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| 任何 Java 业务代码 / Controller / Service / Mapper | 属 `T-P104` |
| UI / 小程序 / RAG / 3D | 禁止项 |
| 修改 `wxxm`、`lims` 的任何数据或结构 | 只读保护，前后指纹一致 |
| 物理外键 | `ADR-0017` 保留（环状关联 + 多态关联无法全覆盖） |
| 改 `_reference/` | 上游只读 |

## 6. 下一轮从哪开始（唯一入口）

| 项 | 值 |
|---|---|
| 任务编号 | **`T-P103`** API 契约首批（认证/报修/工单） |
| 必读（≤25 分钟） | `docs/api/api-spec.md`（契约）→ `docs/design/09-db-schema.md §1/§4`（枚举与通用规范）→ `DECISIONS.md ADR-0037/0039/0040/0042` |
| 产出 | `docs/api/api-spec.md` 扩充认证/分页/错误码落地 + `T-P104` 后端骨架的前置约定 |
| 完成定义 | 每端点含权限码/错误码/分页口径；`Idempotency-Key` 与 `idempotency_record(scope,idem_key)` 的服务层语义写清；与 `09` 的字段名一一对应 |

## 7. 下一轮开工前必须知道的约束

1. **迁移是唯一 DDL 真相**：改结构只能新增 `V9..`；**已执行文件视为不可变**（改注释即校验和不匹配）。执行：`cd db && bash scripts/migrate.sh`（需 `export DB_PASSWORD=...` + JDK 21）。
2. **`wxxm_test` 归属**：先广播、后操作；复位必回查 `TABLES=0 / TRIGGERS=0` 并贴输出。
3. **守卫判据纪律**：排除唯一允许态（`OLD.status <> 1`），**不要枚举禁止态**（本轮枚举漏了两次）。
4. **金额两级**：行级 `DECIMAL(12,2)`、汇总/收款级 `DECIMAL(14,2)`；折扣先于计税。
5. **幂等**：`idempotency_record(scope, idem_key)` 唯一 + `request_hash`；`order_status_log` **没有**唯一键。
6. **失败处理 runbook**（`db/README §5`）：手工清半成品 → `flyway repair` → 重新 `migrate`。**禁止 `IF NOT EXISTS`、禁止 `flyway clean`。**
7. **引用任何数字必须自数**：`grep -c` 贴输出，不要抄文档自述。
