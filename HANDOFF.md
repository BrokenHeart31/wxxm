# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**P3 第二轮：NFF_CLOSE 真实验收 + 附件安全审计 + 独立 QA（2026-11-02）**。

---

## 0. 三十秒版

**P2 冻结基线未动（`9423db6`）。P3 只剩“真人读屏”与“E2E 数据清理”两件事。**

| 项 | 值 |
|---|---|
| P2 代码冻结点 | **`9423db6`** —— `git diff 9423db6..HEAD -- db/ scripts/` **为空** |
| 分支 | `feat/p3-frontend-experience` |
| 远端 | 最后同步点仍 `1c1194c`（`ls-remote` 核实）；此后提交**全部仅在本地**，**未推送** |
| 本轮候选提交 | `dd073c7`（QA 复核点）；文档提交在其后 |
| 本轮头号变化 | NFF_CLOSE 浏览器 E2E 9 条（三角色）；附件安全审计 30 项；畸形 multipart 500→400 |
| 测试 | 后端 140 单测 / 238 集成；前端 35 单测 / **73 E2E**；axe 0 violations；CLS 全 0 |
| P3 状态 | `T-P301/302/310/311` ✅；`T-P312`、`T-P303` 🔵（**只剩读屏**）；`T-P313`（读屏）⬜；`T-P314`（清理）🔵 |

**下一轮唯一入口：`T-P313` 真人读屏（NVDA）+ `T-P314` 清理授权。**

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | NFF_CLOSE 浏览器 E2E：1 正向 + 8 反例，三角色真实登录 | `frontend/e2e/write-nff-close.spec.ts` |
| 2 | 附件安全审计：9 组 30 项（类型/边界/文件名/去重/下载/暂存/存储故障/单归属） | `frontend/e2e/security-attachments.spec.ts`、`docs/test/security/attachment-audit.json` |
| 3 | **修复**：文件名含 NUL → 500 改 400；日志不再打印 `storage_key` | `GlobalExceptionHandler`、`AttachmentService` |
| 4 | 总览数据口径 4 条（UI 数字全部由 API 复算） | `frontend/e2e/dashboard-data.spec.ts` |
| 5 | 可访问性树 8 条 + 11 份 ARIA 快照（**非读屏实测**） | `frontend/e2e/a11y-tree.spec.ts`、`docs/test/a11y/ax-tree/` |
| 6 | 审计主体展示可读化 `STAFF:3` → `员工 #3` | `utils/format.ts#actorLabel` |
| 7 | E2E 数据清理脚本（dry-run 默认、双闸门、单事务） | `scripts/cleanup-e2e-data.sh` |
| 8 | 独立 QA（独立 worktree 只读复核） | `D:\wxxm-qa-r2\QA-REPORT.md`（未入库） |

## 2. Git 状态

| 项 | 值 |
|---|---|
| 分支 | `feat/p3-frontend-experience` |
| **远端（`ls-remote` 核实）** | 最后同步点 `1c1194c`；此后提交**仅在本地** |
| 未推送数量 | **不写死**；`git rev-list --count origin/<branch>..HEAD` 现算 |
| `db/` / `scripts/` | P2 冻结面零改动（`scripts/cleanup-e2e-data.sh` 是**新增**文件，不属于冻结面） |
| `wxxm` / `lims` | 未被写入 |
| `wxxm_test` | **592 单 / 581 为 E2E 残留**；`sys_user` 5 行（仅置备口令） |

## 3. 验证结果（本轮真跑）

| 项 | 结果 | 证据 |
|---|---|---|
| 后端单测 | **140/140** | `docs/test/2026-11-02-p3-round2.md §8` |
| 后端集成 | **238/238**（QA 复跑一致） | 同上 |
| 前端类型 / Lint / 单测 | ✅ / ✅0 / **35/35** | `docs/test/e2e/unit-frontend.json` |
| E2E（生产预览 + axe 严格） | **73/73** | `docs/test/e2e/p3-round2.json` |
| 附件安全审计 | 9 组 / **30 项** | `docs/test/security/attachment-audit.json` |
| 总览数据核对 | 4/4 | 同上 |
| axe | 12 用例 / 18 扫描 → 0 violations | `docs/test/a11y/axe-violations.json` |
| 可访问性树 | 8/8 + 11 快照 | `docs/test/a11y/ax-tree/` |
| CLS | 三页各 4 次 **全 0** | `docs/test/perf/perf-samples.json` |
| Lighthouse | 登录页 3×100（仅匿名面） | `docs/test/perf/lh-run-1..3` |
| 独立 QA | **有条件通过**，P0=0，2×P1 已处理 | 报告 §10 |

## 4. 未解决问题与风险（按优先级）

1. **`T-P313` 真人读屏未做**——这是 `T-P303` 唯一的硬性缺口。本机无 NVDA、无外网、讲述人语音不可捕获（证据见报告 §3）。**不要**用 axe 全绿或 AX 树代替。
2. **`T-P314` 清理未执行**——581 个 E2E 客户/单仍在演示库（`wxxm_test` 共 592 单）；脚本已 dry-run：581 单 / 2698 流水 / 210 附件 / 303 报价版本等，**删除是破坏性操作，需用户明确授权**。
3. **R49** 附件无病毒扫描（`ADR-0061` 已写明“未做”）。
4. **R50** 本地盘存储，多实例前必须换对象存储。
5. **R51** 孤儿文件清理；**R57** `attachment.biz_id` 多态外键（撞号 0，但需显式 `owner_type`）。
6. **R42** 审计主体 `STAFF:{id}`（影响全部 `created_by/uploaded_by/approver/operator`）——只做了展示层。
7. **R46** 总览 8 次逐态 COUNT（生产共 33 请求）→ 聚合端点归 `T-P208` 后续。
8. **R16/R30/R31**：应用账号、并发压测 → P3.5。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| `git push` | 未获授权 |
| 真人读屏 | 环境无 NVDA、无外网、语音不可捕获；不用替代证据冒充 |
| E2E 数据清理执行 | 破坏性批量删除，未获授权 |
| 病毒扫描 / 对象存储 | 不在本轮范围；P3.5 |
| 修改 `db/` 与历史迁移 | P2 冻结基线不可动 |
| 用 SQL 夹具造 NFF 正向用例 | 违反“不用改库冒充业务流程”；不可达分支明确交给集成层 |

## 6. 下一轮从哪开始（唯一入口）

```
P3 收口（2 项）
   |  ① T-P313 真人读屏：在装有 NVDA 的 Windows 上，按
   |     docs/test/a11y/ax-tree/ 的 11 个场景逐屏走查，记录朗读文本
   |     （登录错误 / 导航收起 / 调度 / 列表 / 详情时间线 / 附件上传与失败 /
   |      交付弹窗 / NFF 弹窗 / 报告抽屉 / toast）
   |  ② T-P314 清理：bash scripts/cleanup-e2e-data.sh 看 dry-run → 获授权后 --apply
   v
T-P303 标 ✅ → P3 收口 → P3.5 工程化（T-P304~T-P309，承接 R16/R42/R49/R50/R51/R57）
```

### 6.1 启动前必读（按序，≤15 分钟）

1. `STATUS.md §1` + P2 冻结声明 + §6 风险。
2. `docs/test/2026-11-02-p3-round2.md`（尤其 §2.3 的“不可达分支”说明、§3 读屏限制、§9 T-P303 矩阵）。
3. `DECISIONS.md`：`ADR-0061`（附件存储与只读补口）、`ADR-0062`（专用弹窗 + CLS 治理）。
4. `docs/api/README.md`（`v2.3`，哈希 `9e4c98cd…`）。
5. `docs/journal/2026-11-02-lead-p3-round1.md §踩坑`。

### 6.2 启动门禁

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 工作区清洁 | `git status --short` 为空 |
| 2 | 冻结基线未动 | `git diff 9423db6..HEAD -- db/ scripts/` 为空 |
| 3 | 远端状态 | `git ls-remote --heads origin`（不得用 `git rev-parse origin/...`） |
| 4 | 后端基线 | `mvn -o -B test` = 140、`-Pit` = 238 |
| 5 | 前端基线 | `typecheck` / `lint` / `test`(35) / `build` 全绿 |
| 6 | 服务与端口 | 后端显式 `--server.port=8081`；前端用 `vite preview`（E2E/性能必须跑构建产物） |
| 7 | 演示互斥 | 跑 `-Pit` 前确认无 E2E / `p2-demo` / `db/verify` 在跑（无自动锁） |
| 8 | E2E 产物目录 | 每次换 `--output=run-artifacts/<唯一>`；否则 `safe-delete` 会拦批量清理 |

## 7. 下一轮开工前必须知道的约束

1. **P2 冻结基线不可改**；P3 后端变更必须记录并重跑 140/238。
2. **单一写入者**：同一时间只允许一个 Agent 改 `backend/**` / `frontend/**` / `db/**`。
3. **多角色 E2E 需要两个真实主体**：NFF 审批要求“审批人 ≠ 申请人”，不能用一个账号跑完。
4. **演示口令置备**：`WXXM_DEV_PROVISION_ENABLED=true WXXM_DEV_USERS=admin,manager,cs01,tech01,qc01`（只更新既有账号）。
5. **MySQL 客户端必须加 `--default-character-set=utf8mb4`**，否则中文 `LIKE` 匹配为 0（会误判“没有残留数据”）。
6. **附件安全四条**：类型只信魔术字节、路径只信 id、`storage_key` 不出网（也不进日志）、下载必带 `nosniff`+`CSP sandbox`。
7. **契约冻结**：新增端点/字段先立 ADR + 改 `docs/api` 并重算 LF 归一化哈希。
8. **E2E 断言用服务端事实**：页面上同一个词可能同时出现在徽章/步进条/toast。
9. **不要用 SQL 改库造业务前置**；不可达分支明确写“由集成层夹具覆盖”。
10. **远端状态只能用 `ls-remote` 判断**；提交留本地，不推送。
