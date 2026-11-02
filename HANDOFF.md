# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**P3 第一轮：附件与交付闭环 + 总览重构 + 前端收口（2026-11-02）**。

---

## 0. 三十秒版

**P2 冻结基线未动（`9423db6`），P3 完成 4 个任务、2 个进行中。**

| 项 | 值 |
|---|---|
| P2 代码冻结点 | **`9423db6`** —— `git diff 9423db6..HEAD -- db/` **为空**，状态机/业务码/迁移零改动 |
| 分支 | `feat/p3-frontend-experience`（从 `9423d41` 切出） |
| 远端 | 最后同步点仍为 `1c1194c`（`ls-remote` 核实）；此后提交**全部仅在本地**，**未推送** |
| 本轮头号变化 | `POST /attachments` + `GET /attachments/{id}` + 详情只读补口 → 交付/NFF 在 UI 可用 |
| 契约 | `v2.2 → v2.3`，端点 **37 → 38**，新哈希见 `docs/api/README.md` |
| P3 状态 | `T-P301`/`T-P302`/`T-P310`/`T-P311` ✅；`T-P312` 🔵（缺真人读屏）；`T-P303` 🔵（缺 3 项） |

**下一轮唯一入口：收 `T-P303` 的 3 项缺口 + `T-P312` 的读屏实测。**

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | 附件上传/下载端点（类型只信魔术字节、下载按归属鉴权、`storageKey` 不出网） | `backend/service/attachment/**`、`AttachmentController` |
| 2 | `GET /orders/{id}` 只读补口 `attachments[]` + `nffApproval`（`ADR-0061`，沿用 `ADR-0059` 模式） | `OrderDetailVO`、`OrderService#detail` |
| 3 | 前端闭环：附件分区、交付弹窗、NFF 结案弹窗（载荷全部来自服务端） | `components/domain/{AttachmentPanel,DeliverDialog,NffCloseDialog}.vue` |
| 4 | 运营总览重构：调度优先 / 6 紧凑指标 / 全宽最近工单 / 口径折叠 | `views/DashboardView.vue`、`ui/StatCard.vue` |
| 5 | `R48` 关闭：CLS 三页全 0，且采集脚本会记录**位移元素** | `e2e/perf.spec.ts`、`ui/DataTable.vue` |
| 6 | 报告文字版要点（沙箱不放宽，读屏/自动化有等价文本） | `components/domain/ReportSummary.vue` |
| 7 | 两个真实缺陷修复：侧栏收起后无法展开、收起态导航无可访问名 | `layouts/AppShell.vue` |
| 8 | Lighthouse 跑通（上一轮"环境不可用"结论作废） | `docs/test/perf/lh-run-1..3` |

## 2. Git 状态

| 项 | 值 |
|---|---|
| 分支 | `feat/p3-frontend-experience` |
| **远端（`ls-remote` 核实）** | **最后同步点 `1c1194c`**；此后提交**全部仅在本地** |
| 未推送数量 | **不写死**；用 `git rev-list --count origin/<branch>..HEAD` 现算 |
| 提交序列 | `61099aa` 附件后端 → `e85d9f8` 前端闭环 → `90729ea` 总览 → `c87c1f0` 交付 E2E → a11y/性能/文档提交 |
| `db/` / `scripts/` | **零改动**（P2 冻结基线未动） |
| `wxxm` / `lims` | 未被写入（`wxxm` 0 表） |
| `wxxm_test` | 逐态 COUNT 21/11/90/124/25/20/6/33（合计 330，含本轮 E2E 新增单） |

## 3. 验证结果（本轮真跑）

| 项 | 结果 | 证据 |
|---|---|---|
| 后端单测 | **137/137** | `docs/test/2026-11-02-p3-round1.md §5` |
| 后端集成 | **238/238** | 同上 |
| 前端类型 / Lint / 单测 / 构建 | ✅ / ✅0 / **35/35** / ✅60KB | 同上 |
| E2E（生产预览 + axe 严格） | **43/43** | 同上 |
| axe | 12 用例 / 18 扫描 → **0 violations** | `docs/test/a11y/axe-violations.json` |
| 键盘 | **9/9** | 同上 |
| CLS | 总览/列表/详情 **全 0**（各 4 次） | `docs/test/perf/perf-samples.json` |
| Lighthouse | 登录页 **100/100/100** ×3（仅匿名面） | `docs/test/perf/lh-run-1..3` |
| 截图 | 26 张，无控制台错误（含 1920/1440/1024/390） | `docs/test/screenshots/` |

## 4. 未解决问题与风险（按优先级）

1. **`T-P303` 三项缺口**：真人读屏实测（无 NVDA/第二人）、`NFF_CLOSE` 浏览器 E2E、独立 QA → **P3 收口前置**。
2. **`R49` 附件未做病毒扫描**；去重仅服务层（`ADR-0061` 已写明"未做"）。
3. **`R50` 本地盘存储**：多实例前必须换对象存储（另立 ADR）。
4. **`R51` 孤儿文件**：进程在"落盘成功 / 事务提交前"崩溃会留文件，需清理任务。
5. **`R46`** 总览仍是 8 次逐态 COUNT（生产下总请求 33）→ 聚合端点归 `T-P208` 后续。
6. **`R16`** 应用账号仍 root → `T-P304`（P3.5）。
7. **`R30`/`R31`**：`sameRelease` 口径、1205/1213 未压测 → `T-P306`。
8. **`R36`**：演示与 `-Pit` 共享 `wxxm_test`，无自动互斥锁。
9. **`R41`/`R42`**：契约 §8 ⑤ 表述矛盾、审计主体 `STAFF:{id}`（附件沿用同一口径）。
10. **视觉遗留**（报告 §6）：调度区口径小字偏小、1024 下详情两栏高度差、移动端表头占 40px。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| `git push` | 未获授权；提交留在本地，文档已如实记录 |
| 真人读屏实测 | 无 NVDA、无第二人；不用"axe 全绿"冒充读屏验收 |
| `NFF_CLOSE` 浏览器 E2E | 需构造"证据改绑 + 主管审批"两段前置，成本高于本轮收益；集成层已覆盖 |
| 独立 QA | 同一会话连续实现 + 自测；`AGENTS §2` 禁止自任审核者 |
| 病毒扫描 | 本机无引擎/沙箱；`ADR-0061` 明确登记"未做" |
| 折扣场景 UI | `R47'` 未变，开放前须重验金额预览 |
| 修改 `db/` 与历史迁移 | P2 冻结基线不可动 |

## 6. 下一轮从哪开始（唯一入口）

```
P3 收口（3 项，按顺序）
   |  ① 真人读屏走查（NVDA/讲述人）：总览 → 详情 → 附件上传 → 交付弹窗 → 报告抽屉
   |     产出：步骤、环境、发现的问题清单（不是"通过/不通过"一句话）
   |  ② NFF_CLOSE 浏览器 E2E：夹具造 S30 + NFF 诊断 + 证据改绑 + 主管审批 → 点结案 → 断言 S60
   |  ③ 独立 QA：基于 §2 的 commit 区间只读复核，重点是附件安全边界与 CLS 数据
   v
T-P303 标 ✅ → P3 收口 → P3.5 工程化（T-P304~T-P309）
   |
   v
P4 RAG → P5 双模型 →（并行）P6 设备 2D 热点、P7 小程序 → P8 交付
```

### 6.1 启动前必读（按序，≤15 分钟）

1. `STATUS.md §1` + P2 冻结声明 + §6 风险（尤其 `R49`/`R50`/`R51`）。
2. `docs/test/2026-11-02-p3-round1.md §8`（完成度矩阵：哪些有证据、哪些是缺口）。
3. `DECISIONS.md`：`ADR-0061`（附件存储与只读补口）、`ADR-0062`（专用弹窗 + CLS 治理）。
4. `docs/api/README.md`（`v2.3` 新哈希）。
5. `docs/journal/2026-11-02-lead-p3-round1.md §踩坑`（含 7 个真实坑，能省半天）。

### 6.2 启动门禁

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 工作区清洁 | `git status --short` 为空 |
| 2 | 冻结基线未动 | `git diff 9423db6..HEAD -- db/ scripts/` 为空 |
| 3 | 远端状态 | `git ls-remote --heads origin`（不得用 `git rev-parse origin/...` 代替） |
| 4 | 后端基线 | `mvn -o -B clean test` = 137、`-Pit` = 238 |
| 5 | 前端基线 | `typecheck` / `lint` / `test`(35) / `build` 全绿 |
| 6 | 演示互斥 | 跑 `-Pit` 前确认无 `p2-demo.sh`/`db/verify`/E2E 在跑（无自动锁） |
| 7 | 端口 | 后端必须显式 `--server.port=8081`（宿主 `SERVER__PORT` 会覆盖） |

## 7. 下一轮开工前必须知道的约束

1. **P2 冻结基线不可改**：`9423db6` 是基线；P3 若要再动后端，必须记录"冻结后变更"并重跑 137/238。
2. **单一写入者**：同一时间只允许一个 Agent 改 `backend/**` / `frontend/**` / `db/**`。
3. **迁移唯一入口** `db/scripts/migrate.sh`；历史迁移不可变；本轮零迁移。
4. **附件安全四条**：类型只信魔术字节、路径只信 id、`storage_key` 不出网、下载必带 `nosniff`+`CSP sandbox`。
5. **契约冻结**：新增端点/字段先立 ADR + 改 `docs/api` 并**重算 LF 归一化哈希**（`tr -d '\r' | sha1sum`）。
6. **`wxxm_test` 独占**：`-Pit` 与 `db/verify`/E2E 不得同时跑。
7. **E2E 断言用服务端事实**：页面上同一个词可能同时出现在徽章/步进条/toast（本轮已踩）。
8. **Lighthouse 可用**：`--chrome-flags="--headless=new --no-sandbox"`，且只能测匿名页。
9. **远端状态只能用 `ls-remote` 判断**；数量现算，不写死。
10. **提交留在本地**，不推送；QA 基于固定 commit 只读复核。
