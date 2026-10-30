# 独立 QA 复核报告 · T-P215 / P2 冻结判定

> **复核对象**：`feat/p1-exit-p2-core` @ `1c1194ce25efc28b2b6ce87c3e3988106aa2963a`（固定目标，审查期间未移动）
> **复核方式**：只读。独立 worktree `D:/wxxm-qa-t215`（detached HEAD），与被审查工作区物理隔离；未修改任何业务代码、测试、文档。
> **复核日期**：2026-10-30
> **裁决**：**不通过**。存在 3 项未满足的正式门槛，均为**验证证据缺口**（非 P0/P1 功能错误）；补测约 11 条用例后可重审。

---

## 1. 结论先行

| 维度 | 判定 |
|---|---|
| 提交与工作区 | ✅ 与报告一致（`1c1194c`，`git status` 空，`origin` 同 sha） |
| 自动化测试实测 | ✅ 单测 **130/130**、集成 **215/215 ×2**、exit 0（**非报告所称 214**） |
| 测试可重复与隔离 | ✅ 二跑同结果；跑后库内行数与跑前逐项相等；`wxxm` 库仍 0 表 |
| 6 组门禁 | ❌ 3 组存在证据缺口（④ 缺 1 条、⑥ 缺 1 条、③ 第 3 条降级未标注） |
| 17 条边流水断言 | ❌ 仅 8 条逐字段，9 条只有分类计数（`TODO.md` 明文要求 17 条） |
| T-P108b 层 3 | ⚠️ 端点级 3 项达标，2 项（未认证 /actions、跨网点 /actions）无接口级用例 |
| P0 / P1 缺陷 | **0 / 1**（P1 为证据缺口，非功能错误） |

**为什么是"不通过"而不是"条件通过"**：任务书与 `TODO.md` 均已把"17 条边流水断言"写成硬性验收标准，设计文档 §4.2 又把"`conclusion=3` 阻断 `PASS_QC`"和"hash 篡改检出"写成必须各自计数的组内条目。这三项当前**没有对应用例**。按任务书"Cannot 通过降低断言、跳过缺失边或把未验证项改写为风险接受"的约束，它们只能计为未满足，不能计为通过。

**但要说清楚**：我没有发现功能实现错误。缺的是"证明它对的测试"，不是"它不对"。补测成本约半天，且不需要改业务代码。

---

## 2. 实测基线（本轮真实命令与输出）

环境：Windows 10 + Git Bash；JDK `21.0.12.1+1`（`JAVA_HOME` 显式指定，PATH 默认仍是 JDK 8）；Maven 3.8.8；MySQL 8.0.44 @ 127.0.0.1:3306。

| # | 命令 | 结果 | 退出码 | 与报告比对 |
|---|---|---|---:|---|
| 1 | `mvn -o -B clean test` | **130 / 0 fail / 0 err / 0 skip** | 0 | 一致 ✅ |
| 2 | `mvn -o -B -Pit test`（第 1 遍） | **215 / 0 / 0 / 0** | 0 | 报告称 214，**+1** ⚠️ |
| 3 | `mvn -o -B -Pit test`（第 2 遍） | **215 / 0 / 0 / 0** | 0 | 二跑同结果 ✅ |

集成测试类级构成（实测，共 215）：`AfterSalesCaseIT` 34、`PartLedgerIT` 20、`AuthFlowIT` 17、`DataScopeIT` 16、`NffCloseIT` 15、`P2TransitionCoverageIT` 12、`OrderActionIT` 12、`QuoteRejectIT` 11、`OrderCreateIT` 11、`WarrantyFlowIT` 9、**`P2GateIT` 7**、`QuoteFlowIT` 7、`AuthLiveHttpIT` 6、`QcRoundIT` 5、`ReportSnapshotIT` 4、`PartConcurrencyIT` 4、`PageAndQueryGuardIT` 4、`PartBizKeyConflictIT` 3、`P2ConcurrencyIT` 3、`DevProvisioningIT` 3、`DeliverIT` 3、`ConcurrencyIT` 3、`AfterSalesCaseConcurrencyIT` 3、`AuthAuditIT` 2、`P2EndToEndIT` 1。

**差 1 的归因【已核实】**：`P2GateIT` 现有 7 条，其中 `shouldExposeQcCheckIdUsableByPassQc`（`ADR-0059` 只读补口）由 `af2964f` 加入，晚于门禁报告统计时点。故报告 §2 的 `P2GateIT 6/6` 与 `214/214` 是对**更早 commit** 的统计，不是伪造，但对 `1c1194c` 已过期。

**数据库隔离实测【已核实】**：

| 指标 | 跑前 | 跑两遍后 | 结论 |
|---|---:|---:|---|
| `wxxm_test.repair_order` | 306 | 306 | 零残留 |
| `wxxm_test.report_version` | 3 | 3 | 零残留 |
| `wxxm_test.sys_user` | 5 | 5 | `P2ConcurrencyIT` 漏清缺陷确已修复 |
| `wxxm_test.flyway_schema_history` | 10 | 10 | 迁移链未被扰动 |
| `wxxm` 库表数 | 0 | 0 | 应用库未被触碰 |

> 隔离策略：`application-test.yml` 的库名默认 `wxxm_test`；`p2-demo.sh` 硬编码 `DB_NAME="wxxm_test"` 作 allowlist 并在连库前断言。`lims` / `wxxm_spike` 本轮零访问。清理语句全仓核对：**无全表 `DELETE`/`TRUNCATE`/`DROP`**，均带固定 id 或测试专用区间（`sys_user.id BETWEEN 9960001 AND 9960003`、`username LIKE 'itlive\_%'`）。

---

## 3. 验收矩阵（正式要求 → 实现 → 测试 → 实测）

### 3.1 六组门禁逐组

| 组 | 正式要求 | 实现位置 | 测试 | 实测 | 判定 |
|---|---|---|---|---|---|
| ① | 建单→…→交付→报告签发（1 条） | `OrderActionService` 等 | `P2EndToEndIT`（1 条，含 `QC_RETURN` 退回再修） | 215 内通过 | ✅ 覆盖；但为 **MockMvc**，非真 socket（报告"真 HTTP"表述过强） |
| ② | 超卖 / 双回退 / 双确认 / 同键并发（4 条） | 条件 UPDATE + version | `PartConcurrencyIT` + `P2ConcurrencyIT` | 4 条均通过 | ✅ 满足；报告参数描述错误（见 D-2） |
| ③a | `S70` 动作 → `400`+`4102` | `OrderStateMachine.assertNotTerminal` | `OrderActionIT#M-ACT-25` | HTTP 400 + 4102 + `terminal=true` + `allowedActions=[]` | ✅ |
| ③b | `S80` 动作 → `400`+`4102` | 同上 | `OrderActionIT#M-ACT-26` | HTTP 400 + 4102 | ✅ |
| ③c | 改已签发报告 → **`4102`** | `trg_report_version_bu`（DB 层） | `P2GateIT#shouldRejectUpdateOnIssuedReport` | `DataAccessException` + `IMMUTABLE`；**无 HTTP、无 4102** | ⚠️ 降级未标注（D-3） |
| ④a | 签发后改数据不变 | 快照写时复制 | `ReportSnapshotIT#shouldFreezeSnapshotAndSupersedeOnRegenerate` | 字节级 `snapshot_json` 相等 + HTML 不含新值 | ✅ 强断言 |
| ④b | 重打取快照 | `version_no+1` + `supersedes` | 同上 | 差 1、指针正确、旧版仍 `ISSUED` | ✅ |
| ④c | **hash 篡改检出** | `ReportService:568 verifySnapshot`（渲染前重算） | — | **无用例** | ❌ 缺口（D-4） |
| ⑤ | 保修 `W-01`~`W-07` 互不重复 | `WarrantyEngine` | `WarrantyFlowIT` 7 条独立用例 | 7 条各自独立、断言规则码与 `missingInputs` | ✅ |
| ⑥a | 退回后 `round_no+1` 保留旧轮次 | `QcService` | `QcRoundIT` | 第一轮 `result`/明细数/明细 id 集合逐项不变，两轮 id 不相交 | ✅ 强断言 |
| ⑥b | **`conclusion=3` 阻断 `PASS_QC`** | `trg_qc_check_bu` + 派生逻辑 | 仅 `QcResultDeriverTest` 断言 label | **无集成用例** | ❌ 缺口（D-5） |
| ⑦ | `T-P108b` 层 3 | `OrderDiagnosisController` + RBAC | `P2GateIT` 2 条 | TECH 200 且落库+回写指针；CS 403 且零落库 | ✅（覆盖 3/7 项，见 §5） |
| ⑧ | `T-P209` / `T-P213` | `QuoteService` / `MaterialChangeDetector` | `P2GateIT` 3 条 | 旧 SENT→`6/void_reason=5`、`supersedes` 正确、活跃唯一=1；实质变更→`5/void_reason=2`+清指针；非实质不动 | ✅ 强断言 |

### 3.2 17 条边逐条判定

`OrderStateMachine.EDGE_COUNT = 17`，边表与设计一致（VALID 6 + RETURN 2 + ROLLBACK 5 + EXCEPTION 4）。**边表本身逐条核对无误**，问题在测试证据强度。

| # | 边 | 动作 | 测试 | `event_type`/`action` | `from`/`to` | 判定 |
|---|---|---|---|---|---|---|
| V1 | 10→20 | `START_DIAGNOSIS` | `P2EndToEndIT` | 分类计数 | **无** | ⚠️ 弱 |
| V2 | 20→30 | `SUBMIT_DIAGNOSIS` | 同上 | 分类计数 | **无** | ⚠️ 弱 |
| V3 | 30→40 | `CONFIRM_QUOTE` | 同上 | 分类计数 | **无** | ⚠️ 弱 |
| V4 | 40→50 | `COMPLETE_REPAIR` | 同上 | 分类计数 | **无** | ⚠️ 弱 |
| V5 | 50→60 | `PASS_QC` | 同上 | 分类计数 | **无** | ⚠️ 弱 |
| V6 | 60→70 | `DELIVER` | 同上 | 计数 + 末条 `action` | **无** | ⚠️ 弱 |
| R1 | 50→40 | `QC_RETURN` | `QcRoundIT` + E2E | `event_type=2` 计数=1 | **无** | ⚠️ 弱 |
| R2 | 30→20 | `REQUEST_MORE_DIAGNOSIS` | `P2TransitionCoverageIT` | 逐字段 | **有** | ✅ |
| B1 | 20→10 | `ROLLBACK_STEP` | 同上 | 逐字段 | **有** | ✅ |
| B2 | 30→20 | 同上 | 同上 | 逐字段 + 报价 `5/void_reason=1` + 指针 NULL | **有** | ✅ |
| B3 | 40→30 | 同上 | 同上 | 逐字段 + 报价 `5/void_reason=4` | **有** | ✅ |
| B4 | 50→40 | 同上 | 同上 | 逐字段 + 质检结论未改写 | **有** | ✅ |
| B5 | 60→50 | 同上 | 同上 | 逐字段 + 报告草稿 `1→3` | **有** | ✅ |
| E1 | 30→60 | `NFF_CLOSE` | `NffCloseIT`（15 条含六前置反例） | `event_type=4` + 状态 | **无** | ⚠️ 弱 |
| E2 | 30→80 | `REFUSE_REPAIR` | `QuoteFlowIT` | `event_type=4` + `action` + 检测费 | **无** | ⚠️ 弱 |
| E3 | 10→80 | `CANCEL_EARLY` | `P2TransitionCoverageIT` | 逐字段 + `cancel_reason_code` | **有** | ✅ |
| E4 | 20→80 | `CANCEL_DIAGNOSING` | 同上 | 逐字段 + 草稿报价作废 | **有** | ✅ |

**为什么"分类计数"不能替代逐边断言（举一个具体反例）**：V3 与 B3 都会让 `event_type` 相关计数变化。若把 `CONFIRM_QUOTE` 的 `from_status` 误写成 `20`（而不是 `30`），`P2EndToEndIT` 的分类计数与最终状态 `40` **仍然全部通过**，而流水已失真——审计链断在这里。逐边 `from/to` 断言正是为堵这个口。

`P2TransitionCoverageIT` 的 `assertLastLog(orderId, eventType, action, from, to)` 写法是正确范式，9 条弱边照抄即可。

---

## 4. 缺陷清单

### D-1（P1）9 条边缺少逐边 `from/to` 流水断言 —— **阻塞**

1. **描述**：`TODO.md` 的 `T-P215` 验收标准写明"17 条边流水断言"；当前只有 8 条满足逐字段（`event_type`/`action`/`from_status`/`to_status`），V1~V6/R1/E1/E2 共 9 条仅验证分类计数与最终状态。
2. **证据**：`backend/src/test/java/com/wxxm/it/P2EndToEndIT.java:253-257`（`countLogsByEventType` 计数断言）；`P2TransitionCoverageIT.java:100-108`（正确的逐字段范式，仅用于 8 条）；`docs/test/2026-10-29-t-p215-p2-gate.md:66` 报告自认"这 9 条边**没有**逐边断言 `from/to` 文本"。
3. **复现**：把 `OrderStateMachine` 中 `CONFIRM_QUOTE` 的 `from` 改为 `OrderStatus.DIAGNOSING`（即 20→40），跑 `-Pit`，`P2EndToEndIT` 仍绿。
4. **影响**：审计流水可能记录错误的 `from_status` 而测试全绿；违反 `AGENTS §6.3`"关键业务动作必须有只追加流水，记录 from/to/operator/time/reason"的可验证性。
5. **级别依据**：不是功能错误，但使核心审计不变量失去证明，且是明文验收标准 → P1。
6. **是否阻塞冻结**：**是**。
7. **修复**：在 `P2TransitionCoverageIT` 补 9 条成功路径，统一调用现成的 `assertLastLog(orderId, eventType, action, from, to)`；每条另加一条"动作后状态"断言。约 150 行，不改生产代码。

### D-2（P2）门禁报告 3 处事实性描述与代码不符 —— **不阻塞，但必须更正**

1. **描述**：
   - §1 ③ 行写"`OrderActionIT#M-ACT-25/26`（S50 无关两条为 25/26）"——实际 `M-ACT-25` 是 **S70 QC_RETURN**、`M-ACT-26` 是 **S80 ROLLBACK_STEP**，恰是要求的两条；S50 那条是 `M-ACT-27`。括号内注释把已满足的写成不满足。
   - §1 ④ 行写"含…hash 篡改"——`ReportSnapshotIT` 4 条中**无** hash 篡改用例（见 D-4）。
   - §4 表写"两线程各消 **6 件**、可用 **10**"——实际 `PartConcurrencyIT#shouldAllowOnlyOneConcurrentReserve` 是 `prepare(30, "1.00", "0.00")`，两方各预留 **1 件**、可用 **1 件**。
2. **证据**：`OrderActionIT.java:118,135,151`；`ReportSnapshotIT.java` 全部 4 个 `@DisplayName`；`PartConcurrencyIT.java` 该用例 `prepare` 调用。
3. **复现**：直接对照上述行号阅读。
4. **影响**：读者会误判证据强度；与 `AGENTS §10`"文档门禁：数字与代码一致"冲突。
5. **级别**：P2（文档可信度，不影响运行时）。
6. **是否阻塞**：否，但冻结前应改（否则冻结依据本身不可信）。
7. **修复**：按上述三处逐句更正；`214` → `215`、`P2GateIT 6/6` → `7/7`。

### D-3（P2）③ 组第 3 条"改已签发报告 → `4102`"实为 DB 触发器断言，报告未标注降级 —— **不阻塞**

1. **描述**：`P2GateIT#shouldRejectUpdateOnIssuedReport` 用 `jdbc.update` 直接改库，断言 `DataAccessException` 含 `IMMUTABLE`。这不是 `4102`（`TerminalStateException` 的业务码），也没走 HTTP。
2. **证据**：`P2GateIT.java:240-258`；`ReportController` 仅有 `@PostMapping` 与 `@PostMapping("/{vid}/issue")` 两个端点，**不存在"修改已签发报告内容"的写入口**。
3. **复现**：`grep -n "Mapping" controller/ReportController.java` → 仅 2 个 POST。
4. **影响**：`A-I5`（报告不可变）在 DB 层确有防护且被证明；但"应用层返回 4102"这一要求因**无入口**而不可达。
5. **级别**：P2（要求与实现能力错配，非缺陷）。
6. **是否阻塞**：否，但报告须如实写成"DB 触发器验证；无 HTTP 入口故无 4102"，不能记作"满足 4102"。
7. **修复**：改报告表述；或在 `docs/design/11 §4.2` 把该条改为"DB 层触发器拒绝"，并同步 `TODO.md` 验收口径。

### D-4（P2）④ 组"hash 篡改检出"无用例 —— **阻塞**

1. **描述**：设计要求"hash 篡改检出（3 条）"。实现存在（`ReportService:568` 复算 `content_hash`、`:348` 渲染前校验不一致则不渲染），但**没有任何测试触发这条路径**。
2. **证据**：全仓 `grep -rn "tamper|篡改|expectedHash"` 仅命中 `QuoteFlowIT.java:160`（**报价** `snapshotHash` 篡改）与 `ReportSnapshotCanonicalizerTest.java:131`（断言"可复算"，非"检出"）。`ReportSnapshotIT` 的"客户端传 `contentHash` → 400"是**禁止注入**，与"库内被改后被检出"是两件事。
3. **复现**：`UPDATE report_version SET snapshot_json='{"a":2}' WHERE id=<草稿>` 后调 `GET /reports/{id}/content`，观察是否拒绝渲染 —— 当前无测试覆盖此路径。
4. **影响**：报告防篡改是安全不变量，机制未被证明可用；若 `verifySnapshot` 有实现 bug（如比较方向反了），现有测试全绿。
5. **级别**：P2（安全不变量证据缺失）。
6. **是否阻塞**：**是**（属 6 组门禁之一，设计明文要求）。
7. **修复**：1 条集成用例 —— 造草稿 → 直接 `UPDATE snapshot_json`（绕过触发器，需先确认 `trg_report_version_bu` 对草稿态允许改）→ `GET /content` 断言非 200 且 `code` 为快照校验码；或直接单测 `ReportService.verifySnapshot` 的负例。

### D-5（P2）⑥ 组"`conclusion=3` 阻断 `PASS_QC`"无集成用例 —— **阻塞**

1. **描述**：设计要求该组 2 条。第 1 条（`round_no+1` 保留旧轮次）断言充分；第 2 条无集成用例。
2. **证据**：`QcRoundIT` 5 条 `@DisplayName` 全列（见 §3.1）无 `conclusion=3` 场景；全仓 `grep "conclusion.*3"` 仅 `QcResultDeriverTest.java:93` 断言 `conclusionLabel(3)=="PENDING"`。防护实现存在：`db/migrations/V6__qc_report.sql:114-129` 的 `trg_qc_check_bu` 在 `result=1` 且存在 `conclusion=3` 时 `SIGNAL`。
3. **复现**：无对应用例可跑；触发器本身可通过手工 SQL 触发验证。
4. **影响**：`AGENTS §7.2.3`"未录入/待判定/不合格三态严格区分"是核心规则；"待判定被当成通过"是它要防的具体事故。当前只有 DB 约束、无端到端证明。
5. **级别**：P2（核心规则证据缺失）。
6. **是否阻塞**：**是**。
7. **修复**：1 条集成用例 —— 提交 4 项质检其中 1 项 `conclusion=PENDING` → 断言轮次 `result != 1` 且 `PASS_QC` 返回业务码拒绝（按契约应为 `4103` 或派生拒绝，须先核对 `api-spec`）。

### D-6（P2）`R16` 应用运行账号仍默认 `root` —— **不阻塞 P2 冻结**

1. **描述**：`application.yml:16` 仍是 `${WXXM_DB_USER:root}`。迁移侧最小权限已解决，应用侧未解决。
2. **证据**：`backend/src/main/resources/application.yml:16`。
3. **复现**：不设 `WXXM_DB_USER` 启动，连接身份即 root。
4. **影响**：应用被攻破时持有实例级全部权限（含 `DROP`/跨库）。
5. **级别**：P2（安全加固；若按生产标准评估应升 P1）。
6. **是否阻塞**：否 —— `AGENTS §12` 未把"应用账号最小权限"列为 P2 功能门禁项，且已有独立设计文档 `13-db-migrator-least-privilege.md`。
7. **修复**：建 `wxxm_app` 账号（仅 DML + 必要 EXECUTE），配置默认值改为该账号名，口令走环境变量；补 1 条"用 app 账号启动并跑冒烟"的验证。

### D-7（P3）`STATUS.md` 称分支"无 upstream，未推送"，实际已推送

1. **描述**：`STATUS.md:23` 与 `2026-10-29-t-p215-p2-gate.md:164` 均写"未推送"，但 `origin/feat/p1-exit-p2-core` = `1c1194c`（与本地同 sha）。
2. **证据**：`git rev-parse origin/feat/p1-exit-p2-core` → `1c1194ce…`。
3. **复现**：上述命令。
4. **影响**：误导后续 Agent 以为需先推送；不影响代码。
5. **级别**：P3。
6. **是否阻塞**：否。
7. **修复**：更新为"已推送，`origin` 同 sha"。

### D-8（P3）演示脚本与 `-Pit` 共享库且**无自动互斥**

1. **描述**：`p2-demo.sh` 硬编码 `DB_NAME="wxxm_test"`（防错库），但**无锁文件/进程检测**；`R36` 只靠文档约定"必须互斥"。
2. **证据**：`scripts/p2-demo.sh:30`；全脚本无 `flock`/`pgrep`/`lock`。
3. **复现**：同时跑 `p2-demo.sh` 与 `mvn -Pit test`，可观察到锁等待或计数污染。
4. **影响**：并行执行时结果不可信（不会破坏结构，但会误报）。
5. **级别**：P3（已有 `R36` 登记与人工约定）。
6. **是否阻塞**：否。
7. **修复**：脚本开头加 `mkdir` 原子锁 + `trap` 释放；或写 pid 文件并在检测到 `mvn` 进程时拒绝启动。

### D-9（P3）`p2-demo.sh` 含 1 处非 HTTP 夹具（`R43`）

已在脚本头与输出中显式标注（交付前置需要 `biz_type=3` 附件，`POST /attachments` 未实现），**不构成隐瞒**。记录以备 `T-P302` 补口后回归。

---

## 5. T-P108b 层 3 逐项核验

任务要求 7 项，针对 `/orders/{id}/actions` 与 `/orders/{id}/diagnoses`：

| # | 要求 | 证据 | 判定 |
|---|---|---|---|
| 1 | 未认证访问 | `AuthFlowIT:161`、`AuthLiveHttpIT:141`、`DataScopeIT:320` —— 但**均非 `/actions`** | ⚠️ 端点级缺 1 条 |
| 2 | 已认证无权限 | `P2GateIT#shouldRejectDiagnosisSubmitWithoutDiagnosisWritePermission`（CS→403 且零落库）；`OrderActionIT#shouldReturn403WhenMissingPermission`（CS→NFF_CLOSE 403） | ✅ |
| 3 | 有权限正常请求 | `P2GateIT#shouldAllowTechSubmitDiagnosisOverRealEndpoint`（TECH→200，落库+回写 `current_diagnosis_revision_id`） | ✅ |
| 4 | 不同角色与数据范围 | `AfterSalesCaseIT:317/592`（跨网点→403，按原单网点收敛）、`DataScopeIT` 全组（网点隔离，但对象是 `/parts`） | ⚠️ `/actions` 跨网点缺 1 条 |
| 5 | 不可伪造操作者/角色/目标状态 | `OrderActionService:83` `TOP_ALLOWED=Set.of("action","expectedVersion","payload","requestId")` + `JsonBody.rejectUnknown`（root 与 payload 双层）；`OrderActionIT#M-ACT-28b` 断言带 `targetStatus`→400 | ✅ 结构上不可伪造，机制有用例 |
| 6 | 客户与员工主体边界 | `WarrantyFlowIT` CUSTOMER→403（`order:read:self` 不覆盖员工端点）；`ReportSnapshotIT#shouldHideDraftFromCustomer` 草稿 404 / 签发 200 | ✅ |
| 7 | 权限失败无副作用 | `P2GateIT` 零诊断落库；`OrderActionIT` 各条均断言 `countLogs==0` 且状态未变 | ✅ |

**判定**：5/7 达标，2 项（`/actions` 未认证、`/actions` 跨网点）缺接口级用例。这不是 `T-P108b` 的核心诉求（核心是 `shouldAllowTechSubmitDiagnosis` 在真实端点上跑通，已满足），故不计入 D-1 同级阻塞，但与 D-1 一并补测更完整。

**补充说明**：`P2GateIT` 使用 MockMvc，走完整 Spring MVC 过滤器链与控制器，但非真 socket。项目内"真 HTTP"的证据标准以 `AuthLiveHttpIT`（`java.net.http` 真端口）为上限。本报告不把 MockMvc 称为"真 socket HTTP"，建议报告改用"端点级（MockMvc）"措辞。

---

## 6. T-P211 原单隔离核验

| 不变量 | 断言内容 | 证据 | 判定 |
|---|---|---|---|
| 原单 `status` 不变 | 全流程前后相等 | `AfterSalesCaseIT` 第 21 条（`:614`） | ✅ |
| 原单 `version` 不变 | 逐列相等 | 同上 `:619,635` | ✅ |
| 原单 `updated_at` 不变 | 时间戳精确相等 | 同上 `:621,636` | ✅ |
| 原单维修流水不增 | 条数不变 + `event_type=5` 计数为 0 | 同上 `:638` | ✅ |
| 实体形状隔离 | `AfterSalesCase` 不映射任何 `repair_order` 列 | `entity/AfterSalesCase.java`（报告 §2 声明，形状可查） | ✅ |

售后状态机：`EDGE_COUNT=7`（START/WAIT/RESUME/CLOSE×2/REJECT×2），`TERMINAL` 冻结由 `CaseStateMachine` 白名单实现；`CaseStateMachineTest` **24 条**（含非法边与终态）。幂等：`SCOPE_CASE_CREATE`/`SCOPE_CASE_ACTION` 走统一 `OrderActionGuard`。真并发：`AfterSalesCaseConcurrencyIT` 3 条（`NOT_SUPPORTED` + `@AfterEach` 清理），本轮实测通过。

**结论**：`T-P211` 的原单隔离与状态机证据链完整，`A-I1` 成立。

---

## 7. 配件台账 / 幂等 / 并发核验

| 检查点 | 证据 | 判定 |
|---|---|---|
| 库存条件更新与并发控制 | `PartStockMapper` 全部 `WHERE ... AND version=? AND <数量守卫>`；0 行先重读区分"不足"与"竞态" | ✅ |
| 预留/消耗/退回/释放语义 | 预留 `+reserved`；消耗 `-on_hand & -reserved` 同语句；退回 `+on_hand` 不动 `reserved`；释放 `-reserved` 不动 `on_hand` | ✅ 与 `V5` 约束一致 |
| 重复请求不重复扣减 | `PartLedgerIT` 预留/消耗/退回/释放各 1 条幂等用例，均断言"仍只 1 条流水" | ✅ 4/4 |
| 同键并发与异参冲突 | `P2ConcurrencyIT#shouldReplaySameKeyConcurrentCreate`（两方 code=0 同 orderId、库内 1 单）；`PartBizKeyConflictIT` 3 条（同键异参→422） | ✅ |
| 幂等回放绑定主体 | `PartLedgerIT:222` "另一账号持同一 `Idempotency-Key` → 403，不泄露首次响应" | ✅ |
| `created_by` 是否被误当数据范围授权 | 跨网点 WH→403 由 branch 判定；`DataScopeIT` 6 角色矩阵 | ✅ 未误用 |
| 死锁映射 409/4202 | `GlobalExceptionHandler#handlePessimisticLock`（`PessimisticLockingFailureException`→409+4202） | ⚠️ 有映射、无真实 1205/1213 压测 |

**关于 `R30`/`R31` 是否属 T-P215 硬门槛**：不属于。`T-P215` ② 组只要求"库存超卖"这一条并发不变量，已由 `PartConcurrencyIT` 用条件 UPDATE 证明；`R31`（1062 后 `FOR UPDATE` 死锁）与 `R30`（`sameRelease` 口径）是**压测与口径**问题，需独立压测脚本与时间窗，写成"已复核"反而是造假。**保留为明确剩余风险**，与报告 §7 的口径一致。

---

## 8. 历史风险复核（R16 / R45 / R46 / R47' / R48）

| ID | 当前证据 | 分级 | 是否阻塞 P2 |
|---|---|---|---|
| `R16` | `application.yml:16` 仍 `${WXXM_DB_USER:root}` | P2（安全） | 否 |
| `R45` | `STATUS.md:91` 记"已撤销"：`8200003`/`8200009` 两单 `quote_status` 与报价状态一致 | 已关闭 | 否 |
| `R46` | `STATUS.md:93` 写"15→18"，`T-P303` 报告 §3.2 写"总 34 请求" | P3（口径不一） | 否 |
| `R47'` | 无折扣场景 E2E 一致（135.60==135.60）；折扣 UI 未开放 | P3 | 否（功能未开放） |
| `R48` | 3 次采集 1 次 CLS=0.0419，未定位触发元素 | P3 | 否（前端体验） |
| `R36` | 见 D-8 | P3 | 否 |
| `R30`/`R31` | 未压测 | 风险 | 否 |

**R46 口径矛盾需澄清**：`STATUS.md` 说 18 个请求，`T-P303` 报告说 34 个。两者可能一个是"API 请求数"、一个是"含静态资源的总请求数"，但**没有任何一处写明口径**。按 `AGENTS §10` 文档门禁，这属于"数字与代码不一致"，应统一为"X 个 API + Y 个静态资源 = Z 总请求"的写法。

**注意**：`T-P303` 的 Lighthouse、报告 iframe 自动化扫描、读屏实测**仍未执行**，`STATUS.md:13,15` 与 `T-P303` 报告 §6 均已如实标注。本轮**不改变**该结论，也不把"以真实指标替代"记作 Lighthouse 通过。

---

## 9. 判定与前提

### 判定：**不通过**

**依据**（3 项正式门槛未满足，均为证据缺口）：

| # | 未满足项 | 正式出处 | 缺口 | 补测成本 |
|---|---|---|---|---|
| 1 | 17 条边流水断言 | `TODO.md:77` 验收标准 | 9 条边缺 `from/to` | 9 条用例 |
| 2 | 报告 hash 篡改检出 | `11-p2-core-loop-arch.md:370` ④ | 0 条用例 | 1 条用例 |
| 3 | `conclusion=3` 阻断 `PASS_QC` | 同上 ⑥ | 0 条用例 | 1 条用例 |

**未发现**：P0（无数据完整性/严重安全问题）、P1 级功能错误（所有已实现路径实测通过）。

### 复审判定所需的最小条件

1. D-1 补 9 条逐边用例（复用 `assertLastLog`），`-Pit` 全绿且总数变为 224；
2. D-4 补 1 条 hash 篡改检出用例；
3. D-5 补 1 条 `conclusion=3` 阻断用例；
4. D-2 更正报告 3 处描述 + `214→215`、`6/6→7/7`；D-3 把"4102"改为"DB 触发器验证"；
5. 提交新 commit 后**重新送独立复核**（不得由实现者自判）。

上述 4 项完成后，若无新增失败，可判 **条件通过**；`R16` 作为 P2 安全项进入 P3 或独立安全任务，不阻塞 P2 冻结。

### 关于"条件通过"的边界（明确写死，避免被滥用）

- 补测用例**必须是断言型**，不得用"只断言 HTTP 200"或"只断言状态"充数；每条至少断言 `from/to/event_type/action` 四字段（边用例）或具体错误码 + 副作用为空（反例）。
- 若补测过程中发现实现缺陷（例如 `verifySnapshot` 比较方向错误），须转 P1 并单独修复，不能以"测试通过"掩盖。

---

## 10. 本轮限制（如实记录）

| 项 | 状态 |
|---|---|
| 独立 worktree 执行 | ✅ 具备（`D:/wxxm-qa-t215`，detached `1c1194c`） |
| 后端单测复验 | ✅ 已执行（130/130，exit 0） |
| 后端集成复验 | ✅ 已执行（215/215 ×2，exit 0） |
| 前端门禁复验 | ⏸ 未执行（本轮目标是 P2 后端门禁；前端 `T-P303` 结论未变） |
| `p2-demo.sh` 实跑 | ⏸ 未执行（需启动后端占用 8081；报告 §5 已含作者真实输出，本轮只做脚本静态审查） |
| 真实 1205/1213 压测 | ⏸ 未执行（`R31`，不属 T-P215 硬门槛） |
| Lighthouse / 读屏 / iframe 扫描 | ⏸ 未执行（`T-P303` 残留，不计入 P2 冻结） |

**未执行项一律标 `⏸`，不折算为通过。**

---

## 11. 交接建议

1. **主执行 Agent** 按 D-1/D-4/D-5 补测（约 11 条用例，不改生产代码），按 D-2/D-3 更正报告；
2. 补测后提交新 commit，**重新送独立复核**；复核通过才改 `T-P215` 为 `✅`、才写"P2 已冻结"；
3. `R16` 另立安全任务（P3），不混入本次冻结；
4. `T-P303` 的 Lighthouse / `R48` / 报告 iframe / 读屏**继续按各自任务追踪**，不得因 P2 通过而勾选；
5. P2 冻结后再启 `T-P601`，第一阶段为 **2D SVG 热点 + 部件信息联动**，不是三维模型。

---

## 附录 A · 可复现命令

```bash
# 独立工作区
git -C D:/wxxm worktree add --detach D:/wxxm-qa-t215 1c1194ce25efc28b2b6ce87c3e3988106aa2963a

export JAVA_HOME="/d/lims-tools/jdk-21.0.12.1+1"      # PATH 默认 JDK8，必须显式
export PATH="$JAVA_HOME/bin:$PATH"

cd D:/wxxm-qa-t215/backend
mvn -o -B clean test          # 期望 130/130，exit 0
mvn -o -B -Pit test           # 期望 215/215，exit 0（需 DB_PASSWORD，目标库 wxxm_test）
```

## 附录 B · 审查覆盖清单

- 读：`AGENTS.md`、`STATUS.md`、`TODO.md`、`docs/test/2026-10-29-t-p215-p2-gate.md`、`docs/design/11-p2-core-loop-arch.md §4.2`、`docs/test/2026-10-29-t-p211-after-sales-case.md`、`docs/test/2026-10-29-t-p303-quality-gate.md`
- 读码：`OrderStateMachine`、`OrderActionService`、`GlobalExceptionHandler`、`ApiCode`、`PartStockMapper`/`PartStockService`、`CaseStateMachine`、`ReportService`、`ReportController`
- 读测：`P2EndToEndIT`、`P2TransitionCoverageIT`、`P2ConcurrencyIT`、`P2GateIT`、`OrderActionIT`、`QcRoundIT`、`ReportSnapshotIT`、`WarrantyFlowIT`、`PartConcurrencyIT`、`PartLedgerIT`、`AfterSalesCaseIT`、`DataScopeIT`
- 跑：单测 1 次、集成 2 次、DB 基线前后比对 2 次
- 未跑：前端门禁、`p2-demo.sh`、压测、Lighthouse
