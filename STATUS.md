# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-06 · 更新者：主理人 Agent（**P6 一轮：系统管理中心与七角色账户**）
> 规模预算 ≤ 150 行。正式报告 `docs/test/2026-11-06-p6-round1-report.md`。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅ / P2 已冻结（`9423db6`）/ P3 ✅ / P3.5 进行中 / P4 ✅ / P5 已结项（无 P0/P1）/ **P6 一轮 ✅** |
| 本轮交付 | 系统管理中心（账户/角色/网点/审计/配置）+ 七角色账户体系 + P5 三项遗留收口 |
| 任务状态 | `T-P611`（账户管理）✅ · `T-P612`（角色矩阵/网点）✅ · `T-P613`（七角色验收）✅ · `T-P614`（审计/配置）✅ · `T-P615`（在线改授权）⬜ · `T-P616`（网点增删/在线配置）⬜ |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Vue 3.5.44 + Vite 7 |
| 后端工程 | `backend/`；端口 8081；契约 60+ 端点（本轮新增 `/admin/**` 10 个端点） |
| 数据库 | **34 表 / 9 触发器 / V16 `success=1`**（V16 新增 `sys_audit_log` + 2 列 + 6 权限点 + 7 菜单行） |
| 权限码 | **41 个**（35 + `sys:*` 6 个）；`sys_menu` 49 行 / `sys_role_menu` 130 对 |

## 2. 环境矩阵【已核实·2026-11-06】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306 | ✅ |
| Node / pnpm | v22.22.2 / 12.18.0 | ✅ |
| 本地生成模型 | `qwen3:4b-instruct` + `bge-m3` | ✅ |
| 云端凭据 | 8 个变量仍 absent | ❌ 真实云端仍未联调 |
| ClamAV | 未安装 | ❌ `R69` |

### 2.1 数据库与隔离环境

| 用途 | schema | 版本 |
|---|---|---|
| 应用共享库（**只读参照，不再作为 IT 写目标**） | `wxxm_test` | V15 |
| 集成测试专用（本轮新建） | `wxxm_it_20261106` | **V16** |
| 运行/端到端验证（本轮新建） | `wxxm_e2e_20261106` | **V16** |
| 浏览器 E2E | `wxxm_e2e_2026110402` | V15 |

**IT 默认目标已改为 `wxxm_it_local`**（`application-test.yml`），并由 `IsolatedSchemaGuard`
在开跑前打印 `DATABASE()` / `CURRENT_USER()`，非 `wxxm_it_* / wxxm_e2e_* / wxxm_qa_* / wxxm_t113`
**立即失败**。

### 2.2 `wxxm_test` 的**真实**变更记录（纠正此前表述）

> 此前 `STATUS`/`HANDOFF` 写的"893 单 / 383 附件**只读核对未变**"**不准确**，现更正并保留事实。

| 时间 | 变更 | 数量 |
|---|---|---|
| 2026-11-05 14:17 | V15 迁移（唯一结构变更） | 2 表 + 5 列 |
| 2026-11-05 15:21 | 预算预留 + 账本（第四轮运行期验证） | 预留 8 行 / 账本 2 行 |
| 2026-11-05 16:31–16:34 | 助手会话与调用日志 | 会话 2 / 消息 2 / 调用日志 2 |
| 2026-11-05 16:40 | **附件上传 1 个**（`WX20261103000040`，`STAFF:1`） | 附件 **383 → 384** |

当前计数：`repair_order=893`（未变）、`attachment=384`。**这是一次只读边界突破**，
记录为治理例外（P5 审测 §F.4）。自本轮起，所有写测试只允许在隔离 schema 内进行。

## 3. 测试基线（只写真实跑过的）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| 后端单测 | `mvn -o -B test` | ✅ **336/336** | `_logs/p6r1/unit.log` |
| 助手专项 IT | `-Dtest='AssistantPiiEgressIT,AssistantRoutingIT'`（`wxxm_it_20261106`） | ✅ **16/16**（新增 AUTO `cloud_safe` 用例） | `_logs/p6r1/it-assistant-pii.log` |
| 知识库回归 | `-Dtest='KnowledgeIndexIT#shouldRebuildStaleDocuments,KnowledgeRebuildLifecycleIT#shouldPageThroughMoreThanFiveHundredDocuments'` | ✅ **2/2**（原为 2 失败） | `_logs/p6r1/it-knowledge-fixed.log` |
| 外部文档不被改动 | 运行前后 `kb_document` 逐行 diff | ✅ **完全一致** | `_logs/p6r1/kb-before.tsv` / `kb-after.tsv` |
| 七角色矩阵 | `python tools/tests/role-matrix.py` | ✅ **78/78** | `_logs/p6r1/role-matrix-result.json` |
| 前端类型 | `vue-tsc --noEmit` | ✅ 0 错 | 本轮命令输出 |
| 前端构建 | `vite build` | ✅ 成功（69 assets） | `_logs/p6r1/fe-build.log` |
| 浏览器 E2E | 未在本轮重跑 | — | 新增页面尚未进入 Playwright 用例 |

## 4. 本轮关键实现

| # | 内容 | 位置 |
|---|---|---|
| 1 | 账户管理 6 端点 + 5 类守卫（自我提权/最后管理员/口令策略/用户名唯一/网点有效） | `controller/AdminUserController`、`service/admin/AdminUserService` |
| 2 | 角色矩阵（只读）+ 权限目录 + 网点分布 | `AdminRoleController`、`AdminBranchController` |
| 3 | 审计落库（只追加）+ 查询 | `common/audit/DbAuditRecorder`、`AdminAuditController`、V16 |
| 4 | 系统状态/配置（密钥只显示就绪，标注重启生效） | `AdminSystemController`、`AdminSystemService` |
| 5 | 停用账号秒级失效（5s 缓存） | `service/account/AccountStatusChecker` + `JwtAuthenticationFilter` |
| 6 | 前端六个页面（概览/账户/角色/网点/审计/配置） | `views/admin/*`、`api/admin.ts` |
| 7 | AUTO `cloud_safe` 按实际 Provider 记账 | `RepairAssistantService#applyPii` |
| 8 | IT 隔离守卫 + 知识库用例口径修复 | `IsolatedSchemaGuard`、两个知识库 IT |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| — | — | — | 本轮已收尾，`backend/**`、`frontend/**`、`db/migrations` 已释放 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| **R87** | 在线改角色授权未开放（只读矩阵） | 管理员不能在线调权限 | `T-P615`：权限版本号 + 强制重登 |
| **R88** | 网点无增删/停用 | 新网点需改库 | `T-P614`：先定单号序列与在途单据规则 |
| **R89** | 系统配置只读 | 改配置需重启 | `T-P616`：配置中心化（含审计与回滚） |
| **R90** | 七角色只验到"权限码→API"，未逐角色跑完整单据动作 | 岗位端到端覆盖不全 | `T-P613` 二轮：每角色一条真实业务链路 |
| **R91** | 停用生效为秒级（≤5s），多实例有窗口 | 极端情况下 5s 内仍可操作 | 如实写入文档；如需瞬时，需令牌黑名单 |
| R83/R84/R85/R86/R76/R69 | 与 P5 相同（云端未联调/脱敏启发式/限流进程内/采纳时效/拒答率/ClamAV） | — | 见 `DECISIONS.md` 与 P5 报告 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **数据库** | `db/migrations/V16__system_admin_audit_and_permissions.sql` |
| **后端** | `controller/Admin*.java`、`service/admin/*`、`service/account/AccountStatusChecker`、`vo/admin/AdminViews`、`dto/admin/AdminRequests`、`common/audit/DbAuditRecorder` |
| **前端** | `views/admin/{AdminOverviewView,AdminUsersView,AdminRolesView,AdminBranchesView,AdminAuditView,AdminSystemView}.vue`、`api/admin.ts`、`router/routes.ts` |
| **测试** | `tools/tests/role-matrix.py`、`it/IsolatedSchemaGuard`、`it/AssistantPiiEgressIT`（场景 G） |
| **设计/决策** | `docs/design/37-system-admin.md`、`ADR-0080` |
| **报告** | `docs/test/2026-11-06-p6-round1-report.md` |
