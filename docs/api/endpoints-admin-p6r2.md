# 契约增补 · P6 二轮（`v3.1`）

> 冻结基线：`api-spec.md v3.0`（`80fc3165…`，60 端点）与四个分册不改。本文件是**唯一增量**：
> 新增 10 个端点（60 → **70**）、3 个权限码（41 → **44**）、1 个 401 响应头语义、2 个只读字段。
> 决策：`ADR-0081`（权限版本）、`ADR-0082`（配置中心）。
> 实施：`V17`、`AdminRoleController`、`AdminBranchController`、`AdminConfigController`、`AdminUserController#revokeSessions`。

---

## 0. 通用增量

### 0.1 401 响应头 `X-Auth-Reason`（新增语义，不加端点）

令牌**验签与过期都正常**，但库内授权代次已变（角色授权/角色/网点/口令/停用/强制下线）：

```
HTTP/1.1 401
X-Auth-Reason: AUTH_VERSION_CHANGED
Content-Type: application/json

{"code":401,"msg":"权限已变更，请重新登录","data":null}
```

- 客户端**不得**对该 401 自动续期；必须清会话并回登录页。
- 普通过期/无效令牌**不带**该头（保持既有语义）。
- ADR-0097 / V25：员工下一受保护请求实时校验授权代次与有效会话，已执行请求不回撤；撤销 sid 或旧员工 token 缺 sid/ver 同样需重新登录。

### 0.2 权限码（3 个，仅授予 ADMIN）

| 码 | 用途 |
|---|---|
| `sys:role:write` | 在线改角色授权（高危） |
| `sys:branch:write` | 网点创建/改名/启停 |
| `sys:config:write` | 修改运行期配置 |

`sys_menu` 52 行 / `sys_role_menu` 133 对（V17 后）。

---

## 1. `POST /api/admin/roles/{code}/permissions/preview`

| 项 | 内容 |
|---|---|
| 职责 | 计算"目标权限集 vs 当前权限集"的差异与影响面，**不改库** |
| 权限 | `sys:role:write` |
| 请求 | `{"permCodes":["order:read", ...]}`（可省略：省略 = 只读预览当前集合） |
| 校验 | 角色存在（否则 404）；不能是自己持有的角色（403）；`sys:*` 只能给 ADMIN、ADMIN 必须保留 4 个写权限（400）；未知权限码不在本端点拦截（提交时拦） |
| 响应 | `{roleCode,roleName,currentVersion,current[],next[],added[],removed[],affectedUsers,warnings[]}` |
| 错误 | 404 / 403 / 400 |
| 审计 | 无（只读预览） |
| 测试 | `AdminPermissionVersionIT#shouldRejectEditingOwnRole`、`#shouldRejectSysPermissionForNonAdminRole` |

## 2. `PUT /api/admin/roles/{code}/permissions`

| 项 | 内容 |
|---|---|
| 职责 | **整体替换**角色权限集；同事务 `sys_role.auth_version + 1` |
| 权限 | `sys:role:write` |
| 请求 | `{"permCodes":[...],"expectedVersion":7,"reason":"客服需要代客户确认报价"}` |
| 校验 | `permCodes` 必填（清空传 `[]`）；`reason` 2~200；`expectedVersion` 必填且等于库内值（否则 **409 + 4106**）；五条守卫见 `preview`；未知权限码 → 400 |
| 响应 | `{roleCode,version,added[],removed[],affectedUsers,message}` |
| 副作用 | 持有该角色的账号旧令牌在下次受保护请求失效（401 + `X-Auth-Reason`） |
| 审计 | `sys.role.permissions`（`detail` 含 added/removed/affectedUsers/reason） |
| 测试 | `AdminPermissionVersionIT#shouldInvalidateTokensOfRoleMembers`（含审计断言）、`#shouldRejectStaleExpectedVersion` |

## 3. `POST /api/admin/users/{id}/revoke-sessions`

| 项 | 内容 |
|---|---|
| 职责 | 强制下线：同事务 `sys_user.auth_version + 1` 并撤销该用户全部会话，**不停用、不改角色** |
| 权限 | `sys:user:write` |
| 请求 | `{}` |
| 校验 | 账号存在（404）；不能对自己（400） |
| 响应 | `{"revoked":true}` |
| 审计 | `sys.user.revoke_sessions` |
| 测试 | `AdminPermissionVersionIT#shouldRevokeSessionsWithoutDisabling` |

## 4. `POST /api/admin/branches`

| 项 | 内容 |
|---|---|
| 职责 | 新建网点（发号器 `seq_value=0`，首单序号 1） |
| 权限 | `sys:branch:write` |
| 请求 | `{"code":"BR3","name":"第三维修点"}` |
| 校验 | `code` `^[A-Z][A-Z0-9_]{1,15}$`；**编码唯一（含已停用网点，不可复用）**；`name` 2~32 |
| 响应 | `BranchView`（见 §8） |
| 审计 | `sys.branch.create` |
| 测试 | `AdminBranchLifecycleIT#shouldCreateBranchWithUniqueCode` |

## 5. `PATCH /api/admin/branches/{id}`

| 项 | 内容 |
|---|---|
| 职责 | 改名（编码不可改） |
| 权限 | `sys:branch:write` |
| 请求 | `{"name":"新名称"}` |
| 校验 | 网点存在（404）；`name` 2~32 |
| 响应 | `BranchView` |
| 语义 | 工单只存 `branch_id`，改名**不改写历史归属**；历史单显示当前名称属正常组织改名语义 |
| 审计 | `sys.branch.rename`（before/after） |
| 测试 | `AdminBranchLifecycleIT#shouldNotChangeHistoricalOwnershipOnRename` |

## 6. `PUT /api/admin/branches/{id}/status`

| 项 | 内容 |
|---|---|
| 职责 | 启用/停用网点 |
| 权限 | `sys:branch:write` |
| 请求 | `{"enabled":false,"reason":"网点合并至 MAIN"}` |
| 校验（停用） | `reason` 2~200；未结束工单数 = 0（否则 400，提示数量）；在用员工 = 0（否则 400）；不能停最后一个启用网点（400） |
| 校验（启用） | 无额外前置 |
| 响应 | `BranchView` |
| 审计 | `sys.branch.status`（enabled/reason/pendingOrders/activeStaff） |
| 测试 | `AdminBranchLifecycleIT#shouldGuardDisableByPendingOrdersAndStaff` |

## 7. `GET /api/admin/config`

| 项 | 内容 |
|---|---|
| 职责 | 列出**可在线管理**的运行期配置（当前 5 项） |
| 权限 | `sys:config:read` |
| 响应 | `ConfigView[]`：`{key,group,label,description,valueType,value,defaultValue,enumValues[],minValue,maxValue,version,restartRequired,source,updatedBy,updatedAt,editable}` |
| 说明 | `source` 恒为 `DB`（DB 覆盖 ENV）；**不含任何密钥**，敏感项仍由 `GET /admin/system/status` 只读展示 |
| 测试 | `AdminConfigCenterIT#shouldListManagedConfigs` |

## 8. `GET /api/admin/config/{key}/history`

| 项 | 内容 |
|---|---|
| 职责 | 某配置的变更历史（最近 50 条，只追加） |
| 权限 | `sys:config:read` |
| 响应 | `{id,configKey,action,oldValue,newValue,oldVersion,newVersion,changedBy,changedAt,reason}[]` |
| 错误 | 键不存在/密钥类键名 → 404/400 |
| 测试 | `AdminConfigCenterIT#shouldUpdateAndApplyImmediately` |

## 9. `PUT /api/admin/config/{key}`

| 项 | 内容 |
|---|---|
| 职责 | 修改配置值；版本 +1；立即应用到本实例，其它实例 ≤5s |
| 权限 | `sys:config:write` |
| 请求 | `{"value":"true","expectedVersion":3,"reason":"启用云端预算"}` |
| 校验 | 键必须存在（404）；密钥类键名 → 400；`restartRequired=1` → 400；按 `valueType` 校验（BOOL/INT 范围/ENUM 闭集）；`reason` 2~200；版本不符 → **409 + 4106** |
| 响应 | 更新后的 `ConfigView` |
| 审计 | `sys.config.update`（before/after/version/reason） |
| 测试 | `AdminConfigCenterIT#shouldUpdateAndApplyImmediately`、`#shouldValidateValueByType`、`#shouldRejectSecretKeys`、`#shouldRejectStaleVersion` |

## 10. `POST /api/admin/config/{key}/rollback`

| 项 | 内容 |
|---|---|
| 职责 | 回滚到某个历史版本的值（版本继续递增，不删除历史） |
| 权限 | `sys:config:write` |
| 请求 | `{"targetVersion":2,"reason":"回滚到调整前"}` |
| 校验 | 目标版本必须能在历史中定位（`new_version` 或首次变更的 `old_version`），否则 404；值仍按类型校验 |
| 响应 | 更新后的 `ConfigView` |
| 审计 | `sys.config.rollback` |
| 测试 | `AdminConfigCenterIT#shouldUpdateAndApplyImmediately`（回滚段） |

---

## 11. 只读字段增补（不新增端点）

`GET /api/admin/branches` 的 `BranchView` 增加两个字段（只增不改）：

| 字段 | 语义 |
|---|---|
| `pendingOrders` | 未结束工单数（`status NOT IN (70,80)`）；停用前置 |
| `totalOrders` | 历史工单总数（停用不阻断，页面如实展示） |

## 12. 端点计数与权限矩阵变更

| 项 | 之前 | 现在 |
|---|---|---|
| 契约端点 | 60 | **70**（+10） |
| 权限码 | 41 | **44**（+3） |
| `sys_menu` | 49 | **52** |
| `sys_role_menu` | 130 | **133** |

角色矩阵变化：**只有 ADMIN 增加 3 个 `sys:*:write`**；其余 6 个角色授权不变（V17 断言 `admin_write_grants=3`，未触碰其它角色）。

## 13. 未纳入本增补的偏差

- `POST /api/orders/{id}/diagnoses` 的 `adoptionId`、`POST /api/assistant/**` 等 P5 字段沿用 `endpoints-assistant.md`，本文件不重复。
- 设备结构图为**前端静态资源 + 代码配置**，不产生端点、不建表（`ADR-0083`）。
