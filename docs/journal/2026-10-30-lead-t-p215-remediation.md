# T-P215 整改：把"作者自证"补成"能被突变检验的证据"

> 日期：2026-10-30 · 执行者：主理人 Agent（**修复者**，非独立 QA）
> 输入：`docs/review/04-t-p215-independent-qa.md`（@ `1c1194c`，判不通过）
> 产出：`918db40` / `01a8e44` / `7034c08` + 文档订正
> 结论：3 项阻塞已闭环；**P2 仍不冻结**（第二轮独立复核未做）

---

## 1. 目标

第一轮复核判"不通过"，三条都是**证据缺口**而不是功能错误：

1. 17 条边只有 8 条逐字段，另外 9 条只有 `event_type` 分类计数；
2. `ReportService.verifySnapshot` 有实现，但没有任何用例触发它；
3. `trg_qc_check_bu` 存在，但只有 `QcResultDeriverTest` 断言了 label。

目标不是"让报告变绿"，是**让这三件事各有能失败一次的测试**。

## 2. 做法（按依赖顺序）

### 2.1 先核实 QA 的前提，不照抄结论

QA 说"9 条边只有分类计数"，我逐条回读后发现 **E1 判断有误**：
`NffCloseIT#shouldCloseNffWithApprovalAndWriteExceptionLog` 第 ④ 步早已断言
`action/from_status/to_status/event_type/reason/operator` 六字段（`NffCloseIT.java:134-139`）。
真实缺口是 **8 条**（V1~V6、R1、E2），不是 9 条。

处理：仍补 9 条（含 E1 的最小复现），理由写在类注释与报告 §3——
**让 17 条边在同一个类里格式统一、可逐条比对**，而不是"证据散落五个类，没人能一眼确认 17/17"。
但在文档里如实标注"E1 此前已有断言，本轮是口径统一，不是零覆盖"。**不为了凑数而虚报缺口，也不为了省事而留下不一致的口径。**

### 2.2 分批提交，每批自带验证

| 批次 | 内容 | commit | 定向结果 |
|---|---|---|---|
| 0 | QA 报告原样入库（单独提交，不与修复混提） | `7e5468a` | — |
| 1 | 17 边逐字段 + `assertLastLogFull` | `918db40` | 21/21，含 E2E/NFF/QuoteFlow/QcRound 共 49/49 |
| 2 | 快照篡改 2 条 | `01a8e44` | 6/6 |
| 3 | 质检待判定 2 条 | `7034c08` | 7/7 |

### 2.3 每批都做突变验证，而不是"跑绿就算"

| 突变 | 结果 |
|---|---|
| `OrderActionService` 写流水时把 `from` 硬改为 `DIAGNOSING`（边表不动，只让流水记错） | `[from_status] expected: 30 but was: 20` ❌ |
| 移除 `ReportService.detail()` 的 `verifySnapshot(report)` | `$.code expected:<4102> but was:<0>` ❌ |

两次都只改一行、跑一条用例、立即恢复，并以 `git diff backend/src/main/java` 为空作为"未留痕"的判据。

## 3. 三个判断（以及为什么不是别的做法）

### 3.1 快照篡改用"真实 DB 篡改"，不用 repository mock

任务书允许"受控 Repository 故障注入"，但先查了触发器的冻结条件：
`trg_report_version_bu` 的判断是 `IF OLD.status <> 1 AND (...内容列变了)` ——
**草稿态（status=1）本来就允许 `UPDATE snapshot_json`**。

所以不需要 mock：直接 `jdbc.update` 改库里的字节，走的仍是生产 `verifySnapshot`。
这比 mock 强一档——测的是"有人真的把库改了"这个场景，不是"假设 repository 返回了坏数据"。

同时验证了 6 件事：篡改前正常通过、改内容被拒、换 hash 被拒、三入口（详情/正文/签发）都拒、
正文不出网且不是 HTML、**服务不得静默修复库内数据**（只读，不能把 snapshot 写回原值）。

### 3.2 `conclusion=3` 必须拆两层测

读 `OrderActionService#passQc` 时发现服务层顺序是：

```java
if (round.result != 1) → 4103 "未判定为通过"
if (countPendingItems > 0) → 4103 "存在待判定质检项"
```

而 `result=1` + `conclusion=3` 这个组合**被触发器禁止存在**（`QcResultDeriver` 也不会派生出来）。
也就是说：**服务层在到达触发器之前就已经拒绝了**。

如果只写一条"调 PASS_QC 返回 4103"的用例，等于**完全没测数据库最后一道防线**。
所以拆成两条：

- API 层：真实提交含 PENDING 的轮次 → 派生 `result=0` → `PASS_QC` 4103（验证业务流程正确）；
- DB 层：绕过服务层直接 `UPDATE qc_check SET result=1` → 触发器 `SIGNAL 45000`（验证最后防线真的存在）。

第二条才是任务书要的"真实 MySQL 触发器集成测试"。为了让"触发器真的执行"可证，
断言消息用了 `cannot be PASS`——`grep -rn "cannot be PASS" db/ backend/src/main` 全仓唯一命中 `V6__qc_report.sql:129`。

### 3.3 文档订正不许"全文替换"

三处错误里最麻烦的是 `4102`：
原报告把"改已签发报告"写成 `→ 4102`。但 `ReportController` **只有 2 个 POST**，
根本没有"修改已签发报告内容"的写入口；`4102` 是 `TerminalStateException` 的业务码，
在这条路径上不可达。真实保护是 DB 触发器，测试也是 `jdbc.update` + 断言 `DataAccessException`。

处理：新增 §1.1 更正表 + 一段"术语纪律"，明确区分**业务码 / HTTP 码 / 数据库异常**，
并把"`4102` 只能由 `TerminalStateException` 产生"写死。否则下一轮又会有人把 `DataAccessException` 记成 4102。

## 4. 踩坑（现象 → 根因 → 处理）

| # | 现象 | 根因 | 处理 |
|---:|---|---|---|
| 1 | `shouldPassQcFromQcPending` 断言 4 条明细失败（实际 3） | 我的 `insertQcItems` 只插了 3 条（漏 `FUNCTION`），而 `failedQcRound` 又单独插了 1 条 `FUNCTION=FAIL` | 把 `insertQcItems` 改为插满 4 条，并先查 `uk_qci_check_code` 是否已存在；`failedQcRound` 复用它 |
| 2 | `shouldDeliverFromReady` 抛 `ClassCastException: java.sql.Date cannot be cast to java.time.LocalDate` | `jdbc.queryForMap` 对 `DATE` 列返回 `java.sql.Date` | 改用 `jdbc.queryForObject(..., LocalDate.class, ...)` 单独取，不 casting |
| 3 | 想用"PASS_QC 返回 4103"证明触发器，但永远走不到触发器 | 服务层 `round.result != 1` 先行拦截 | 拆 API/DB 两层（见 §3.2） |

坑 1 和坑 2 都是**测试代码自身的错**，不是生产缺陷——这一点必须写清楚，否则会被误读成"发现了两个 bug"。

## 5. 验证

| 项 | 结果 |
|---|---|
| 单测 | 130/130，exit 0 |
| 集成（两遍） | 228/228、228/228，exit 0 |
| 17 边定向 | 21/21 |
| 快照定向 | 6/6 |
| 质检定向 | 7/7 |
| 库状态 | 跑前跑后 `306/3/33/5` 逐项相等；`wxxm` 0 表；`lims` 未写入 |
| 生产代码 | `git diff backend/src/main/java` 为空 |

## 6. 可复用结论

1. **"分类计数"不能替代逐边断言**：把 `CONFIRM_QUOTE` 的 `from_status` 记成 20，
   事件类型计数与最终状态**都不会变**。审计流水一旦记错，靠状态断言永远发现不了。
2. **每补一条关键断言，就设计一次能让它失败的突变**。两次突变各花不到 2 分钟，
   但把"我认为它有效"变成了"我证明它有效"。
3. **服务层有拦截时，数据库测试必须绕过服务层**。否则测的是服务层，不是数据库；
   而"服务层会不会被绕过"恰恰是安全评审要问的问题。
4. **草稿态可改、已签发不可改**是报告快照测试能用真实篡改的前提；
   读触发器条件比读注释可靠（注释说"冻结"，条件其实只冻结 `status<>1`）。
5. **文档里的数字要跟着 commit 走**：`214` 在 `1c1194c` 上已经是 `215`。
   写"实测 X"时要同时写"在哪个 commit 上测的"，否则下一轮必然对不上。
