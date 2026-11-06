# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-06 · 更新者：主理人 Agent（**P6 二轮：七角色闭环 + 在线授权 + 配置中心 + 设备可视化维修**）
> 规模预算 ≤ 150 行。正式报告 `docs/test/2026-11-06-p6-round2-report.md`。设计 `docs/design/38-p6-round2-auth-config-device.md`。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅ / P2 冻结（`9423db6`）/ P3 ✅ / P3.5 进行中 / P4 ✅ / P5 结项 / P6 一轮 ✅ / **P6 二轮 ✅** |
| 本轮交付 | 七角色真实业务闭环 + `T-P615` 权限版本与强制重登 + `T-P616` 网点生命周期与配置中心 + P6 设备结构图与诊断联动 |
| 任务状态 | `T-P613` ✅（二轮 62/62 + 浏览器 17/17）· `T-P615` ✅（IT 7/7）· `T-P616` ✅（IT 9/9）· `T-P602` ✅（设备图 MVP） |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Vue 3.5.44 + Vite 7 |
| 后端 | `backend/`；端口 8081（本轮验证用 18095）；契约 **70** 端点（+10） |
| 数据库 | **36 表 / 11 触发器 / V17 `success=1`**（V17：2 列 + 2 表 + 2 触发器 + 3 权限点 + 5 配置行） |
| 权限码 | **44 个**（41 + `sys:role:write` / `sys:branch:write` / `sys:config:write`）；`sys_menu` 52 行 / `sys_role_menu` 133 对 |

## 2. 环境矩阵【已核实·2026-11-06】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306 | ✅ |
| Node / pnpm | v22.22.2 / 12.18.0 | ✅ |
| 浏览器 | 系统 Chrome（Playwright 用 `executablePath`；自带 Chromium 未安装） | ✅ 17/17 |
| 本地生成模型 | `qwen3:4b-instruct` + `bge-m3` | ✅（本轮未做生成式联调） |
| 云端凭据 | 8 个变量仍 absent | ❌ 真实云端仍未联调 |
| ClamAV | 未安装 | ❌ `R69` |

### 2.1 数据库与隔离环境

| 用途 | schema | 版本 |
|---|---|---|
| 应用共享库（**只读参照，不作 IT 写目标**） | `wxxm_test` | V15（未触碰） |
| 集成测试（本轮新建） | `wxxm_it_p6r2` | **V17** / 36 表 / 11 触发器 |
| 运行 + 浏览器验证（本轮新建） | `wxxm_e2e_p6r2` | **V17** / 36 表 / 11 触发器 |
| 历史隔离库 | `wxxm_it_20261106` 等 | 未清理、未复用 |

IT 仍由 `IsolatedSchemaGuard` 拒绝共享库；测试配置的 `wxxm.db.allowed-schemas` 已改为跟随 `WXXM_DB_NAME`（否则"守卫放行、启动自检拒绝"自相矛盾）。

## 3. 测试基线（只写真实跑过的）

| 门禁 | 命令 / 脚本 | 结果 | 证据 |
|---|---|---|---|
| 后端单测 | `mvn -o -B test` | ✅ **336/336** | `_logs/p6r2-unit.log` |
| 管理专项 IT | `-Pit -Dtest='AdminPermissionVersionIT,AdminBranchLifecycleIT,AdminConfigCenterIT'` | ✅ **16/16** | `_logs/p6r2-it-admin3.log` |
| 七角色业务闭环 | `python tools/tests/role-flows.py` | ✅ **62/62** | `_logs/p6r2-role-flows.log`、`_logs/p6r2/role-flows-result.json` |
| 浏览器实测 | `node frontend/scripts/p6r2-browser.mjs` | ✅ **17/17** | `_logs/p6r2-browser.log`、`_logs/p6r2/browser-*.png` |
| 前端类型 | `vue-tsc --noEmit` | ✅ 0 错 | 本轮命令输出 |
| 前端构建 | `vite build` | ✅ 成功（OrderDetail 159.6 kB / gzip 53.6 kB） | `_logs/p6r2-fe-build.log` |
| 迁移 | `wxxm_it_p6r2`、`wxxm_e2e_p6r2` 各一次 | ✅ `success=1` | 第 5 节 |
| 全量 IT（326+） | 未整体复跑 | — | 只跑本轮相关，见报告 §I |

## 4. 本轮关键实现

| # | 内容 | 位置 |
|---|---|---|
| 1 | V17：`auth_version`×2 + `sys_config` / `sys_config_history` + 3 权限点 + 5 配置行 | `db/migrations/V17__auth_version_and_config_center.sql` |
| 2 | 授权代次进 JWT `ver`；每请求比对（3s 缓存）；401 + `X-Auth-Reason` | `JwtService`、`AccountStatusChecker`、`JwtAuthenticationFilter`、`RestAuthenticationEntryPoint` |
| 3 | 角色授权预览/提交（五条守卫 + 代次 + 审计） | `AdminRoleService`、`AdminRoleController` |
| 4 | 强制下线（只换代次） | `AdminUserService#revokeSessions` |
| 5 | 网点创建/改名/启停（编码不可复用、三道停用前置） | `AdminBranchService`、`AdminBranchController` |
| 6 | 配置中心（5 键、版本、历史、回滚、5s 应用、密钥黑名单） | `ConfigCenterService`、`AdminConfigController` |
| 7 | 设备图谱（手机/笔记本 × 正面/内部，4 张 SVG） | `frontend/src/assets/device-graph/*`、`device-graph/catalog.ts` |
| 8 | 热点交互（点击/多选/悬停/键盘/缩放不错位） | `DeviceDiagram.vue` |
| 9 | 工单联动（检索 → 助手 → 诊断草稿） | `DeviceRepairPanel.vue`、`DiagnosisComposer.vue`、`OrderDetailView.vue` |
| 10 | 前端强制重登（不续期 + 原因提示） | `api/client.ts`、`main.ts`、`LoginView.vue` |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| — | — | — | 本轮已收尾，`backend/**`、`frontend/**`、`db/migrations` 已释放 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| **R92** | 授权代次生效 ≤3s，不是瞬时；多实例靠同表收敛 | 极端窗口内旧权限可用 | 如实登记；要瞬时需令牌黑名单（另立 ADR） |
| **R93** | 机制上线前签发、无 `ver` 的旧令牌被跳过校验 | 最长一个 access TTL 的兼容窗口 | 兼容窗口，非目标；重新登录即消失 |
| **R94** | ADMIN 角色不可在线编辑（自己持有 → 403） | ADMIN 权限集只能靠迁移变更 | 刻意保留：防自我提权优先于便利 |
| **R95** | 诊断提交依赖 MGR 先裁决保修（`order:waiver`）；退款发起需 ADMIN 双权限 | TECH/FIN 单独不能完成该步 | 职责分离结果；改变岗位边界需另立 ADR |
| **R96** | 设备图只覆盖手机/笔记本两个通用族；平板/可穿戴未支持 | 未覆盖机型无结构图 | 页面显示"暂无结构图"，不阻断诊断 |
| **R97** | 配置中心只纳管 5 个键；其余仍为环境变量 | 改端口/数据源仍需重启 | 刻意不做"改了不生效"的入口 |
| R83/R84/R85/R86/R76/R69/R91 | 与 P5/P6 一轮相同 | — | 见 `DECISIONS.md` 与既有报告 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **数据库** | `db/migrations/V17__auth_version_and_config_center.sql`；`db/seed/R__seed_reference.sql`（计数断言修正） |
| **后端** | `security/{JwtService,JwtAuthenticationFilter,RestAuthenticationEntryPoint}`、`service/account/AccountStatusChecker`、`service/admin/{AdminRoleService,AdminBranchService,ConfigCenterService,AdminUserService}`、`controller/{AdminRoleController,AdminBranchController,AdminConfigController,AdminUserController}` |
| **前端** | `device-graph/{types,catalog}.ts`、`assets/device-graph/*.svg`、`components/domain/{DeviceDiagram,DeviceRepairPanel,DiagnosisComposer}.vue`、`views/admin/{AdminRolesView,AdminBranchesView,AdminSystemView}.vue`、`api/{admin,write}.ts` |
| **测试** | `tools/tests/role-flows.py`、`frontend/scripts/p6r2-browser.mjs`、`it/Admin{PermissionVersion,BranchLifecycle,ConfigCenter}IT` |
| **契约/决策** | `docs/api/endpoints-admin-p6r2.md`（v3.1）、`ADR-0081`/`0082`/`0083`、`docs/design/38-p6-round2-auth-config-device.md` |
| **报告** | `docs/test/2026-11-06-p6-round2-report.md` |
