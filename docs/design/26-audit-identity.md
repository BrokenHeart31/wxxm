# 审计身份模型分析（R42）

> 日期：2026-11-02 · 结论：`ADR-0065` · 本轮**只做调查与决策，不改代码/DDL**

---

## 1. 先纠正一个流传了三轮的描述

`R42` 一直被写成「JWT 未包含 `username`，导致审计主体落成 `STAFF:{id}`」。读代码后需要拆成两句：

| 说法 | 是否成立 |
|---|---|
| "JWT 未包含 username" | **成立**。`JwtService.issue()` 的 claims 只有 `sub/ptype/roles/perms/branchId/jti/typ/exp`（`JwtService.java:26,80-86`） |
| "代码不会用 username" | **不成立**。`AuditActor.current()` **有 username 优先分支**：`principal.username()` 非空就用它，否则才回落 `ptype:id`（`AuditActor.java:26-29`） |
| "所以补一个 claim 就修好了" | **不建议**。见 §3 方案 A |

即：**不是"忘了实现"，而是"设计上没把 username 放进令牌"**；`AuthPrincipal` 里那个 `username` 字段在当前链路里恒为 `null`。

## 2. 真实结构（实测）

| 组件 | 事实 |
|---|---|
| `AuthPrincipal` | record，含 `ptype/id/username/realName/branchId/roles/perms/jti`；`username`/`realName` 注释写"仅 STAFF 有" |
| `JwtService` | 签发只带 `sub`（= id）与 ptype/roles/perms/branchId/jti/typ/exp；解析时 `username` 位传 `null` |
| `AuditActor` | 优先级：已认证主体 → MDC actor（CLI/后台任务）→ `system`；**不读请求体里的 operator** |
| `sys_user` | `username VARCHAR(64) NOT NULL`、`real_name`、`branch_id`、`status`、`deleted_at` 软删 + `active_flag` 生成列 |
| 用户管理 API | **不存在**（controller 层无 `sys_user` 端点）→ 改名只能由 DBA 改库 |
| `created_by/updated_by` 列注释 | 写的是"username（应用层填）"，**实际落 `STAFF:{id}`** —— 注释与事实不符 |
| 主体类型 | `STAFF` / `CUSTOMER` 两类；另有 MDC 的 `system` 与 CLI 标注 |

**病根不是缺字段，是"注释承诺了 username、实现给了 id"，两者不一致且没人纠正。**

## 3. 方案评估

| 方案 | 做法 | 优点 | 致命问题 |
|---|---|---|---|
| **A** | 令牌加 `username`，`AuditActor` 自动改用它 | 一行改动即"看起来修好" | 把**可变标识写进不可变历史**。改名后旧记录仍显示旧名、新记录显示新名，同一人出现两个主体；若 username 被复用（离职→新人同名），历史归属直接错乱 |
| **B** | 审计只存 username | 可读性好 | 无法反查；改名/复用同上；且与现有 `STAFF:{id}` 历史不兼容 |
| **C** | 主体存 `ptype:id`，**另加快照列**存"操作时姓名" | 稳定 ID + 可追溯当时名称 | 需要 DDL（`actor_name_snapshot`）+ 历史回填策略；当前**没有改名 API**，风险尚未发生 |
| **D** | 现状（`ptype:id`）+ 读取时关联姓名 | 零 DDL、历史永真、可随时增强 | UI 只能显示"当前姓名"，无法还原"当时姓名"（在无改名场景下等价） |

**选择：D。** 理由：
1. `id` 是唯一不可变量，任何"可变字段进历史"的方案都会在改名/复用时产生错误归属；
2. 当前无改名 API、无账号复用路径，**快照的收益尚未出现**，提前加列是"为想象中的问题付真实成本"；
3. 方案 D 可无痛升级到 C —— 将来真需要快照时，加列即可，历史 `ptype:id` 仍可解析。

## 4. 决策要点（`ADR-0065`）

1. 审计主体**统一 `ptype:id`**（`STAFF:3` / `CUSTOMER:12` / `system`），现状即正确，**不改写入**。
2. **不把 username 放进 JWT 当身份**。JWT 是授权载体，不是身份档案；塞可变字段还会引入"改名后旧令牌仍带旧名"的一致性问题。
3. 显示名**只在读取时关联** `sys_user`；UI 必须能区分"当前名称"与"操作时名称"。
4. 需要快照时**另立任务加列**，不与本次混做。
5. `db/migrations` 属 P2 冻结面，**本轮不改 DDL**；列注释与事实不符的问题记入本文件，待后续迁移统一修正。

## 5. 兼容性分析

| 影响面 | 结论 |
|---|---|
| 历史数据 | 592 单 / 238 附件 / 全部 `order_status_log` 的 `created_by/uploaded_by/operator` 均为 `STAFF:{id}`，**不改写、不回填** |
| 查询 | 任何 `LIKE 'STAFF:%'` 的判断保持有效（当前无此类业务判断，仅为展示） |
| 契约 | 不变（`ApiSpec` 未定义 actor 格式） |
| 前端 | `actorLabel` 已把 `STAFF:3` 渲染为"员工 #3"，与本决策一致；后续"显示姓名"属展示层增强，不影响契约 |
| 令牌 | **不新增 claim**，旧令牌继续有效 |
| 客户主体 | `CUSTOMER:{id}` 同样稳定；客户改名（`customer.name`）不影响归属 |

## 6. 边界情形

| 情形 | 当前行为 | 应然行为（本轮不实现） |
|---|---|---|
| 员工改名 | 无 API，不会发生 | 历史仍显示 `id`，UI 显示"当前姓名"；若有快照则显示"当时姓名" |
| 员工停用（`status=0`） | 令牌仍有效直到过期 | 应缩短令牌寿命或在 `/auth/me` 校验状态 |
| 员工软删 | 关联查不到姓名 | UI 显示"已停用员工 #id"，**不得留空** |
| 跨网点账号 | `branchId` 在 claims，数据范围由 `DataScope` 控制 | 不变 |
| 客户操作 | `CUSTOMER:{id}` | 不变 |
| 后台任务 | MDC `actor` → `system` | 建议明确 `system:{taskName}` 以便区分 |
| 令牌过期/主体状态变化 | `/auth/me` 实时查库（`ADR-0048`） | 不变 |

## 7. 后续实施路径（不在本轮）

| 步骤 | 内容 | 前置 |
|---|---|---|
| 1 | VO/前端把 `actorLabel` 从"员工 #N"升级为"姓名（#N）"，姓名查 `sys_user`，**标注"当前名称"** | 无 |
| 2 | 若引入用户改名 API → 必须同时加快照列 `actor_name_snapshot`（新迁移） | 改名需求成立 |
| 3 | 停用员工时使令牌失效（`/auth/me` 校验 `status`） | 无 |
| 4 | 修正 `V1` 的列注释（"username" → "ptype:id"） | 允许动迁移时 |

## 8. 明确禁止

- **不得**把历史 `STAFF:{id}` 批量改写成当前用户名——那会把"当时是谁"篡改成"现在叫什么"。
- **不得**只把 `STAFF:2` 替换成 username 就宣布 `R42` 解决。
- **不得**在没有 ADR 的情况下改令牌 claims 口径。
