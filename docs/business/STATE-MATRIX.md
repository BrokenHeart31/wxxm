# 工单状态转换矩阵（以代码为准）

> 依据：`OrderStatus` / `OrderAction` / `OrderStateMachine` / `OrderActionService` / `OrderCapabilityPlanner` / `V3` DDL。
> 证据级别：`【已核实】`= 本轮读过实现；`【待确认】`= 本轮未逐行验证。**与文档冲突时以代码为准。**

## 1. 八个状态

| 码 | 名称 | 阶段语义 | 是否终态 |
|---:|---|---|---|
| 10 | 已受理 | 收件登记，等人开始检测 | 否 |
| 20 | 诊断中 | 技师检测，尚未出结论 | 否 |
| 30 | 待客户确认 | 诊断已提交，等报价确认 | 否 |
| 40 | 维修中 | 报价已确认，执行维修与配件更换 | 否 |
| 50 | 待质检 | 维修完成，等质检判定 | 否 |
| 60 | 待交付 | 质检通过或 NFF 结案，等客户取机 | 否 |
| 70 | 已交付 | 设备已交付，进入质保期 | **是** |
| 80 | 已取消 | 撤单 / 客户拒修 | **是** |

## 2. 十三条边（唯一权威映射）

| 边 | 动作码 | 迁移 | 语义 | 最小权限 | event_type | 必填原因 |
|---|---|---|---|---|---|---:|---|
| V1 | `START_DIAGNOSIS` | 10→20 | 开始检测 | `diagnosis:write` | 1 | 否 |
| V2 | `SUBMIT_DIAGNOSIS` | 20→30 | 提交诊断与保修结论 | `diagnosis:write` | 1 | 否 |
| V3 | `CONFIRM_QUOTE` | 30→40 | 客户确认报价并开工 | `quote:confirm` | 1 | 否 |
| V4 | `COMPLETE_REPAIR` | 40→50 | 维修完成 | `repair:write` | 1 | 否 |
| V5 | `PASS_QC` | 50→60 | 质检通过 | `qc:inspect` | 1 | 否 |
| V6 | `DELIVER` | 60→70 | 交付签收 | `order:deliver` | 1 | 否 |
| R1 | `QC_RETURN` | 50→40 | 质检不合格退回维修 | `qc:return` | 2 | 是 |
| R2 | `REQUEST_MORE_DIAGNOSIS` | 30→20 | 要求补充诊断 | `diagnosis:write` | 2 | 是 |
| B1~B5 | `ROLLBACK_STEP` | 20→10 / 30→20 / 40→30 / 50→40 / 60→50 | 逐级回退（一码五边） | `order:rollback` | 3 | 是 |
| E1 | `NFF_CLOSE` | 30→60 | 未发现故障结案 | `diagnosis:write` | 4 | 是 |
| E2 | `REFUSE_REPAIR` | 30→80 | 客户拒修 / 不可维修 | `order:cancel` | 4 | 是 |
| E3 | `CANCEL_EARLY` | 10→80 | 撤单 / 重复单 | `order:cancel` | 4 | 是 |
| E4 | `CANCEL_DIAGNOSING` | 20→80 | 诊断阶段撤单 | `order:cancel` | 4 | 是 |

> 合计 13 个动作码 / 17 条状态边（`ROLLBACK_STEP` 一码覆盖 5 条边）。

## 3. 每态可做什么、谁来做、卡在哪

### 10 已受理
- 可执行：V1 开始检测、E3 撤单。
- 角色：技师 / 门店客服。
- 前置：**设备必须有序列号**（缺 SN → `START_DIAGNOSIS` 被阻断）。
- 终态判定：否。

### 20 诊断中
- 可执行：V2 提交诊断、E4 撤单、B1 退回受理。
- 角色：技师。
- 前置：提交诊断要求"存在当前诊断版本"；`warranty_status=0`（待裁决）时阻断。
- 副作用（V2）：写诊断版本、回填 `current_diagnosis_revision_id`、按诊断结论派生 `nff`。

### 30 待客户确认
- 可执行：V3 确认报价、R2 要求补充诊断、E1 NFF 结案、E2 客户拒修、B2 退回检测。
- 角色：客服（确认报价）/ 技师（R2、E1）。
- 前置：V3 要求 `quote_status=2`（已发送给客户）；保修待裁决时阻断；R2 在报价已确认（`quote_status=3`）后阻断；E2 同理。
- 副作用（V3）：冻结报价快照、`quote_status=3`。
- 副作用（E2）：写检测费常量、作废活动报价（`voidReason=3`）、`quote_status=0`。

### 40 维修中
- 可执行：V4 完成维修、B3 退回报价确认。
- 角色：技师。
- 前置：V4 要求没有未结的配件预留（先消耗或退回）。
- 副作用（B3）：作废已确认报价并释放预留；**已消耗过配件时必须二次确认**（`hasConsumedPart`）。

### 50 待质检
- 可执行：V5 质检通过、R1 退回维修、B4 退回维修中。
- 角色：质检。
- 前置：V5 要求最近一轮质检存在且判定通过、无待判定项；R1 要求最近一轮存在不合格项。
- 副作用（B4）：作废当前报告草稿。

### 60 待交付
- 可执行：V6 交付、B5 退回质检。
- 角色：门店客服。
- 前置：V6 要求已上传签收凭证，且**实收 ≥ 应收**。
- 副作用（V6）：写 `delivered_at`、生成质保凭证/报告、工单进入终态。

### 70 已交付（终态）
- 可执行：无。售后走 `after_sales_case` 派生新单（`sourceOrderId` 关联）。
- 是否允许重复执行：否（`TERMINAL_STATE`）。

### 80 已取消（终态）
- 可执行：无。客户再次送修需**新建工单**（`ADR-0090`：终态不占活动名额）。
- 是否允许重复执行：否。

## 4. 横切规则

| 规则 | 实现位置 | 说明 |
|---|---|---|
| 终态不可写 | `OrderActionService` ③（先于权限判定） | 返回 4102，HTTP 400（仅 `/actions` 入口） |
| 乐观并发 | `repair_order.version` + `expectedVersion` | 不符 → 409 + 4106 + `currentVersion` |
| 幂等 | `idempotency_record(scope, idem_key)` | 同键同参回放，同键异参 422 + 4202 |
| 审计 | `order_status_log` 只追加 | 与状态变更同事务 |
| 一机一单 | `OrderService#requireNoActiveOrder` | 409 + 4202 + `ACTIVE_ORDER_EXISTS`（`ADR-0090`） |
| 前端可见性 | `OrderCapabilityPlanner` 下发能力计划 | 前端只渲染，不判断；后端仍二次校验 |

## 5. 本轮发现但未修的异常点

| 编号 | 现象 | 影响 | 处置 |
|---|---|---|---|
| B-1 | 同一设备多张活动工单（历史数据 2 处） | 库存/报价/售后混乱 | 已在建单入口拦截新增；历史数据需人工判定（见 `db/verify/duplicate-active-orders.sql`） |
| B-2 | `device.sn` 区分大小写，`abc` 与 `ABC` 会是两台设备 | 同机两档 | 本轮未改；需单独 ADR（涉及存量数据归一） |
| B-3 | 后端错误文案仍是技术口径（`payload.xxx 必填`） | 极端路径下用户看到字段名 | 正常 UI 路径不触发；改文案牵动 `M-ACT-*` 断言，单独排期 |
