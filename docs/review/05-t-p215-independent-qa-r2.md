# 第二轮独立 QA 复核报告 · T-P215 / P2 冻结裁决

> **复核对象**：`feat/p1-exit-p2-core` @ `16aff181f818d6faa8b672c338a95ee58a1c12c3`（固定，审查期间未移动）
> **复核方式**：只读。独立 worktree `D:/wxxm-qa-t215-r2`（detached `16aff18`），不复用旧的 `1c1194c` 工作区。
> 临时突变仅在该 worktree 内注入并已恢复（`sha256` 与 `git status` 双重校验）。
> **复核日期**：2026-10-30
> **裁决**：**条件通过（Conditional Pass）** — 技术验收全部达标；2 项文档一致性缺陷 + 1 项演示未复验须在冻结公告前修正。

---

## 1. 结论摘要

| 维度 | 结果 |
|---|---|
| 提交与工作区 | ✅ `16aff18`，`git status` 空，5 个提交结构清晰，生产代码零改动 |
| 17 条边逐字段断言 | ✅ **17/17** 参数与状态机一致（逐条核对，见 §4） |
| 突变 1（`from_status`→20） | ✅ 独立复现失败，定位精确到 `[from_status] expected: 30 but was: 20` |
| 快照篡改检测 | ✅ 真实 DB 篡改，走生产 `verifySnapshot`；三入口均拒 |
| 突变 2（移除 `detail` 校验） | ✅ 独立复现失败于 `$.code expected:<4102> but was:<0>` |
| 突变 3（附加，移除 `content` 校验） | ✅ 失败且**真的渲染出了 HTML**——证明"不出网"断言有效 |
| QC 待判定分层 | ✅ API 层 4103（服务层）+ DB 层触发器 `cannot be PASS`（绕过服务层），未禁用触发器 |
| 全量测试 | ✅ 单测 **130/130**、集成 **228/228 ×2**，exit 0 |
| 数据隔离 | ✅ 跑前跑后 `306/3/33/5` 逐项相等，`wxxm` 0 表，`lims` 未写入 |
| 文档一致性 | ❌ **D-10**："已推送，origin 同 sha" 是错的（远端仍在 `1c1194c`）<br>❌ **D-11**：T-P108b 端点表述与正式定义不符 |
| 上一轮 9 项问题 | 7 项关闭，2 项按设计保留（`R16`/`R36`），2 项新增（D-10/D-11） |

**一句话**：代码与测试这一层，修复者没有虚报——我独立做出来的每个数字、每个突变结果都与其一致。卡住冻结的不是技术，是两句写错的文档。

---

## 2. 复核环境与方法

| 项 | 值 |
|---|---|
| 工作区 | `D:/wxxm-qa-t215-r2`，`git worktree add --detach 16aff18`，与主工作区及旧 QA 工作区物理隔离 |
| 只读纪律 | 未改业务代码/测试/正式任务状态；唯一写入是本报告与路线图 |
| 突变纪律 | 在 r2 内注入 → 跑单用例 → `git checkout --` 恢复 → `sha256` 比对 + `git status` 为空 |
| 工具链 | JDK `21.0.12.1+1`（显式 `JAVA_HOME`，PATH 默认仍是 JDK 8）；Maven 3.8.8；MySQL 8.0.44 @ 127.0.0.1:3306 |
| 数据库身份 | `CURRENT_USER() = root@localhost`；目标库 `wxxm_test`（`DATABASE()` 为空时显式限定库名） |
| 互斥 | 跑测试前确认无 wxxm 后端进程、无并发 `-Pit`/`p2-demo.sh` |

---

## 3. Git 同步事实（D-10，新增缺陷）

用户任务指出报告存在矛盾（正文写"已推送"，最终回复写"本轮没有 push"）。实测**以 `ls-remote` 为准**：

| 检查 | 结果 |
|---|---|
| `git rev-parse HEAD` | `16aff181f818d6faa8b672c338a95ee58a1c12c3` |
| `git rev-parse origin/main` | `1c1194ce25efc28b2b6ce87c3e3988106aa2963a` |
| `git rev-parse origin/feat/p1-exit-p2-core` | `1c1194ce25efc28b2b6ce87c3e3988106aa2963a` |
| `git ls-remote --heads origin`（**真实远端**） | `feat/p1-exit-p2-core = 1c1194c`、`main = 1c1194c`、`docs/p0-archaeology = f11bfee` |
| `git log --oneline origin/feat..HEAD` | **5 个提交**：`7e5468a`/`918db40`/`01a8e44`/`7034c08`/`16aff18` |
| `git merge-base --is-ancestor 16aff18 origin/feat/...` | **NO** |

**判定**：本轮的 5 个提交**全部仅在本地**，远端 `feat` 与 `main` 都停在 `1c1194c`。

**缺陷定性**：
- `docs/test/2026-10-29-t-p215-p2-gate.md §9` 与 `STATUS.md §1` 写"**已推送，`origin` 与本地同 sha**"，与事实不符；
- 成因【推断】：把本地 remote-tracking 引用 `origin/feat/...`（= `1c1194c`，上次 fetch 的缓存）误当作"远端当前状态"，且修复后未重新比对 `HEAD` 与 `origin`；
- 影响：**直接削弱"P2 冻结在 `16aff18`"的可验证性**——第三方 clone 远端拿不到这个 commit；
- 级别：**P2（文档一致性 / 可追溯性）**，不阻塞技术验收，但**冻结公告前必须修正**；
- 处置：二选一——① 实际推送该分支（需主执行者授权，本轮 QA 不 push）；② 把表述改为"仅本地，未推送；冻结点为本地 commit `16aff18`"。

---

## 4. 17 条边逐条核对

**方法**：从 `OrderStateMachine.buildEdges()` 取权威边表，逐条比对测试里的
`assertLastLog/assertLastLogFull(orderId, eventType, action, from, to, ...)` 实参。不看方法名，只看参数。

| # | 边（状态机） | 测试实参 | 一致 |
|---|---|---|---|
| V1 | `START_DIAGNOSIS` 10→20 ev=1 | `(1, "START_DIAGNOSIS", 10, 20)` | ✅ |
| V2 | `SUBMIT_DIAGNOSIS` 20→30 ev=1 | `(1, "SUBMIT_DIAGNOSIS", 20, 30)` | ✅ |
| V3 | `CONFIRM_QUOTE` 30→40 ev=1 | `(1, "CONFIRM_QUOTE", 30, 40)` | ✅ |
| V4 | `COMPLETE_REPAIR` 40→50 ev=1 | `(1, "COMPLETE_REPAIR", 40, 50)` | ✅ |
| V5 | `PASS_QC` 50→60 ev=1 | `(1, "PASS_QC", 50, 60)` | ✅ |
| V6 | `DELIVER` 60→70 ev=1 | `(1, "DELIVER", 60, 70)` | ✅ |
| R1 | `QC_RETURN` 50→40 ev=2 | `(2, "QC_RETURN", 50, 40)` | ✅ |
| R2 | `REQUEST_MORE_DIAGNOSIS` 30→20 ev=2 | `(2, "REQUEST_MORE_DIAGNOSIS", 30, 20)` | ✅ |
| B1 | `ROLLBACK_STEP` 20→10 ev=3 | `(3, "ROLLBACK_STEP", 20, 10)` | ✅ |
| B2 | `ROLLBACK_STEP` 30→20 ev=3 | `(3, "ROLLBACK_STEP", 30, 20)` | ✅ |
| B3 | `ROLLBACK_STEP` 40→30 ev=3 | `(3, "ROLLBACK_STEP", 40, 30)` | ✅ |
| B4 | `ROLLBACK_STEP` 50→40 ev=3 | `(3, "ROLLBACK_STEP", 50, 40)` | ✅ |
| B5 | `ROLLBACK_STEP` 60→50 ev=3 | `(3, "ROLLBACK_STEP", 60, 50)` | ✅ |
| E1 | `NFF_CLOSE` 30→60 ev=4 | `(4, "NFF_CLOSE", 30, 60)` | ✅ |
| E2 | `REFUSE_REPAIR` 30→80 ev=4 | `(4, "REFUSE_REPAIR", 30, 80)` | ✅ |
| E3 | `CANCEL_EARLY` 10→80 ev=4 | `(4, "CANCEL_EARLY", 10, 80)` | ✅ |
| E4 | `CANCEL_DIAGNOSING` 20→80 ev=4 | `(4, "CANCEL_DIAGNOSING", 20, 80)` | ✅ |

### 4.1 `assertLastLogFull` 实际断言了什么

`event_type` / `action` / `from_status` / `to_status`（四要素）**+**
`operator` 非空、`request_id` 与请求一致、`operated_at`/`created_at` 非空且落在"请求前 5 秒 ~ 现在 +5 秒"窗口内。

### 4.2 两处如实记录（不影响结论，但要说明）

1. **只有 9 条边用 `Full`，8 条旧边仍只断言四要素**（B1~B5、R2、E3、E4）。
   门禁报告 §3 的表述"17 条边全部以同一范式断言四字段（`assertLastLogFull` 另断言 operator/时间/request_id）"
   技术上没错，但容易被读成"17 条都断言了 operator/时间"。**建议**：把 8 条旧用例也升级为 `Full`，或在报告中写明"9 Full + 8 四要素"。
   级别：P3（四要素是审计核心，operator 由 `AuditActor.current()` 全局统一）。
2. `operator` 只断言"非空"，**未断言等于登录用户**（如 `STAFF:9900021`）。
   这意味着"把 operator 写成别人"仍能通过。建议后续断言具体值。级别：P3。

### 4.3 E1 是否削弱了旧测试

**没有**。`git diff 1c1194c..16aff18 -- backend/src/test/.../NffCloseIT.java` **为空**，
`NffCloseIT:130-142` 的六字段断言（`action/from_status/to_status/event_type/reason/operator`）原样保留。
新增的 `shouldNffCloseFromPendingApproval` 是**增量**，为的是让 17 条边在同一类里可逐条比对。

**同时更正上一轮 QA 的一处判断**：上一轮说 E1"仅分类计数"是**不准确的**——`NffCloseIT` 早有六字段断言。
真实缺口是 8 条，不是 9 条。修复者补 9 条（含 E1）并如实标注了这一点，这个处理是诚实的。

---

## 5. 突变敏感性验证（三次，均为本轮独立重做）

### 5.1 突变 1：流水 `from_status` 记错

| 项 | 内容 |
|---|---|
| 注入 | `OrderActionService:231` 的 `from` → `OrderStatus.DIAGNOSING`（边表不动，只让流水记错） |
| 目标 | `P2TransitionCoverageIT#shouldConfirmQuoteFromPendingApproval` |
| 结果 | ❌ `Tests run: 1, Failures: 1`，exit 1 |
| 失败信息 | `[from_status] expected: 30 but was: 20`（`assertLastLog:131`） |
| 恢复 | `sha256` 回到 `645e39e5…`，`git status` 空，行恢复为 `from` |
| 恢复后 | ✅ 1/1 通过，exit 0 |

**意义**：把 `from_status` 写错时，旧断言（计数 + 最终状态）**不会失败**，只有逐字段断言会。这条突变直接证明了 D-1 的修复是真的。

### 5.2 突变 2：移除 `detail()` 的快照校验

| 项 | 内容 |
|---|---|
| 注入 | 删除 `ReportService.detail()` 里的 `verifySnapshot(report)`（其余两处保留） |
| 目标 | `ReportSnapshotIT#shouldDetectTamperedSnapshotJson` |
| 结果 | ❌ `$.code expected:<4102> but was:<0>`（`ReportSnapshotIT.java:349`） |
| 恢复 | `sha256` 回到 `c299ffd6…`，三处 `verifySnapshot` 均在，`git status` 空 |
| 恢复后 | ✅ 6/6 通过 |

### 5.3 突变 3（本轮附加）：移除 `content()` 的快照校验

| 项 | 内容 |
|---|---|
| 注入 | 只删除 `ReportService.content()` 的 `verifySnapshot(report)` |
| 结果 | ❌ 失败于 `ReportSnapshotIT.java:361`；实测输出显示**真的返回了 `<!DOCTYPE html>…维修报告…`** |
| 恢复 | `sha256` 回到 `c299ffd6…`，`git status` 空 |

**这条比任务要求多做的一步，价值最大**：它证明"发现篡改后不返回不可信内容"不是一句口号——
去掉校验后，HTML 会被真实渲染出来，测试立刻抓住。

---

## 6. 快照篡改检测的实现层核对

| 检查点 | 结论 |
|---|---|
| 是否真实篡改数据库 | ✅ 草稿态（`status=1`）直接 `UPDATE snapshot_json`；`trg_report_version_bu` 只冻结 `OLD.status<>1`，所以这是**真实 DB 篡改**，不是 repository mock |
| 是否走生产校验路径 | ✅ `ReportService.verifySnapshot` 由 `detail`/`content`/`issue` 三处调用；测试分别断言详情、正文、签发三个入口 |
| 错误语义 | ✅ `4102` + `data.expectedHash/actualHash`，`msg` 含"篡改" |
| 不返回不可信内容 | ✅ 正文响应必须是 JSON（非 HTML），且不含"维修报告"或篡改值；突变 3 证明该断言有效 |
| 不静默修复 | ✅ 篡改后 `snapshot_json` 仍是被改值、`content_hash` 仍是原值 |
| 事务回滚与清理 | ✅ 继承基类 `@Transactional`，跑后 `report_version` 仍 3 行 |

**一处细节**：`shouldDetectTamperedContentHash` 断言 `actualHash` = 复算真值、`expectedHash` = 假值，
方向正确（expected 取库内、actual 取重算），不会出现"两边都取库内"的假断言。

---

## 7. QC 待判定：分层是否成立

| 层 | 用例 | 实际验证对象 | 判定 |
|---|---|---|---|
| API | `shouldBlockPassQcWhenQcRoundHasPendingConclusion` | 真实 `POST /orders/{id}/qc` 提交 1 项 `PENDING` → 派生 `result=0/ONGOING` → `PASS_QC` 返 `4103`；工单留 `S50`、零流水、待判定项未被改写 | ✅ 验证的是**服务层业务规则** |
| DB | `shouldBlockQcResultFlipToPassByDbTrigger` | 绕过服务层 `UPDATE qc_check SET result=1` → `DataAccessException` 含 `cannot be PASS`；目标行仍 `0`、另一轮次仍 `1`、工单与流水不变 | ✅ 验证的是**触发器最后防线** |

**分层是否必要【已核实】**：`OrderActionService#passQc` 的判断顺序是
`round.result != 1 → 4103` 在 `countPendingItems > 0 → 4103` **之前**；
而 `result=1` + `conclusion=3` 被触发器禁止存在。所以**只测 API 层永远碰不到触发器**。
修复者拆两层是对的，且报告写明了这个理由。

**未发现**：`DROP TRIGGER`、`SET @`、改 `sql_mode`、改历史迁移——测试是"用合法手段打真实约束"。

---

## 8. 全量测试独立复验

| 命令 | 总数 | 通过 | 失败 | 错误 | 跳过 | 退出码 |
|---|---:|---:|---:|---:|---:|---:|
| `mvn -o -B clean test` | **130** | 130 | 0 | 0 | 0 | 0 |
| `mvn -o -B -Pit test`（第 1 遍） | **228** | 228 | 0 | 0 | 0 | 0 |
| `mvn -o -B -Pit test`（第 2 遍） | **228** | 228 | 0 | 0 | 0 | 0 |

**类级构成（25 个 IT 类）**：
`AfterSalesCaseIT 34`、`P2TransitionCoverageIT 21`、`PartLedgerIT 20`、`AuthFlowIT 17`、`DataScopeIT 16`、`NffCloseIT 15`、`OrderActionIT 12`、`OrderCreateIT 11`、`QuoteRejectIT 11`、`WarrantyFlowIT 9`、`P2GateIT 7`、`QcRoundIT 7`、`QuoteFlowIT 7`、`AuthLiveHttpIT 6`、`ReportSnapshotIT 6`、`PartConcurrencyIT 4`、`PageAndQueryGuardIT 4`、`AfterSalesCaseConcurrencyIT 3`、`ConcurrencyIT 3`、`DeliverIT 3`、`DevProvisioningIT 3`、`P2ConcurrencyIT 3`、`PartBizKeyConflictIT 3`、`AuthAuditIT 2`、`P2EndToEndIT 1`。

**与作者报告比对**：130/130、228/228 ×2 —— **完全一致**，未发现虚报。

**数据隔离**：跑前 → 跑两遍后 `repair_order 306→306`、`report_version 3→3`、`qc_check 33→33`、`sys_user 5→5`；
`wxxm` 0 表、`lims` 28 表未变。r2 工作区两次突变后 `git status` 为空。

**未复验项**：`p2-demo.sh`（需启动后端占 8081，会写 1 单 + 1 报告；只读 QA 不做写操作）。见 §11 前提 3。

---

## 9. T-P108b 残留的正式判定（D-11）

### 9.1 正式定义

`docs/test/2026-10-28-p1-exit-gate.md §5.2` 原文：

> `T-P108b`（层 3：真实 **`/orders/{id}/actions`** 上的 `diagnosis:write` 鉴权）= ⏸ 未执行，
> 作为 `T-P215` 的**强制门禁项**。

要求三要素：**端点 `/actions`** + **权限码 `diagnosis:write`** + **鉴权（允许/拒绝双向）**。

### 9.2 实际覆盖

| 要素 | 证据 | 满足 |
|---|---|---|
| `/actions` 上 `diagnosis:write` **正例** | `NffCloseIT#shouldCloseNffWithApprovalAndWriteExceptionLog`：`TECH` 调 `NFF_CLOSE`（权限码正是 `diagnosis:write`）→ 200 | ✅ |
| `/actions` 上 `diagnosis:write` **反例** | `OrderActionIT#shouldReturn403WhenMissingPermission`：`CS` 调 `NFF_CLOSE` → 真实 403、状态不变、零流水 | ✅ |
| `/actions` 上"有权限正常"通用 | `P2TransitionCoverageIT` 17 条 + `P2EndToEndIT` 全链路 | ✅ |
| 修复者新增的两条 | `P2GateIT` 的 `/orders/{id}/diagnoses`（TECH 200 / CS 403） | ✅ 但**端点不是 `/actions`** |

### 9.3 判定

- T-P108b 的**语义要求已实质满足**（`/actions` 上的 `diagnosis:write` 正反例都有），
  只是没有一条以 `shouldAllowTechSubmitDiagnosis` 命名、以 `/actions` 为端点的专用用例；
- **不构成 P2 冻结的阻塞项**；
- 但门禁报告 §1 ⑦ 写"真实 `/orders/{id}/diagnoses` 的业务鉴权"，与正式定义的 `/actions` **不符**，
  属于**表述不准确**（D-11，P3 文档缺陷）。建议改成：
  "由 `NffCloseIT`（TECH→`NFF_CLOSE` 正例）+ `OrderActionIT`（CS→403 反例）在 `/actions` 上满足；
  另有 `P2GateIT` 两条 `/diagnoses` 端点鉴权作为补充"。

### 9.4 关于"未认证 401"与"跨网点 403"

这两项**不是 T-P108b 的正式要求**，是上一轮 QA 自拟的 7 项检查表中的两项。核实结论：

| 项 | 现状 | 是否构成风险 |
|---|---|---|
| `/actions` 未认证 → 401 | `SecurityConfig`：`anyRequest().authenticated()`，仅 `PUBLIC_PATHS` 放行；`AuthFlowIT:161`/`AuthLiveHttpIT:141`/`DataScopeIT:320` 已证全局行为为真实 401 + JSON | 框架级保证，**不构成** |
| `/actions` 跨网点 → 403 | `OrderAccessGuard.requireWrite` 实现存在（`ForbiddenException`）；售后侧 `AfterSalesCaseIT:317/592` 有跨网点 403 用例；`/actions` 缺端点级用例 | 实现有、全局有旁证、端点级缺用例 → **P3 建议补 1 条**，不阻塞 |

**结论**：不把这两项升级为 P2 阻塞，但也不假装它们"已测"。建议在 `T-P215` 的后续增量里补 2 条（约 30 行）。

---

## 10. 剩余风险分级（逐项判"是否阻塞 P2"）

| ID | 现状（本轮核实） | 级别 | 阻塞 P2？ | 依据 |
|---|---|---|---|---|
| `R16` | `application.yml:16` 仍 `${WXXM_DB_USER:root}` | P2（安全） | **否** | `AGENTS §12` 未列为 P2 功能门禁；迁移侧已最小权限；需新账号+配置+回归，属独立任务 |
| `R30` | `sameRelease` 以服务端 outstanding 为参数 | P2 | **否** | 最坏是"部分消耗后同键重试返 422"，不会错账；需专项定口径 |
| `R31`/`R33` | 1205/1213 已映射 `409+4202`，**未压测** | P2 | **否** | `T-P215` ② 组只要求"库存超卖"不变量，已用条件 UPDATE 证明；死锁属压测专项 |
| `R36` | `p2-demo.sh`/`reset-demo.sh` 均无锁（`flock`/`pgrep` 命中 0） | P3 | **否** | 有人工互斥约定 + 脚本 allowlist 防错库；本轮实测未并发 |
| `R43` | 无 `AttachmentController`，`POST /attachments` 未实现 | P3 | **否** | 演示脚本已显式标注为非 HTTP 夹具；属 `T-P302` 补口 |
| `R46` | `STATUS` 写 18、`T-P303` 报告写 34，口径未写明 | P3 | **否** | 纯文档口径，不影响功能 |
| `R48` | 列表页 CLS 0.0419（3 次中 1 次） | P3 | **否** | 前端体验，不属 P2 后端门禁 |
| `R47'` | 折扣场景 UI 未开放，无折扣场景已验证一致 | P3 | **否** | 功能未开放即无暴露面；开放前须重验 |
| `T-P303` 残留 | Lighthouse 未运行、报告 iframe 扫描、读屏实测未做 | P3 | **否** | 属 `T-P303` 自身门禁，不能被 P2 通过"顺带勾选" |
| `R41`/`R42` | 契约 §8 ⑤ 表述矛盾、审计主体 `STAFF:{id}` | P3 | **否** | 表述与口径问题，不影响判定正确性 |
| **D-10** | "已推送"表述错误 | **P2（文档）** | **是（冻结公告前须修正）** | 影响冻结结论的**外部可验证性** |
| **D-11** | T-P108b 端点表述不符正式定义 | P3（文档） | 否 | 语义已满足，仅表述需更正 |

**P0/P1 级未解决缺陷：0。**

---

## 11. 裁决与冻结前提

### 裁决：**条件通过**

技术验收的全部硬指标达标，且经我独立复现（不是转述作者结论）：

1. 17 条边 17/17 参数正确、逐字段断言、副作用各自校验；
2. 三项阻塞（D-1/D-4/D-5）全部真实闭环，**三次突变均能失败**；
3. 130 单测 + 228 集成 ×2，exit 0，可重复，无数据污染；
4. 生产代码与迁移零改动，未削弱任何旧测试（`NffCloseIT` 未被触碰）。

### 冻结前须完成（3 项，均为文档/演示层面，不需改代码或测试）

| # | 前提 | 验收方式 |
|---|---|---|
| 1 | **修正 D-10**：把"已推送，origin 与本地同 sha"改为事实（"仅本地，未推送"），或由主执行者实际推送 | `git ls-remote` 与文档表述一致 |
| 2 | **修正 D-11**：T-P108b 表述改为"由 `NffCloseIT` + `OrderActionIT` 在 `/actions` 上满足，`P2GateIT` 的 `/diagnoses` 为补充" | 文档与 `2026-10-28-p1-exit-gate.md §5.2` 一致 |
| 3 | **在最终 commit 上复跑 `p2-demo.sh`** 并贴真实输出；若不复跑，须在冻结公告中写明"依据为生产代码零改动 + `1c1194c` 历史输出" | 脚本 output 或明确的风险接受记录 |

**这 3 项完成后的处理**：由主执行者自检即可，**无需再次全量复核**（不涉及代码/测试）；
若修正过程中触碰了 `backend/**` 或 `db/**`，则必须重新送审。

### 不通过的边界（明确写死，防止下一轮被模糊化）

若出现以下任一情况，本轮"条件通过"立即失效，回到"不通过"：

- 为让测试通过而降低断言、删除失败分支、跳过缺失边；
- 禁用/修改数据库触发器或历史迁移；
- 把"未复验"写成"已通过"（尤其 `p2-demo.sh` 与 T-P303 四项）；
- 用 mock 替代真实 DB 篡改/真实触发器验证。

---

## 12. 本轮限制

| 项 | 状态 |
|---|---|
| 独立 worktree | ✅ `D:/wxxm-qa-t215-r2` @ `16aff18` |
| 单测/集成复验 | ✅ 已执行（130 / 228×2） |
| 三次突变 | ✅ 已执行并恢复（`sha256` + `git status` 双校验） |
| `p2-demo.sh` | ⏸ 未执行（只读 QA 不启动服务、不写业务数据） |
| 前端门禁 | ⏸ 未执行（本轮零改动，`T-P303` 结论不变） |
| 压测（1205/1213） | ⏸ 未执行（`R31`，不属 `T-P215` 硬门槛） |
| `git push` | ⏸ 未执行（按约束，不修改远端） |

---

## 13. 与第一轮报告的差异（诚实记录）

| 项 | 第一轮（`1c1194c`） | 第二轮（`16aff18`） |
|---|---|---|
| 17 边断言 | 8 条逐字段 / 9 条分类计数 | **17 条逐字段** |
| E1 判断 | 误判为"仅分类计数" | 更正：`NffCloseIT` 早有六字段断言，真实缺口是 8 条 |
| 快照篡改 | 0 用例 | 2 条，且三次突变证明有效 |
| QC 待判定 | 无集成用例 | API 层 + DB 触发器层各 1 条 |
| 集成总数 | 215 | 228 |
| 结论 | 不通过 | **条件通过**（3 项文档/演示前提） |

**第一轮报告的 D-1~D-9 原文保留在 `docs/review/04-t-p215-independent-qa.md`，未做任何修改。**
本轮整改响应见 `docs/test/2026-10-30-t-p215-remediation.md`（作者侧），两份文件与本报告并存。
