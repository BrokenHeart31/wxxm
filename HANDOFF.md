# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**T-P211 售后事件（2026-10-29）**。

---

## 0. 三十秒版

`T-P211` 已落地：**3 个契约端点**（创建/流转/列表）+ 1 个非契约只读端点（按原单查），
**5 动作 / 7 边纯函数状态机**，`REWORK` 的 `CLOSE` 同事务派生新单，`REFUND` 强制"审批通过 + 禁自审"。
门禁：单测 **130/130**、集成 **193/193**（含售后 34 + 真并发 3），退出码全 0。
**原单零写入**（`A-I1`）由 `shouldNotTouchOriginalOrder` 用 `status`/`version`/`updated_at`/流水条数四项证明。

**P2 仍未冻结**：功能已齐（`T-P201`~`T-P214` 除 `T-P208`），差 `T-P215` 全链路门禁。
**P3 未完成**：`T-P302` 写操作页面、`T-P303` a11y/性能门禁。

**下一轮唯一入口：`T-P215`（P2 全链路验收门禁）**。

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | 售后域状态机（纯函数，7 边） | `domain/aftersales/{CaseStatus,CaseAction,CaseStateMachine}.java` |
| 2 | 售后 Service / Controller / Mapper / VO | `service/aftersales/**`、`controller/AfterSalesCaseController.java`、`mapper/AfterSalesCaseMapper.java` |
| 3 | 幂等 scope + 返修建单流水 + 附件绑定 | `OrderActionGuard`（`case:create`/`case:action`）、`OrderStatusLogWriter#writeCaseReworkCreated`、`AttachmentMapper#bindCaseAttachments` |
| 4 | 售后接口验收 34 条 + 真并发 3 条 + 状态机 24 条 | `backend/src/test/java/com/wxxm/it/{AfterSalesCaseIT,AfterSalesCaseConcurrencyIT}.java`、`unit/CaseStateMachineTest.java` |
| 5 | 实现与验收报告 / 日记 | `docs/test/2026-10-29-t-p211-after-sales-case.md`、`docs/journal/2026-10-29-lead-t-p211-after-sales.md` |
| 6 | 契约实现状态注记 + 哈希重算 | `docs/api/endpoints-qc-report.md`、`docs/api/README.md` |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | `feat/p1-exit-p2-core`（**无 upstream，从未推送**） |
| 代码提交 | `ae3ec9e`（T-P211 实现与测试） |
| 上一轮 | `7272423` 配件；`79437de` 演示数据；`309f86b` 前端；`bc11104`/`db23003` QA 修复；`c229cd5` QA 注记 |
| `wxxm` / `lims` | **未被写入**（`wxxm` 仍 0 表） |
| `wxxm_test` | **当前为种子基线**（`orders=0`，跑 `-Pit` 前按 `R36` 执行过 `--clean`）；演示数据需 `--reset` 重建 |
| `_logs/**`、`_reference/**` | gitignored，不入库 |

## 3. 验证真实结果（2026-10-29 本机）

| 项 | 结果 |
|---|---|
| 后端单测 | `mvn -o -B clean test` → **130/130**，exit 0 |
| 后端集成 | `mvn -o -B -Pit test` → **193/193**，exit 0 |
| 售后定向 | `AfterSalesCaseIT` 34/34；`AfterSalesCaseConcurrencyIT` 3/3；`CaseStateMachineTest` 24/24 |
| 契约端点 | **35/37 已实现**（剩附件上传、小程序登录） |
| 前端（上一轮） | typecheck/lint/33 单测/build 全绿；13 张截图无 console error |

## 4. 未解决问题与风险（按优先级）

1. **`T-P215` 未执行**：P2 全链路门禁。必含 `T-P209`/`T-P213` 独立用例、`T-P108b` 层 3 鉴权、17 边流水断言、`scripts/p2-demo.sh`。
2. **`R41` 契约 §8 ⑤ 表述缺陷**：售后列表"`CS`/`FIN` 全网点只读"与 `CS` 可写自相矛盾；实现按 `OrderAccessGuard`（`CS` 本网点），契约表述待修。
3. **`R42` 审计主体是 `STAFF:{id}`**：令牌 claims 无 username，`created_by`/`uploaded_by` 形态与 DDL 注释"username"不符。改需单独立项。
4. **`R43` 售后附件只能夹具写入**：`POST /attachments` 未实现，UI 无法上传售后证据（`T-P302` 前置）。
5. **`R16` 应用运行账号仍 root**：迁移侧已关，应用侧未关。
6. **`R36` 演示与 `-Pit` 共享 `wxxm_test`**：必须互斥；跑集成前 `--clean`。
7. **`R37` 前端动作缺口**：`PASS_QC`/`QC_RETURN`/`DELIVER`/`NFF_CLOSE` 因缺 `qcCheckId`/附件/审批读能力未开放。
8. **`R38`/`R39`**：UI 写操作无 E2E；总览 15 个客户端请求。
9. **`R30`/`R31`/`R33`**：`sameRelease` 口径、1062 后死锁、锁超时映射（已映射 409，压测未做）。
10. **`R34`/`R35`**：触发器 `DEFINER=wxxm_migrator`、`log_bin_trust_function_creators=1` 实例级。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| `T-P215` 全链路门禁 | 本轮先补 `T-P211` 功能缺口，门禁是下一步 |
| 改 `V9` 角色矩阵 / 新增 `V10` | 授权矩阵是契约事实；退款闭环已可走通（ADMIN 建 + FIN 批），无需改 |
| 把 username 放进令牌 claims | 全局审计口径变更，影响既有数据与 `/auth/me` |
| `POST /attachments` | `T-P302` 的前置后端补口 |
| 写操作页面 / axe / Lighthouse | `T-P302` / `T-P303` |
| 改 `V1..V9` / `R__` | 历史迁移不可变 |
| 清空/重建 `wxxm_test` | 任务明令禁止 |
| `git push` / 改 `main` | 未授权 |

## 6. 下一轮从哪开始（唯一入口）

```
T-P215 P2 全链路验收门禁
   |  前置：T-P201~T-P214（除 T-P208）全部 ✅
   |  必含：T-P209 报价版本化 / T-P213 诊断修订 的独立用例
   |        T-P108b 层 3 鉴权（真实 /orders/{id}/actions 的业务鉴权）
   |        17 条边流水断言、非法迁移 400 全覆盖、保修 7 组、
   |        质检历史不覆盖、并发闩锁唯一成功、报告快照不变
   |  产出：docs/test/2026-MM-DD-t-p215-p2-gate.md + scripts/p2-demo.sh
   v
P2 冻结判定（独立 QA 在固定 commit 复核）
   |
   v
T-P302 写操作页面 → T-P303 a11y/性能门禁
```

### 6.1 启动前必读（按序，≤25 分钟）

1. `STATUS.md` §1/§6（当前态与风险）。
2. `docs/test/2026-10-29-t-p211-after-sales-case.md`（售后实现口径与 5 个判断 + 4 个坑）。
3. `docs/test/2026-10-29-t-p204-t-p210-part-ledger.md`（配件并发坑）。
4. `docs/test/2026-10-29-p2-stabilization.md §6`（`T-P215` 剩余项清单）。
5. `DECISIONS.md`：`ADR-0052`/`ADR-0054`/`ADR-0057`/`ADR-0058`。
6. `docs/journal/2026-10-29-lead-t-p211-after-sales.md`（本轮 4 个坑 + 4 条可复用结论）。

### 6.2 启动门禁

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 工作区清洁 | `git status --short` 为空；HEAD = 治理提交 |
| 2 | 演示互斥 | 跑 `-Pit` 前 `reset-demo.sh --clean`；演示前 `--reset` |
| 3 | 后端单测 | `mvn -o -B clean test` **≥130** 全绿 |
| 4 | 后端集成 | `mvn -o -B -Pit test` **≥193** 全绿 |
| 5 | 前端 | typecheck/lint/test/build 全绿 |
| 6 | 迁移身份 | `migrate.sh` 输出 `CURRENT_USER() = wxxm_migrator@localhost` |

## 7. 下一轮开工前必须知道的约束

1. **单一写入者**：同一时间只允许一个 Agent 改 `backend/**` 或 `frontend/**` 或 `db/**`。
2. **迁移唯一入口** `db/scripts/migrate.sh`；root 硬拒绝。
3. **三套口令**：`DB_PASSWORD`（管理员/应用）、`WXXM_MIGRATOR_PASSWORD`、`WXXM_DEMO_PASSWORD`，互不相同；`_logs/env.sh` + `_logs/demo.env`（gitignored）。
4. **`wxxm_test` 独占**：`-Pit` 与 `db/verify` 不得同时跑；演示与 `-Pit` 互斥。
5. **不要改冻结契约**：新增端点/字段先立 ADR + 改 `docs/api` 并重算 LF 归一化哈希。
6. **前端动作以后端 `allowedActions` + 权限为准**；缺可读字段时显示"未开放"，不得伪造按钮。
7. **不可变触发器**：`quote_version`/`quote_item`/`report_version`/`after_sales_case`（终态）的夹具只能按既有边界操作。
8. **提交留在本地**，不推送；QA 基于固定 commit 只读复核。
9. **本机 `reset-demo.sh` 会在退出前被 safe-delete 包装拦截**（临时文件 rm），数据清理**已生效**；判据看表计数，不看退出码。
10. **`AuditActor.current()` 对员工返回 `STAFF:{id}`**（令牌无 username）；按 uploader/operator 匹配的夹具必须用这个形状。
