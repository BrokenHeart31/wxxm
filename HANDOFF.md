# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**`T-P111` V9 权限收敛（2026-10-28）**。

---

## 0. 三十秒版

`V9` 已落地：`sys_menu` 从 13 个演示权限点收敛到 **37 行（5 目录 + 32 权限行）**，`sys_role_menu` **111 个授权对**与 `api-spec §4.2` **逐码零差集**；`TECH` 拿到 `diagnosis:write`、`FIN` 失去 `quote:confirm`。**"除 `admin` 全员 403"的阻塞已解除**，`T-P104` 可以直接开工。

三条附带裁决：① RBAC 数据**归 `V9` 所有**，`R__` 只读断言（`ADR-0045`）；② 附件单归属用 **`biz_id` 三态哨兵、零 DDL**，且**只声明 DB 保证"单值 + CAS 原子"，不保证语义**（`ADR-0046`）；③ 配件退回**不加 `released_qty`**，未结预留一律台账聚合（`V9-3` 关闭）。

**下一轮是 `T-P104` 后端骨架，但第 0 步必须先做 `T-P112` 口令置备**——不做，`/api/auth/login` 对 `'CHANGE_ME'` 永远 `401`，联调第一步就卡死。

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | `V9__rbac_reconcile.sql`（纯 DML：纠错 → canonical upsert → 授权集合差收敛 → A1–A9 断言） | `db/migrations/` |
| 2 | `R__seed_reference.sql` 交出 `sys_role/sys_menu/sys_role_menu`，只留只读断言 | `db/seed/` |
| 3 | 验收脚本：`05-rbac.sql`（25 项 RBAC 对账）、`06-part-return.sh`（退回/并发/超额）、`01` 计数改判、`run-verify` 串 6 段 | `db/verify/` |
| 4 | 所有权裁决 + 迁移链表 + 三条实测偏差（`ERROR 1137`、`Warning 1051`、`updated_at` 条件写） | `db/README.md` §1.1/§9 |
| 5 | 设计：37 行 canonical 表 + 三段式算法 + 断言 A1–A9 + 附件/配件六问 | `docs/design/10-rbac-v9-design.md`（230 行） |
| 6 | 决策：`ADR-0045`（所有权）、`ADR-0046`（附件）；`ADR-0023` 订正"含批次/序列号"笔误；`ADR-0044` 的"契约 34"改 32 | `DECISIONS.md`（296 行，未破 300） |
| 7 | 契约 `v2.1`：§11.3 `N-2` 的"34"订正为 `32 = 35 − 3`；§4.3 改成"已由 V9 补齐" | `docs/api/api-spec.md`（585 行） |
| 8 | 独立 QA 审计（R1 + R2 定向复审） | `docs/test/2026-10-28-t-p111-qa-audit.md` |
| 9 | 过程与 6 条可复用结论 | `docs/journal/2026-10-28-qi-round8-t-p111.md` |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | `docs/p0-archaeology`（开工 HEAD `f11bfee`） |
| `db/**` 改动 | `V9` 新增；`R__`/`01`/`run-verify`/`README` 修改；`05`/`06` 新增 |
| `V1`–`V8` | **零改动**（`git diff --stat` 应为空） |
| `backend/**`、`frontend/**`、`_reference/**` | **零改动** |
| 未提交 | 以 `git status --short` 为准（提交由主理人统一做） |

## 3. 测试真实运行情况

| 项 | 结果 |
|---|---|
| 全新库迁移 | ✅ `Successfully applied 10 migrations`（V1–V9 + R__）；25 表 / 7 触发器 / 356 列 |
| 存量库路径 | ✅ V8 期 13 菜单 / 23 授权 → 上 `V9` 后 37 / 111 |
| 双路径一致 | ✅ `(role_code, perm_code)` 与 `perm_code` 集合 **diff 空**（判据只认集合，不认 id） |
| 二跑幂等 | ✅ `No migration necessary.`；手工重跑 `V9` 后 `COUNT(*)` 与全列 MD5 不变 |
| 断言失败原子性 | ✅ 故意让 A1 失败 → 迁移失败且 `sys_menu` **0 残留** |
| `run-verify.sh` | ✅ **PASS=11 / FAIL=0**（01 结构 / 02 约束 / 03 不可变 / 04 事务并发 / 05 RBAC / 06 配件退回） |
| 独立 QA | **P0=0 / P1=0 / P2=5**（`D-1` 经反证撤回；`D-2`/`D-5`/`D-16` 登记为技术债；`D-3`/`D-4` 为证据命名与本文档已修；冻结失守 `D-7` 与夹具问题 `D-8/D-9/D-13/D-14` 均已关闭） |
| `shouldAllowTechSubmitDiagnosis` | ⏸ **未运行**（无后端骨架）。本轮只交 **DB 层断言**：`TECH` 持 `diagnosis:write`、`sys_role→sys_role_menu→sys_menu` 无断点。**接口层用例是 `T-P108` 的硬门禁** |
| 服务层附件校验 | ⏸ **未运行**（非本人认领 / 已被他处认领 / 跨单认领 / 调用方有权，四项全属服务层） |

## 4. 未解决问题与风险（按优先级）

1. **`T-P112` 未做 = 登录必失败**：种子 `password_hash='CHANGE_ME'` 不是合法 BCrypt，`/api/auth/login` 必返 `401`。**这是 `T-P104` 的第 0 步，不是并行项**。
2. **无状态 JWT 无法即时吊销**（`R11`）：停用账号最坏 30 分钟生效；`V9-6` 评估 `sys_token`。
3. **迁移以 root `ON *.*` 执行**（QA `D-2`）：隔离只靠脚本内库名断言；已登记 `T-P113`（专用账号）。
4. **`ON DUPLICATE KEY UPDATE … VALUES()` 弃用告警**（QA `D-5`）：不改 `V9`（会 checksum 漂移），`V10+` 用行别名。
5. **`sys_menu.status=0` 语义未定义**：鉴权只查 `sys_role_menu`、不过滤 `status`；须在 `T-P107` 写死，否则"菜单隐藏但接口仍通"。
6. **无物理外键**（`R5`）：关联有效性全靠服务层，契约已把每条写成"服务端校验 + 错误码"。
7. `07-domain-arch.md` 619 行 > 600 预算（`R13`）；`09-db-schema.md` 仍接近 1400 行上限。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| 任何 Controller/Service/Mapper/DTO/VO | 属 `T-P104` |
| `attachment`/`part_usage`/`part_stock_txn` 的任何 DDL 变更 | 本轮裁决为"零 DDL"（`ADR-0046`）；`released_qty` 不加（`V9-3` 关闭） |
| 回填历史 `released_qty` / 建 `attachment_ref` 表 | 方案 B 已被否；无历史数据可回填 |
| RAG / 双模型 / 前端 / 小程序 | 禁止项 |
| 改动 `wxxm`、`lims` 的任何数据 | 禁止项（前后快照 diff 为空） |

## 6. 下一轮从哪开始（唯一入口）

```
T-P104 后端骨架（第 0 步：T-P112 口令置备）
   ↓
B1 认证与上下文 → B2 主数据 → B3 建单 → B4 诊断/保修 → B5 报价/审批 → B6 维修/质检/交付 → B7 报告 → B8 售后
```

### 6.1 启动前必读（按序，≤30 分钟）

1. `docs/api/api-spec.md` **§4.1–§4.3**（35 注册表 / 32 进 `sys_menu` / 111 授权 / 种子旧码映射）
2. `db/migrations/V9__rbac_reconcile.sql`（canonical 37 行 + 断言 A1–A9，**权限数据的唯一权威实现**）
3. `db/README.md §1.1`（`V9` vs `R__` 所有权；**改 RBAC 数据只能新增 `V10+`，不得改 `V9`**）
4. `DECISIONS.md`：`ADR-0044`（HTTP 分层 + 幂等冲突 + 权限码权威）、`ADR-0045`（所有权）、`ADR-0046`（附件边界）
5. `docs/api/endpoints-order.md §12`（13 个动作码 / 17 条边）→ `api-acceptance-matrix.md`（按 ID 落测试）

### 6.2 启动门禁（任一不满足不得宣称"骨架可用"）

| # | 门禁 | 判据 |
|---|---|---|
| 1 | **`T-P112` 完成** | 置备后 `POST /api/auth/login` 能用开发口令登入；未置备时必须稳定 `401`（不得 500、不得泄露"用户存在"） |
| 2 | 401/403 是**真 HTTP 状态码** | 不得用 HTTP 200 + `body.code=403` 冒充（`AGENTS §6.2`） |
| 3 | `shouldAllowTechSubmitDiagnosis` 通过 | 方法级/端到端鉴权用例（`T-P108`）；本轮**只做到 DB 断言**，不算已通过 |
| 4 | 权限取数链路 | `sys_user_role → sys_role_menu → sys_menu.perm_code`；**不过滤 `status`**（与 `T-P107` 规格一致） |

## 7. 下一轮开工前必须知道的约束

1. **迁移是唯一 DDL 真相**：改结构只能新增 `V10+`；已执行的 `V9` 不可改（改注释即校验和不匹配）。命令：`cd db && bash scripts/migrate.sh`（需 `export DB_PASSWORD=...` + JDK 21）。
2. **`wxxm_test` 独占**：先广播、后操作；复位回查 `TABLES=0 / TRIGGERS=0` 并贴输出。
3. **契约冻结（R2）**：四个 LF 归一化哈希见 `docs/api/README.md` 末行；`api-spec` 本轮因 §11.3/§4.3 订正而变更为 `dddff5b6…`，其余三册与 `T-P103` 一致。
4. **动作只走 action 码**：禁止 `targetStatus`/`fromStatus`/`toStatus`；`QC_RETURN` 与 `ROLLBACK_STEP`(B4) 同为 50→40，必须由 action 区分。
5. **金额**：行级 `12,2`、汇总/收款级 `14,2`、折扣先于计税；**客户端不得提供 `inspectionFee`/最终金额**。
6. **幂等**：`data.reason` 四值（`IDEMPOTENCY_IN_PROGRESS` 409 可重试 / `IDEMPOTENCY_KEY_REUSED` 422 不可 / `BIZ_KEY_CONFLICT` 422 不可 / `CONCURRENT_INSERT_CONFLICT` 409 重读后重试）。
7. **附件**：`biz_type=1` 三态 `0 → order.id → revision.id`；**N3 只在改绑到 `revision.id` 后成立**；`RETURN` 不是 `RELEASE`——剩余预留必须走 `POST /parts/releases`，否则库存会被永久锁死（`T-P111` 实测裁决）。
