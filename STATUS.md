# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-10-29 13:00 (GMT+8) · 更新者：主理人 Agent（P2 配件闭环 + T-P207 + P3 首切片）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 已过出门禁；**P2 核心业务闭环已落地**（配件四条台账端点补齐），但 `T-P211`（售后事件）与 `T-P215`（全链路验收）未完成 → **P2 未冻结**。**P3 设计系统 + 首个垂直切片已落地**（`T-P301`、`T-P105`），`T-P302`/`T-P303` 未完成 |
| 本轮交付 | `T-P204` / `T-P210` ✅（20 条接口 + 4 条真并发）；`T-P207` ✅（29 项验收）；`T-P105` / `T-P301` ✅（前端骨架 + 令牌/组件/文档）；`T-P302` 🔵（总览/工单列表/详情/配件/客户/设备；写操作页面未做） |
| 仍未开工/未完成 | `T-P211`（售后事件）、`T-P215`（P2 门禁）、`T-P303`（a11y/性能门禁）；`T-P209`/`T-P213` 仍 🔵（实现落地、缺独立验收） |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Flyway 12.4.0；Spring Security 7.1.2；**前端 Vue 3.5.44 + TS 5.9.3 + Vite 7.3.7 + Pinia 3.0.4 + Router 4.6.4**（`ADR-0057`） |
| 后端工程 | `backend/`（`com.wxxm`）；端口 8081，context-path `/api`；**32/37 契约端点已实现**（28 + 配件 4）；剩余：售后 3、附件 1、小程序登录 1 |
| 前端工程 | `frontend/`；端口 5174；17 个 UI + 3 个业务组件；路由 11 条；页面 10 个；首屏 gzip ≈60KB |
| 契约版本【已核实】 | `v2.2`（`docs/api/api-spec.md`；LF 归一化 `sha1=e5a4fd91…`）；**本轮未改端点/字段/错误码**；只补实现状态注记并重算三册哈希（`docs/api/README.md`），四项实现口径差异登记在 `12 §11.4` |
| RBAC 数据基线【已核实】 | `sys_role` 7 / `sys_menu` 37（5 目录 + 32 权限行）/ `sys_role_menu` 111 |
| 数据库基线【已核实】 | 24 业务表 + `flyway_schema_history` = 25 表 / 7 触发器 / 65 `CHECK` / `flyway` 10 行（`success=1`） |
| 演示数据【已核实】 | `wxxm_test` 当前为**演示态**：10 单（八态齐备）、8 客户/8 设备、7 流水、1 报告草稿；`--clean` 后回到种子基线（part/part_stock 3/3，库存 10/0，quote_item 0，孤儿 0） |
| 分支 / 提交 | `feat/p1-exit-p2-core`（**无 upstream，未推送**）；本轮提交 `7272423`（配件）、`79437de`（演示数据）、`309f86b`（前端）、`7b66ac6`（治理）、`bc11104`（QA 后端/清理修复）、`db23003`（QA 前端修复） |

## 2. 环境矩阵【已核实·2026-10-29】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306；`CHECK` 强制（`ERROR 3819`） | ✅ |
| Node / pnpm | v24.21.0 / 11.28.5（DSH 运行时路径） | ✅ |
| 浏览器 | Edge（Chromium）+ playwright-core 1.64.1 | ✅ |
| 默认 shell `java` | 1.8.0_504（PATH 仍是 JDK 8） | ⚠️ 必须显式 `JAVA_HOME` |
| Git Bash 的 `mvn` | shell 包装器缺 `/bin/sh`，用 `mvn.cmd` | ⚠️ |
| MySQL 客户端 | 不在 PATH，需 `$MYSQL_BIN` | ⚠️ |

### 2.1 本地运行基线（改则三处同改）

| 项 | 值 |
|---|---|
| 应用库（目标） | `wxxm` @ 127.0.0.1:3306（**0 表**，未触碰） |
| 本地开发/测试库 | `wxxm_test`（`ADR-0050`）；`lims` 未写入 |
| 迁移 | `bash db/scripts/migrate.sh`（`WXXM_MIGRATOR_PASSWORD`；root 硬拒绝） |
| 演示 | `bash scripts/reset-demo.sh`（`WXXM_DEMO_PASSWORD`；`wxxm_demo@localhost`） |
| 后端启动 | `java -jar ... --spring.profiles.active=dev`（需 `DB_PASSWORD`+`WXXM_JWT_SECRET`+`WXXM_DEV_*`） |
| 前端启动 | `cd frontend && pnpm run dev`（127.0.0.1:5174） |
| 凭据 | 只在环境变量或 gitignored `_logs/`；仓库 grep 零命中 |

## 3. 测试基线（只写真实跑过的）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| **后端单测** | `cd backend && mvn -o -B clean test` | ✅ **106/106**，exit 0 | `docs/test/2026-10-29-t-p204-t-p210-part-ledger.md §3.1` |
| **后端集成（真库）** | `cd backend && mvn -o -B -Pit test` | ✅ **156/156**，exit 0（基线 132 + 配件 20 + 并发 4） | 同上 §3.2 |
| 配件定向 | `-Dtest=PartLedgerIT` / `PartConcurrencyIT` | ✅ 20/20、4/4 | 同上 §3.3 |
| **前端类型检查** | `cd frontend && pnpm run typecheck` | ✅ exit 0 | `docs/test/2026-10-29-p3-frontend.md §2` |
| **前端 Lint** | `pnpm run lint` | ✅ exit 0（0 error / 0 warning） | 同上 |
| **前端单测** | `pnpm test` | ✅ 8 文件 / **33/33**，exit 0 | 同上 |
| **前端构建** | `pnpm run build` | ✅ exit 0；首屏 gzip ≈60KB | 同上 §2.1 |
| 视觉验收 | `pnpm run screenshots` | ✅ 13 张（含 1 张 fullPage 1440×1208）；无 pageerror/console.error | 同上 §4 |
| 演示数据 | `reset-demo.sh` 二跑 + `--clean` | ✅ 29 项 diff 全等；基线 10/0 | `docs/test/2026-10-29-t-p207-demo-data.md` |
| 真 socket HTTP | `AuthLiveHttpIT` | ✅ 6/6（含在 156 内） | 既有 |
| `db/verify/run-verify.sh` | 未与 `-Pit` 同跑 | ⏸ 本轮未执行 | 与 `-Pit` 同库互斥 |

## 4. 本轮关键修订

| # | 修订 | 结果 |
|---|---|---|
| 1 | 补齐配件四条写端点 + 单一释放实现 | 32/37 端点；库存只追加流水 |
| 2 | 真并发暴露"快照读重试"缺陷 | 改 `FOR UPDATE` 当前读；4/4 并发通过（含并发退回） |
| 3 | 演示数据独立账号 + 29 项验收 | 6 类越权全拒；二跑 0 重复 |
| 4 | 前端从 0 到可运行切片 | 设计系统/组件/页面/截图全链路 |
| 5 | 契约 `partUsageVersion` 无列 | 返回 `partUsage` 汇总并登记差异 |
| 6 | 动作中 `PASS_QC/DELIVER/NFF_CLOSE` 缺可读 id | 页面显式"未开放"，不伪造按钮 |
| 7 | 独立 QA（`e18166b`）P1 + 8 P2：clean 孤儿、退回快照读、回放主体、锁序/死锁、硬编码色值、请求数、契约差异、STATUS 口径 | 已逐项修复/登记；见 `docs/review/03-p3-p2-independent-qa.md` |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| — | 无 | — | 本轮已收口；下一轮开工前先声明 `backend/**` / `frontend/**` / `db/**` 所有权 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| **R40** | `T-P211` 售后事件未实现、`T-P215` 未执行 | **P2 不能冻结** | 下一轮唯一入口见 `HANDOFF.md` |
| R16 | 应用运行账号仍默认 `root`（迁移侧已关） | 应用侧权限过大 | 独立任务；`docs/design/13-db-migrator-least-privilege.md` §R8 |
| R30 | `sameRelease` 用服务端 outstanding 当参数比较 | 部分消耗后同键重试可能 422 | `T-P210` 已按契约实现；重试口径归 `T-P215` 复核 |
| R31 | 1062 后 `FOR UPDATE` 仍可能死锁 | 已映射 409；极端下锁等待 | 压测观察 |
| R33 | 悲观锁失败（1205/1213） | 已映射 **409 + 4202**（`GlobalExceptionHandler`） | 保留 1213 频率观察；不再落 500 |
| R34/R35 | 触发器 `DEFINER=wxxm_migrator`；`log_bin_trust_function_creators=1` 实例级 | 账号不可删；换机须重设 | 记入 `db/README.md` |
| **R36** | 演示数据与 `-Pit` 共享 `wxxm_test` | 并发跑会污染/死锁 | 互斥执行；`reset-demo.sh` 前置校验 |
| **R37** | 前端质检/交付/NFF 动作未开放 | 演示不能从 UI 走完整交付 | 后端补 `qcCheckId`/附件/审批读能力（`T-P302`） |
| **R38** | UI 写操作无浏览器 E2E | 表单/错误分支未自动化 | `T-P302` 补 Playwright |
| **R39** | 总览 15 个客户端请求（8 状态 + 4 列表 + 3 库存） | 数据量增长后变慢 | 后端聚合（`T-P208` 后续） |
| R28 | P3 缺陷 16 条（QA 两轮累计） | 答辩前需收敛 | 见 P1 出口报告 §6；本轮未逐条复核 |
| R26 | `T-P108b` 层 3 鉴权台账仍"未执行" | 与实测不符 | `T-P215` 重新判定 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **后端** | `backend/`（配件：`service/part/**`、`controller/PartStockController.java`；测试：`PartLedgerIT`/`PartConcurrencyIT`） |
| **契约** | `docs/api/api-spec.md`（v2.2）+ 三分册；`docs/design/12-p2-contract-deltas.md §11` |
| **演示数据** | `db/seed/demo/**`、`db/scripts/provision-demo.sh`、`scripts/reset-demo.sh`、`docs/design/14-demo-data-account.md` |
| **设计** | `docs/design/19-local-runbook.md`、`20-ui-design-system.md`、`21-ui-information-architecture.md` |
| **前端** | `frontend/src/**`（tokens/组件/路由/页面/API 层）、`frontend/scripts/screenshots.mjs` |
| **测试** | `docs/test/2026-10-29-t-p204-t-p210-part-ledger.md`、`2026-10-29-t-p207-demo-data.md`、`2026-10-29-p3-frontend.md`、`screenshots/` |
| 治理 | `DECISIONS.md`（`ADR-0057/0058`）、`TODO.md`、`HANDOFF.md`、`docs/journal/2026-10-29-lead-p2-p3-closeout.md` |