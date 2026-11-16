# Round-4 · 多账户权限对抗结果（真实后端判定）

> 判定方式：直接在**该账户自己的浏览器会话**里调用接口（`page.fetch` 带本空间 `sessionStorage` 里的令牌），
> 只看 HTTP 状态码与响应体；**不接受"按钮看不到"这种前端层结论**。
> 原始数据：`_logs/r4/permissions.json`、`_logs/r4/permissions-extra.json`；截图 `B0~B3-perm-*.png`。

## 0. 总表

| # | 场景 | 期望 | 实际 | 结果 |
|---:|---|---|---|---|
| ① | 技师读取系统配置（含财务参数） | 403 | **403** | PASS |
| ② | 财务下载诊断证据附件 | 403/404 | **403** | PASS |
| ③ | 仓管修改系统配置 | 403 | **403** | PASS |
| ④ | BR2 经理读取 MAIN 网点工单 | 记录实际策略 | **200（可读，只读字段；无操作权限 `allowedActions=[]`）** | 记录 |
| ⑤ | 技师直接访问 `/system/users` | 拒绝页 | **跳转 `/403` 且显示无权限** | PASS |
| ⑥ | 无权限页刷新后 | 仍拒绝 | **URL 仍为 `/403`，未渲染配置内容** | PASS |
| ⑦ | 清空会话后访问工单列表 | 跳登录页 | **`/login?redirect=/orders`** | PASS |
| ⑧ | 退出登录后用旧访问令牌 | 401 | **200（仍可用）** | **FAIL（真实缺陷，见 R123）** |
| ⑨ | 同版本并发 PATCH | 一个 200 + 一个 409 | **200 + 409（4106 版本过期）** | PASS |

## 1. 逐项说明

### ① 技师读系统配置 → 403
`GET /api/admin/config` 由 `@PreAuthorize("hasAuthority('sys:config:read')")` 拦住；
TECH 角色权限集只有 `order:read / order:rollback / part:consume / part:read / quote:create / diagnosis:write / repair:write`。

### ② 财务下载诊断附件 → 403
`GET /api/attachments/9970565`（工单 9991262 的故障证据）返回 403。
附件 ACL 按"业务对象可见性 + 上传人/订单参与方"判定，财务不在参与方内 → 拒绝；
即"能看工单金额"不等于"能看拆机照片"。

### ③ 仓管改配置 → 403
`PUT /api/admin/config/assistant.limits.daily_calls` 返回 403（`sys:config:write` 不在 WH 权限集）。

### ④ 跨网点读取 → 200（设计如此，但**写入受限**）
`mgr02`（BR2）读 MAIN 网点工单 9991262 返回 200：客户/设备是**全局主数据**，工单读取按"员工可见全部工单"设计
（`endpoints-order.md §2` 未按网点过滤）。但同一响应里 `allowedActions=[]`——他**不能**对这张单做任何写操作，
且列表页默认按本网点过滤。这是有意的策略，不是越权：
- 读：全局（便于总部/跨店支援查机）；
- 写：受 `OrderAccessGuard` 的网点/角色约束。

> 结论：**"跨网点数据隔离"在本系统是"写隔离"而非"读隔离"**。若产品要求读也隔离，需要新 ADR 改 guard，
> 本轮只记录现状，不擅自改业务口径。

### ⑤ / ⑥ URL 直达与刷新
技师访问 `/system/users` 被路由守卫拦到 `/403`；刷新后仍是 `/403`，页面不含任何配置数据。
（`B0-perm-5-tech-forbidden.png`、`B3-perm-6-forbidden-refresh.png`）

### ⑦ 清空会话
`sessionStorage.clear()` 后访问 `/orders` → 重定向 `/login?redirect=/orders`，没有"残留上一个账户数据"。

### ⑧ 退出登录后旧令牌仍可用 —— **真实缺陷**
`POST /api/auth/logout` 只写审计事件（`auth.logout`），**不吊销访问令牌**：
- 令牌是无状态 JWT，TTL 30 分钟；
- 退出后再用同一 access token 调 `GET /api/orders/9991262` 仍 200。

影响：共用电脑上"退出登录"后 30 分钟内，拿到旧令牌的人仍可读数据。
缓解现状：令牌在 `sessionStorage`（关标签页即失效）、TTL 30 分钟、`auth_version` 已在用户表里（可用于强制失效但未接入）。
建议：登出时 bump `sys_user.auth_version` 或引入 `jti` 黑名单（Redis 不引入的前提下可用 DB 表）。
本轮**未修**（涉及认证链路与全端联调），列为 R123。

### ⑨ 并发修改
工单 9991264（S10）：两个 PATCH 带同一 `expectedVersion` 并发 → 一个 200、一个 **409 + 4106**，
返回体带 `currentVersion`，前端提示"刷新后重试"。

## 2. 未覆盖/无法覆盖

| 项 | 原因 |
|---|---|
| 客户端（客户）权限 | 系统没有客户登录入口，客户不是认证主体（能力边界） |
| 网点级读隔离 | 现状是全局可读；要改需产品决策（见 ④） |
| 越权写工单（跨网点） | 已由 `allowedActions=[]` 间接证明，但未逐个动作打接口；列入后续 |
