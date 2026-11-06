# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-06 · 更新者：主理人 Agent（**P6 三轮：独立审测**——1 个 P0 + 8 个 P1 待修）
> 规模预算 ≤ 150 行。审测报告 `docs/test/2026-11-06-p6-round3-qa.md`。上一轮实现报告 `docs/test/2026-11-06-p6-round2-report.md`。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅ / P2 冻结（`9423db6`）/ P3 ✅ / P3.5 进行中 / P4 ✅ / P5 结项 / P6 一轮 ✅ / P6 二轮 ✅ / **P6 三轮审测 ✅（待修 1×P0 + 8×P1）** |
| 本轮交付 | 独立审测：系统管理账户生命周期、`T-P615` 多实例收敛、`T-P616` 网点与配置、七角色权限矩阵（84/84）、P6 设备图与诊断联动、V17 迁移与 migrator 生命周期；**未改业务代码** |
| 任务状态 | `T-P620`（P0-1 并发互停）⬜ · `T-P621`~`T-P630`（P1/P2 修复与 IT 转绿）⬜ · 二轮 `T-P613/P615/P616/P602` 仍 ✅（单请求语义未回退，缺口在并发与边界） |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Vue 3.5.44 + Vite 7 |
| 后端 | `backend/`；端口 8081（审测用 18096/18097/18098）；契约 **70** 端点 |
| 数据库 | **36 表 / 11 触发器 / V17 `success=1`**；全新库 18 迁移、DEFINER 11/11 = `wxxm_migrator` |
| 权限码 | **44 个**；`sys_menu` 52 行 / `sys_role_menu` 133 对（与 V17 断言一致） |

## 2. 环境矩阵【已核实·2026-11-06】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306 | ✅ |
| Node / pnpm | v22.22.2 / 12.18.0 | ✅ |
| 浏览器 | 系统 Edge（Playwright `channel: msedge`） | ✅ 三轮 29 条 / 23 通过（P6 4 条失败即缺陷） |
| 本地生成模型 | `qwen3:4b-instruct` + `bge-m3` | ✅（本轮未做生成式联调） |
| 云端凭据 | 8 个变量仍 absent | ❌ 真实云端仍未联调；且 `sys_config` 种子预算 0 会覆盖 ENV（`R102`） |
| ClamAV | 未安装 | ❌ `R69` |

### 2.1 数据库与隔离环境

| 用途 | schema | 版本 |
|---|---|---|
| 应用共享库（**只读参照，不作 IT 写目标**） | `wxxm_test` | V15（未触碰） |
| 集成测试（二轮） | `wxxm_it_p6r2` | V17 / 36 表 / 11 触发器 |
| 运行 + 浏览器（二轮） | `wxxm_e2e_p6r2` | V17 / 36 表 / 11 触发器 |
| 三轮审测业务库 | `wxxm_e2e_p6r3` | **V17** / 36 表 / 11 触发器（应用账号仅 4 项 DML） |
| 三轮审测 IT 库 | `wxxm_it_p6r3` | **V17** / 36 表 / 11 触发器 |
| 三轮升级演练库 | `wxxm_e2e_p6r3up` | ❌ 停在 V16（`R__` 断言失败，`R101`） |
| 历史隔离库 | `wxxm_it_20261106`、`wxxm_qa_p5r3` 等 | 未清理、未复用 |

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
| **P6 三轮·全量 IT** | `mvn -B -Pit test`（`wxxm_it_p6r3`） | ❌ **343 项 / 8 失败 2 错误 10 跳过**（10 项全部归因到 3 个缺陷） | `docs/test/2026-11-06-p6-round3-qa.md` §H.2 |
| **P6 三轮·权限矩阵** | 12 端点 × 7 角色（真实令牌） | ✅ **84/84 零偏差** | 同上 §E.1 |
| **P6 三轮·浏览器** | 3 个 spec / 29 条（P6 13 / 管理 6 / 角色 10） | ⚠️ **23 通过 / 6 未通过**（其中 4 条即缺陷实证） | 同上 §H.1 |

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
| **R96** | 设备图只覆盖手机/笔记本两个通用族；平板/可穿戴未支持 | ⚠️ **实测与本文原描述不符**：iPad / Watch 因"品牌兜底"被匹配成手机族并渲染手机图，而不是"暂无结构图" | 已登记 **P1-5**，第四轮修（`matchDeviceFamily` 增加 `deviceTypes` 过滤 + 显式排除表） |
| **R97** | 配置中心只纳管 5 个键；其余仍为环境变量 | 改端口/数据源仍需重启 | 刻意不做"改了不生效"的入口 |
| **R98** | **P0-1**：仅剩 2 个 ADMIN 时并发互停 → 0 管理员（两请求均 200） | 系统永久失去管理能力，只能改库恢复 | **第四轮首项**：`countActiveAdmins` 与 `updateById` 必须在同一加锁事务，且加 DB 层兜底 |
| **R99** | 审计 `targetType` 把 `sys.*` 全映射 `CONFIG`；MyBatis-Plus 分页插件未注册 | 审计按类型检索失效；列表 `total=0`、`size` 失效、返回全量 | 第四轮修（P1-1 / P1-2） |
| **R100** | FIN 可下载业务附件（诊断照片/交付签收），详情含 `qcRounds`/`attachments`/`faultDesc` | 只读财务角色可见范围超出最小必要 | 第四轮修（P1-4）：附件按 bizType + 角色裁剪，详情按角色投影 |
| **R101** | `R__` 行数断言硬编码 V17 终态（52/133） | `-Dflyway.target=16` 必失败 → V16→V17 不可分段升级 | 第四轮修（P1-7）：断言改下界/差集 |
| **R102** | `sys_config` 的 DB 值覆盖 ENV 且种子写死 `cloud.enabled=false`/预算 0 | 运维用 env 开云端不生效，且页面无提示 | 第四轮修（P1-8）：`source` 增 `ENV_OVERRIDDEN` 或改 ENV 优先 |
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
