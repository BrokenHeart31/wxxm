# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。本轮：**P6 一轮 · 系统管理中心与七角色账户（2026-11-06）**。
> 正式报告：`docs/test/2026-11-06-p6-round1-report.md`（A~K）· 决策：`ADR-0080` · 设计：`docs/design/37-system-admin.md`

---

## 0. 三十秒版

管理员现在能**真正管人**：建号、改资料、分配角色、调网点、启停、重置口令，全部有后端守卫与审计。
七个岗位各有一个真实账号，78 项矩阵断言全过（登录 / 权限 / 拒绝 / 跨网点 / 停用 / 口令重置）。
前端 `/system` 从"未开放占位页"变成六个页面。

**最需要知道的三件事**：
1. **角色授权是只读的**（故意的）：JWT 内 `perms` 最长 30 分钟不变，在线改授权会"看着改了其实没生效"。
   要做必须先加权限版本号 + 强制重登（`T-P615`）。
2. **IT 只能跑隔离库**：`IsolatedSchemaGuard` 会打印 `DATABASE()/CURRENT_USER()` 并拒绝 `wxxm_test`。
   默认库已改为 `wxxm_it_local`；本轮实际使用 `wxxm_it_20261106`（V16）。
3. **`wxxm_test` 有历史写入**（附件 383→384 等），已在 `STATUS §2.2` 如实记录；不要再写"完全未变"。

| 项 | 值 |
|---|---|
| 分支 / HEAD | `feat/p3-frontend-experience`（本轮提交见 §2） |
| P2 冻结点 | `9423db6` —— V1~V15 无 M/D；**V16 为唯一新增** |
| 门禁 | 单测 **336/336**；助手 IT **16/16**；知识库 2 条 **2/2**；七角色矩阵 **78/78**；`vue-tsc` 0 错；dist 构建成功 |
| 数据库 | `wxxm_it_20261106`（V16，34 表 / 9 触发器）、`wxxm_e2e_20261106`（V16） |
| 契约 | 新增 `/admin/**` 10 端点（员工 6 / 角色 2 / 网点 2 / 审计 1 / 系统 2） |

**下一轮入口**：`T-P613` 二轮（每角色一条真实业务动作）、`T-P615`（在线改授权）、
`T-P614`（网点增删）、`T-P616`（配置中心化）。

## 1. 本轮改了什么（按主题）

| # | 主题 | 关键文件 |
|---|---|---|
| 1 | **P5 遗留 3.1**：`cloud_safe` 改按实际出站 Provider 记账（AUTO fallback 不再是 NULL） | `RepairAssistantService#applyPii` |
| 2 | **P5 遗留 3.2**：IT 隔离守卫 + 知识库用例只对自己的数据下结论 + 外部文档快照还原 | `IsolatedSchemaGuard`、`KnowledgeIndexIT`、`KnowledgeRebuildLifecycleIT`、`application-test.yml`、`db/scripts/*` |
| 3 | **P5 遗留 3.3**：`STATUS/HANDOFF` 纠正"只读未变"的错误表述，保留真实写入记录 | `STATUS.md §2.2` |
| 4 | **V16**：`sys_audit_log`（只追加）+ `sys_user` 登录痕迹 + 6 权限点 + 7 菜单行 | `db/migrations/V16__*.sql` |
| 5 | **账户管理**：列表/详情/新建/改资料/改角色/启停/重置口令 + 5 类守卫 | `AdminUserService`、`AdminUserController` |
| 6 | **角色与网点**：只读权限矩阵、权限目录、网点人数与角色分布、网点员工 | `AdminRoleService`、`AdminBranchService` |
| 7 | **审计与配置**：审计检索（人/动作/结果/类型/时间）+ 运行状态/配置就绪度 | `AdminAuditService`、`AdminSystemService` |
| 8 | **停用即失效**：每请求状态校验（5s 缓存） | `AccountStatusChecker`、`JwtAuthenticationFilter` |
| 9 | **前端六页**：概览/账户/角色/网点/审计/配置（沿用现有设计令牌与组件） | `views/admin/*`、`api/admin.ts`、`routes.ts` |

## 2. Git 状态

| 项 | 值 |
|---|---|
| 起点 | `fbcf606`（P5 结项） |
| 本轮提交 | 见报告 §A（6 组，按功能切分） |
| 冻结面 | `git diff 9423db6..HEAD -- db/migrations`：V10~V16 **全部 A**，无 M/D |
| 远端 | `origin/main=1c1194c`；本分支未推送 |

## 3. 数字（都是本轮实测）

| 门禁 | 结果 |
|---|---|
| 后端单测 | **336/336** |
| 助手专项 IT | **16/16**（含新增 AUTO `cloud_safe` 场景） |
| 知识库两条历史失败 | **2/2 通过**；外部 22 篇文档运行前后**逐行一致** |
| 七角色矩阵 | **78/78**（7 登录、7 权限一致、42 允许/拒绝、7 跨网点、4 守卫、停用 3、口令 3、审计/系统 4、角色替换 2） |
| 前端 | `vue-tsc` 0 错；`vite build` 成功（69 个资源，含 6 个 Admin 页面 chunk） |
| 真实云端 / ClamAV | ❌ 仍未验证 |

## 4. 环境（换机必读）

1. MySQL 需手工启动：`mysqld.exe --console --basedir=D:/lims-tools/mysql-8.0.44-winx64 --datadir=D:/lims-tools/mysql-data --port=3306`。
2. 迁移账号 `wxxm_migrator` **平时锁定**；迁移前 `ALTER USER ... ACCOUNT UNLOCK`，迁移后立刻 `LOCK`（本轮两次都按此执行）。
3. `db/scripts/migrate.sh` 白名单本轮扩到 `wxxm_e2e_*|wxxm_it_*`；仍需 `WXXM_ALLOW_ISOLATED=1`。
4. 七角色测试账号的口令在 `_logs/p6r1/role-matrix.env`（gitignored），**不入库、不进报告**。
5. `frontend/dist` 清理受安全删除阈值限制：一次删 >50 个文件会被拦，分批删或先清空再 build。

## 5. 已知边界（不要越界承诺）

| 边界 | 事实 |
|---|---|
| 角色授权 | 只读矩阵；在线改授权未开放（`T-P615`） |
| 停用生效 | 秒级（≤5s 缓存），不是瞬时；多实例有窗口 |
| 网点 | 只读 + 员工归属调整；无增删/停用 |
| 系统配置 | 只读；改配置需重启，页面已标注 |
| 审计 | 只追加（DB 触发器），不支持删除/归档 |
| 七角色 | 验到"权限码 → API 放行/拒绝"层；逐角色完整单据动作留 `T-P613` 二轮 |
| 云端 | 仍未联调；`cloud_safe` 修复只用受控 stub 验证 |

## 6. 下一轮建议顺序

1. `T-P615` 在线改授权（先做权限版本号 + 令牌失效；这是"能改权限"的前置）。
2. `T-P613` 二轮：七角色各一条真实业务链路（建单→诊断→报价→质检→交付→收款）。
3. `T-P614` 网点增删与停用（先定单号序列与在途单据归属）。
4. `T-P616` 配置中心化（改配置要审计 + 可回滚 + 明确重启语义）。

## 7. 交接检查清单

- [x] `mvn -o -B test` 336/336
- [x] 助手 IT 16/16；知识库 2/2；外部文档 diff 一致
- [x] 七角色矩阵 78/78（隔离库 `wxxm_e2e_20261106`）
- [x] `vue-tsc` 0 错；`vite build` 成功
- [x] V16 在隔离库验证；迁移账号已恢复 LOCK；9 个触发器 DEFINER 仍为 `wxxm_migrator`
- [x] `STATUS/HANDOFF/TODO/DECISIONS/design 37/journal` 已更新
- [ ] 真实云端 API（无凭据）
- [ ] 真实 ClamAV（`R69`）
- [ ] 浏览器 E2E 覆盖新页面（下一轮补）
