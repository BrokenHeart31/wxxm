# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`（上一轮：`2026-11-06-p6-round2.md`）。
> 规模预算 ≤ 150 行。本轮：**P6 三轮 · 独立审测（系统管理 / 七角色 / P6 设备可视化）**，2026-11-06。
> 正式报告：`docs/test/2026-11-06-p6-round3-qa.md`（A~K，含 P0/P1/P2/P3 全量清单）
> **本轮只审测，未修改任何被审代码。**

---

## 0. 三十秒版

基线 `8fe1579`，独立 QA worktree 重构建 + 隔离库（`wxxm_e2e_p6r3` / `wxxm_it_p6r3`）实测。

**好消息**：系统管理、七角色、P6 结构图**是能用的**——12 端点 × 7 角色共 **84 次调用零权限偏差**；
一张工单从 CS 建单到 QC 放行全链跑通；多实例权限收敛实测 **2.84~3.00s**（设计上限 3s）；
网点与配置 **28/28**；V17 全新迁移 18 个、36 表、11 触发器、DEFINER 11/11 正确。

**坏消息**：边界与并发没收口。**1 个 P0 + 8 个 P1**，其中 P0 会让系统进入"无人可管理"。

**下一轮第一件事：修 P0-1（并发互停管理员），不要先做其它。**

| 项 | 值 |
|---|---|
| 被审 commit | `8fe1579`（已合并 main；当前 main 见 `git log -1`） |
| 构建 | JAR `664f39ca…824a5f`；dist 聚合 `9c313bb9…42861`（独立 worktree 重建） |
| 隔离库 | `wxxm_e2e_p6r3`、`wxxm_it_p6r3`、`wxxm_e2e_p6r3up`（升级演练，失败） |
| 门禁 | 全量 IT **343 项 / 8 失败 2 错误 10 跳过**；浏览器 **29 条 / 23 通过**；矩阵 **84/84** |
| 准入 | **达到第四轮修复条件**（报告 §K），但 P0-1 必须单列优先 |

---

## 1. 必须先知道的缺陷

| 级 | ID | 一句话 | 位置 | 后果 |
|---|---|---|---|---|
| **P0** | P0-1 | 仅剩 2 个 ADMIN 时并发互停 → **0 管理员**，两个请求都 200 | `AdminUserService#setStatus` | 系统失去管理能力，只能改库恢复 |
| P1 | P1-1 | 审计 `typeOf()` 把 `sys.*` 全映射 `CONFIG`（注释写 `USER`，实现矛盾） | `DbAuditRecorder#typeOf` | 按类型检索失效；拖挂 1 条 IT |
| P1 | P1-2 | MyBatis-Plus 分页插件**根本未注册** | `MybatisPlusConfig` | `total=0`、`size` 失效、返回全量 |
| P1 | P1-3 | 员工资料/角色并发无 `expectedVersion`，静默覆盖 | `AdminUserService#update/setRoles` | 两人同改互相覆盖；角色混合态 |
| P1 | P1-4 | FIN 可下载业务附件；详情含诊断/质检明细 | `OrderAccessGuard`、`AttachmentService` | 只读财务角色超出最小必要 |
| P1 | P1-5 | P6 品牌兜底把 **iPad / Watch** 判成手机族 | `device-graph/catalog.ts#matchDeviceFamily` | 未支持设备显示错误结构图 |
| P1 | P1-6 | 结构图 → 助手预填**断链**（seed 传给不接收它的组件） | `OrderDetailView.vue:611-613` | 技师点完热点还要手打一遍 |
| P1 | P1-7 | `R__` 行数断言硬编码 V17 终态 → `target=16` 必失败 | `db/seed/R__seed_reference.sql:142` | V16→V17 不可分段升级 |
| P1 | P1-8 | `sys_config` DB 覆盖 ENV，云端 5 键静默失效 | `ConfigCenterService` + V17 种子 | 运维"配了不生效" |

完整清单（含 P2×8 / P3×5、复现步骤、请求样例、修复建议）见报告 §J。

---

## 2. 下一轮建议顺序

| 顺序 | 事项 | 验收标准 |
|---|---|---|
| 1 | **P0-1** | 两管理员并发互停后 `active_admin >= 1`，失败方 409 |
| 2 | P1-1 + P1-2 | `targetType=USER` 能查到账户动作；`size=3` 时 `records<=3` 且 `total` 真实 |
| 3 | P1-3 | 并发资料/角色修改一方 409，无混合角色 |
| 4 | P1-4 + P1-6 | FIN 下载业务附件 403；点热点后助手输入框含部件名 |
| 5 | P1-5 | iPad / Watch 显示"暂无结构图" |
| 6 | P1-7 + P1-8 | `-Dflyway.target=16` 成功；`source` 能反映 ENV 覆盖 |
| 7 | 10 条 IT | 全绿（不允许 skip 或归为"环境问题"） |

**不要**在第四轮扩设备族 / 加 3D / 加新页面——当前问题集中在并发一致性、审计可查询性、权限最小化、迁移可演进性，越晚修越贵。

---

## 3. 本轮怎么做的（可复现）

1. `git worktree add --detach D:/wxxm-qa-p6r3 8fe1579`，独立 `mvn package` + `pnpm build`（不复用任何旧产物）。
2. 建 `wxxm_e2e_p6r3` / `wxxm_it_p6r3`，`provision-migrator.sh` 授权，**UNLOCK → migrate → LOCK** 受控窗口。
3. 建应用账号 `wxxm_p6r3_app`（仅 4 项 DML），反向断言：`CREATE TABLE→1142`、`wxxm_test→1044`。
4. 起三实例：A=18096、B=18097（多实例收敛）、C=18098（DB 故障注入，测完即停）。
5. Python harness 打 API（账户/并发/网点/配置/七角色/附件），Playwright 打浏览器（P6/管理/角色）。
6. 全量 IT 跑在 `wxxm_it_p6r3`，每个 IT 类都打印 `[IT-ISOLATION]` 证明未跨库。

---

## 4. 环境与入口（换机器先读这个）

- **冷启动手册**：`docs/governance/environment-setup.md`（装工具链 → 建库 → 配变量 → 六项验证矩阵）
- 当前机器仍是 `wxxm_test` + `_logs/env-local.sh` 的老布局，与手册一致。
- 分支：`main` 为发布线，功能走 `feat/*`；本轮文档与报告已合入 main。

---

## 5. 已知的"看起来像缺陷但不是"

| 现象 | 结论 |
|---|---|
| 前端 4 个 SVG，dist 只有 3 个 | `phone-front` 3.9KB < Vite 内联阈值，被转成 data URI，**不是缺失** |
| 停用管理员"最后保护"看似不可达 | 由 `countActiveAdmins<=1` + 管理员必须归属网点双重兜底；**并发下才破** |
| 业务动作不在 `sys_audit_log` | 设计如此：业务流水在 `order_status_log` / `qc_check` / `part_stock_txn` |
| TECH 必须先裁决才能提交诊断 | 明确产品规则（保修资格不得由技师自判），不是权限顺序 bug；成本见报告 §E.4 |
| 复制旧 `dist` 后页面正常但功能旧 | 必须从同一 commit 重建；本轮 JAR/dist 哈希见报告 §A.2 |
