# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-10-30 09:40 (GMT+8) · 更新者：主理人 Agent（T-P215 整改）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅；**P2 已冻结（代码冻结点 `9423db6`）**。最终独立 QA 于该点定点确认：D-10/D-11/p2-demo 三项闭合（`docs/review/06-t-p215-final-confirmation.md`），`T-P215` 已标 ✅。当前进入 **P3 前端体验与 `T-P303` 收口**，其后按 `docs/design/24-p3-p8-roadmap.md` 推进 |
| 本轮交付 | **P2 状态翻转**：`T-P215` 🔵→✅、P2 候选→已冻结；D-10 改**动态口径**（不再写死未推送数量）；路线图补 **15 环现状矩阵**（9 可演 / 3 部分 / 3 未来）；`T-P601` 标 ✅（技术评估）、`T-P602/T-P603` 对齐 `ADR-0060` 的 2D 优先 |
| 仍未完成 | **P3**：`T-P303` 四项残留（Lighthouse / `R48` CLS / 报告 iframe / 读屏实测）、`T-P310` 附件上传 + 交付/NFF 前端开放、`T-P311` 列表页 CLS、`T-P312` iframe 与读屏；`T-P303` 未收口前 P3 不得标完成 |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Flyway 12.4.0；Spring Security 7.1.2；**前端 Vue 3.5.44 + TS 5.9.3 + Vite 7.3.7 + Pinia 3.0.4 + Router 4.6.4**（`ADR-0057`） |
| 后端工程 | `backend/`（`com.wxxm`）；端口 8081，context-path `/api`；**35/37 契约端点已实现**（28 + 配件 4 + 售后 3）；剩余：附件上传 1、小程序登录 1 |
| 前端工程 | `frontend/`；端口 5174；17 个 UI + 3 个业务组件；路由 11 条；页面 10 个；首屏 gzip ≈60KB |
| 契约版本【已核实】 | `v2.2`（`docs/api/api-spec.md`；LF 归一化 `sha1=e5a4fd91…`）；本轮未改端点/字段/错误码/权限码（只改测试与文档） |
| RBAC 数据基线【已核实】 | `sys_role` 7 / `sys_menu` 37（5 目录 + 32 权限行）/ `sys_role_menu` 111 |
| 数据库基线【已核实】 | 24 业务表 + `flyway_schema_history` = 25 表 / 7 触发器 / 65 `CHECK` / `flyway` 10 行（`success=1`） |
| 演示数据【已核实】 | `wxxm_test` 当前为**历史 IT 残留态**（`repair_order` 306 / `qc_check` 33，跑测试不回退历史行）；`--clean` 后回到种子基线（part/part_stock 3/3，库存 10/0） |
| 分支 / 提交 | `feat/p1-exit-p2-core`；**远端最后同步点 = `1c1194c`**（`ls-remote` 核实，`feat`/`main` 均在该点）；此后全部提交**仅在本地、未推送**。未推送数量属时点量，用 `git rev-list --count origin/<branch>..HEAD` 现算，不在本文档写死 |

> **P2 冻结声明（2026-10-30）**
> - **代码冻结点**：`9423db6`，已通过最终独立 QA 定点确认。
> - 该点之后**只允许**治理文档与路线图修改；**不得**改 `backend/`、`db/`、`scripts/` 与 P2 业务测试。
> - `p2-demo` 的证据是**接受 `64a2909` 的历史运行结果 + 等价性证明**，**不是**本轮重新实测。
> - 冻结表示 **P2 业务闭环基线固定**，**不代表**整个项目完成或已上线。
> - 远端最后同步点仍为 `1c1194c`；未推送数量用 `git rev-list --count` 现算。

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
| **后端单测** | `cd backend && mvn -o -B clean test` | ✅ **130/130**，exit 0 | `docs/test/2026-10-30-t-p215-remediation.md §5` |
| **后端集成（真库）** | `cd backend && mvn -o -B -Pit test` | ✅ **228/228**（连续两次），exit 0 | 同上 §5 |
| 17 边定向 | `-Dtest=P2TransitionCoverageIT` | ✅ **21/21**（17 边 + 4 反例） | 同上 §4 |
| 快照篡改定向 | `-Dtest=ReportSnapshotIT` | ✅ **6/6** | 同上 §4 |
| 质检触发器定向 | `-Dtest=QcRoundIT` | ✅ **7/7** | 同上 §4 |
| P2 一键演示 | `bash scripts/p2-demo.sh` | ✅ 16 步全绿到 `S70`（`WX20261029000035`）；本轮未重跑（需 8081） | `2026-10-29-t-p215-p2-gate.md §5` |
| 售后退货定向 | `-Dtest=AfterSalesCaseIT` / `AfterSalesCaseConcurrencyIT` / `CaseStateMachineTest` | ✅ 34/34、3/3、24/24 | 同上 §3 |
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
| 8 | `T-P211` 售后事件落地：3 端点 + 5 动作/7 边纯函数状态机 + 原单零写入 | 单测 130 / 集成 193；`uk_asc_active` 冲突改按约束名判别（避免快照读落 500） |
| 9 | 退款闭环事实：仅 ADMIN 可建/关，审批只能由 FIN（禁自审） | `shouldCompleteRefundWithTwoPersonApprovalFlow` 真实走通；契约 §8 ⑤ 表述缺陷已登记 |
| 10 | 第一轮独立复核 3 项阻塞闭环（17 边逐字段 / 快照篡改 / QC 触发器双层） | 集成 215 → **228**；两次突变实验证明新断言能抓错；门禁报告 3 处事实错误订正 |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| — | 无 | — | 本轮收口；下一轮开工前先声明 `frontend/**` / `backend/**` 所有权 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| ~~R44~~ | **已关闭（2026-10-30）**：最终独立 QA 在 `9423db6` 上定点确认通过，`T-P215` 已标 ✅、P2 已冻结 | — | `docs/review/06-t-p215-final-confirmation.md` |
| ~~R45~~ | **已撤销（2026-10-29 实测）**：8200003 `quote_status=2`/报价 SENT、8200009 `quote_status=4`/报价 REJECTED，两单均一致 | 上一轮登记基于过期快照 | 撤销，不再跟踪 |
| **R48** | 工单列表在 3 次采集中有 1 次 CLS=0.0419 | 加载完成前后布局跳变 | `T-P303` 残留，需逐帧定位 |
| **R46** | 总览请求 15 → 18（新增 3 个调度队列） | `R39` 加重 | 聚合端点仍归 `T-P208` 后续 |
| **R47'** | 无折扣场景已验证一致（E2E：135.60 == 135.60）；折扣场景 UI 未开放 | 未来开放折扣时需重新验证 | 开放折扣前必须改为服务端预览或严格同构 |
| **R41** | `T-P211` 契约 §8 ⑤「`CS`/`FIN` 全网点只读」与 §6 ③「`CS` 可写」自相矛盾 | 实现按 `OrderAccessGuard` 统一口径（`CS` 本网点）；契约表述待修 | 只改表述，不改端点/字段；登记于 T-P211 报告 §4.2 |
| **R42** | 审计主体标识为 `STAFF:{id}` 而非 username（令牌 claims 无 username） | `created_by`/`uploaded_by` 等列形态与 DDL 注释"username"不符 | 既有全局事实；若要显示 username 需单独立项 |
| **R43** | 售后附件只能由夹具写入（`POST /attachments` 未实现） | UI 无法在售后事件里上传证据 | `T-P302` 的前置后端补口 |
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
| ~~R26~~ | **已关闭（2026-10-30）**：`T-P108b` 由 `NffCloseIT`（TECH `/actions` 正例）+ `OrderActionIT`（CS 403 反例）满足；口径订正见门禁报告 §1.2 | — | 不再跟踪 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **后端** | `backend/`（配件：`service/part/**`、`controller/PartStockController.java`；**售后：`domain/aftersales/**`、`service/aftersales/**`、`controller/AfterSalesCaseController.java`**） |
| **契约** | `docs/api/api-spec.md`（v2.2）+ 三分册；`docs/design/12-p2-contract-deltas.md §11` |
| **演示数据** | `db/seed/demo/**`、`db/scripts/provision-demo.sh`、`scripts/reset-demo.sh`、`docs/design/14-demo-data-account.md` |
| **设计** | `docs/design/19-local-runbook.md`、`20-ui-design-system.md`、`21-ui-information-architecture.md` |
| **前端** | `frontend/src/**`（tokens/组件/路由/页面/API 层）、`frontend/scripts/screenshots.mjs` |
| **测试** | `docs/test/2026-10-29-t-p204-t-p210-part-ledger.md`、`2026-10-29-t-p207-demo-data.md`、`2026-10-29-p3-frontend.md`、**`2026-10-29-t-p211-after-sales-case.md`**、`screenshots/` |
| 治理 | `DECISIONS.md`（`ADR-0057/0058`）、`TODO.md`、`HANDOFF.md`、`docs/journal/2026-10-29-lead-p2-p3-closeout.md`、**`2026-10-29-lead-t-p211-after-sales.md`** |