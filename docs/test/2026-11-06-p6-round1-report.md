# P6 第一轮报告 · 系统管理中心与七角色账户体系

> 轮次：P6 一轮（2026-11-06）
> 起点：`fbcf606`（P5 结项）
> 结论：**管理员可真正管理账户与权限；七个岗位各有真实账号，权限在后端生效**。
> 设计取舍：`docs/design/37-system-admin.md` · 决策：`ADR-0080`

---

## A. Git 基线、提交、冻结边界

### A.1 开工前核实（不是沿用上一轮报告的 HEAD）

| 检查 | 结果 |
|---|---|
| `git status --short` | 仅 1 个上轮未提交的 journal（`docs/journal/2026-11-05-lead-local-run-and-demo.md`） |
| `git branch --show-current` | `feat/p3-frontend-experience` |
| `git rev-parse HEAD` | `fbcf60661d4ccb8ef28bee86a1b4429cde690a6d` |
| `git ls-remote origin refs/heads/main refs/heads/feat/p3-frontend-experience` | 只有 `main=1c1194c`；本分支**未推送** |
| `git diff --name-status 9423db6..HEAD -- db/migrations scripts` | V10~V15 全为 `A`，`scripts` 无变更 |

### A.2 本轮提交（按功能切分，6 组）

| # | 主题 | 提交 |
|---|---|---|
| 1 | P5 遗留 3.1：`cloud_safe` 按实际出站 Provider 记账 | `aaf6ee4` |
| 2 | P5 遗留 3.2：IT 隔离库守卫 + 知识库用例修复 + 七角色矩阵脚本 | `73a2402` |
| 3 | V16 迁移（审计表 + 登录痕迹 + 6 权限点） | `25a8040` |
| 4 | 系统管理后端（账户/角色/网点/审计/配置） | `ee7faa5` |
| 5 | 系统管理前端（六个页面） | `37fe50e` |
| 6 | 治理与报告（STATUS/HANDOFF/TODO/DECISIONS/设计 37/journal/本报告） | 见 `git log` 末条 |

### A.3 冻结边界

- `9423db6` 之后：`db/migrations` 只有 **V10~V16 七个新增文件**，**无 M / 无 D**。
- 本轮**只新增 V16**；V1~V15 一个字节都没改。
- `db/scripts` 本轮有改动（白名单加 `wxxm_it_*`），属于脚本，不是迁移；已在提交信息中说明。

---

## B. P5 遗留收口

### B.1 `AUTO` 降级 `cloud_safe`（P5 审测 P2-1）

| 项 | 内容 |
|---|---|
| 问题 | `applyPii` 用 `route.primary()` 判断"是否云端"；AUTO 的 primary 是本地，实际 fallback 到云端时 `cloud_safe` 记成 NULL |
| 修复 | 按**本次真实调用**的 provider 判定：主路径 `trace.used()`，被替换的尝试 `attempt.cloud()`（`AttemptTrace` 新增 `cloud` 字段）；未调用任何模型时仍为 NULL（没有出站就不该有"是否安全"的结论） |
| 测试 | `AssistantPiiEgressIT` 新增**场景 G**：本地 offline → AUTO 降级云端 → 断言 `provider=fake-cloud`、`fallback_used=1`、`cloud_safe=1`、`pii_strategy=pii-v1`；该文件 **7/7** 通过 |
| 数据 | 历史日志**未修改**（只追加，不补账） |

### B.2 知识库 IT 污染共享数据（P5 审测 P2-2）

**先复现**：在独立 clone（`wxxm_e2e_20261106`）上跑原用例，逐字复现
`expected 520 but was 542`、`部分失败 / 22 篇原始文件不可用`。

**后修复**（四层）：

1. `application-test.yml` 默认库 `wxxm_test` → **`wxxm_it_local`**；
2. `IsolatedSchemaGuard`：开跑前打印 `DATABASE()` / `CURRENT_USER()`；
   schema 必须是 `wxxm_it_* / wxxm_e2e_* / wxxm_qa_* / wxxm_t113`，否则**立即失败**；
   刻意不留"允许共享库"的开关；
3. 断言只对自己创建的文档下结论：
   - `shouldRebuildStaleDocuments`：不再要求"全部成功 / failedDocs=0"，改为"自己的文档必须成功"；
   - `shouldPageThroughMoreThanFiveHundredDocuments`：不再要求"整表恰好 520"，改为
     "≥520、无重复、包含自己插入的 520 个 id"；
4. 副作用可还原：全量重建会波及外部 stale 文档 → 测试**先快照、后还原**（只还原字段，不增删行）。

**验证**：

| 项 | 结果 |
|---|---|
| 两条用例 | **2/2 通过**（原为 2 失败） |
| 外部 22 篇文档 | 运行前后 `kb_document` **逐行 diff 完全一致**（`_logs/p6r1/kb-before.tsv` / `kb-after.tsv`） |
| 物理文件 | 未清理、未批量重建现有知识库 |

### B.3 治理事实纠正

`STATUS.md §2.2` 新增"`wxxm_test` 的真实变更记录"：V15 迁移、8 条预算预留、2 会话 / 2 消息 /
2 调用日志、**附件 383→384**（16:40，`WX20261103000040`，`STAFF:1`）。
明确写出"这是一次只读边界突破，记录为治理例外"，不再出现"完全未变化"的表述。

---

## C. 系统管理信息架构

```
系统管理（/system）
├── 概览          /system            真实计数 + 风险提示 + 五个入口
├── 员工账户      /system/users      筛选 / 列表 / 详情 / 新建 / 改资料 / 角色 / 启停 / 重置
├── 角色与权限    /system/roles      七角色卡片 + 权限矩阵（只读）
├── 网点管理      /system/branches   人数 / 角色分布 / 网点内员工
├── 操作审计      /system/audit      六维筛选 + 详情
└── 系统配置      /system/config     运行状态 + 18 项配置（敏感项只显示就绪）
```

- 菜单与路由**同源**（`routes.ts` 的 `perms` 决定侧边栏可见性），并保留 `assistant-stats` 作为
  「系统」组内的既有页面。
- 不造 KPI：概览的六个数字全部来自 `SELECT COUNT(*)`，没有环比、目标值、趋势线。
- 复用现有设计令牌与组件（`PageHeader/DataTable/FilterBar/PaginationBar/StatusBadge/AppModal/
  ConfirmDialog/FormField`）；项目**没有**引入 Element Plus，本轮也没有引入。

---

## D. 员工账户完整能力（4.1）

| 能力 | 端点 | 说明 |
|---|---|---|
| 列表 + 搜索 + 角色/网点/状态筛选 + 分页 | `GET /admin/users` | 关键字匹配 登录名/姓名/手机号；`size` 上限 100 |
| 详情 | `GET /admin/users/{id}` | 含角色、网点、最后登录时间/IP、`self` 标记 |
| 新建 | `POST /admin/users` | 登录名格式/唯一、姓名 2~32、手机号校验、网点必须启用、角色必须存在、口令策略 |
| 编辑资料 | `PATCH /admin/users/{id}` | **只能改** 姓名/手机/网点；用户名/状态/角色/口令不在 DTO 里 |
| 分配角色 | `PUT /admin/users/{id}/roles` | 整体替换；不能改自己；不能摘掉最后一个管理员 |
| 启停 | `PUT /admin/users/{id}/status` | 不能停用自己；不能停用最后一个在用管理员；停用后 5s 内旧令牌失效 |
| 重置口令 | `POST /admin/users/{id}/password-reset` | BCrypt 落库；**不回显**；审计只记"发生过重置" |

**口令与唯一性**：BCrypt（`PasswordEncoder`），长度 10~64，必须含字母与数字，不能包含登录名；
登录名 `^[a-z][a-z0-9_]{2,31}$`，软删账号不占用唯一键（`uk_sys_user_username(username, active_flag)`）。

**不可授权字段**：`id / username / status / password_hash / created_by / updated_by` 不出现在编辑 DTO；
每个高危动作有独立端点、独立守卫、独立审计动作码（`sys.user.create|update|status|roles|password_reset`）。

**"最后一个管理员"**：`countActiveAdmins()` = 未软删 + status=1 + 持有 ADMIN 的**不同账号数**；
≤1 时拒绝停用与降级（实测 `GUARD-*` 用例）。

---

## E. 七角色权限矩阵与七账户实际操作结果

### E.1 五层关联（摘录）

| 角色 | 代表权限码 | 关键 API | 前端入口 | 数据范围 |
|---|---|---|---|---|
| **ADMIN** | 41 个（含 6 个 `sys:*`） | `/admin/**`、全部业务 | 全部 + 系统管理 6 页 | 全局 |
| **MGR** | 34 个 | 工单/审批/质检/报表 | 运营总览、工单、配件、知识 | 跨网点（读写） |
| **CS** | 20 个 | 建单/客户/设备/售后受理 | 工单、客户、设备 | 本网点 |
| **TECH** | 13 个 | 诊断/维修/知识/助手 | 工单、知识、助手 | 本网点 |
| **QC** | 10 个 | 质检/报告 | 工单（质检动作） | 本网点 |
| **FIN** | 6 个 | 报价查看/收款/退款 | 工单（财务动作） | **全网点只读**（`OrderAccessGuard` 显式口径） |
| **WH** | 5 个 | 配件/库存/出入库 | 配件库存 | 本网点 |

> 完整矩阵见页面 `/system/roles`（角色 × 41 个权限码，勾选来自 `sys_role_menu` 真实授权）。

### E.2 七账户实测（`tools/tests/role-matrix.py`，78 项断言全过）

账号：`role_admin / role_mgr / role_cs / role_tech / role_qc / role_fin / role_wh`，
统一口令来自 `_logs/p6r1/role-matrix.env`（gitignored，不入库、不进报告），
**不复用**演示账号口令；账号在隔离库 `wxxm_e2e_20261106` 创建。

| 验收项 | 结果 |
|---|---|
| 七角色登录 | 7/7 成功 |
| `/auth/me` 权限集合 == `/admin/roles` 中该角色授权 | 7/7 一致（ADMIN 41 / MGR 34 / CS 20 / TECH 13 / QC 10 / FIN 6 / WH 5） |
| 允许的接口 | 按"是否持有该权限码"逐条打：有则 **200** |
| 拒绝的接口 | 无权限码则 **403**（后端真实拒绝，不是前端隐藏） |
| 跨网点读工单 | TECH/CS/QC/WH **403**；MGR/ADMIN **200**；FIN **200（全网点只读，设计如此）** |
| 停用账号 | 停用后旧令牌 **401**（等待 6s，覆盖 5s 缓存窗口）、不能重新登录 |
| 重置口令 | 旧口令失效、新口令可登录 |
| 管理员守卫 | 停用自己 400 / 改自己角色 403 / 重复登录名 400 / 弱口令 400 |
| 角色替换 | `MGR+QC` 生效并可还原 |

**没有做的**：七个岗位各一条完整单据动作链路（建单→诊断→报价→质检→交付→收款）。
原因：这些动作在 P2/P4 已有各自用例，本轮是"账户体系"建设轮；缺口记为 `T-P613` 二轮。

---

## F. 网点与数据范围

| 项 | 实现 |
|---|---|
| 网点清单 | `GET /admin/branches`：编码、名称、状态、在用员工数、各角色人数（来自 `GROUP BY`） |
| 网点员工 | `GET /admin/branches/{id}/users`：只返回该网点员工，复用账户视图（手机号脱敏） |
| 员工调网点 | `PATCH /admin/users/{id}` 的 `branchId`；**只改归属** |
| 历史数据 | **不回写**：工单/审批/质检/库存/审计上的网点与操作人是快照；页面明确提示 |
| 网点增删/停用 | **未开放**（编码进单号序列、停用牵动在途单据）→ `T-P616` |

数据范围仍由 `OrderAccessGuard` / `DataScopeResolver` 单一入口决定，管理端点不另起一套口径；
`/admin/branches/{id}/users` 不返回任何业务单据。

---

## G. 操作审计

| 项 | 实现 |
|---|---|
| 存储 | `sys_audit_log`（V16），**只追加**：BEFORE UPDATE / BEFORE DELETE → `SIGNAL 45000`（实测两条语句均被拒绝） |
| 双写 | `DbAuditRecorder`（`@Primary`）：日志文件 + 数据库；`REQUIRES_NEW` 保证业务回滚仍留痕；写入失败只记错误、不阻断业务 |
| 字段 | 时间 / 操作人 / 角色快照 / 动作 / 目标类型 / 目标 id / 网点 / 结果 / TraceId / IP / 明细 |
| 脱敏 | 明细经 `AuditSanitizer`（key 含 password/token/secret/credential/jwt → `***`）；不存口令、Token、API Key、完整 Prompt、客户敏感信息 |
| 查询 | `GET /admin/audit-logs`：操作人、动作前缀、结果、目标类型、起止日期、分页 |
| 覆盖动作 | `sys.user.create / update / status / roles / password_reset`；`auth.login / refresh / logout`（既有）；`sys.*` 管理动作 |

实测：执行建号/改状态/重置口令/改角色后，审计页出现
`sys.user.create / sys.user.status / sys.user.password_reset / sys.user.roles`，`AUD-1` 通过。

---

## H. 系统配置

| 分组 | 展示内容 | 处理 |
|---|---|---|
| 数据库 | schema、运行账号、迁移版本 | 真实连接值（`SELECT DATABASE()/CURRENT_USER()`） |
| 附件存储 | provider、根目录、是否可写 | 目录可写性实测 |
| 附件扫描 | provider | `fake` 标黄并提示"仅开发/测试" |
| 知识库 | 向量 provider / 模型 / 维度 | — |
| 生成模型 | 本地 provider / 模型；云端是否配置、是否授权 | **Key 只显示"已配置/未配置"** |
| 路由 | 默认模式、是否允许降级 | — |
| 限额 | 日/月预算（micros）、单用户每分钟、单次输入字符 | 0 预算时提示"云端一律拒绝" |
| 上传 | 单文件 / 单请求上限 | 来自 `spring.servlet.multipart.*` |

- 18 项配置，**敏感项 0 泄漏**（`SYS-1` 断言：sensitive 项的 value 只能是"已配置/未配置"）。
- 每项标 `restartRequired`，页面固定提示"配置来自启动参数，修改需重启"。
- **本轮不提供在线改配置**（改了不重启不生效，做入口就是误导）→ `T-P616`。

---

## I. 数据库与迁移

| 项 | 结果 |
|---|---|
| 迁移 | **仅新增 V16**；V1~V15 未改 |
| 执行 | 在 `wxxm_e2e_20261106` 与 `wxxm_it_20261106` 各执行一次，`success=1` |
| 对象 | 34 表（+1 `sys_audit_log`）、**9 触发器**（+2 只追加守卫）、`sys_menu` 49、`sys_role_menu` 130 |
| 触发器 DEFINER | 9/9 均为 `wxxm_migrator@localhost`（迁移后核验） |
| 迁移账号 | 迁移前 `ACCOUNT UNLOCK`、迁移后立刻 `ACCOUNT LOCK`；全局非 `USAGE` 权限仍为 0 |
| `wxxm_test` | **未做任何写迁移**（仍是 V15）；本轮所有写操作都在隔离库 |
| `wxxm` / `lims` | 未接触 |
| 回滚 | 不提供 `clean`；如需回退，按 `db/README` 的手工流程（本轮未演练） |

V16 的 fail-loud 断言：表在、2 列在、2 触发器在、6 个权限码在、ADMIN 6 条授权在、
`sys_menu=49`、`sys_role_menu=130`——任一不满足迁移直接失败。

---

## J. 测试结果与隔离证明

### J.1 门禁

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| 后端单测 | `mvn -o -B test` | **336/336** | `_logs/p6r1/unit.log` |
| 助手专项 IT | `-Dtest='AssistantPiiEgressIT,AssistantRoutingIT'` | **16/16**（PII 7 含 AUTO 场景） | `_logs/p6r1/it-assistant-pii.log` |
| 知识库回归 | 两条历史失败用例 | **2/2** | `_logs/p6r1/it-knowledge-fixed.log` |
| 七角色矩阵 | `python tools/tests/role-matrix.py` | **78/78** | `_logs/p6r1/role-matrix-result.json` |
| 前端类型 | `vue-tsc --noEmit` | **0 错** | 命令输出 |
| 前端构建 | `vite build` | 成功（69 资源 / 6 个 Admin chunk） | `_logs/p6r1/fe-build.log` |
| 浏览器 E2E | 未重跑 | — | 新页面尚未纳入 Playwright 用例（下一轮） |

### J.2 隔离证明

1. 每次 IT 开跑打印：`[IT-ISOLATION] class=... DATABASE()=wxxm_it_20261106 CURRENT_USER()=wxxm_e2e_app@localhost`；
2. 守卫拒绝共享库：传入 `wxxm_test` 会抛 `IllegalStateException`（错误信息给出允许前缀与创建方法）；
3. 外部文档：知识库用例运行前后 22 行 `kb_document` **逐行 diff 完全一致**；
4. 七角色账号只存在于隔离库 `wxxm_e2e_20261106`（`sys_user` 13 = 5 个种子 + `qa_wh` + 7 个角色账号）；
   `wxxm_test` 的 `sys_user` 仍是 **5**（种子账号），版本仍是 **V15**。

### J.3 未验证（不得计入通过）

- 真实云端 API 与计费（无凭据）；真实 ClamAV；浏览器 E2E 覆盖新页面；
- 全量 IT（326+）本轮未整体复跑，只跑了助手与知识库相关；
- 七角色"完整单据动作链路"。

---

## K. 下一轮（P6 二轮）的准确任务依赖

| 任务 | 依赖 | 为什么必须先做 |
|---|---|---|
| `T-P615` 在线编辑角色授权 | `T-P613` | 需先让令牌内权限可失效（权限版本号 + 强制重登），否则改了不生效 |
| `T-P613` 二轮：七角色各一条业务链路 | `T-P611`（账户） | 本轮验到"权限码→API"层，业务动作链路要逐角色跑通 |
| `T-P616` 网点增删 + 配置中心化 | `T-P614` | 网点编码进单号序列；配置需审计与回滚语义 |
| `T-P505` 采纳来源时效 | P5 | 仍开放（P5 遗留 P2-3） |
| 浏览器 E2E 覆盖系统管理 | `T-P613` | 新页面尚未进 Playwright |

**结论**：本轮交付标准达成——管理员能管理账户与权限，七个岗位有清晰入口且**后端**真正拦截越权；
未做的三件事（在线改授权、网点增删、配置中心化）都有明确原因与任务号，不以"页面完整"为由做假入口。
