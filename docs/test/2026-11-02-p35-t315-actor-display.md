# T-P315 实测：审计主体可读展示（当前姓名）

> 日期：2026-11-02 · 分支 `feat/p3-frontend-experience` · 基线 `1a742a8`
> 决策依据：`ADR-0065` · 分析：`docs/design/26-audit-identity.md`

---

## 1. 目标与约束

| 项 | 要求 | 本轮做法 |
|---|---|---|
| JWT | **不增加** `username` | 未动 `JwtService` |
| 历史审计主体 | **不改写** | `order_status_log.operator` 原值原样返回 |
| 数据库列 | **不新增**不必要列 | 零 DDL |
| 稳定身份 | 仍是 `ptype:id` | 主体字段语义不变 |
| 姓名 | 仅在**读取时**关联当前员工资料 | `StaffDirectory` 只读查询 `sys_user` |
| 语义 | 当前姓名**不得**伪装成操作时快照 | 契约与 UI 均标注"当前名称" |

## 2. 实现

### 2.1 后端

| 文件 | 变更 |
|---|---|
| `service/staff/StaffDirectory.java`（新增） | 批量解析显示名：`resolveByActors(Collection<String>)` / `byIds(Collection<Long>)`；`parseStaffId` 只认 `^STAFF:(\d+)$` |
| `vo/TimelineItem.java` | 新增只读字段 `operatorName`（String, nullable）、`operatorActive`（Boolean, nullable） |
| `service/order/OrderService.java` | `timeline()` 在映射前**一次性**批量解析整页主体，再逐行组装 |

**关键实现点**：

```java
List<OrderStatusLog> rows = orderStatusLogMapper.findPage(orderId, types, page.offset(), (int) size);
// 一次 IN 查询解析整页的显示名：不做逐行查询，也不改写 operator 原值
Map<Long, StaffDirectory.StaffRef> staff =
        staffDirectory.resolveByActors(rows.stream().map(r -> r.operator).toList());
List<TimelineItem> records = rows.stream().map(r -> toTimelineItem(r, staff)).toList();
```

- **不是 N+1**：一页 100 条也只发 1 条 `SELECT ... WHERE id IN (...)`；
- **不查无意义 SQL**：整页没有 `STAFF:` 主体时直接返回空 Map（`verifyNoInteractions` 已钉住）；
- **不臆造**：查不到就返回 `null`，前端回退到 `员工 #id`。

### 2.2 前端

| 文件 | 变更 |
|---|---|
| `api/types.ts` | `TimelineItem` 增 `operatorName?` / `operatorActive?`（可选，兼容旧响应） |
| `utils/format.ts` | `actorLabel(raw, name?, active?)`：有姓名→`姓名 (#id)`；停用→`姓名 (#id，已停用)`；无姓名→`员工 #id`；`system`→`系统` |
| `components/domain/TimelineList.vue` | 传入姓名；`title` 提示"当前名称（读取时关联，非操作时快照）"；`data-testid="actor"` |

### 2.3 契约

`docs/api/endpoints-order.md §4 ⑩` 增两个只读字段，并明确：

> `operator` 是落库原值（`ptype:id`），**永不替换**；`operatorName` 是**当前**显示名，`operatorActive` 表示当前是否启用。二者仅用于展示，**不是操作时快照**，客户端**不得**回写或用其替换 `operator`。

哈希：`endpoints-order` `d8bc2eef…` → **`91a72849…`**（仍 362 行，仅该行内容变更）。

## 3. 边界处理

| 场景 | 行为 | 证据 |
|---|---|---|
| 正常员工 | `演示管理员 (#1)` | 真实 HTTP（见 §4.1） |
| 员工改名 | 显示**当前**姓名（`sys_user.real_name` 变了就跟着变） | 单测 `shouldIssueExactlyOneQueryPerBatch` + 语义保证；本轮未改库造改名 |
| 员工不存在 | 回退 `员工 #99` | 单测 |
| 员工已停用（`status=0` 或软删） | `姓名 (#id，已停用)` | 单测；库内当前 5 人均启用，未造停用数据 |
| 客户主体 | `客户 #12`，**不查库、不误判为员工** | 单测 |
| 系统任务 | `system` → `系统` | 单测 |
| 未知/历史裸 username | **原样返回**（如 `tech01`） | 真实 HTTP（见 §4.2） |
| 空值 | `—` | 单测 |

## 4. 真实环境验证【已核实】

### 4.1 正常员工（工单 9990049）

```json
{"operator":"STAFF:1","operatorName":"演示管理员","operatorActive":true,"action":"ORDER_CREATE"}
{"operator":"STAFF:1","operatorName":"演示管理员","operatorActive":true,"action":"START_DIAGNOSIS"}
{"operator":"STAFF:1","operatorName":"演示管理员","operatorActive":true,"action":"WARRANTY_DECISION"}
```

`operator` 原值未被替换 ✅；`operatorName` 来自 `sys_user.real_name` ✅。

### 4.2 历史裸 username（工单 8200002）

```json
{"operator":"tech01","operatorName":null,"operatorActive":null}
```

→ 前端 `actorLabel("tech01", null, null)` 原样返回 `tech01`。**不臆造姓名**（无法可靠地把裸 username 映射到 `sys_user.id`，强行映射会在重名/改名时产生错误归属）。

### 4.3 数据现场

`sys_user` 5 人（admin/manager/cs01/tech01/qc01），`real_name` 均有值。
`order_status_log` 主体分布：`STAFF:1` 2414 / `STAFF:4` 278 / `STAFF:2` 169 / **裸 username 42 条**（`tech01` 20、`cs01` 19、`qc01` 2、`manager` 1）。

> **这是本轮发现的历史不一致**（登记为 `R62`）：早期写入用 username，后期改为 `ptype:id`。两套格式并存，前端两种都能显示，但"裸 username"无法关联到员工资料。**不回填**（回填等于改写历史审计事实）。

## 5. 测试

| 层 | 用例 | 结果 |
|---|---|---|
| 后端单测 `StaffDirectoryTest` | 4 条：只认 `STAFF:{id}`、无员工主体不查库、空集合不发 SQL、**一批只发一条 SQL** | ✅ 4/4 |
| 前端单测 `format.spec.ts` | 7 条 `actorLabel`：姓名映射、改名、停用、回退、客户/系统、未知、形近非法形态 | ✅ 7/7 |
| 后端全量单测 | — | ✅ **144/144**（原 140 + 4） |
| 后端集成 | `-Pit` | ✅ **238/238** |
| 浏览器 E2E | `A11Y_STRICT=1` | 见 §6 |
| 前端类型检查 | `vue-tsc --noEmit` | ✅ 0 错 |

## 6. E2E 与回归

见 `docs/test/e2e/t315-e2e.json`（本轮复跑）。**本次改动未涉及状态机、权限码、数据范围**：
- 未新增端点、未新增权限；
- `DataScope` 与 `OrderAccessGuard` 未动；
- 时间线仍走原 `accessGuard.requireRead`。

### 6.1 附带修复：已取消工单的步进条对比度（**真实缺陷，非本轮引入**）

**怎么发现的**：全量 E2E 第 2 次复跑时，`a11y.spec「附件分区」`报 `color-contrast (serious)`：

```
.step--upcoming:nth-child(1) > .step__label
fg #b7bfc1 / bg #ffffff / 1.86:1（要求 4.5:1） / 10px 常规字重
```

**根因**：`OrderStatusStepper.vue` 里

```css
.stepper--cancelled .step:not(.step--cancelled) { opacity: 0.45; }
```

工单**已取消**时，整块（含 10px 标签文字）被淡化，把 `--color-text-tertiary`（`#5f7075`，白底 4.81:1 达标）压成约 `#b7bfc1`（1.86:1）。

**为什么以前没暴露**：该用例故意"不依赖固定单号"，取列表第一单；只有第一单恰好是**已取消**时才触发。之前 73/73 是数据状态运气好，**不是没有缺陷**。

**修复**：只淡化圆形标记，文字不再一起淡化——

```css
.stepper--cancelled .step:not(.step--cancelled) .step__marker { opacity: 0.45; }
```

**验证**：`a11y.spec.ts` 单跑 **12/12 通过**（含该用例）；修复后全量重跑结果见 §7。

> 这条记入 `R63`：**无障碍扫描的结果依赖所选样本状态**，"某次全绿"不等于"所有状态都合规"。

### 6.2 另一个 flaky（非本轮引入）

`write-aftersales.spec.ts「同单同类型重复创建被拒绝」`在全量跑时偶发 `getByRole('tab', {name:'售后'})` 超时；**单独重跑 4/4 通过**。已核对：tab 列表是静态渲染（`OrderDetailView.vue:75-79`，无条件 `v-if`），本次改动也不触及该组件 → 判定为串行执行下的时序/数据累积 flaky，**不是功能缺陷**，登记为 `R64`。

### 6.3 最终回归结果

| 门禁 | 结果 | 产物 |
|---|---|---|
| 后端单测 | ✅ **144/144**（原 140 + `StaffDirectoryTest` 4） | — |
| 后端集成 | ✅ **238/238** | — |
| 浏览器 E2E | ✅ **73/73**（0 failed / 0 flaky / 0 skipped），含对比度修复后重跑 | `docs/test/e2e/t315-e2e.json` |
| axe 严格模式 | ✅ 0 violations（12 用例，含已取消工单样本） | 同上 |
| 前端单测 | ✅ 42（35 + 新增 7） | — |
| 前端类型检查 | ✅ 0 错 | — |

## 7. 已知边界与后续

| 项 | 说明 |
|---|---|
| ~~附件面板 / NFF 弹窗~~ | **2026-11-02 已补齐**：`AttachmentVO` 增 `uploadedByName/uploadedByActive`（`listForOrder` 批量解析）、`OrderDetailVO.ApprovalView` 增 `approverName/approverActive`；真实响应验证 `STAFF:4→演示技师`、`STAFF:2→演示经理`；E2E 73/73 |
| 裸 username 历史值 | 原样显示，不回填（`R62`） |
| "操作时姓名快照" | 未做，需加列（`ADR-0065` 明确：另立任务） |
| 员工停用后的令牌 | 仍有效直到过期（`/auth/me` 未校验 `status`）—— 属 `T-P315` 邻域，未在本轮处理 |
