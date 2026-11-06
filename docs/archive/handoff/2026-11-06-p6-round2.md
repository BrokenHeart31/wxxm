# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。本轮：**P6 二轮 · 七角色闭环 / 在线授权 / 配置中心 / 设备可视化维修（2026-11-06）**。
> 正式报告：`docs/test/2026-11-06-p6-round2-report.md`（A~J）· 决策：`ADR-0081/0082/0083` · 设计：`docs/design/38-p6-round2-auth-config-device.md`

---

## 0. 三十秒版

七个岗位**都能把手上的活干完**：一张工单从 CS 受理 → TECH 诊断/维修 → MGR 审批与保修裁决 → WH 预留/退回 →
QC 质检/签发 → CS 交付 → FIN 审批退款，全链 62 项断言通过；技师在浏览器里能打开**可交互设备结构图**，
点部件查资料、进助手、生成可编辑诊断草稿并正式提交。

管理员现在能**安全地在线改授权**：改完 3 秒内，持有该角色的旧令牌直接 401（带 `X-Auth-Reason`），
前端不续期、回登录页说明原因。网点可新建/改名/停用（三道前置），5 个运行期配置可改、有版本、有历史、可回滚。

**最需要知道的三件事**：
1. **权限变更是"强制重登"不是"静默生效"**：新增权限也要重登（更保守）。旧令牌兼容窗口最长 30 分钟（无 `ver` 的令牌）。
2. **配置中心没有密钥**：表结构里没有 `sensitive` 列，密钥类键名被服务层拒绝；环境变量仍是密钥唯一来源。
3. **设备图是通用族结构图**，不是具体型号拆机图；iPad 等未覆盖机型显示"暂无结构图"，不阻断诊断。

| 项 | 值 |
|---|---|
| 分支 / HEAD | `feat/p3-frontend-experience`（本轮提交见报告 §A） |
| P2 冻结点 | `9423db6` —— V1~V16 无 M/D；**V17 为唯一新增** |
| 门禁 | 单测 **336/336**；管理 IT **16/16**；七角色 **62/62**；浏览器 **17/17**；`vue-tsc` 0 错；构建成功 |
| 数据库 | `wxxm_it_p6r2`（V17，36 表 / 11 触发器）、`wxxm_e2e_p6r2`（V17） |
| 契约 | `v3.1`：+10 端点（70）、+3 权限码（44）、401 `X-Auth-Reason` |

**下一轮入口**：`T-P505`（采纳来源时效）、P6 三轮独立审测（含全量 IT / 跨实例验证 / 平板结构族）、`T-P619`（退款发起岗位边界待决策）。

## 1. 本轮改了什么（按主题）

| # | 主题 | 关键文件 |
|---|---|---|
| 1 | **V17**：`auth_version`×2 + `sys_config`/`sys_config_history` + 3 权限点 + 5 配置行 | `db/migrations/V17__*.sql` |
| 2 | **授权代次**：JWT `ver` + 3s 缓存 + 401 原因头 + 前端不续期 | `JwtService`、`AccountStatusChecker`、`JwtAuthenticationFilter`、`RestAuthenticationEntryPoint`、`api/client.ts`、`main.ts` |
| 3 | **在线改授权**：预览/提交/五守卫/审计/强制下线 | `AdminRoleService`、`AdminRoleController`、`AdminUserService#revokeSessions` |
| 4 | **网点生命周期**：创建/改名/启停 + 三道前置 + 编码不可复用 | `AdminBranchService`、`AdminBranchController` |
| 5 | **配置中心**：5 键 + 版本 + 历史 + 回滚 + 5s 应用 + 密钥黑名单 | `ConfigCenterService`、`AdminConfigController` |
| 6 | **设备图谱**：手机/笔记本 × 正反 4 张可交互 SVG + 代码配置 | `device-graph/*`、`assets/device-graph/*.svg` |
| 7 | **设备图交互**：点击/多选/悬停/键盘/缩放不错位 | `DeviceDiagram.vue`、`DeviceRepairPanel.vue` |
| 8 | **诊断入口补齐**：草稿→审阅→提交（此前前端没有入口） | `DiagnosisComposer.vue`、`api/write.ts` |
| 9 | **测试资产**：七角色链式闭环 + 浏览器实测 + 3 个管理 IT | `tools/tests/role-flows.py`、`frontend/scripts/p6r2-browser.mjs`、`it/Admin*IT` |
| 10 | **种子断言修复**：V16 加了 13 行菜单却没同步 `R__`，**全新库首次迁移必失败** | `db/seed/R__seed_reference.sql` |

## 2. Git 状态

| 项 | 值 |
|---|---|
| 起点 | `1459042`（P6 一轮收尾） |
| 本轮提交 | 见报告 §A（按功能切分，未 push） |
| 冻结面 | `git diff 9423db6..HEAD -- db/migrations`：V10~V17 **全部 A**，无 M/D |
| 远端 | `origin/main=1c1194c`；本分支未推送 |

## 3. 数字（都是本轮实测）

| 门禁 | 结果 |
|---|---|
| 后端单测 | **336/336** |
| 管理专项 IT | **16/16**（权限版本 7 / 网点 3 / 配置 6） |
| 七角色业务闭环 | **62/62**（链式：受理→诊断→审批→报价→库存→维修→质检→报告→交付→退款） |
| 浏览器实测 | **17/17**（7 角色入口 / 设备图多选+检索 / 诊断草稿 / 授权编辑器 / 网点新建 / 配置历史 / 强制重登） |
| 前端 | `vue-tsc` 0 错；`vite build` 成功 |
| 迁移 | V17 两库各一次；11 触发器 DEFINER 全为 `wxxm_migrator` |

## 4. 环境（换机必读）

1. MySQL 需手工启动：`mysqld.exe --console --basedir=D:/lims-tools/mysql-8.0.44-winx64 --datadir=D:/lims-tools/mysql-data --port=3306`。
2. 迁移账号 `wxxm_migrator` **平时锁定**；迁移前 `ACCOUNT UNLOCK`，迁移后立刻 `LOCK`（本轮两次都按此执行）。
3. **`SERVER__PORT` 环境变量会覆盖 `server.port`**：本机启动必须显式 `--server.port=8081`（或用 18095）。
4. 运行/浏览器验证用 `wxxm_e2e_p6r2` + `wxxm_e2e_app`；IT 用 `wxxm_it_p6r2` + `wxxm_it`（本轮已授权）。
5. 前端代理可用 `WXXM_E2E_API_TARGET=http://127.0.0.1:18095` 指向非默认后端。
6. Playwright 自带 Chromium 未安装；浏览器脚本用系统 Chrome（`executablePath`）。
7. 七角色账号口令在 `_logs/p6r1/role-matrix.env`，管理员口令在 `_logs/demo.env`（均 gitignored，**不入库、不进报告**）。
8. `frontend/dist` 清理受安全删除阈值限制：一次删 >50 个文件会被拦，分批删或先清空再 build。

## 5. 已知边界（不要越界承诺）

| 边界 | 事实 |
|---|---|
| 授权生效 | ≤3s，不是瞬时；多实例靠同表收敛，无广播 |
| 旧令牌 | 上线前签发、无 `ver` 的令牌跳过校验，最长 30 分钟 |
| ADMIN 角色 | 不能在线编辑（管理员自己持有 → 403）；权限集只能靠迁移变更 |
| 网点 | 只能停用，不能删除；编码不可复用 |
| 配置中心 | 只纳管 5 个键；密钥与需重启项不在表内 |
| 设备图 | 只覆盖手机/笔记本两个通用族；不是精确拆机图；无平板 |
| 岗位边界 | TECH 不能单独提交诊断（需 MGR 先裁决保修）；FIN 只能审批退款、不能发起 |
| 云端 / ClamAV | 仍未联调 / 未安装 |
| 全量 IT | 本轮只跑相关 16 条，**未整体复跑 326+** |

## 6. 下一轮建议顺序

1. `T-P505` 采纳来源时效（P5 遗留，与设备图草稿同链路）。
2. P6 三轮**独立审测**：全量 IT、跨实例（两个进程改配置/改权限）、并发改授权、配置回滚边界。
3. 平板/可穿戴结构族（需新 SVG + 坐标，不能只加机型名）。
4. `T-P619` 待决策：退款发起是否开放给 CS（当前只有 ADMIN 同时持有两权限）。

## 7. 交接检查清单

- [x] `mvn -o -B test` 336/336
- [x] 管理 IT 16/16（隔离库 `wxxm_it_p6r2`）
- [x] 七角色 62/62；浏览器 17/17
- [x] `vue-tsc` 0 错；`vite build` 成功
- [x] V17 在两库验证；11 触发器 DEFINER 正确；迁移账号已 LOCK
- [x] `STATUS/HANDOFF/TODO/DECISIONS/design 38/journal/report` 已更新
- [ ] 真实云端 API（无凭据）
- [ ] 真实 ClamAV（`R69`）
- [ ] 全量 IT 复跑（下一轮审测）
