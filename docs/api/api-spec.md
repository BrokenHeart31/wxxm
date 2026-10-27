# API 契约草案（T-P101 定稿 · T-P102 修订）

- **版本**：2026-10-27 · `T-P101` 定稿；同日 `T-P102` **修订**（修订点全部标注 `⟦T-P102⟧`，逐处依据见 `docs/design/08-db-consistency-review.md` §12.2）
- **上游依据**：`docs/design/07-domain-arch.md`（状态机/不变量/表）；`docs/design/09-db-schema.md`（列级权威）；`AGENTS.md §6.2`（响应与错误约定）
- **性质**：**契约草案，未实现**。本轮不写 Controller/Service/Mapper，不建表。
- **命名**：`/api/assistant/**`、`/api/knowledge/**`、`/api/model/**` 为已批准的路径前缀（`AGENTS.md §14`）；本轮仅定义，不发布。

---

## 1. 通用约定

| 项 | 约定 |
|---|---|
| 基础路径 | `/api`（`server.servlet.context-path=/api`，与 `ADR-0018` 一致） |
| 协议 | HTTPS（生产）；本地 `http://127.0.0.1:8081` |
| 认证 | `Authorization: Bearer <accessToken>`；刷新走 `/api/auth/refresh`（`T-P103` 细化） |
| 响应体 | `{ "code": 0, "msg": "success", "data": {...} }`；`code=0` 成功 |
| **失败语义** | **认证/授权返回真实 HTTP 401/403**；**业务失败返回 HTTP 200 + `code≠0`**（沿用上游，前端拦截器只需判 `code`）；未捕获异常 500 且不返回堆栈 |
| 分页 | 请求 `current`（从 1 开始）/`size`（默认 20，上限 100）；响应 `{records,total,current,size,pages}` |
| 时间 | ISO-8601 带时区（`2026-10-27T10:30:00+08:00`）；服务端统一 `Asia/Shanghai` |
| 金额 | 字符串传输（`"1280.00"`），避免 JSON number 精度问题；服务端 `BigDecimal` |
| 并发 | 所有**写动作**必须带 `expectedVersion`（订单 `version`）；不匹配 → `4106` |
| 幂等 | 所有 `POST` 动作必须带 `Idempotency-Key`（UUID）。⟦T-P102⟧ 实现载体为 **`idempotency_record(scope, idem_key)` 唯一**（`09 §3.24`）：同键**同** `request_hash` → 回放首次响应（HTTP 200）；同键**不同** `request_hash` → `4202`；同键且首次仍在处理中 → `4202`「处理中，请稍后重试」。幂等记录与业务写入**同一本地事务** |
| 审计 | 所有写接口记录操作人、时间、IP、`requestId`；状态类动作写 `order_status_log` |
| 脱敏 | 客户手机号默认 `138****0000`；`CUSTOMER` 角色仅见本人数据 |

**不接受的入参**（防绕过）：

| 禁止字段 | 原因 | 结果 |
|---|---|---|
| `targetStatus` / `status` | 绕过状态机 | `400 ACTION_REQUIRED` |
| `role` / `permissions` | 客户端伪造权限 | `400`（忽略并记安全日志） |
| `branchId`（客户侧） | 越权跨网点 | `403` |
| `amount*`（确认报价时） | 篡改金额 | `400 AMOUNT_NOT_ACCEPTED` |
| `operator` | 伪造操作人 | `400`（以 token 为准） |

---

## 2. 错误语义

### 2.1 HTTP 层

| HTTP | 场景 |
|---:|---|
| 200 | 成功，或业务失败（`code≠0`） |
| 400 | 参数/格式错误（含 `targetStatus`） |
| 401 | 未认证/令牌失效 |
| 403 | 已认证但无权限（含数据范围越权） |
| 404 | 资源不存在（返回 JSON，不返回 HTML） |
| 500 | 未捕获异常 |

### 2.2 业务码（`code`）

| code | 含义 | 典型场景 |
|---:|---|---|
| 4101 | 非法状态迁移 | 当前状态无该动作 |
| 4102 | 终态不可操作 | 对 S70/S80 执行动作 |
| 4103 | 业务前置不满足 | 未确认报价就开工、质检项缺失 |
| 4104 | NFF 前置不满足 | 证据不足/已耗件/`qc_required=true` |
| 4105 | 报价失效或不可确认 | 版本 `VOID`、`hash` 不一致 |
| 4106 | 并发版本冲突 | `expectedVersion` 过期 |
| 4107 | 需要审批 | 折扣超阈值、NFF 无审批、退款无审批 |
| 4108 | 需要二次确认 | ⟦T-P102⟧ **仅一处**：已消耗配件的回退（`B3`，40→30）。原"敏感回退（B6）"随 `B6` 删除而取消 |
| 4201 | 库存不足 | 预留/消耗条件更新失败 |
| 4202 | 重复操作 | `biz_key` 冲突；⟦T-P102⟧ **幂等键重用但请求体不同**（`request_hash` 不一致）；**幂等键首次请求仍在处理中** |
| 4301 | 模型服务不可用 | 助手接口；**不影响主流程** |
| 4302 | 模型超时 | 同上 |
| 4401 | 退款金额超限 | 超过实收 |
| 4402 | 售后事件状态不允许 | 已关闭再改 |

> 业务码按域分段：`41xx` 工单/状态、`42xx` 库存、`43xx` 模型、`44xx` 售后。**不新增只为凑数的码**。

---

## 3. 接口总览

| # | 方法 | 路径 | 用途 | 权限 | 状态前置 |
|---:|---|---|---|---|---|
| 1 | POST | `/api/orders` | 创建报修单（S10） | `order:create` | — |
| 2 | GET | `/api/orders` | 分页查询 | `order:read` | — |
| 3 | GET | `/api/orders/{id}` | 详情 | `order:read` | — |
| 4 | PATCH | `/api/orders/{id}` | 改基础信息 | `order:update` | S10/S20 |
| 5 | POST | `/api/orders/{id}/actions` | **状态动作统一入口** | 见 §4 | 见 §4 |
| 6 | GET | `/api/orders/{id}/timeline` | 状态流水 | `order:read` | — |
| 7 | POST | `/api/orders/{id}/diagnoses` | 新增诊断版本 | `diagnosis:write` | S20/S30（S40 仅非实质） |
| 8 | GET | `/api/orders/{id}/diagnoses` | 诊断版本列表 | `order:read` | — |
| 9 | POST | `/api/orders/{id}/warranty-evaluations` | 计算保修资格（不改结论） | `order:read` | S20~S30 |
| 10 | POST | `/api/orders/{id}/warranty-decisions` | 人工裁决/特批 | `order:waiver` | S20~S30 |
| 11 | POST | `/api/orders/{id}/quotes` | 新建报价版本 | `quote:create` | S30 |
| 12 | GET | `/api/orders/{id}/quotes` | 报价版本列表 | `order:read` | — |
| 13 | POST | `/api/orders/{id}/quotes/{vid}/send` | 发送报价 | `quote:send` | S30 |
| 14 | POST | `/api/orders/{id}/quotes/{vid}/reject` | 客户拒绝 | `quote:confirm` | S30 |
| 15 | POST | `/api/orders/{id}/parts/reservations` | 预留配件 | `part:issue` | S30/S40 |
| 16 | POST | `/api/orders/{id}/parts/consumptions` | 消耗配件 | `part:consume` | S40 |
| 17 | POST | `/api/orders/{id}/parts/returns` | 退回未用件 | `part:return` | S40/S50 |
| 18 | GET | `/api/parts` | 配件主数据 | `part:read` | — |
| 19 | GET | `/api/parts/{id}/stock` | 库存余额 | `part:read` | — |
| 20 | POST | `/api/orders/{id}/qc` | 提交质检轮次 | `qc:inspect` | S50 |
| 21 | POST | `/api/orders/{id}/reports` | 生成报告草稿 | `report:generate` | S60/S70 |
| 22 | POST | `/api/orders/{id}/reports/{vid}/issue` | 签发报告 | `report:issue` | S60/S70 |
| 23 | GET | `/api/reports/{id}` | 报告元数据+快照 | `report:read` | — |
| 24 | GET | `/api/reports/{id}/content` | 下载/渲染 | `report:read` | — |
| 25 | POST | `/api/after-sales-cases` | 发起售后事件 | `after_sales:create` | 原单 S70/S80 |
| 26 | POST | `/api/after-sales-cases/{id}/actions` | 事件流转 | `after_sales:handle` | 见 §9 |
| 27 | GET | `/api/after-sales-cases` | 事件列表 | `after_sales:read` | — |

---

## 4. 状态动作统一入口（核心契约）

```
POST /api/orders/{orderId}/actions
Authorization: Bearer <token>
Idempotency-Key: 8f3c...
Content-Type: application/json
```
```json
{
  "action": "CONFIRM_QUOTE",
  "expectedVersion": 7,
  "reason": null,
  "payload": { "quoteVersionId": 1024, "snapshotHash": "9f2c..." }
}
```
```json
{ "code": 0, "msg": "success",
  "data": { "orderId": 1001, "status": 40, "statusLabel": "维修中",
            "version": 8, "allowedActions": ["COMPLETE_REPAIR","ROLLBACK_STEP"] } }
```

**返回 `allowedActions` 只是 UI 提示；服务端仍以动作码 + 状态 + 权限三重校验。**

### 4.1 action 清单与 payload

| action | 边 | payload | 权限 | 前置（服务端校验） | 失败码 |
|---|---|---|---|---|---|
| `START_DIAGNOSIS` | V1 | 无 | `diagnosis:write` | 序列号非空、非重复单 | 4101/4103 |
| `SUBMIT_DIAGNOSIS` | V2 | `diagnosisRevisionId` | `diagnosis:write` | 版本属于本单；保修已判；报价已就绪或无需 | 4103 |
| `CONFIRM_QUOTE` | V3 | `quoteVersionId`,`snapshotHash` | `quote:confirm` | 报价 `SENT`；hash 一致；保修非 `PENDING`；审批齐备 | 4103/4105/4107 |
| `COMPLETE_REPAIR` | V4 | `repairNote` | `repair:write` | 质检项已生成；无未结算预留 | 4103 |
| `PASS_QC` | V5 | `qcCheckId` | `qc:inspect` | 全项有结论且无 `FAIL` | 4103 |
| `DELIVER` | V6 | `receiverName`,`receiverPhone`,`signatureAttachmentId`,`paidAmount` | `order:deliver` | 费用结清；签收完整 | 4103 |
| `QC_RETURN` | R1 | `qcCheckId`,`reason` | `qc:return` | ≥1 项 `FAIL`；原因必填 | 4103 |
| `REQUEST_MORE_DIAGNOSIS` | R2 | `reason` | `diagnosis:write` | 报价未确认 | 4103 |
| `ROLLBACK_STEP` | **B1~B5** ⟦T-P102：原 B1~B6⟧ | `reason`,`secondApprover`（**B3 且已消耗配件时**必填） | `order:rollback` | 目标为上一状态；B3 已耗件需二次确认 | 4101/4102/4108 |
| `NFF_CLOSE` | E1 | `diagnosisRevisionId`,`approvalId` | `order:exception_close` | 六条（`07 §3.4`） | 4104/4105/4107 |
| `REFUSE_REPAIR` | E2 | `reason`,`inspectionFee` | `order:cancel` | 结算确认 | 4103 |
| `CANCEL_EARLY` / `CANCEL_DIAGNOSING` | E3/E4 | `reason` | `order:cancel` | 原因；有预留须先释放 | 4101/4201 |

### 4.2 错误示例

```json
{ "code": 4101, "msg": "当前状态「维修中」不允许执行「质检通过」",
  "data": { "currentStatus": 40, "action": "PASS_QC", "allowedActions": ["COMPLETE_REPAIR","ROLLBACK_STEP"] } }
```

### 4.3 幂等与并发 ⟦T-P102 重写⟧

- **载体**：`idempotency_record(scope, idem_key)` 唯一。`scope` 取值见 `09 §3.24`（如 `order:action`、`order:create`、`quote:create`）。
- 同 `Idempotency-Key` + **同** `request_hash`：返回首次响应（含首次 `version`），**不重复写流水**。
- 同 `Idempotency-Key` + **不同** `request_hash`：`4202`「幂等键已用于不同请求」，**不执行业务**。
- 同 `Idempotency-Key` 且首次请求仍在 `PROCESSING`：`4202`「处理中，请稍后重试」。
- **事务边界**：幂等记录与业务写入**同一本地事务**（事务开头插 `PROCESSING`，成功则更新为 `SUCCEEDED` + 落 `response_code`/`response_body`）；业务异常整事务回滚，记录消失，客户端可安全重试。
- `expectedVersion` 与库中不一致：`4106`，`data.currentVersion` 供前端刷新。
- 幂等键与版本同时冲突：**先判幂等**（同键同体直接回放），避免重试被误报冲突。
- **`order_status_log` 不再承担幂等职责**（原 `UNIQUE(order_id, request_id)` 已删除，因为它与"一次动作写多条字段 diff"冲突）；`requestId` 降级为审计字段。

---

## 5. 报修单与设备

### 5.1 `POST /api/orders`

| 项 | 内容 |
|---|---|
| 权限 | `order:create`（客服） |
| 请求 | `{customer:{name,phone,type}, device:{brand,model,sn,purchaseDate,purchaseChannel,warrantyMonths}, faultDesc, attachmentIds[], sourceOrderId?, sourceCaseId?}` ⟦T-P102：补两个来源字段⟧ |
| `sourceOrderId` 语义 | **派生新单**（不是状态流转）。前置：原单 `status=80`、`customer_id` 相同、原单 `created_at` 距今 ≤24h、原单未被派生过（`related_order_id` 反查唯一）。权限仍是 `order:create`（原 `order:reopen` 取消，`ADR-0037`）。**不改原单任何状态** |
| `sourceCaseId` 语义 | 由 `after_sales_case`（`type=1 REWORK`）的 `CLOSE` 派生。前置：事件 `status=4 已关闭`、事件属于本 `order` 的客户 |
| 校验 | 手机号格式；`sn` 1~64；`faultDesc` ≤1000；附件 ≤9 张、单张 ≤10MB、仅 jpg/png/webp |
| 逻辑 | 设备按 `sn` 查重：存在则复用并校验归属；不存在则新建。工单落 S10；`order_no` 由 `branch` 日序列生成（`09 §3.1`） |
| 返回 | `{orderId,orderNo,status:10,version:0}` |
| 失败 | 400 参数；`4202` 同客户 24h 内重复单（可 `force=true` 覆盖并留痕）；`sourceOrderId` 不满足前置 → `4103` |
| 幂等 | 支持（`Idempotency-Key`，`scope=order:create`）。**建单是"没有 `order_id` 时最需要幂等的接口"**，此前无载体，`ADR-0040` 补齐 |
| 审计 | 建单流水（`event_type=1`，`from_status=NULL`，`to_status=10`） |
| 测试 | 新客户新设备 / 老客户新设备 / 同 `sn` 复用 / 重复单拦截 / 附件超限 / **同幂等键两次 → 只建 1 单** / 同键异体 → `4202` |

### 5.2 `GET /api/orders/{id}` 与列表

- 详情返回：工单、客户（脱敏）、设备、当前诊断、当前报价、质检轮次、报告列表、`allowedActions`、`blockedReason`。
- 列表过滤：`status`、`branchId`（仅主管）、`customerId`、`deviceSn`、`createdFrom/To`；排序默认 `created_at DESC`。
- **数据范围**：`TECH`/`CS` 仅本网点；`CUSTOMER` 仅本人（`order:read:self`），返回字段裁剪（无成本、无内部备注、无技师手机号）。

### 5.3 `PATCH /api/orders/{id}`

| 项 | 内容 |
|---|---|
| 权限 | `order:update` |
| 可改字段 | S10：`faultDesc`、`attachmentIds`、设备基础信息；S20：仅 `faultDesc`、附件；**S30 起不可改** |
| 禁止 | 状态、金额、诊断、报价、`branchId` |
| 审计 | ⟦T-P102⟧ 字段级 diff 写 `order_status_log`（`event_type=6 字段变更`，`action=FIELD_UPDATE`，`field_diff` JSON）。**一次改 N 个字段写 N 行** —— 这正是原 `UNIQUE(order_id, request_id)` 必须删除的原因 |
| 测试 | S10 改设备成功；S30 改故障描述 → `4103`；改金额 → 400；**一次改 3 个字段 → 3 行流水且不报 `1062`** |

---

## 6. 诊断与保修

### 6.1 `POST /api/orders/{id}/diagnoses`

| 项 | 内容 |
|---|---|
| 权限 | `diagnosis:write` |
| 请求 | `{faultType,result,symptom,rootCause,suggestedAction,partsPlan[],qcRequired,attachmentIds[],changeSummary?}` ⟦T-P102：补 `changeSummary`⟧ |
| `result` | `REPAIRABLE` / `NFF` / `UNREPAIRABLE` |
| 校验 | `result=NFF` 时 `qcRequired` 必须 `false` 且 `attachmentIds` ≥1；`partsPlan` 配件必须存在且启用 |
| 逻辑 | 计算 `material_change`（纯函数，口径见 `07 §4.1`）；实质变更且存在 `SENT/CONFIRMED` 报价 → 该报价置 `VOID`（`void_reason=2`）、`quote_status=1`、`current_quote_version_id=NULL`。⟦T-P102⟧ **不自动改订单状态**（状态变更必须经动作码入口） |
| 状态 | S20/S30 允许；S40 仅非实质；S50+ → `4101` |
| 返回 | `{revisionId,revisionNo,materialChange,quoteVoided}` |
| 幂等 | `scope=order:diagnosis` ⟦T-P102⟧ |
| 测试 | 首版（`materialChange=false`）；实质变更废报价；非实质不废；S40 实质变更 → `4101`；NFF 无证据 → `4104`；同幂等键两次 → 1 条版本 |

### 6.2 `POST /warranty-evaluations`（只算不判）

- 权限：`order:read`；返回 `{suggestedStatus,ruleCode,basis,missingInputs[]}`，**不写库**。
- 用途：前端展示"为什么在保/超保"；写库只由 `SUBMIT_DIAGNOSIS`（引擎结果）或 `warranty-decisions`（人工）触发。

### 6.3 `POST /warranty-decisions`（人工裁决）

| 项 | 内容 |
|---|---|
| 权限 | `order:waiver`（主管） |
| 请求 | `{decision:IN_WARRANTY|OUT_OF_WARRANTY|WAIVED, reason, evidenceAttachmentIds[]}` |
| 规则 | 保留原值到 `warranty_original_value`；写 `approval_record`；原因必填 ≥10 字 |
| 状态 | S20~S30；S40+ → `4103` |
| 测试 | 改判留痕；无原因 400；技师调用 403 |

---

## 7. 报价

### 7.1 `POST /api/orders/{id}/quotes`

| 项 | 内容 |
|---|---|
| 权限 | `quote:create`（技师/客服） |
| 请求 | `{items:[{itemType,partId?,name,unitPrice,qty}],taxRate,discountPct,discountAmount,remark}` |
| 校验 | `unitPrice ≥ 0`、`qty > 0`；配件行 `partId` 必填且取参考价可覆盖（需 `quote:discount`）；金额 ≤ 1e10 |
| 计算 | 行金额 `HALF_UP(单价×数量,2)`；`amount_net_raw = Σ行`；折扣 `HALF_UP(amount_net_raw×discountPct/100,2)`；**`amount_net = amount_net_raw − 折扣`（须 ≥0）**；税额 `HALF_UP(amount_net×税率,2)`；总额 = `amount_net + tax_amount`。⟦T-P102⟧ **折扣先于计税**，`discountPct` 与 `discountAmount` **同时非 0 → 400** |
| 逻辑 | 若存在 `DRAFT` → 覆盖（同版本，直接 UPDATE `quote_version`/`quote_item`）；若已有 `SENT/CONFIRMED` → 新版本号，旧版 `status=6 SUPERSEDED`、`void_reason=5` |
| 约束 | ⟦T-P102⟧ 同订单同时最多 1 个 `DRAFT`/`SENT` 由 **DB 生成列 + 唯一键**保证（`uk_qv_active`）；`status<>1` 的版本任何内容列不可改（触发器 → `4105`）；**行数 ≤ 100** |
| 审批 | 折扣超阈值（>10% 或 >500 元）→ `approvalId` 必填，否则 `4107` |
| 返回 | `{versionId,versionNo,status,amountNet,taxAmount,amountGross,snapshotHash}` |
| 测试 | 首次报价；覆盖草稿；新版本；折扣超限 4107；金额舍入边界；**第 101 行 → 400**；**并发建两个草稿 → 一个 `4202`/`1062`** |

### 7.2 `POST /quotes/{vid}/send` / `/reject`

- `send`：`DRAFT→SENT`，权限 `quote:send`；返回 `sentAt`。
- `reject`：`SENT→REJECTED`，权限 `quote:confirm`，必须 `reason`；订单留在 S30。
- 拒绝后重报 = 新版本（`supersedes_version_id`）。

### 7.3 确认（走动作入口）

`CONFIRM_QUOTE` 的 payload 必须带 `quoteVersionId` + `snapshotHash`。服务端：

1. 校验版本属于本单且 `SENT`；
2. 重算 `snapshot_hash` 与请求一致；
3. 校验保修非 `PENDING`、审批齐备；
4. `UPDATE quote_version SET status=3 WHERE id=? AND status=2`（0 行 → `4105`）；
5. 订单 `S30→S40`，写流水。

---

## 8. 维修、配件、质检与交付

### 8.1 配件操作（三个端点）

| 端点 | 权限 | 请求 | 关键校验 | 失败 |
|---|---|---|---|---|
| `POST /orders/{id}/parts/reservations` | `part:issue` | `{items:[{partId,qty}],requestId}` | 状态 S30/S40；可用库存足够；同 `requestId` 幂等 | `4201`/`4202` |
| `POST /orders/{id}/parts/consumptions` | `part:consume` | `{items:[{partId,qty}],requestId}` | 状态 S40；已预留 ≥ 消耗；`on_hand ≥ 消耗` | `4201`/`4103` |
| `POST /orders/{id}/parts/returns` | `part:return` | `{items:[{partId,qty}],reason,requestId}` | 状态 S40/S50；退回 ≤ 已消耗 | `4103` |

**并发**：服务端执行单条条件 UPDATE；失败返回 `4201` 并回滚整个事务（不留半成品）。
**不可变性**：`part_stock_txn` 只插入；撤销通过反向流水，不删不改。

**七值枚举与端点的对应（⟦T-P102⟧，`ADR-0041`）**

| `txn_type` | 触发方式 |
|---|---|
| `RESERVE`(2) | `POST /orders/{id}/parts/reservations` |
| `CONSUME`(4) | `POST /orders/{id}/parts/consumptions` |
| `RETURN`(5) | `POST /orders/{id}/parts/returns` |
| `RELEASE`(3) | **无独立端点** —— 是 `B2`（报价草稿作废）、`B3`（40→30 报价置 VOID）、`E4`（有预留时撤单）、诊断实质变更（`D-I4`）的**内部副作用**，与状态动作同一事务。这样"释放"不可能被单独调用而漏掉状态一致性 |
| `IN`(1) | 采购入库（P2 库存管理模块，本轮不定义端点） |
| `SCRAP`(6) / `ADJUST`(7) | 报废 / 盘点调整（P2 库存管理模块，本轮不定义端点）。**枚举与 DB 约束（须审批、`ADJUST` 的 `order_id` 必须 NULL）已就位**，端点后置不阻塞建表 |

### 8.2 `POST /api/orders/{id}/qc`

| 项 | 内容 |
|---|---|
| 权限 | `qc:inspect` |
| 请求 | `{items:[{checkCode,expected,actual,conclusion,remark}],result}` |
| 校验 | 状态 S50；必检项齐全；`conclusion=FAIL` 时 `remark` 必填 |
| 逻辑 | 新轮次 `round_no+1`；`result=PASSED` 后由 `PASS_QC` 推进；`FAILED` 由 `QC_RETURN` 退回 |
| 返回 | `{qcCheckId,roundNo,result,failedItems[]}` |
| 测试 | 全合格；有 FAIL 退回；缺必检项 4103；重复提交覆盖同轮 → 4103 |

### 8.3 `DELIVER` ⟦T-P102 重写⟧

- 权限 `order:deliver`；请求含 `receiverName`、`receiverPhone`、`signatureAttachmentId`、`paidAmount`。
- 服务端：
  1. 校验费用结清：`paidAmount >= (COALESCE(quote_version.amount_gross,0) + inspection_fee)`，或 `warranty_status = 1(在保)`；
  2. 计算 `warranty_months`（`U1` 政策，`[假设-A]` 设备级统一）与 `warranty_end_at = delivered_at + warranty_months`；
  3. **一条 `UPDATE` 同写**：`status=70`、`delivered_at`、`warranty_months`、`warranty_end_at`、`receiver_name`、`receiver_phone`、`signature_attachment_id`、`paid_amount`。
     > 分两步写会在第一步就违反 `ck_ro_delivered`（`09 §3.11`）→ `ERROR 3819`。这是"一条 UPDATE"从性能偏好变成**硬要求**的地方。
  4. 生成 `report_version` 草稿（`status=1`），同时落 `diagnosis_revision_id`/`quote_version_id`/`qc_check_id`。
- **`paidAmount` 不参与任何后续回写**：它是交付时点的收款事实；退款走 `after_sales_case.refund_amount`，不改 `paid_amount`。

---

## 9. 报告与售后

### 9.1 报告

| 端点 | 说明 |
|---|---|
| `POST /orders/{id}/reports` | 生成草稿：读取**当前**诊断版本、**已确认**报价、质检、交付 → 落 `snapshot_json` + `content_hash`（SHA-256 规范化 JSON，口径见 `09 §1.7`）。⟦T-P102⟧ **同时落三列** `diagnosis_revision_id`/`quote_version_id`/`qc_check_id`（可空），使快照可 join、可做 orphan 自检 |
| `POST /orders/{id}/reports/{vid}/issue` | 签发：`status=1→2` 条件更新；签发后内容不可变（**DB 触发器**强制，覆盖 `ISSUED`/`VOID` 两种状态） |
| `GET /reports/{id}` | 元数据 + `contentHash` + `status` + 三个追溯 `id` |
| `GET /reports/{id}/content` | 返回快照渲染结果（`[假设-D]` 首版 `text/html`，PDF 引擎后置） |

**验收**：签发后改订单数据 → 重新 GET，`contentHash` 与正文不变；`GET /orders/{id}` 显示新值。
**幂等**：`scope=report:generate` / `report:issue` ⟦T-P102⟧。

### 9.2 售后

| 端点 | 说明 |
|---|---|
| `POST /after-sales-cases` | 权限 `after_sales:create`；类型 `REWORK/REFUND/COMPLAINT/DISPUTE`；必须关联原单；原单 S70/S80 |
| `POST /after-sales-cases/{id}/actions` | `action ∈ START/WAIT/RESUME/CLOSE/REJECT`；`CLOSE` 需结论；`REFUND` 需 `finance:refund` + 审批 |
| `GET /after-sales-cases` | 按原单/类型/状态筛选 |

**返修**：`REWORK` 的 `CLOSE` 会创建新报修单（`related_order_id` + `source_case_id`），原单只读。

---

## 10. 未来扩展（本轮不实现）

| 组 | 端点 | 约束 |
|---|---|---|
| 助手 | `POST /api/assistant/threads`、`POST /api/assistant/threads/{id}/messages`（SSE） | 产出只落 `assistant_suggestion`（`confirmed=false`）；**不得写** `warranty_*`/`quote_*`/`qc_*`/`part_stock` |
| 知识 | `GET /api/knowledge/search` | 返回引用（文档+章节+版本）；无引用不生成回答 |
| 模型 | `GET /api/model/status` | 返回 `online/modelPresent`；**业务接口不得依赖它** |

**降级契约**：模型不可用 → `4301`，业务主流程（建单/诊断/报价/维修/交付）**不受影响**；前端助手面板禁用并给启动指引，不阻塞操作。

---

## 11. 小程序兼容

| 能力 | 做法 |
|---|---|
| 身份 | `POST /api/mini/auth/login`（`wx.login` 的 `code` → `openid`）→ 换发**独立作用域** token；手机号由用户手填，**不依赖手机号组件**（个人主体不可用，`ADR-0030`） |
| 复用 | 客户侧复用 `/api/orders`（`order:create:self`/`order:read:self`），**不新建第二套业务 API** |
| 可见字段 | 服务端按角色裁剪：客户 VO 不含成本、内部备注、技师手机号、审批信息 |
| 上传 | 小程序上传走同一 `attachment` 接口；限制 10MB、3 张/次 |
| 安全 | 不信任前端 `customerId`；服务端以 token 主体过滤；限流按 `openid` 维度 |

---

## 12. API 验收矩阵

| # | 场景 | 端点 | 角色 | 预期 |
|---:|---|---|---|---|
| 1 | 建单成功 | `POST /orders` | CS | 200，`status=10` |
| 2 | 同 `sn` 复用设备 | `POST /orders` | CS | 不新建 device，工单关联原 device |
| 3 | 未确认报价开工 | `actions:CONFIRM_QUOTE`（`DRAFT`） | CS | `4105` |
| 4 | 保修待判定开工 | `actions:CONFIRM_QUOTE` | CS | `4103` |
| 5 | NFF 无证据 | `actions:NFF_CLOSE` | TECH | `4104` |
| 6 | NFF 无审批 | `actions:NFF_CLOSE` | TECH | `4107` |
| 7 | 技师质检退回 | `actions:QC_RETURN` | TECH | 403 |
| 8 | 质检全合格交付 | `actions:PASS_QC`→`DELIVER` | QC/CS | 200，生成质保字段 |
| 9 | 库存不足预留 | `parts/reservations` | WH | `4201`，无半成品流水 |
| 10 | 重复预留同 `requestId` | 同上 | WH | 幂等，仅 1 条流水 |
| 11 | 报价确认后改价 | `POST /quotes` | CS | 新版本；旧版 `SUPERSEDED` |
| 12 | 签发报告后改数据 | `PATCH` + `GET /reports` | CS | 报告 hash 不变 |
| 13 | 已交付工单执行 `QC_RETURN` | `actions` | QC | `4102` |
| 14 | 并发两次回退 | `actions:ROLLBACK_STEP` | TECH | 一次成功，一次 `4106` |
| 15 | 退款超实收 | `after-sales actions:CLOSE` | FIN | `4401` |
| 16 | 客户查他人订单 | `GET /orders/{id}` | CUSTOMER | 403/404（不泄露存在性） |
| 17 | 客户 VO 字段 | `GET /orders/{id}` | CUSTOMER | 无成本/内部备注/技师手机号 |
| 18 | 模型离线建单 | `POST /orders` | CS | 200（助手不影响主流程） |

---

## 13. 未决（编号对齐 `07 §9`，不再自建编号）

⟦T-P102⟧ 原文用自建的 U1~U6，与 `07 §9` 的 U1~U6 语义冲突（如本文 U1=报告输出，`07` U1=质保口径）。现统一引用 `07 §9` 的编号，本文件只标注"对本契约的影响"。

| `07 §9` 编号 | 事项 | 对本契约的影响 | 首版默认 |
|---|---|---|---|
| U1 | 质保口径（设备级统一 / 按品牌品类部件差异化） | `DELIVER` 计算 `warranty_months` 与 `warranty_end_at` 的依据 | `[假设-A]` 设备级统一月数 |
| U2 | 免确认额度 | 是否允许 `CONFIRM_QUOTE` 在额度内自动通过（不改变端点，只改变校验分支） | `[假设-B]` 关闭（必须确认） |
| U3 | 是否多网点库存 | `branchId` 入参与数据范围（`§1` 的"客户侧传 branchId → 403"是否放宽） | 单网点（`branch_id=1`） |
| U4 | 报告输出 PDF / HTML | `reports/{id}/content` 的 `Content-Type` | `[假设-D]` `text/html` |
| U5 | NFF 是否收检测费 | `E1 NFF_CLOSE` 与 `E2 REFUSE_REPAIR` 的边界；`inspectionFee` 是否出现在 E1 | **已有结论**：NFF 免费（`ADR-0034`） |
| U6 | 单号规则 | `orderNo`/`reportNo`/`caseNo` 的长度与形态 | **已定**：`WX/WG/SH` + `yyyyMMdd` + 6 位（16 字符） |
| N1（`08 §13`） | 是否为叶子表引入物理外键 | 影响"非法关联"的失败码：无外键 → 服务层 `4103`；有外键 → DB `1452` | 无外键 |
| — | 认证端点细节（登录/刷新/登出） | `T-P103` 补齐；本文件暂不定义 | — |
| — | 限流阈值 | 小程序与助手接口 | — |
