# 37 · 系统管理中心与七角色账户体系（P6 第一轮）

> **决策正文**：`ADR-0080`（`DECISIONS.md` 只留摘要，细节在本文件）。
> 上游依据：`AGENTS.md §6/§7`、`docs/design/10-rbac-v9-design.md`、P5 最终审测报告 §I.5。

---

## 1. 这一轮解决什么

P5 结项后，系统"能修单"，但**不能管人**：没有员工账户管理端点，没有角色矩阵页面，
`/system` 是一个写着"未开放"的占位页。七个岗位的权限只存在于 `sys_role_menu` 里，
无法被管理员看见，也无法安全地调整。

本轮交付：

| 能力 | 之前 | 现在 |
|---|---|---|
| 员工账户 | 无端点，只能改库 | 列表/筛选/详情/新建/改资料/改角色/启停/重置口令 |
| 角色权限 | 只能读 SQL | 七角色权限矩阵（只读）+ 员工数 + 可见路由 |
| 网点 | 无端点 | 网点清单 + 角色分布 + 网点内员工 |
| 审计 | 只有日志文件 | `sys_audit_log`（只追加）+ 按人/动作/结果/时间检索 |
| 系统状态 | 无 | 数据库/存储/扫描/向量/生成/路由/限额的真实状态 |
| 停用账号 | 旧令牌仍可用 ≤30 分钟 | 每请求校验账号状态（缓存 5 秒），停用后秒级失效 |

---

## 2. 三个硬决策

### 2.1 角色授权本轮**只读**，不提供在线改权限

理由不是"来不及"，而是**改了不起作用**：端点鉴权读的是 JWT 内的 `perms`（`ADR-0048`），
令牌最长 30 分钟才换。如果管理员在页面上取消某角色的 `order:read`，
对方的令牌里仍然有它——**看起来收权了，其实没有**。要正确实现，必须引入
"权限版本号 + 每请求校验 + 强制重新登录"，那是认证架构改动，需要在独立一轮里做（`T-P615`）。

因此本轮：
- 页面提供**完整只读矩阵**（角色 × 权限码，勾选来自数据库真实授权）；
- 角色**分配**（user↔role）是受控写操作，有独立守卫与审计；
- 页面上明确写出"在线改授权未开放及其原因"，不做点了没用的按钮。

### 2.2 停用账号：秒级失效，而不是"立即"

`AccountStatusChecker` 每个请求校验一次账号状态，结果缓存 **5 秒**。
- 单实例：状态变更时主动 `invalidate`，本进程立即生效；
- 多实例：其它实例最多 5 秒窗口；
- 刷新令牌路径本来就查库（`AuthService#refresh` 已校验 status），不受影响。

**不宣称"瞬时"**：文档、代码注释、验收脚本的口径一致（`OFF-2` 用例等待 6 秒后断言 401）。

### 2.3 工单数据范围不因"账户管理"而放宽

账户管理是**全局**能力（ADMIN），列表里的网点只是归属信息，不是数据范围；
工单/质检/库存的跨网点判定仍走 `OrderAccessGuard` / `DataScopeResolver`。
本轮新增的 `/admin/branches/{id}/users` 只返回该网点员工，不返回任何业务单据。

---

## 3. 数据模型（V16）

```
sys_audit_log
  id / occurred_at / actor / actor_roles / action
  target_type / target_id / branch_id / result / trace_id / ip / detail_json
  索引：time / (actor,time) / (action,time) / (target_type,target_id)
  触发器：BEFORE UPDATE / BEFORE DELETE → SIGNAL 45000（只追加）

sys_user
  + last_login_at DATETIME(3) NULL
  + last_login_ip VARCHAR(64) NULL

sys_menu（+7 行：1 目录 + 6 权限点）
  sys:user:read / sys:user:write / sys:role:read / sys:branch:read / sys:audit:read / sys:config:read
  仅授予 ADMIN（6 条 sys_role_menu）
```

**为什么审计要落库**：4.5 要求按"人/角色/时间/类型/目标/结果/TraceId/网点"检索。
日志文件做不到带筛选的分页，也无法证明"未被篡改"。日志继续保留（双写），
数据库这份是可查询的那一份。

**为什么不加 `sys_user_role` 之外的字段**：角色是集合，用关联表表达；给 `sys_user`
加 `role_code` 会让"一人多角色"变成不可能，也会让历史审计无法解释。

---

## 4. 权限与守卫矩阵

| 端点 | 权限码 | 额外守卫 |
|---|---|---|
| `GET /admin/users` | `sys:user:read` | — |
| `POST /admin/users` | `sys:user:write` | 登录名格式/唯一、口令策略、网点存在、角色存在 |
| `PATCH /admin/users/{id}` | `sys:user:write` | 只改姓名/手机/网点（不改用户名/状态/角色） |
| `PUT /admin/users/{id}/status` | `sys:user:write` | 不能停用自己；不能停用最后一个在用管理员 |
| `PUT /admin/users/{id}/roles` | `sys:user:write` | 不能改自己角色；不能摘掉最后一个管理员 |
| `POST /admin/users/{id}/password-reset` | `sys:user:write` | 口令策略；不回显 |
| `GET /admin/roles`、`/admin/permissions` | `sys:role:read` | 只读 |
| `GET /admin/branches`、`/{id}/users` | `sys:branch:read` | 只读 |
| `GET /admin/audit-logs` | `sys:audit:read` | 只读；detail 已脱敏 |
| `GET /admin/system/overview`、`/status` | `sys:config:read` | 敏感值只显示"已配置/未配置" |

**"最后一个管理员"的判定**：`countActiveAdmins()` = 未软删 + status=1 + 持有 ADMIN 角色的
**不同账号数** ≤ 1 时，拒绝停用/降级。这不是"防止误操作"的装饰，而是防止系统变成无人可管。

---

## 5. 测试隔离（P5 遗留 3.2）

**问题**：IT 默认连 `wxxm_test`，全量重建把不属于测试的 22 篇真实文档置为失败，
并让同库检索 `searchableChunks=0`。

**本轮做法**（三层）：
1. **默认值**：`application-test.yml` 的 `WXXM_DB_NAME` 默认改为 `wxxm_it_local`（不再是 `wxxm_test`）；
2. **守卫**：`IsolatedSchemaGuard` 在每个 IT 开跑前打印 `DATABASE()` / `CURRENT_USER()`，
   schema 不在 `wxxm_it_* / wxxm_e2e_* / wxxm_qa_* / wxxm_t113` 内**立即失败**；
   刻意不留"允许共享库"的开关；
3. **断言口径**：知识库用例只对自己的文档下结论；全量重建会波及外部 stale 文档，
   测试**先快照、后还原**（只还原字段，不新增/删除行），并已用 diff 证明外部文档逐行不变。

**不做什么**：不改生产 SQL 去迁就错误的测试环境；不清理、不批量重建现有知识库数据。

---

## 6. 明确没做（下一轮）

| 项 | 原因 | 任务 |
|---|---|---|
| 在线编辑角色授权 | 需要权限版本号 + 强制重登（见 §2.1） | `T-P615` |
| 新建/停用网点 | 网点编码进单号序列；停用牵动在途工单与库存 | `T-P614` |
| 在线改系统配置 | 配置来自启动参数，改了不重启不生效 | `T-P616` |
| 七角色"核心业务动作"全链路 | 本轮验到"权限码 → API 放行/拒绝"层；单据动作已有 P2/P4 用例覆盖 | `T-P613` |
