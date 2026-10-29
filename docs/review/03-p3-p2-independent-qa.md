# 独立 QA 复核报告（P2 配件闭环 / T-P207 演示数据 / P3 首切片）

> 复核对象：`feat/p1-exit-p2-core` @ `e18166b`（2026-10-29）
> 复核方式：只读，不修改仓库；证据写 `_logs/qa-independent/`（gitignored）。
> 裁决：**有条件通过：P0=0，P1=1，P2=8，P3=6**。核心门禁与作者声称一致；但 P1 清理缺陷使 T-P207 的"回基线"口径不成立。修复后复验见 §4。

---

## 1. 实测基线（摘要）

| 项 | 结果 |
|---|---|
| 后端单测 | 106/106，Maven BUILD SUCCESS |
| 后端集成 | 154/154（复核时点），含 PartLedgerIT 19、PartConcurrencyIT 3 |
| 前端 | typecheck 0 / lint 0 / 33 单测 / build 0；首屏 gzip ≈56.5KB |
| 演示 | 29 项验收；二跑行数不变；18 条表级授权；6 类越权全拒 |
| 契约哈希 | 4 个文件与 `docs/api/README.md` 一致 |
| 数据库 | 24 表 / 7 触发器 / 65 CHECK / flyway 10 行 success |
| 明文凭据 | 真实环境变量值全仓扫描 0 命中 |

> PowerShell 包装把 Maven stderr 警告当 `NativeCommandError`，外层退出码 1；Maven 自身 BUILD SUCCESS，集成脚本 `IT_EXIT=0`。

## 2. 问题与处置

| ID | 级别 | 问题 | 处置 | 证据 |
|---|---|---|---|---|
| P1-1 | P1 | `--clean` 先删 `quote_version` 再用子查询删 `quote_item`，子查询为空 → 遗留 14 行孤儿；`verify-clean` 未查该表 | ✅ 修复：`@demo_qv_ids` 先存 id → 删父 → `FIND_IN_SET` 删子；验收增 `quote_items`/`quote_item_orphans` | `bc11104`；实测 clean 后 0/0 |
| P2-1 | P2 | 退回重试仍用快照读，可能误报 409 | ✅ 修复：attempt==0 普通读、之后 `FOR UPDATE`；新增并发退回用例 | `bc11104`；PartConcurrencyIT 4/4 |
| P2-2 | P2 | 幂等回放先于主体/数据范围校验 | ✅ 修复：`idempotency_record.created_by` 参与回放校验；跨账号用例 | `bc11104`；PartLedgerIT 20/20 |
| P2-3 | P2 | reserve/consume 加锁顺序相反，死锁可落 500 | ✅ 统一 usage→stock；`PessimisticLockingFailureException → 409/4202` | `bc11104` |
| P2-4 | P2 | tokens.css 之外 13 行/15 个硬编码色值 | ✅ 全部迁入令牌；`v-permission` 一并落地 | `db23003`；grep 无命中（排除 `#badge` 模板名） |
| P2-5 | P2 | 总览"13 个请求"实际 15 个 | ✅ 文档/报告/STATUS 全部订正 | `db23003` |
| P2-6 | P2 | 并发同键 1062、退回数组、FOR UPDATE 重读未登记 | ✅ 全部登记到 `docs/design/12-p2-contract-deltas.md §11.4 B/C/D` | `bc11104` |
| P2-7 | P2 | clean 客户删除用 phone 前缀（ADR 要求 remark）；附件用固定 id | ✅ 改 `remark` / 业务键；附件按 `(biz_type,biz_id)` | `bc11104` |
| P2-8 | P2 | STATUS 写"本轮未改契约"，实际改了 3 册并重算哈希 | ✅ 改为"未改端点/字段/错误码，只补状态注记并重算哈希" | 当前 STATUS |
| P3-1 | P3 | T-P210 依据引用 ADR-0054（应为 ADR-0041） | ✅ 已改 | TODO |
| P3-2 | P3 | IA 写 `status[]`，实际是重复 `status` | ✅ 已改并注明 | design/21 |
| P3-3 | P3 | DECISIONS 说演示 SQL 全部 INSERT，实际有 3 条守卫 UPDATE | ✅ 已改为"业务行全部 INSERT，另有 3 条 part_stock UPDATE" | DECISIONS |
| P3-4 | P3 | 截图摘要未提 fullPage 1440×1208 | ✅ STATUS/HANDOFF/report 已注明 | 当前文档 |
| P3-5 | P3 | 未实现 `v-permission` | ✅ 新增指令并用在报告签发按钮；后端仍是最终边界 | `db23003` |
| P3-6 | P3 | `releaseStockWithVersion` 死代码 | ✅ 删除 | `bc11104` |

## 3. 未关闭/残余

| # | 项 | 说明 |
|---|---|---|
| 1 | `partUsageVersion` 无列 | 仍返回 `partUsage` 汇总；恢复需迁移 + 契约变更（12 §11.4 A） |
| 2 | 并发同键 1062 返回 409 而非 200 | 已登记为可重试语义，不改端点/错误码（12 §11.4 B） |
| 3 | 退回 `partUsage` 为数组 | 已登记（12 §11.4 C） |
| 4 | axe/Lighthouse 未跑 | 归 `T-P303`，不写成已通过 |
| 5 | 应用运行账号仍 root | `R16` 应用侧，独立任务 |
| 6 | `T-P211` / `T-P215` 未完成 | P2 未冻结，下一轮入口 |

## 4. 修复后复验

> 待复验：修复提交 `bc11104`（后端/清理）、`db23003`（前端），复验对象为治理提交后的 HEAD。
> 复验重点：clean 后 `quote_item=0/orphan=0`；PartLedgerIT 20 / PartConcurrencyIT 4 / 全量 156；前端四门禁；无硬编码色值；文档数字一致。
> 复验结论由独立 QA 在固定 HEAD 上给出，作者不自审。

---

*本报告由独立 QA 基于真实命令与只读检查编写。*
