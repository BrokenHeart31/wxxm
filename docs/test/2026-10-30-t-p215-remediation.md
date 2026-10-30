# T-P215 整改关闭矩阵（对第一轮独立复核的响应）

> 输入：`docs/review/04-t-p215-independent-qa.md`（@ `1c1194c`，结论"不通过"，**原文未改**）
> 整改执行：2026-10-30 · 修复者（非独立 QA）
> 分支：`feat/p1-exit-p2-core`
> **本文件只记录"哪条问题、由哪个提交、用什么证据关闭"，不改变 QA 的原始结论。**

---

## 0. 一句话

第一轮复核的 3 项**阻塞项**（D-1/D-4/D-5）全部补齐并做了突变验证；6 项非阻塞项（D-2/D-3/D-6/D-7/D-8/D-9）按"改文档 / 保留风险 / 记 P3"分别处置。
**P2 仍不冻结**——因为本轮由修复者自测，第二轮独立复核尚未执行。

---

## 1. 关闭矩阵

| ID | 原级别 | 原问题 | 处置 | 提交 | 关闭证据 | 状态 |
|---|---|---|---|---|---|---|
| **D-1** | P1 | 17 条边只有 8 条逐字段断言，V1~V6/R1/E1/E2 仅分类计数 | 在 `P2TransitionCoverageIT` 补 9 条统一范式用例，17/17 逐字段；新增 `assertLastLogFull` 断言 `operator`/`operated_at`/`request_id` | `918db40` | `-Dtest=P2TransitionCoverageIT` **21/21**；突变实验见 §2 | ✅ 关闭 |
| **D-4** | P2 | 报告快照 hash 篡改检出 0 用例 | 补 2 条**真实 DB 篡改**用例，走生产 `verifySnapshot`（`detail`/`content`/`issue` 三入口） | `01a8e44` | `-Dtest=ReportSnapshotIT` **6/6**；突变实验见 §2 | ✅ 关闭 |
| **D-5** | P2 | `conclusion=3` 阻断 `PASS_QC` 无集成用例 | 补 2 条分两层：API 层 4103、DB 层 `trg_qc_check_bu` 拒绝 | `7034c08` | `-Dtest=QcRoundIT` **7/7** | ✅ 关闭 |
| **D-2** | P2 | 门禁报告 3 处事实性错误（M-ACT 映射、hash 篡改虚报、并发参数） | 逐处更正，并新增 §1.1 更正表 | 本轮 docs | `2026-10-29-t-p215-p2-gate.md §1.1`、§3、§4 | ✅ 关闭 |
| **D-3** | P2 | "改已签发报告→4102"实为 DB 触发器断言且未标注 | 明确写为"DB 触发器层，`4102` 不可达"，新增术语纪律段 | 本轮 docs | 同上 §1.1 第 2 行 + 术语纪律 | ✅ 关闭 |
| **D-6** | P2 | `R16` 应用账号仍默认 root | **不修**（不属 P2 功能门禁；需新账号+配置+回归） | — | 保留在 `STATUS.md` 风险表 / `HANDOFF.md` | ⏸ 保留（P2 安全项，转 P3） |
| **D-7** | P3 | STATUS 称"未推送" | 第一轮整改时改为"已推送，origin 同 sha"——**这个改法本身是错的**（见 D-10），第二轮已再次订正为"远端停在 `1c1194c`，整改提交仅在本地" | 第一轮 docs + 本轮 D-10 订正 | `STATUS.md`、门禁报告 §9 | ✅ 关闭（经 D-10 二次订正） |
| **D-10** | **P2（文档）** | 门禁报告 §9 / `STATUS.md` / `HANDOFF.md` 写"已推送，`origin` 与本地同 sha"，实际远端 `feat`/`main` 均停在 `1c1194c`，此后提交仅在本地 | 用 `git ls-remote --heads origin` 取真实状态；表述改为**动态口径**——只写"远端最后同步点 `1c1194c`"与"此后提交仅在本地"，**不写死未推送数量**（数量属时点量，用 `git rev-list --count` 现算）；补"remote-tracking 缓存 ≠ 远端实时状态"纪律 | `4e2977e` + 最终收口修订 | 门禁报告 §9 两条纪律、`STATUS.md §1`、`HANDOFF.md §2`、`docs/review/05-*` §3、`docs/review/06-*` §3 | ✅ 关闭 |
| **D-11** | P3（文档） | 门禁报告 §1 ⑦ 把 T-P108b 写成"真实 `/orders/{id}/diagnoses` 的业务鉴权"，而正式定义（`2026-10-28-p1-exit-gate.md §5.2`）是 **`/actions` 上的 `diagnosis:write`** | 改为"由 `NffCloseIT`（TECH→`NFF_CLOSE` 正例）+ `OrderActionIT`（CS→403 反例）**在 `/actions` 上**共同满足；`P2GateIT` 两条 `/diagnoses` 为补充证据、不替代本条"；另列 2 条后续增强建议并明确"非正式要求" | 本轮 D-11 提交 | 门禁报告 §1 ⑦ + 新增 §1.2；`TODO.md` T-P108 行；`HANDOFF.md §4`；`docs/review/05-*` §9 | ✅ 关闭 |
| **D-8** | P3 | `p2-demo.sh` 与 `-Pit` 共享库且无自动互斥 | **不修**（已有 `R36` 人工约定；加锁属脚本增强） | — | `STATUS.md` `R36` 保留 | ⏸ 保留（P3） |
| **D-9** | P3 | 演示脚本含 1 处非 HTTP 夹具（`R43`） | 已在脚本头/输出显式标注，不构成隐瞒 | — | `scripts/p2-demo.sh` 头部 | ✅ 已标注，无需动作 |

---

## 2. 突变敏感性验证（证明新断言不是摆设）

| # | 突变内容 | 目标用例 | 期望 | 实测 | 恢复后 |
|---|---|---|---|---|---|
| 1 | `OrderActionService` 写流水时把 `from` 硬改为 `OrderStatus.DIAGNOSING`（边表与状态流转不动，只让流水记错） | `P2TransitionCoverageIT#shouldConfirmQuoteFromPendingApproval` | 失败且指向 `from_status` | ❌ 失败：`[from_status] expected: 30 but was: 20` | ✅ 21/21；`git diff backend/src/main/java` 为空 |
| 2 | 移除 `ReportService.detail()` 里的 `verifySnapshot(report)` | `ReportSnapshotIT#shouldDetectTamperedSnapshotJson` | 失败于 `$.code` | ❌ 失败：`$.code expected:<4102> but was:<0>` | ✅ 6/6；生产代码零差异 |

> 两次突变均**只改一行、跑一条用例、立即恢复**，恢复后以 `git diff --stat backend/src/main/java/` 为空作为"未留痕"的判据。
> 未对数据库触发器做禁用/改迁移式突变（任务明令禁止），触发器证据改用"消息文本全仓唯一来源"证明（见 §3）。

---

## 3. `trg_qc_check_bu` 的证据链

| 环节 | 证据 |
|---|---|
| 触发器存在且条件正确 | `db/migrations/V6__qc_report.sql:114-132`：`NEW.result = 1` 且存在 `qc_item.conclusion = 3` → `SIGNAL SQLSTATE '45000'` |
| 测试真的触发它 | `QcRoundIT#shouldBlockQcResultFlipToPassByDbTrigger` 用 `jdbc.update("UPDATE qc_check SET result = 1 ...")` 直接改库，**绕过服务层** |
| 断言的消息确属该触发器 | `grep -rn "cannot be PASS" db/ backend/src/main` → 唯一命中 `V6__qc_report.sql:129` |
| 拒绝后无副作用 | 目标行仍 `result=0`；另一合法轮次仍 `result=1`；待判定明细仍 `conclusion=3`；工单 `S50`；`order_status_log` 零行 |
| 历史旁证 | `db/scripts/.verify-03.log:23`：`ERROR 1644 (45000) ... cannot be PASS` |

---

## 4. 11 项新增测试清单

| # | 类 | 用例 | 层次 |
|---:|---|---|---|
| 1 | `P2TransitionCoverageIT` | `shouldStartDiagnosisFromReceived`（V1） | 端点 |
| 2 | 同上 | `shouldSubmitDiagnosisToPendingApproval`（V2） | 端点 |
| 3 | 同上 | `shouldConfirmQuoteFromPendingApproval`（V3） | 端点 |
| 4 | 同上 | `shouldCompleteRepairFromRepairing`（V4） | 端点 |
| 5 | 同上 | `shouldPassQcFromQcPending`（V5） | 端点 |
| 6 | 同上 | `shouldDeliverFromReady`（V6） | 端点 |
| 7 | 同上 | `shouldQcReturnFromQcPending`（R1） | 端点 |
| 8 | 同上 | `shouldRefuseRepairFromPendingApproval`（E2） | 端点 |
| 9 | 同上 | `shouldNffCloseFromPendingApproval`（E1，口径统一） | 端点 |
| 10 | `ReportSnapshotIT` | `shouldDetectTamperedSnapshotJson` | 端点 + 真实 DB 篡改 |
| 11 | `ReportSnapshotIT` | `shouldDetectTamperedContentHash` | 端点 + 真实 DB 篡改 |
| 12 | `QcRoundIT` | `shouldBlockPassQcWhenQcRoundHasPendingConclusion` | 端点 |
| 13 | `QcRoundIT` | `shouldBlockQcResultFlipToPassByDbTrigger` | 数据库触发器 |

> 共 **13 条**（任务书说"11 项"，其中"9 条边 + hash + conclusion=3"按项计为 11；
> hash 与 conclusion=3 各拆成 2 条以便分别验证"内容被改/哈希被换"与"API 层/DB 层"，故用例数 13）。

---

## 5. 测试环境与实测结果

| 项 | 值 |
|---|---|
| 提交 | 见 `git log`：`7e5468a`（QA 报告）→ `918db40` → `01a8e44` → `7034c08` → 本轮 docs |
| 主机 | Windows + Git Bash；JDK `21.0.12.1+1`（显式 `JAVA_HOME`，PATH 默认仍是 JDK 8）；Maven 3.8.8 |
| 数据库 | MySQL 8.0.44 @ 127.0.0.1:3306；`CURRENT_USER()=root@localhost`；测试库 `wxxm_test` |
| 隔离 | 独立写入；跑前确认无 wxxm 后端进程、无并发 `-Pit`；`DATABASE()` 为空时显式限定库名 |

| 命令 | 总数 | 通过 | 失败 | 错误 | 跳过 | 退出码 |
|---|---:|---:|---:|---:|---:|---:|
| `mvn -o -B clean test` | 130 | 130 | 0 | 0 | 0 | 0 |
| `mvn -o -B -Pit test`（第 1 遍） | 228 | 228 | 0 | 0 | 0 | 0 |
| `mvn -o -B -Pit test`（第 2 遍） | 228 | 228 | 0 | 0 | 0 | 0 |
| `-Dtest=P2TransitionCoverageIT` | 21 | 21 | 0 | 0 | 0 | 0 |
| `-Dtest=ReportSnapshotIT` | 6 | 6 | 0 | 0 | 0 | 0 |
| `-Dtest=QcRoundIT` | 7 | 7 | 0 | 0 | 0 | 0 |

**库状态（跑前 → 跑两遍后）**：`repair_order 306→306`、`report_version 3→3`、`qc_check 33→33`、`sys_user 5→5`、`wxxm` 0 表、`lims` 未写入。

---

### 5.1 第二轮 QA「条件通过」三项前提的收口（2026-10-30）

| # | 前提 | 处置 | 提交 | 证据位置 |
|---|---|---|---|---|
| 1 | D-10 Git 同步表述错误 | 用 `git ls-remote --heads origin` 取真实状态（`feat`/`main` 均 = `1c1194c`）；门禁报告 §9、`STATUS`、`HANDOFF` 改为事实；补"remote-tracking 缓存 ≠ 远端实时状态"纪律 | `4e2977e` | 门禁报告 §9 订正说明 |
| 2 | D-11 T-P108b 口径 | §1 ⑦ 改回 `/actions` + `diagnosis:write`；新增 §1.2 三要素表；`P2GateIT` 两条 `/diagnoses` 明确为补充证据；两项端点级专项列为"后续增强建议（非正式要求）" | `1be6f3b` | 门禁报告 §1.2 |
| 3 | p2-demo 最终证据 | **接受历史验证证据**（未重跑）：脚本不自我清理、唯一回退是重置共享库；以 `64a2909..16aff18` 与 `1c1194c..16aff18` 的 `git diff` 证明等价 | `86cba8a` | `2026-10-30-t-p215-demo-evidence.md` |

**收口当时的状态**（历史记录）：`T-P215` 为 🔵，P2 为"候选冻结，待独立 QA 定点确认"。
**最终结果（2026-10-30）**：独立 QA 在 `9423db6` 定点确认通过，`T-P215` 已 🔵→✅、P2 已冻结。

## 6. 仍未关闭 / 不阻塞冻结

| ID | 事项 | 为什么不阻塞 | 归属 |
|---|---|---|---|
| `R16` | 应用账号默认 root | `AGENTS §12` 未列为 P2 功能门禁；迁移侧已最小权限 | P3 安全任务 |
| `R30` | `sameRelease` 以服务端 outstanding 为参数 | `T-P215` ② 组只要求"库存超卖"不变量，已用条件 UPDATE 证明 | 配件口径专项 |
| `R31` | 1062 后 `FOR UPDATE` 仍可能死锁 | 已映射 409+4202；真实 1205/1213 需压测窗口 | 压测专项 |
| `R36`/D-8 | 演示与 `-Pit` 共享库、无自动互斥 | 已有人工约定与 allowlist 防错库；加锁属脚本增强 | P3 |
| `R48` | 列表页 CLS 0.0419 | 前端体验项，不影响 P2 后端冻结 | `T-P303` |
| `R46` | 总览请求数口径 18 vs 34 | 两个数字口径不同且均未写明，需统一表述 | P3 文档 |
| `R43` | `POST /attachments` 未实现 | 演示脚本已显式标注为非 HTTP 夹具 | `T-P302` |

---

## 7. 结论

| 问题 | 结论 |
|---|---|
| 3 项阻塞项是否闭环 | **是**（D-1/D-4/D-5，均有测试 + 突变证据） |
| 6 项非阻塞项是否处置 | **是**（3 项改文档、2 项保留风险、1 项本就合规） |
| 全量门禁 | 130 单测 + 228 集成 ×2，exit 0 |
| 数据污染 | 无（跑前跑后行数逐项相等） |
| 能否宣布 P2 冻结 | **已冻结（2026-10-30）**：最终独立 QA 在 `9423db6` 定点确认通过（D-10/D-11/p2-demo 三项闭合），`T-P215` 已 🔵→✅。冻结点之后只允许治理文档与路线图修改 |

**下一步**：P2 已冻结于 `9423db6`，后续转入 **P3 前端体验与 `T-P303` 收口**
（入口见 `HANDOFF.md §6`、阶段定义见 `docs/design/24-p3-p8-roadmap.md §2`）。
冻结基线不得改动 `backend/`/`db/`/`scripts/`；P3 若需动后端，须记录"冻结后变更"并重跑后端门禁。
