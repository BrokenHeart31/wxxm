# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**P2 配件闭环 + T-P207 演示数据 + P3 首个垂直切片（2026-10-29）**。

---

## 0. 三十秒版

`T-P204`/`T-P210` 已补齐：四条配件写端点（预留/消耗/退回/释放）实现并通过 **20 条真库用例 + 4 条真并发用例**；
`T-P207` 演示数据已落地：**`wxxm_demo@localhost` 逐表 18 条授权、零全局、无 DDL**，连续两次运行 29 项验收全等；
P3 首个垂直切片已落地：**Vue 3 + TS + Vite 前端**，17 个 UI + 3 个业务组件，总览/工单列表/详情/配件/客户/设备；
前端门禁 typecheck / lint / 33 单测 / build 全绿，13 张截图无 console error。

**P2 仍未冻结**：`T-P211`（售后事件）未实现、`T-P215`（全链路门禁）未执行。
**P3 未完成**：`T-P302` 写操作页面、`T-P303` a11y/性能门禁。

**下一轮唯一入口：`T-P211`（售后事件）** —— 它是 P2 最后一个功能缺口，`T-P215` 依赖它才能执行。

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | 配件四条写端点 + 单一释放实现 | `backend/src/main/java/com/wxxm/service/part/**`、`controller/PartStockController.java` |
| 2 | 配件接口 20 条 + 真并发 4 条 | `backend/src/test/java/com/wxxm/it/{PartLedgerIT,PartConcurrencyIT}.java` |
| 3 | 演示数据生成器 / SQL / 验收 / 清理 / 账号置备 | `db/seed/demo/**`、`db/scripts/provision-demo.sh`、`scripts/reset-demo.sh` |
| 4 | T-P207 账号与安全边界设计 | `docs/design/14-demo-data-account.md` |
| 5 | P3 设计系统规范 + IA/API 映射 | `docs/design/20-ui-design-system.md`、`21-ui-information-architecture.md` |
| 6 | 前端工程（组件/路由/页面/测试/截图脚本） | `frontend/**` |
| 7 | 本轮测试/验收报告与截图 | `docs/test/2026-10-29-*.md`、`docs/test/screenshots/` |
| 8 | 新决策 | `ADR-0057`（前端栈）、`ADR-0058`（演示账号） |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | `feat/p1-exit-p2-core`（**无 upstream，从未推送**） |
| 代码提交 | `7272423` 配件；`79437de` 演示数据；`309f86b` 前端；`bc11104` QA 后端/清理修复；`db23003` QA 前端修复 |
| 治理文件 | `7b66ac6`（STATUS/TODO/HANDOFF/DECISIONS/README/db README/journal + 契约状态注记） |
| `wxxm` / `lims` | **未被写入**（`wxxm` 仍 0 表） |
| `wxxm_test` | **当前为演示态（10 单）**；`--clean` 可回到种子基线；未清空/重建 |
| `_logs/**`、`_reference/**` | gitignored，不入库 |

## 3. 验证真实结果（2026-10-29 本机）

| 项 | 结果 |
|---|---|
| 后端单测 | `mvn -o -B clean test` → **106/106**，exit 0 |
| 后端集成 | `mvn -o -B -Pit test` → **156/156**，exit 0 |
| 配件定向 | `PartLedgerIT` 20/20；`PartConcurrencyIT` 4/4 |
| 前端类型检查 | `pnpm run typecheck` → exit 0 |
| 前端 Lint | `pnpm run lint` → exit 0，0 warning |
| 前端单测 | `pnpm test` → 8 文件 / 33 条 |
| 前端构建 | `pnpm run build` → exit 0；首屏 gzip ≈60KB |
| 截图 | 13 张（1440×900 / 1024×768 / 390×844；其中 1 张 fullPage 1440×1208），无 pageerror/console.error |
| 演示二跑 | `orders=10/customers=8/stock_txns=7` 不变，29 项 diff 全等 |
| 演示清理 | `--clean` 回 `part_stock` 10/0 |
| 快照哈希 | 3 报价 + 1 报告 `hash_match=True` |

## 4. 未解决问题与风险（按优先级）

1. **`T-P211` 未做**：`after_sales_case` 表在库、Mapper 有读方法，无 Service/端点；合同在 `docs/api/endpoints-qc-report.md §6~§8`。
2. **`T-P215` 未做**：P2 全链路门禁；包含 17 边流水、非法迁移 400、保修七组、质检历史、并发、报告快照、`T-P108b` 层 3。
3. **`T-P209`/`T-P213` 缺独立验收**：实现已落地但台账仍 🔵，归 `T-P215`。
4. **`R16` 应用运行账号仍 root**：迁移侧已关，应用侧未关（`docs/design/13-db-migrator-least-privilege.md` §R8）。
5. **`R36` 演示与 `-Pit` 共享 `wxxm_test`**：必须互斥；跑集成前 `--clean`。
6. **`R37` 前端动作缺口**：`PASS_QC`/`QC_RETURN`/`DELIVER`/`NFF_CLOSE` 因缺 `qcCheckId`/附件/审批读能力未开放。
7. **`R38`** UI 写操作无浏览器 E2E；**`R39`** 总览 15 个客户端请求。
8. **`R33`** 非回读语句锁超时仍可能 500（建议全局兜底）。
9. **`R34/R35`** 触发器 `DEFINER=wxxm_migrator`、`log_bin_trust_function_creators=1` 实例级。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| `T-P211` 售后事件 | 本轮优先补配件与演示数据/P3，不跳依赖顺序 |
| `T-P215` 全链路门禁 | 依赖 `T-P211` |
| 写操作页面（报价/质检/交付/库存） | 缺后端只读字段/附件能力，归 `T-P302` |
| axe/Lighthouse | 归 `T-P303` |
| 改 `V1..V9` / `R__` | 历史迁移不可变；演示数据不进 Flyway 链 |
| 清空/重建 `wxxm_test` | 任务明令禁止 |
| `git push` / 改 `main` | 未授权 |

## 6. 下一轮从哪开始（唯一入口）

```
T-P211 售后事件 after_sales_case（P2 最后功能）
   |  前置：T-P206 ✅
   |  合同：qc-report §6~§8；4 类型 + 5 动作；退款需 finance:refund + 双人确认
   |  约束：不改原单状态、不写原单流水（A-I1）
   v
T-P215 P2 全链路验收门禁
   |  前置：T-P201~T-P214（除 T-P208）+ T-P211
   |  必含：T-P209/T-P213 的独立用例、T-P108b 层 3
   v
P2 冻结判定
   |
   v
T-P302 → T-P303（P3 写操作页面与 a11y/性能门禁）
```

### 6.1 启动前必读（按序，≤25 分钟）

1. `STATUS.md` §1/§6（当前态与风险）。
2. `docs/test/2026-10-29-t-p204-t-p210-part-ledger.md`（配件实现口径与并发坑）。
3. `docs/test/2026-10-29-t-p207-demo-data.md` + `docs/design/14-demo-data-account.md`（演示账号/互斥）。
4. `docs/api/endpoints-qc-report.md §6~§8`（售后事件契约）。
5. `DECISIONS.md`：`ADR-0054/0057/0058`。
6. `docs/journal/2026-10-29-lead-p2-p3-closeout.md`（本轮 6 个坑）。

### 6.2 启动门禁

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 工作区清洁 | `git status --short` 为空；HEAD = 治理提交 |
| 2 | 演示互斥 | 跑 `-Pit` 前 `reset-demo.sh --clean`；演示前 `--reset` |
| 3 | 后端单测 | `mvn -o -B clean test` **≥106** 全绿 |
| 4 | 后端集成 | `mvn -o -B -Pit test` **≥156** 全绿 |
| 5 | 前端 | typecheck/lint/test/build 全绿 |
| 6 | 迁移身份 | `migrate.sh` 输出 `CURRENT_USER() = wxxm_migrator@localhost` |

## 7. 下一轮开工前必须知道的约束

1. **单一写入者**：同一时间只允许一个 Agent 改 `backend/**` 或 `frontend/**` 或 `db/**`。
2. **迁移唯一入口** `db/scripts/migrate.sh`；root 硬拒绝。
3. **三套口令**：`DB_PASSWORD`（管理员/应用）、`WXXM_MIGRATOR_PASSWORD`、`WXXM_DEMO_PASSWORD`，互不相同。
4. **`wxxm_test` 独占**：`-Pit` 与 `db/verify` 不得同时跑；演示与 `-Pit` 互斥。
5. **不要改冻结契约**：新增端点/字段先立 ADR + 改 `docs/api`；本轮只登记了 `partUsageVersion` 差异。
6. **前端动作以后端 `allowedActions` + 权限为准**；缺可读字段时显示"未开放"，不得伪造按钮。
7. **不可变触发器**：`quote_version`/`quote_item`/`report_version` 的夹具只能按既有边界操作；已签发报告不可删。
8. **提交留在本地**，不推送；QA 基于固定 commit 只读复核。