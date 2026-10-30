# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**T-P215 整改 + 第一轮独立复核响应（2026-10-30）**。

---

## 0. 三十秒版

第一轮独立复核在 `1c1194c` 上判**不通过**（3 项阻塞：9 条边只有分类计数、快照 hash 篡改无用例、
`conclusion=3` 阻断 `PASS_QC` 无集成用例）。本轮全部闭环：

- 17 条边 **17/17 逐字段**（`P2TransitionCoverageIT` 21 条，含 `operator`/`operated_at`/`request_id`）；
- 快照篡改 **2 条真实 DB 篡改**用例（走生产 `verifySnapshot`，三入口均 4102）；
- 质检待判定 **2 条双层**用例（API 层 4103 + DB 触发器 `trg_qc_check_bu` 拒绝）。

门禁：**单测 130/130、集成 228/228 ×2**，exit 0；跑前跑后库行数逐项相等。
**两次突变实验**证明新断言能抓错（`from_status` 改 20 → 失败；移除 `verifySnapshot` → 失败）。

**`R44` 第二轮独立复核仍未执行 → P2 不冻结。**
**下一轮唯一入口：第二轮独立复核**（复核清单见门禁报告 §10，含 2 个突变抽查）。

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | 17 边逐字段断言（补 9 条 + `assertLastLogFull`） | `it/P2TransitionCoverageIT.java` |
| 2 | 报告快照篡改检测（2 条，真实 DB 篡改） | `it/ReportSnapshotIT.java` |
| 3 | 质检待判定双层验证（API + 触发器） | `it/QcRoundIT.java` |
| 4 | 门禁报告 3 处事实错误订正 + 统计更新 | `docs/test/2026-10-29-t-p215-p2-gate.md §1.1/§2.2/§3` |
| 5 | 整改关闭矩阵（对 D-1~D-9 逐条响应） | `docs/test/2026-10-30-t-p215-remediation.md` |
| 6 | 第一轮复核报告原样入库 | `docs/review/04-t-p215-independent-qa.md` |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | `feat/p1-exit-p2-core`；**远端 `feat`/`main` 均停在 `1c1194c`，`7e5468a` 之后的整改提交仅在本地**（`git ls-remote --heads origin` 核实，2026-10-30） |
| 本轮提交 | `7e5468a`（QA 报告）→ `918db40`（17 边）→ `01a8e44`（篡改）→ `7034c08`（QC 触发器）→ docs |
| 生产代码 | **零改动**（`git diff backend/src/main/java` 为空；两次突变均已恢复并校验） |
| `wxxm` / `lims` | **未被写入**（`wxxm` 仍 0 表；`lims` 28 表未访问） |
| `wxxm_test` | `repair_order 306` / `report_version 3` / `qc_check 33` / `sys_user 5`，跑两遍不变 |
| QA worktree | `D:/wxxm-qa-t215` 仍存在（detached `1c1194c`，只读审查用；可 `git worktree remove`） |

## 3. 验证真实结果（2026-10-30 本机）

| 项 | 结果 |
|---|---|
| 后端单测 | `mvn -o -B clean test` → **130/130**，exit 0 |
| 后端集成 | `mvn -o -B -Pit test` → **228/228**（连续两次），exit 0 |
| 17 边定向 | `-Dtest=P2TransitionCoverageIT` → 21/21 |
| 快照定向 | `-Dtest=ReportSnapshotIT` → 6/6 |
| 质检定向 | `-Dtest=QcRoundIT` → 7/7 |
| P2 演示 | 本轮**未重跑**（需 8081 后端）；脚本未改，沿用 `2026-10-29-t-p215-p2-gate.md §5` 真实输出 |
| 前端 | 本轮零改动，未重跑 |

**环境**：JDK `21.0.12.1+1` 必须显式 `JAVA_HOME`（PATH 默认仍是 JDK 8）；Maven 3.8.8；
MySQL 8.0.44 @ 127.0.0.1:3306，`CURRENT_USER()=root@localhost`，测试库 `wxxm_test`。

## 4. 未解决问题与风险（按优先级）

1. **`R44` 第二轮独立复核未执行**：P2 冻结的唯一缺口。**不得由本轮修复者自行判定通过。**
2. **`R16` 应用账号仍 root**：`application.yml:16` `${WXXM_DB_USER:root}`；迁移侧已最小权限。P3 安全任务。
3. **`R30`**：`sameRelease` 以服务端 outstanding 为参数，部分消耗后同键重试可能 422。
4. **`R31`/`R33`**：1205/1213 已映射 409+4202，但**未压测**；频率未观察。
5. **`T-P108b` 已满足**：由 `NffCloseIT`（TECH 调 `/actions` 的 `NFF_CLOSE` 正例）+ `OrderActionIT`（CS 同端点 403 反例）共同覆盖。`/actions` 未认证 401、跨网点 403 的端点级专项属**后续增强建议**（非正式要求），归 P3 测试增强。
6. **`R36`/D-8**：演示与 `-Pit` 共享 `wxxm_test`，**无自动互斥锁**（仅人工约定 + 脚本 allowlist）。
7. **`R46`**：总览请求数 `STATUS` 写 18、`T-P303` 报告写 34，口径未写明，需统一表述。
8. **`R48`**：列表页 CLS 0.0419，未定位触发元素。
9. **`T-P303` 残留**：Lighthouse 未运行、报告 iframe 自动化扫描、读屏实测。
10. **`R41`/`R42`/`R43`**：契约 §8 ⑤ 表述矛盾、审计主体 `STAFF:{id}`、`POST /attachments` 未实现。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| 第二轮独立复核 | 本轮由修复者完成，不得自任 QA |
| 改生产代码 | 三次排查均未发现生产缺陷，测试缺口已用测试关闭 |
| `R30`/`R31` 压测 | 需独立压测脚本与时间窗；不属 `T-P215` 硬门槛 |
| 统一 `R46` 口径 | 属 P3 文档，需先确认统计口径 |
| `p2-demo.sh` / 前端重跑 | 本轮零改动；重跑需占 8081 且与 `-Pit` 互斥 |
| 清空 `wxxm_test` | 任务明令禁止 |
| `git push` / 改 `main` | 未授权 |

## 6. 下一轮从哪开始（唯一入口）

```
第二轮独立复核（固定 commit = 本轮 docs 提交后的 HEAD）
   |  ① 独立 worktree（不得复用修复者工作区）
   |  ② 复核清单：docs/test/2026-10-29-t-p215-p2-gate.md §10（10 项，含 2 个突变抽查）
   |  ③ 判定三档：通过 / 条件通过 / 不通过
   v
复核通过 → 改 T-P215 为 ✅、写"P2 已冻结"
   |
   v
T-P601 2D SVG 热点 + 部件信息联动（不是三维模型）
```

### 6.1 启动前必读（按序，≤20 分钟）

1. `STATUS.md` §1/§3/§6（当前态、测试基线、风险）。
2. `docs/review/04-t-p215-independent-qa.md`（第一轮问题原文）。
3. `docs/test/2026-10-30-t-p215-remediation.md`（逐条闭环与突变证据）。
4. `docs/test/2026-10-29-t-p215-p2-gate.md` §1.1/§2.2/§3（订正后的口径）。
5. `DECISIONS.md`：`ADR-0052`（4101/4102 分层）、`ADR-0055`（质保 3 月）、`ADR-0059`（只读补口）。
6. `docs/journal/2026-10-30-lead-t-p215-remediation.md`（本轮 3 个坑 + 4 条可复用结论）。

### 6.2 启动门禁

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 工作区清洁 | `git status --short` 为空；HEAD = 本轮 docs 提交 |
| 2 | 演示互斥 | 跑 `-Pit` 前确认无 `p2-demo.sh`/`db/verify` 在跑 |
| 3 | 后端单测 | `mvn -o -B clean test` **=130** 全绿 |
| 4 | 后端集成 | `mvn -o -B -Pit test` **=228** 全绿（不是"≥"） |
| 5 | 数据无污染 | 跑前跑后 `repair_order/report_version/qc_check/sys_user` 行数相等 |
| 6 | 迁移身份 | `migrate.sh` 输出 `CURRENT_USER() = wxxm_migrator@localhost` |

## 7. 下一轮开工前必须知道的约束

1. **单一写入者**：同一时间只允许一个 Agent 改 `backend/**` 或 `frontend/**` 或 `db/**`。
2. **迁移唯一入口** `db/scripts/migrate.sh`；root 硬拒绝；历史迁移不可变。
3. **三套口令**：`DB_PASSWORD`（管理员/应用）、`WXXM_MIGRATOR_PASSWORD`、`WXXM_DEMO_PASSWORD`，互不相同；`_logs/env.sh` + `_logs/demo.env`（gitignored）。
4. **`wxxm_test` 独占**：`-Pit` 与 `db/verify` 不得同时跑；演示与 `-Pit` 互斥（无自动锁）。
5. **不要改冻结契约**：新增端点/字段先立 ADR + 改 `docs/api` 并重算 LF 归一化哈希。
6. **不可变触发器**：`quote_version`/`quote_item`/`report_version`/`after_sales_case`（终态）的夹具只能按既有边界操作；**测试不得禁用触发器或改历史迁移**。
7. **草稿态可改、已签发不可改**：`trg_report_version_bu` 只在 `OLD.status<>1` 时冻结内容——这是快照篡改测试能用真实 DB 篡改的前提。
8. **`AuditActor.current()` 对员工返回 `STAFF:{id}`**（令牌无 username）；按 uploader/operator 匹配的夹具必须用这个形状。
9. **`4102` 是业务码不是 HTTP 码**；数据库触发器抛的是 `DataAccessException`，两者不得混写。
10. **提交留在本地**，不推送；QA 基于固定 commit 只读复核。
