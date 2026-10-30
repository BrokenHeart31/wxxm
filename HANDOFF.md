# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**T-P215 三项冻结前提收口 + P3—P8 路线图正式化（2026-10-30）**。

---

## 0. 三十秒版

第二轮独立复核（@ `16aff18`）判**条件通过**，给出三项前提。本轮全部闭合：

| # | 前提 | 处置 | 提交 |
|---|---|---|---|
| 1 | **D-10** 文档写"已推送"但远端没有 | 以 `ls-remote` 核实（`feat`/`main` 均 = `1c1194c`），四处表述改为事实 | `4e2977e` |
| 2 | **D-11** T-P108b 口径写成 `/diagnoses` | 改回正式定义的 `/actions` + `diagnosis:write`，`P2GateIT` 降为补充证据 | `1be6f3b` |
| 3 | **p2-demo 未在最终 commit 复验** | **接受历史证据** + `git diff` 等价性证明（未重跑，避免为一份日志重置共享库） | `86cba8a` |

**`T-P215` 仍为 🔵，P2 为"候选冻结"。**
**下一轮唯一入口：独立 QA 对三项做只读定点确认**（不必重审全部实现）。

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | D-10 订正（含"remote-tracking 缓存 ≠ 远端实时状态"纪律） | 门禁报告 §9、`STATUS.md §1`、`HANDOFF.md §2` |
| 2 | D-11 订正（新增 §1.2 三要素核对表 + 两项增强建议） | 门禁报告 §1 ⑦ / §1.2、`TODO.md` T-P108、`STATUS.md` R26 |
| 3 | p2-demo 历史证据验收（含等价性论证与复跑步骤） | `docs/test/2026-10-30-t-p215-demo-evidence.md` |
| 4 | 整改矩阵补 D-10/D-11 与三项收口记录 | `docs/test/2026-10-30-t-p215-remediation.md §1/§5.1` |
| 5 | P3—P8 路线图正式化 | `docs/design/24-p3-p8-roadmap.md` |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | `feat/p1-exit-p2-core` |
| **远端（`ls-remote` 核实）** | **最后同步点 `1c1194c`**（`feat`/`main` 均在该点）；此后整改与收口提交**全部仅在本地**。数量不写死，用时以 `git rev-list --count origin/<branch>..HEAD` 现算 |
| 本轮提交 | `57a4e4f`（QA 报告 05）→ `4e2977e`（D-10）→ `1be6f3b`（D-11）→ `86cba8a`（demo 证据）→ 治理文档 → 路线图 |
| 生产代码 | **零改动**（`git diff 1c1194c..HEAD -- backend/src/main db/ scripts/` 为空） |
| 测试代码 | **零改动**（本轮只改文档） |
| `wxxm` / `lims` | **未被写入**（`wxxm` 仍 0 表；`lims` 28 表未访问） |
| `wxxm_test` | `repair_order 306` / `report_version 3` / `qc_check 33` / `sys_user 5`（本轮未跑测试、未跑 demo，与上一轮一致） |

## 3. 验证真实结果（沿用上一轮独立复验，本轮未重跑）

| 项 | 结果 | 谁跑的 |
|---|---|---|
| 后端单测 | **130/130**，exit 0 | 独立 QA（r2 worktree @ `16aff18`） |
| 后端集成 | **228/228 ×2**，exit 0 | 独立 QA（同上） |
| 17 边参数 | 17/17 与状态机一致 | 独立 QA 逐条比对 |
| 三次突变 | 均能失败并定位到具体断言 | 独立 QA 独立重做 |
| `p2-demo.sh` | **接受历史证据**（`64a2909` 真实运行 16 步到 `S70`） | 主执行者论证，待 QA 确认 |

## 4. 未解决问题与风险（按优先级）

1. **`R44` 定点确认未执行**：P2 冻结的唯一缺口。确认通过后才可翻转状态。
2. **`R16` 应用账号仍 root**：`application.yml:16` `${WXXM_DB_USER:root}`；归 P3.5（`T-P304`）。
3. **`R30`/`R31`**：`sameRelease` 口径、1205/1213 未压测；归 P3.5（`T-P306`）。
4. **`R36`**：演示与 `-Pit` 共享 `wxxm_test`，**无自动互斥锁**（仅人工约定 + 脚本 allowlist）；归 P3.5。
5. **`R43`**：`POST /attachments` 未实现；归 P3（`T-P304`）。
6. **`T-P303` 残留**：Lighthouse 未运行、`R48`（CLS 0.0419）、报告 iframe 自动化扫描、读屏实测；归 P3。
7. **`R46`**：总览请求数口径 18 vs 34 未统一；归 P3 文档。
8. **`R47'`**：折扣场景 UI 未开放；开放前须重验金额预览。
9. **`R41`/`R42`**：契约 §8 ⑤ 表述矛盾、审计主体 `STAFF:{id}`。
10. **`R26`** 已关闭（T-P108b 由 `/actions` 正反例满足）。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| **`git push`** | 未获授权；冻结候选为本地 commit，已在文档中如实记录 |
| 重跑 `p2-demo.sh` | 会永久新增 1 单 + 1 报告且无安全回退；改走历史证据 + 等价性论证 |
| 重跑后端测试 | 本轮只改文档，测试与生产代码零改动；沿用在 `16aff18` 上的独立复验结果 |
| 启动 P3 或任何后续实现 | P2 未冻结 |
| 修改 `T-P303` 结论 | 那四项仍未做，不得因 P2 收口而勾选 |
| 清空/重建任何库 | 任务明令禁止 |

## 6. 下一轮从哪开始（唯一入口）

```
独立 QA 定点确认（固定 commit = 本轮治理提交后的 HEAD）
   |  只读，三项即可，不必重审全部实现：
   |  ① D-10：docs 中关于远端的表述是否与 ls-remote 一致
   |  ② D-11：T-P108b 是否按 /actions 口径写，/diagnoses 是否明确为补充
   |  ③ p2-demo：等价性论证（64a2909..16aff18 与 1c1194c..16aff18）是否成立
   v
确认通过 → 主执行者提交一次"状态翻转"（T-P215 ✅、P2 已冻结），不再改代码
   |
   v
P3 前端体验与 T-P303 收口（见 docs/design/24-p3-p8-roadmap.md）
```

### 6.1 启动前必读（按序，≤15 分钟）

1. `STATUS.md` §1/§3/§6（当前态、测试基线、风险）。
2. `docs/review/05-t-p215-independent-qa-r2.md`（条件通过的三项前提）。
3. `docs/test/2026-10-30-t-p215-demo-evidence.md`（demo 等价性论证）。
4. `docs/test/2026-10-29-t-p215-p2-gate.md` §1.1/§1.2/§8（订正后的口径与冻结条件）。
5. `docs/design/24-p3-p8-roadmap.md`（P3—P8 规划与编号冲突处置）。

### 6.2 启动门禁

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 工作区清洁 | `git status --short` 为空；HEAD = 本轮治理提交 |
| 2 | 远端状态 | 用 `git ls-remote --heads origin` 核实，不得用 `git rev-parse origin/...` 代替 |
| 3 | 后端单测 | `mvn -o -B clean test` **=130**（若本轮未改代码，可引用上一轮结果） |
| 4 | 后端集成 | `mvn -o -B -Pit test` **=228** |
| 5 | 数据无污染 | 跑前跑后 `306/3/33/5` 相等 |
| 6 | 演示互斥 | 跑 `-Pit` 前确认无 `p2-demo.sh`/`db/verify` 在跑（无自动锁） |

## 7. 下一轮开工前必须知道的约束

1. **单一写入者**：同一时间只允许一个 Agent 改 `backend/**` / `frontend/**` / `db/**`。
2. **迁移唯一入口** `db/scripts/migrate.sh`；root 硬拒绝；历史迁移不可变。
3. **三套口令**：`DB_PASSWORD`、`WXXM_MIGRATOR_PASSWORD`、`WXXM_DEMO_PASSWORD`，互不相同；只在 `_logs/`（gitignored）。
4. **`wxxm_test` 独占**：`-Pit` 与 `db/verify` 不得同时跑；演示与 `-Pit` 互斥（无自动锁）。
5. **契约冻结**：新增端点/字段先立 ADR + 改 `docs/api` 并重算 LF 归一化哈希。
6. **不可变触发器**：`quote_version`/`quote_item`/`report_version`/`after_sales_case`（终态）；测试不得禁用触发器或改历史迁移。
7. **草稿可改、已签发不可改**：`trg_report_version_bu` 只在 `OLD.status<>1` 时冻结——快照篡改测试的前提。
8. **`4102` 是业务码不是 HTTP 码**；触发器抛的是 `DataAccessException`，两者不得混写。
9. **远端状态只能用 `ls-remote` 判断**；`origin/<branch>` 是本地缓存。
10. **提交留在本地**，不推送；QA 基于固定 commit 只读复核。
