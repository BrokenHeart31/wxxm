# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-02 · 更新者：主理人 Agent（P3 第一轮）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅ / **P2 已冻结（代码冻结点 `9423db6`，未被修改）** / **P3 进行中**：`T-P301`/`T-P302`/`T-P310`/`T-P311` ✅，`T-P312` 与 `T-P303` 🔵（各剩 1 / 3 项缺口） |
| 本轮交付 | **附件与交付闭环**（`POST /attachments` + `GET /attachments/{id}` + 详情只读补口 `attachments[]`/`nffApproval`）；**运营总览重构**（调度优先 / 6 紧凑指标 / 全宽最近工单 / 口径折叠）；**CLS 三页归零**（`R48` 关闭）；**报告文字版要点**；键盘与侧栏两个真实缺陷修复 |
| 仍未完成 | `T-P312`：真人读屏实测；`T-P303`：真人读屏、`NFF_CLOSE` 浏览器 E2E、独立 QA；`T-P303` 收口前 **P3 不得标完成** |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Flyway 12.4.0；Spring Security 7.1.2；前端 Vue 3.5.44 + TS 5.9.3 + Vite 7.3.7 + Pinia 3.0.4 + Router 4.6.4（`ADR-0057`） |
| 后端工程 | `backend/`；端口 8081，context-path `/api`；**37/38 契约端点已实现**（仅剩小程序登录 1 个，属 `T-P701`） |
| 前端工程 | `frontend/`；端口 5174；17 UI + 6 业务组件（+`AttachmentPanel`/`DeliverDialog`/`NffCloseDialog`/`ReportSummary`）；路由 11 条；首屏 gzip ≈60KB |
| 契约版本【已核实】 | **`v2.3`**（`docs/api/api-spec.md`；LF 归一化 `sha1=77a41db9…`，645 行）；`endpoints-order d8bc2eef…`（362）/ `endpoints-qc-report 6144b0bf…`（283）/ `endpoints-quote-part 55c68124…`（323，未变） |
| RBAC 数据基线【已核实】 | `sys_role` 7 / `sys_menu` 37（5 目录 + 32 权限行）/ `sys_role_menu` 111（本轮**未改**） |
| 数据库基线【已核实】 | 24 业务表 + `flyway_schema_history` = 25 表 / 7 触发器 / 65 `CHECK` / `flyway` 10 行（`success=1`）；**本轮零迁移**（`db/` 未改） |
| 演示数据【已核实】 | `wxxm_test` 为历史 IT 残留态（本轮 E2E/截图又新增若干 `E2E` 前缀单）；逐态 COUNT = 21/11/90/124/25/20/6/33（合计 330，2026-11-02 采集） |
| 分支 / 提交 | `feat/p3-frontend-experience`（从 `9423d41` 切出）；**远端最后同步点仍 = `1c1194c`**（`ls-remote` 核实）；此后全部提交**仅在本地**。未推送数量用 `git rev-list --count origin/<branch>..HEAD` 现算 |

> **P2 冻结声明（2026-10-30，仍然有效）**
> - **代码冻结点**：`9423db6`，已通过最终独立 QA 定点确认（`docs/review/06-t-p215-final-confirmation.md`）。
> - 该点之后**不得**改 `db/`、`scripts/` 与 P2 业务测试；`backend/` 若要改必须记录"冻结后变更"并重跑门禁。
> - **本轮实际发生了 P3 首次后端变更**：新增附件端点 + 详情只读补口（`ADR-0061`），已重跑 137 单测 / 238 集成；
>   **状态机、白名单、业务码、幂等 scope、历史迁移一字未改**（`git diff 9423db6..HEAD -- db/` 为空）。
> - 冻结表示 **P2 业务闭环基线固定**，**不代表**整个项目完成或已上线。

## 2. 环境矩阵【已核实·2026-11-02】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306；`CHECK` 强制 | ✅ |
| Node / pnpm | v24.21.0 / 11.28.5 | ✅ |
| 浏览器 | Edge（Chromium）+ playwright-core 1.64.1 | ✅ |
| Lighthouse | 13.6.0，`--chrome-flags="--headless=new --no-sandbox"` **可用** | ✅（上一轮"不可用"结论已订正） |
| 默认 shell `java` | 1.8.0_504（PATH 仍是 JDK 8） | ⚠️ 必须显式 `JAVA_HOME` |
| 宿主环境变量 | `SERVER__PORT=52739` 会覆盖 `server.port` | ⚠️ 启动须显式 `--server.port=8081` |
| 读屏 | 无 NVDA；讲述人无法自动化 | ⚠️ 读屏实测仍缺（`T-P303`） |

### 2.1 本地运行基线（改则三处同改）

| 项 | 值 |
|---|---|
| 应用库（目标） | `wxxm` @ 127.0.0.1:3306（**0 表**，未触碰） |
| 本地开发/测试库 | `wxxm_test`（`ADR-0050`）；`lims` 未写入 |
| 迁移 | `bash db/scripts/migrate.sh`（`WXXM_MIGRATOR_PASSWORD`；root 硬拒绝） |
| 后端启动 | `java -jar target/*.jar --spring.profiles.active=dev --server.port=8081`（需 `DB_PASSWORD`+`WXXM_JWT_SECRET`+`WXXM_DEV_*`） |
| 前端启动 | `cd frontend && pnpm run dev`（127.0.0.1:5174）；**生产式预览** `pnpm run build && pnpm run preview`（Lighthouse/性能采集用它） |
| 附件存储 | `wxxm.attachment.root`，默认 `_data/attachments`（gitignored；不可写则启动失败） |
| 凭据 | 只在环境变量或 gitignored `_logs/`；仓库 grep 零命中 |

## 3. 测试基线（只写真实跑过的）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| **后端单测** | `cd backend && mvn -o -B clean test` | ✅ **137/137**，exit 0 | `docs/test/2026-11-02-p3-round1.md §5` |
| **后端集成（真库）** | `cd backend && mvn -o -B -Pit test` | ✅ **238/238**，exit 0（含 P2 228） | 同上 |
| 附件定向 | `-Dtest=AttachmentIT` | ✅ **10/10** | 同上 §2 |
| P2 回归 | `P2TransitionCoverageIT` / `ReportSnapshotIT` / `NffCloseIT` / `DeliverIT` | ✅ 全绿（含在 238 内） | 同上 |
| **前端类型检查** | `pnpm run typecheck` | ✅ exit 0 | 同上 §5 |
| **前端 Lint** | `pnpm run lint` | ✅ 0 error / 0 warning | 同上 |
| **前端单测** | `pnpm test` | ✅ 8 文件 / **35/35** | 同上 |
| **前端构建** | `pnpm run build` | ✅ exit 0；首屏 gzip ≈60KB | 同上 |
| **浏览器 E2E** | `A11Y_STRICT=1 pnpm test:e2e`（生产预览） | ✅ **43/43** | 同上 |
| axe 严格模式 | 12 用例 / 18 次扫描 | ✅ **0 violations**（含 moderate/minor） | `docs/test/a11y/axe-violations.json` |
| 键盘与焦点 | `e2e/keyboard.spec.ts` | ✅ **9/9** | 同上 |
| CLS | `PERF_RUNS=4 e2e/perf.spec.ts`（生产构建） | ✅ 三页 **全 0** | `docs/test/perf/perf-samples.json` |
| Lighthouse | `lighthouse /login --preset=desktop` ×3 | ✅ **100/100/100**（仅匿名登录页） | `docs/test/perf/lh-run-1..3` |
| 视觉截图 | `pnpm run screenshots` | ✅ 26 张，无 `pageerror`/`console.error` | `docs/test/screenshots/` |

## 4. 本轮关键修订

| # | 修订 | 结果 |
|---|---|---|
| 1 | 附件上传/下载端点 + 只读补口 | 契约 `v2.3`，端点 37→38；`R43`/`R37` 的 UI 阻塞解除 |
| 2 | 交付与 NFF 专用弹窗 | 载荷全部来自服务端（签名件/`approvalId`），无手填 id 入口 |
| 3 | 总览信息层级重排 | 首屏=调度；删重复卡片；口径可解释（126 vs 135） |
| 4 | `R48` CLS 定位与修复 | 三页 CLS 全 0（骨架同形 + 固定槽位 + 预留宽度） |
| 5 | 侧栏"收起后无法展开" | 真实缺陷，已修 + 键盘用例固化 |
| 6 | 收起态导航无可访问名 | 加 `aria-label` + `aria-current`，已固化 |
| 7 | 报告 iframe 读屏缺口 | 保留沙箱 + 同源 `ReportSummary` 文字版 |
| 8 | Lighthouse 环境结论订正 | 换启动参数后可跑；上一轮"不可用"结论作废 |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| `T-P312` / `T-P303` | 主理人 Agent | `frontend/e2e/**`、`docs/test/**` | 本轮收口；下一轮开工前先声明 `frontend/**` / `backend/**` 所有权 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| **R48** | ~~列表页 CLS 0.0419~~ | **已关闭（2026-11-02）**：骨架行数=每页条数 + 预留表头宽度，4 次采样全 0，且 `perf.spec.ts` 会记录位移元素 | `docs/test/2026-11-02-p3-round1.md §3.3` |
| **R49** | 附件**未做病毒扫描**；去重仅在服务层（并发同文件可能落两行） | 恶意文件可被存储与下载（下载侧已用 `nosniff`+`sandbox`+`attachment` 兜底） | 需引擎/沙箱环境；已在 `ADR-0061` 明确"未做"，不得声称"已安全上传" |
| **R50** | 附件为**本地盘**存储 | 多实例部署时文件不共享 | 上多实例前必须换对象存储（另立 ADR） |
| **R51** | 进程在"落盘成功、事务提交前"崩溃 → 孤儿文件 | 磁盘占用增长 | 需清理任务（按 `attachment` 表反查无引用文件） |
| **R43** | ~~附件上传未实现~~ | **已关闭（2026-11-02）**：`POST /attachments` 已实现并接入 UI | 同上 §2 |
| **R37** | ~~质检/交付/NFF 动作未开放~~ | **已关闭**：`PASS_QC`/`QC_RETURN` 走质检面板，`DELIVER`/`NFF_CLOSE` 走专用弹窗 | 同上 §2.3/§2.4 |
| **R53** | 真人读屏未实测 | `T-P303` 无法收口 | 需 NVDA + 第二人走查（下一轮第一项） |
| **R54** | `NFF_CLOSE` 无浏览器 E2E | UI 回归只能靠集成测试 | 需构造"证据改绑 + 主管审批"夹具 |
| **R46** | 总览请求 33（生产）仍为 8 次逐态 COUNT | 数据量增长后变慢 | 聚合端点仍归 `T-P208` 后续 |
| **R47'** | 折扣场景 UI 未开放 | 开放前须重验金额预览 | 未变 |
| **R41** | `T-P211` 契约 §8 ⑤ 与 §6 ③ 表述矛盾 | 契约表述待修 | 只改表述，不改端点；未变 |
| **R42** | 审计主体为 `STAFF:{id}` 而非 username | `uploaded_by` 等列形态与注释不符 | 既有全局事实；附件沿用同一口径（员工为 username） |
| R16 | 应用运行账号仍默认 `root` | 权限过大 | `T-P304`（P3.5） |
| R30/R31 | `sameRelease` 口径；1205/1213 未压测 | 极端下 409 | `T-P306`（P3.5） |
| R36 | 演示数据与 `-Pit` 共享 `wxxm_test` | 并发跑会污染 | 互斥执行；未变 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **后端** | `backend/`（附件：`service/attachment/**`、`controller/AttachmentController`、`entity/Attachment`、`vo/AttachmentVO`） |
| **契约** | `docs/api/api-spec.md`（`v2.3`）+ 三分册；`docs/api/README.md`（新哈希） |
| **前端** | `frontend/src/**`（`AttachmentPanel`/`DeliverDialog`/`NffCloseDialog`/`ReportSummary`、`DashboardView` 重构） |
| **测试** | `docs/test/2026-11-02-p3-round1.md`、`docs/test/perf/perf-samples.json`、`docs/test/perf/lh-run-1..3`、`docs/test/a11y/axe-violations.json`、`docs/test/screenshots/`（26 张） |
| 治理 | `DECISIONS.md`（`ADR-0061`/`ADR-0062`；`ADR-0021~0036` 归档至 `docs/archive/decisions/p1-domain-arch-0021-0036.md`）、`TODO.md`、`HANDOFF.md`、`docs/journal/2026-11-02-lead-p3-round1.md` |
