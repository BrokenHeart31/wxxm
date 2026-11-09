# 归档：ADR-0080（部分被 ADR-0081/0082/0083 取代）

> 归档原因：③「角色授权只读」已被 `ADR-0081`（权限版本 + 强制重认证）取代；
> ①②④⑤（权限码、审计落库、停用秒级失效、IT 隔离）仍是现行口径，正文冻结于此。

## ADR-0080 · 系统管理中心的权限与审计模型
- **Status**: Accepted · **Date**: 2026-11-06 · P6 第一轮（对应 P5 审测 §I.5）
- **Decision**: ①新增 6 个权限码（`sys:user:read|write`、`sys:role:read`、`sys:branch:read`、`sys:audit:read`、`sys:config:read`），V16 只授予 ADMIN；②审计落库 `sys_audit_log`（只追加，UPDATE/DELETE 由触发器拒绝），日志文件双写保留；③**角色授权本轮只读**——在线改授权需先让令牌内权限可失效（权限版本号 + 强制重登），不在本轮硬做；角色分配仍可写，但受"不能改自己角色 / 最后一个管理员不可摘除"守卫；④停用账号用每请求状态校验（缓存 5s）实现秒级失效，不宣称瞬时；⑤IT 一律跑隔离 schema（`wxxm_it_*` 等），`IsolatedSchemaGuard` 拒绝共享库。
- **Consequences**: 管理动作全部可检索、可追溯；`sys_menu` 42→49、`sys_role_menu` 124→130；新增 2 个触发器（总 9 个，DEFINER 仍为 `wxxm_migrator`）；在线改授权、网点增删、在线改配置延后到 `T-P614~T-P616`。
- **正文**: `docs/design/37-system-admin.md`。**排除**: 给 `sys_user` 加 `role_code`（破坏一人多角色）；用日志文件充当审计查询源（无法分页/防篡改）；为"页面完整"先做点了不生效的权限编辑器。
