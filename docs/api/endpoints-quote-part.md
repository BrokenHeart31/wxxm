# 端点册 · 报价 / 配件 / 主数据查询

> 上游：`docs/api/api-spec.md`。列级权威：`db/migrations/V1~V8` + `docs/design/09-db-schema.md`。金额口径：`09 §1.5`（两级精度 + 舍入顺序）；快照口径：`09 §1.7`（7 条规范化）。
> 实现状态（2026-10-29）：**本册端点均已实现**。配件四条写端点由 `T-P204`（消耗）/ `T-P210`（预留/退回/释放）补齐；对应集成测试见 `PartLedgerIT`（20 条）与 `PartConcurrencyIT`（4 条）。
>
> **实现口径差异（已登记，不改端点/错误码）**：① 本册各 ⑨ 写的「1062 → 200 回放」指**首次已提交后**的同键重放；若两请求真正并发且在唯一键上相撞，胜者未提交前无法安全回放，实现返回 **409 + 4202 + CONCURRENT_INSERT_CONFLICT**（可重试），详见 `docs/design/12-p2-contract-deltas.md §11.4`；② §7 ⑩ 的 `partUsage` 契约写单对象，多行退回实现为**数组**；③ 条件 UPDATE 返回 0 行后的**重读**使用 `FOR UPDATE` 当前读（否则 REPEATABLE READ 快照会把版本钉死），这不改变「不先 SELECT 再 UPDATE 写绝对值」的禁令。
> **本册 12 个端点**：`POST/GET /orders/{id}/quotes`、`POST .../quotes/{vid}/send`、`POST .../quotes/{vid}/reject`、`POST .../parts/reservations|consumptions|returns|**releases**`、`GET /api/parts`、`GET /api/parts/{id}/stock`、`GET /api/customers`、`GET /api/devices`。

**出网枚举**：`quoteVersionStatus` `DRAFT(1)/SENT(2)/CONFIRMED(3)/REJECTED(4)/VOID(5)/SUPERSEDED(6)`；`itemType` `LABOR(1)/PART(2)/OTHER(3)`；`txnType` `RESERVE(2)/RELEASE(3)/CONSUME(4)/RETURN(5)`（本册只暴露 2/4/5）。

---

## 1. `POST /api/orders/{id}/quotes` 新建/覆盖报价版本

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/quotes`（`Idempotency-Key` 必填） |
| ② | 职责 | 在 `S30` 创建报价版本：算金额 → 写 `quote_version` + `quote_item` → 写 `snapshot_json`/`snapshot_hash` → 同步 `repair_order.quote_status`/`current_quote_version_id` |
| ③ | 认证与权限 | `quote:create`（`CS`/`TECH`/`MGR`/`ADMIN`）；**请求含 `discountPct`/`discountAmount` 非 0 时另需 `quote:discount`**（否则 `403`） |
| ④ | 请求字段 | `items 必填 1~100 行`：`{itemType 必填, partId?（`itemType=PART` 必填）, name 必填≤128, unit 必填≤16, unitPrice 必填≥0, qty 必填>0}`；`taxRate 必填 0~1（4 位小数）`；`discountPct? 0~100`；`discountAmount? ≥0`；`approvalId?`；**`expectedVersion 必填`**（本端点改 `repair_order.quote_status`/指针 → `version+1`，`C-08`）；`requestId 必填`。**禁止**：`remark`（**`quote_version` 无此列**，`C2`）、`amountNet`/`taxAmount`/`amountGross`/`amount`/`lineNo`（服务端算）、`versionNo`、`status`、`snapshotHash`、`name_snapshot`/`unit_snapshot`（`C3`：客户端不得提供快照列） |
| ⑤ | 服务端业务校验 | ① 行数 ≤100（>100 → `400`，`4103` 的 `14,2` 前提）；② `itemType=PART` 必须有 `partId` 且 `part.status=1`（否则 `4103`）；**配件行的 `name`/`unit` 由服务端从 `part.name`/`part.unit` 覆盖，客户端传值被忽略并记 WARN 日志**（`C3`）；③ 非配件行用客户端 `name`/`unit`；④ `unitPrice ≤ 999999.99`、`qty ≤ 9999.99`、`amount ≤ 9999999999.99`（否则 `400`，对齐 `ck_qi_price`/`ck_qi_qty`/`ck_qi_amount`）；⑤ `discountPct` 与 `discountAmount` **同时非 0 → `400`**；⑥ `discountAmount > amount_net_raw` → `400`（`amount_net` 不能为负）；⑦ `taxRate ∈ [0,1]` |
| ⑥ | 状态与动作前置 | 订单 `status=30`（`10`/`20` → `4101`；`40+` → `4101`；`70`/`80` → `4102`）；订单 `warranty_status ≠ 0`（否则 `4103`：保修未定不得报价） |
| ⑦ | 涉及表与预期变更 | 见下表"四种分支"。涉及 `quote_version`（INSERT/UPDATE）、`quote_item`（INSERT/DELETE+INSERT）、`repair_order`（`quote_status`、`current_quote_version_id`、`version+1`、`updated_*`）、`idempotency_record` |
| ⑧ | 事务边界 | 单事务。**分支 B 的顺序不可交换**：必须先把旧 `SENT` 置 `6`（`active_flag→NULL`，腾出 `uk_qv_active` 槽位），再插入新 `DRAFT`（`status=1`）；反序必撞 `uk_qv_active` 的 `1062`。删除/重插 `quote_item` 只能发生在 `status=1` 的版本上（`trg_quote_item_bu/bd` 会拒绝非 DRAFT 的父版本） |
| ⑨ | 幂等 / 并发 / 重试 | `scope=quote:create`。**必须带 `expectedVersion`**（改订单 `quote_status`/指针 → `version+1`；0 行 → `409`+`4106`）。并发建两个草稿：`uk_qv_active` / `uk_qv_order_ver` 抛 `1062` → **服务端重读后重试 1 次**（自动改走"覆盖草稿"或重算 `version_no`）；仍冲突 → `409`+`4202`+`data.reason="CONCURRENT_INSERT_CONFLICT"`（客户端应重取详情后重报，`C-03`）。<br>**`CONFIRMED` 版本的改价是唯一路径问题**：已确认版本**不可被直接取代**，必须 `ROLLBACK_STEP`（B3，40→30）把该版本置 `status=5 VOID`/`void_reason=4`，再走本端点新建版本 → 再 `CONFIRM_QUOTE`；直接对 `CONFIRMED` 下单会被 `4105` 拒绝（见 §1 分支表 B′ 行） |
| ⑩ | 返回结构 | `{versionId,versionNo,status:"DRAFT",amountNet,taxAmount,amountGross,snapshotHash,items:[{lineNo,itemType,partId?,name,unit,unitPrice,qty,amount}],needsApproval}`。`needsApproval=true` 表示折扣超阈值、`send` 前必须补审批 |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（行数/精度/折扣二选一/禁止字段）；`403`（缺 `quote:discount`）；`404`；`200`+`4101`/`4102`/`4103`；`422`+`4202`(`IDEMPOTENCY_KEY_REUSED`/`BIZ_KEY_CONFLICT`)；`409`+`4202`(`IDEMPOTENCY_IN_PROGRESS`/`CONCURRENT_INSERT_CONFLICT`)；`409`+`4106` |
| ⑫ | 审计与日志 | `quote_version.created_by/at`、`quote_item.created_by/at`；`repair_order.quote_status`/`current_quote_version_id`/`version`；日志记 `orderId`、`versionNo`、`amountGross`、`needsApproval`（**不记 `snapshot_json` 全文**） |
| ⑬ | 自动化测试名 | `shouldCreateDraftQuoteWithSnapshotHash`、`shouldOverwriteDraftInSameVersion`、`shouldSupersedeSentQuoteBeforeCreatingNewVersion`、`shouldVoidConfirmedQuoteBeforeReissue`、`shouldRejectNewVersionOnConfirmedQuote`、`shouldReject101Lines`、`shouldRejectBothDiscountFieldsNonZero`、`shouldOverridePartNameAndUnitFromMasterData`、`shouldRejectQuoteWhenWarrantyPending`、`shouldComputeGrossEqualsNetPlusTax` |
| ⑭ | 字段映射 | `items[].itemType→quote_item.item_type`、`partId→part_id`、`name→name_snapshot`（配件行取 `part.name`）、`unit→unit_snapshot`（配件行取 `part.unit`）、`unitPrice→unit_price`、`qty→qty`、`amount→amount`、`items[].index+1→line_no`、`taxRate→quote_version.tax_rate`、`discountPct→discount_pct`、`discountAmount→discount_amount`、`approvalId→approval_id`、`versionNo→version_no`、`status→status`、`snapshotHash→snapshot_hash`、`quoteStatus→repair_order.quote_status` |

**四种分支（唯一确定性规则）**

| 分支 | 条件 | 变更 |
|---|---|---|
| A 新建 | 无 `status IN (1,2)` 的版本 | `version_no = COALESCE(MAX(version_no),0)+1`、`status=1`；`repair_order.quote_status=1`、`current_quote_version_id=新 id` |
| B 取代 | 存在 `status=2 SENT` | 旧：`status=6 SUPERSEDED`、**`void_reason=5`（被新版本取代）**；新：`version_no+1`、`status=1`、`supersedes_version_id=旧 id`；`repair_order.quote_status→1`、指针→新 id |
| **B′ 拒绝** | 存在 `status=3 CONFIRMED` | **不允许**：直接 → `200`+`4105`。唯一路径是先 `ROLLBACK_STEP`(B3) 把该版本置 `5 VOID`/`void_reason=4`，再回本端点的分支 A |
| C 覆盖 | 存在 `status=1 DRAFT` | **同一版本原地更新**（`version_no` 不变）：UPDATE `quote_version` 金额/快照/`approval_id`（**置 NULL**），DELETE 旧 `quote_item` 后重插；`quote_status=1`、指针不变 |

**分支 C 的 `approval_id` 必须置 NULL**：价格变了，旧折扣审批失效（`approval_record` 无价格快照列，无法比对）——否则"先批 10% 再改成 50%"会绕过审批。

**金额计算（`09 §1.5`，写死顺序）**

```
① amount_i       = HALF_UP(unit_price_i × qty_i, 2)
② amount_net_raw = Σ amount_i
③ discount_amount = discountPct>0 ? HALF_UP(amount_net_raw × discountPct/100, 2) : 请求值
④ amount_net     = amount_net_raw − discount_amount      // <0 → 400
⑤ tax_amount     = HALF_UP(amount_net × tax_rate, 2)
⑥ amount_gross   = amount_net + tax_amount               // ck_qv_gross 兜底
```
折扣**先于**计税（税基=实收额）。Java 侧全 `BigDecimal`，比较用 `compareTo`，**禁 `float/double`**。

**`snapshot_json` 字段清单与顺序规则（`C15`，实现与测试都必须照此复算）**

字段**全集且仅此**（多一个键即缺陷；空值省略键；金额 2 位字符串；`taxRate` 4 位、`discountPct` 2 位字符串）：

```
specVersion, orderId, orderNo, customerId, deviceId, deviceSn,
diagnosisRevisionId, diagnosisRevisionNo, warrantyStatus, versionNo,
taxRate, discountPct, discountAmount, amountNet, taxAmount, amountGross,
items[{lineNo, itemType, partId?, name, unit, unitPrice, qty, amount}],
generatedBy, generatedAt
```
- `specVersion` 固定 `"1"`（将来变更结构必须升级此值，否则旧快照无法复算）。
- 对象 key 按 **UTF-8 字节序升序**、无缩进、`:`/`,` 后无空格；`items` **按 `lineNo` 升序保序**（不排序其它维度）。
- `snapshot_hash = lower(hex(SHA-256(UTF-8 bytes of 规范化 JSON)))`，长度 64，落 `CHAR(64) ascii_bin`。
- **禁止**把 `remark`/内部备注/审批意见写进快照（`C2`：`quote_version` 无 `remark` 列，不得用快照冒充业务字段）。

---

## 2. `GET /api/orders/{id}/quotes` 报价版本列表

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/orders/{id}/quotes?current&size` |
| ② | 职责 | 列出全部报价版本（含 `VOID`/`SUPERSEDED`），标出当前生效版 |
| ③ | 认证与权限 | `order:read` / 客户 `order:read:self`（客户**只见** `status∈{2,3}` 的版本与其明细） |
| ④ | 请求字段 | `current`/`size`。**禁止**：`includeItems`（明细默认随版本返回，见 ⑩） |
| ⑤ | 服务端业务校验 | 工单存在且在数据范围（`404`/`403`）；客户视图过滤 `DRAFT`/`VOID`/`SUPERSEDED`（避免泄露未发送价格与内部作废原因） |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与预期变更 | 只读 `quote_version`（`idx_qv_order`）+ `quote_item`。**零写入** |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 / 重试 | 无需幂等键 |
| ⑩ | 返回结构 | `{records:[{versionId,versionNo,status,amountNet,taxAmount,amountGross,taxRate,discountPct,discountAmount,voidReason?,snapshotHash,sentAt?,confirmedAt?,isCurrent,items:[...]}],total,current,size,pages}`。`snapshotHash` 是 `CONFIRM_QUOTE` 的 `payload.snapshotHash` 来源（`ADR-0059`，只读补口） |
| ⑪ | HTTP + 业务码 | `200`/`0`；`404`/`403`/`401` |
| ⑫ | 审计与日志 | 不写业务表 |
| ⑬ | 自动化测试名 | `shouldListQuoteVersionsWithItems`、`shouldHideDraftAndVoidFromCustomer` |
| ⑭ | 字段映射 | `status→quote_version.status`、`voidReason→void_reason`（`1 客户拒绝/2 诊断实质变更/3 订单取消/4 人工作废/5 被新版本取代`）、`sentAt→sent_at`、`confirmedAt→confirmed_at`、`isCurrent→(repair_order.current_quote_version_id=id)` |

> **排序例外（第三处）**：`version_no DESC`（版本序列，最新在前）；`items` 内 `line_no ASC`。

---

## 3. `POST /api/orders/{id}/quotes/{vid}/send` 发送报价

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/quotes/{vid}/send`（`Idempotency-Key` 必填） |
| ② | 职责 | `DRAFT → SENT`，落 `sent_at`，把订单 `quote_status` 推到 `2`（客户由此看到价格） |
| ③ | 认证与权限 | `quote:send`（`CS`/`MGR`/`ADMIN`） |
| ④ | 请求字段 | 空体（`{}`）。**禁止**：任何报价内容字段（发送不改价，改价必须走 §1） |
| ⑤ | 服务端业务校验 | 版本属于本单（`qv.order_id = 路径 id`，否则 `404`/`4103`）；**折扣超阈值（`discount_pct > 10` 或 `discount_amount > 500.00`）时必须存在有效审批**：`approval_record(biz_type=2, biz_id=vid, decision=1)`（否则 `4107`）；重算 `snapshot_hash` 与库内一致（不一致 → `4105`，说明快照被篡改） |
| ⑥ | 状态与动作前置 | `vid.status=1`（`2`→`4105`；`3/4/5/6`→`4105`）；订单 `status=30`（否则 `4101`/`4102`） |
| ⑦ | 涉及表与预期变更 | `quote_version`（`status 1→2`、`sent_at=NOW(3)`；**内容列不变**，触发器要求非 DRAFT 后内容冻结）、`repair_order`（`quote_status 1→2`、`version+1`）、`order_status_log`（`event_type=6`、`action='QUOTE_SEND'`、`from=to=30`） |
| ⑧ | 事务边界 | 单事务；条件更新 `UPDATE quote_version SET status=2, sent_at=? WHERE id=? AND status=1`（0 行 → `4105`） |
| ⑨ | 幂等 / 并发 / 重试 | `scope=quote:send`。**必须带 `expectedVersion`**（改 `repair_order.quote_status` → `version+1`；0 行 → `409`+`4106`，`C-08`）。并发两次发送：`UPDATE quote_version ... WHERE id=? AND status=1` 0 行 → `4105`（不是 `500`） |
| ⑩ | 返回结构 | `{versionId,status:"SENT",sentAt,quoteStatusCode:2}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`；`403`；`404`；`200`+`4101`/`4102`/`4105`/`4107`；`422`+`4202`(`IDEMPOTENCY_KEY_REUSED`/`BIZ_KEY_CONFLICT`)；`409`+`4202`(`IDEMPOTENCY_IN_PROGRESS`/`CONCURRENT_INSERT_CONFLICT`)；`409`+`4106` |
| ⑫ | 审计与日志 | `quote_version.sent_at`、`updated_by/at`；`order_status_log`（1 行）；日志记 `versionId`、`amountGross` |
| ⑬ | 自动化测试名 | `shouldSendDraftQuote`、`shouldRejectSendWhenDiscountUnapproved`、`shouldRejectSendWhenHashMismatch`、`shouldRejectSendTwice` |
| ⑭ | 字段映射 | `status→quote_version.status`、`sentAt→quote_version.sent_at`、`quoteStatusCode→repair_order.quote_status` |

---

## 4. `POST /api/orders/{id}/quotes/{vid}/reject` 客户拒绝

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/quotes/{vid}/reject`（`Idempotency-Key` 必填） |
| ② | 职责 | `SENT → REJECTED`，订单留在 `S30`（客户拒绝不等于取消） |
| ③ | 认证与权限 | **`quote:confirm`（员工代客，`CS`/`MGR`/`ADMIN`）或 `quote:reject:self`（`CUSTOMER` 本人，须 `order.customer_id =` 令牌主体，否则 `403`）** —— `C-10` 新增第 35 个权限码，只走令牌 scope、不进 `sys_menu` |
| ④ | 请求字段 | `reason 必填 1~255`（落 `void_note`？**否** —— `reject` 不改 `void_reason`，`reason` 只进审计流水与日志；`void_note` 保留给"作废"）。**禁止**：`status`、金额字段 |
| ⑤ | 服务端业务校验 | 版本属于本单；`reason` 非空；客户主体调用时须 `order.customer_id = token 主体` |
| ⑥ | 状态与动作前置 | `vid.status=2`（其它 → `4105`）；订单 `status=30` |
| ⑦ | 涉及表与预期变更 | `quote_version`（`status 2→4`；`ck_qv_confirmed` 只约束 `3`，不涉及）、`repair_order`（`quote_status 2→4`、`version+1`）、`order_status_log`（`event_type=6`、`action='QUOTE_REJECT'`、`reason=客户拒绝原因`） |
| ⑧ | 事务边界 | 单事务；条件更新 `WHERE id=? AND status=2`（0 行 → `4105`） |
| ⑨ | 幂等 / 并发 / 重试 | `scope=quote:reject`。**必须带 `expectedVersion`**（改 `quote_status` → `version+1`；0 行 → `409`+`4106`）。重复拒绝 → 条件更新 0 行 → `4105` |
| ⑩ | 返回结构 | `{versionId,status:"REJECTED",quoteStatusCode:4,orderStatusCode:30}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（`reason` 空）；`403`；`404`；`200`+`4105`/`4101` |
| ⑫ | 审计与日志 | `quote_version.updated_by/at`；`order_status_log.reason`；日志记 `versionId`、`reason` |
| ⑬ | 自动化测试名 | `shouldRejectSentQuoteKeepingOrderAtS30`、`shouldRequireReasonOnReject`、`shouldAllowRequoteAfterReject` |
| ⑭ | 字段映射 | `status→quote_version.status`（`4`）、`reason→order_status_log.reason`、`quoteStatusCode→repair_order.quote_status`（`4`） |

> **拒绝后重报**：走 §1 分支 A（无 `status∈{1,2}` 版本 → 新建 `version_no+1`，`supersedes_version_id` 指向被拒版本）。`REJECTED` 版本内容冻结（触发器 `OLD.status<>1`），永不修改。

---

## 5. `POST /api/orders/{id}/parts/reservations` 预留配件

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/parts/reservations`（`Idempotency-Key` 必填） |
| ② | 职责 | 仓管为工单预留配件：`part_stock.qty_reserved += qty`，写 `RESERVE(2)` 流水，累加 `part_usage.reserved_qty` |
| ③ | 认证与权限 | `part:issue`（`WH`/`MGR`/`ADMIN`） |
| ④ | 请求字段 | `items 必填 1~50`：`{partId 必填, qty 必填 >0}`；`requestId 必填 8~32`（进 `biz_key`）；`expectedVersion?`（可选，仅作整单保护）。**禁止**：`branchId`（取 token/订单 `branch_id`）、`txnType`、`bizKey`、`before/after*` |
| ⑤ | 服务端业务校验 | `qty ≤ 9999.99`；同一请求内 **`partId` 不得重复**（否则 `400`，避免同键两行）；`part.status=1`（否则 `4103`）；可用量 `qty_on_hand - qty_reserved ≥ qty`（**由条件 UPDATE 判定**，不 `SELECT FOR UPDATE`） |
| ⑥ | 状态与动作前置 | 订单 `status ∈ {30,40}`（`09 §4.5` RESERVE 合法前置）；`70`/`80` → `4102`；其它 → `4101` |
| ⑦ | 涉及表与预期变更 | `part_stock`（`qty_reserved += qty`、`version+1`）、`part_stock_txn`（INSERT `txn_type=2`、`order_id` 必填、`biz_key`、`before/after_*` 五列快照、`operator`、`operated_at`）、`part_usage`（UPsert：`reserved_qty += qty`、`unit_price_snapshot = part.ref_price`（仅首次插入时写））、`idempotency_record` |
| ⑧ | 事务边界 | **单事务且逐行处理**：每个 `partId` 一条条件 UPDATE + 一条流水；任一行影响 0 行 → **整事务回滚**（不留半成品）。`ck_pst_after_nonneg` 要求 `after_reserved ≤ after_on_hand`，故必须先算 `after_*` 再插入 |
| ⑨ | 幂等 / 并发 / 重试 | 双层（`C-16`）：外层 `scope=part:reserve`；内层 `biz_key = "{orderId}:{partId}:2:{requestId}"`（服务端生成，`uk_pst_biz_key`）。`1062` → **先读已有流水**：`part_id`/`txn_type`/`qty` 与原行一致 → `200` 回放（幂等成功）；不一致 → `422`+`4202`+`data.reason="BIZ_KEY_CONFLICT"`（`C-03`）。**本端点不改 `repair_order` → 不要求、不递增 `version`** |
| ⑩ | 返回结构 | `{orderId,reserved:[{partId,qty,qtyOnHand,qtyReserved,available,txnId}],partUsageVersion}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（`qty` 越界/重复 `partId`/缺 `requestId`）；`403`；`404`；`200`+`4101`/`4102`/`4103`/`4201`；`422`+`4202`(`IDEMPOTENCY_KEY_REUSED`/`BIZ_KEY_CONFLICT`)；`409`+`4202`(`IDEMPOTENCY_IN_PROGRESS`/`CONCURRENT_INSERT_CONFLICT`)；`409`+`4106` |
| ⑫ | 审计与日志 | `part_stock_txn.operator/operated_at/created_by`；`part_stock.updated_by/at/version`；日志记 `orderId`、`requestId`、每行 `partId/qty/before/after` |
| ⑬ | 自动化测试名 | `shouldReservePartsAndWriteTxnWithSnapshot`、`shouldRollbackWholeRequestWhenOneLineInsufficient`、`shouldBeIdempotentByBizKey`、`shouldRejectDuplicatePartIdInOneRequest`、`shouldRejectReserveAtS10` |
| ⑭ | 字段映射 | `partId→part_stock_txn.part_id`、`qty→qty`（正数绝对值）、`txnType→txn_type`（`2`）、`requestId→biz_key` 片段、`branchId→branch_id`（订单 `branch_id`）、`before/after→before_on_hand/after_on_hand/before_reserved/after_reserved`、`reserved_qty→part_usage.reserved_qty`、`unit_price_snapshot→part_usage.unit_price_snapshot`（`part.ref_price`） |

> **`RELEASE` 的入口有两条**（`C-11` 修订）：① 作为 `B2`(30→20)、`B3`(40→30)、`E4`(20→80) 的内部副作用，与状态动作同事务；② 作为 `§12` 的独立端点，供"过度预留但订单仍在 S30/S40/S50/S80"的正常业务释放。两条入口**共用同一实现**（`ReservationReleaser#releaseOne`），不存在第二套释放 SQL。**不得**用 `RETURN` 冒充 `RELEASE`（会让 `qty_on_hand` 虚增）。
>
> **实现差异（`T-P210`，已登记）**：§5 ⑩ 的 `partUsageVersion` 在 `part_usage` 表**没有对应列**，实现改为返回 `partUsage:[{partId,reservedQty,consumedQty,returnedQty}]`（累计汇总），不伪造版本号；详见 `docs/design/12-p2-contract-deltas.md §11`。
> **契约口径（已裁决，`api-spec §11.1` ④）**：`CONFIRM_QUOTE` **不自动预留**，预留一律经本端点。理由：**`quote:confirm`（CS）不得隐含 `part:issue`（WH）的库存权限** —— 动作码只做一件可审计的事（改状态），库存动作只由持有库存权限的人显式发起；两条路径都预留会双计 `qty_reserved`。库存不足在预留时以 `4201` 暴露，**不反向影响**报价确认（客户已确认的价格不应因仓管备料失败而回退）。`09 §4.5` 的"30（随报价确认）/40"按**业务时机**读（确认后即可预留），不是"确认动作内部自动预留"。

---

## 6. `POST /api/orders/{id}/parts/consumptions` 消耗配件

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/parts/consumptions`（`Idempotency-Key` 必填） |
| ② | 职责 | 装机消耗：`qty_on_hand -= qty` 且 `qty_reserved -= qty`，写 `CONSUME(4)` 流水，累加 `part_usage.consumed_qty` |
| ③ | 认证与权限 | `part:consume`（`TECH`/`MGR`/`ADMIN`） |
| ④ | 请求字段 | `items 必填 1~50`：`{partId, qty >0}`；`requestId 必填`。**禁止**：`reasonCode`（`CONSUME` 不要求原因，`ck_pst_reason` 只对 3/5/6/7 强制）、`branchId` |
| ⑤ | 服务端业务校验 | 已预留量够：`part_usage.reserved_qty - part_usage.consumed_qty ≥ qty`（否则 `4103`：未预留不能消耗）；同时 `part_stock` 条件 UPDATE 要求 `qty_on_hand ≥ qty AND qty_reserved ≥ qty`（否则 `4201`）；`partId` 不重复 |
| ⑥ | 状态与动作前置 | 订单 `status=40`（`30` → `4101`；`50+` → `4101`；`70`/`80` → `4102`） |
| ⑦ | 涉及表与预期变更 | `part_stock`（`qty_on_hand -= qty`、`qty_reserved -= qty`、`version+1`）、`part_stock_txn`（INSERT `txn_type=4`）、`part_usage`（`consumed_qty += qty`） |
| ⑧ | 事务边界 | 单事务、逐行；任一行 0 行 → 全回滚 |
| ⑨ | 幂等 / 并发 / 重试 | 外层 `scope=part:consume`；内层 `biz_key = "{orderId}:{partId}:4:{requestId}"`；`1062` → 先读后判（一致 `200` 回放 / 不一致 `422`+`BIZ_KEY_CONFLICT`）。**不改 `repair_order` → 不要求 `expectedVersion`** |
| ⑩ | 返回结构 | `{orderId,consumed:[{partId,qty,qtyOnHand,qtyReserved,txnId}],allReservedSettled:true|false}`（`allReservedSettled` 供 `COMPLETE_REPAIR` 前置提示：`Σreserved > Σconsumed` 时为 `false`） |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`；`403`；`404`；`200`+`4101`/`4102`/`4103`/`4201`；`422`+`4202`(`IDEMPOTENCY_KEY_REUSED`/`BIZ_KEY_CONFLICT`)；`409`+`4202`(`IDEMPOTENCY_IN_PROGRESS`/`CONCURRENT_INSERT_CONFLICT`)；`409`+`4106` |
| ⑫ | 审计与日志 | `part_stock_txn.operator`/`operated_at`；日志记 `partId/qty/before/after` |
| ⑬ | 自动化测试名 | `shouldConsumeDecrementsOnHandAndReserved`、`shouldRejectConsumeWithoutReservation`、`shouldRejectConsumeWithInsufficientOnHand`、`shouldBeIdempotentByBizKeyOnConsume` |
| ⑭ | 字段映射 | `qty→part_stock_txn.qty`、`txnType→txn_type`（`4`）、`consumed_qty→part_usage.consumed_qty`、`requestId→biz_key` 片段 |

---

## 7. `POST /api/orders/{id}/parts/returns` 退回未用件

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/parts/returns`（`Idempotency-Key` 必填） |
| ② | 职责 | 退回未装机配件：`qty_on_hand += qty`，写 `RETURN(5)` 流水，累加 `part_usage.returned_qty` |
| ③ | 认证与权限 | `part:return`（`WH`/`MGR`/`ADMIN`） |
| ④ | 请求字段 | `items 必填 1~50`：`{partId, qty >0}`；`reasonCode 必填∈{1,2,3,4}`；`reasonNote?≤255`；`requestId 必填`。**禁止**：`txnType`、`before/after*` |
| ⑤ | 服务端业务校验 | `reasonCode` 闭集（`5 RETURN` 段：`1 换件失败 / 2 错件 / 3 质检退回清点 / 4 其他`，`09 §4.6`；越界 → `400`）；`qty ≤ consumed_qty - returned_qty`（否则 `4103`，对齐 `ck_pu_balance`）；`partId` 不重复；`reasonCode=4` 时 `reasonNote` 必填（可读性要求，服务层） |
| ⑥ | 状态与动作前置 | 订单 `status ∈ {40,50,60}`（`09 §4.5` RETURN 合法前置）；`70`/`80` → `4102`；其它 → `4101` |
| ⑦ | 涉及表与预期变更 | `part_stock`（`qty_on_hand += qty`、`version+1`；`qty_reserved` 不变 —— 退回针对已消耗量）、`part_stock_txn`（INSERT `txn_type=5` + `reason_code` + `reason_note`）、`part_usage`（`returned_qty += qty`） |
| ⑧ | 事务边界 | 单事务、逐行 |
| ⑨ | 幂等 / 并发 / 重试 | 外层 `scope=part:return`；内层 `biz_key = "{orderId}:{partId}:5:{requestId}"`；`1062` → 先读后判（一致 `200` 回放 / 不一致 `422`+`BIZ_KEY_CONFLICT`）。**不改 `repair_order` → 不要求 `expectedVersion`** |
| ⑩ | 返回结构 | `{orderId,returned:[{partId,qty,qtyOnHand,txnId}],partUsage:{reservedQty,consumedQty,returnedQty}}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（`reasonCode` 越界/缺 `reasonNote`）；`403`；`404`；`200`+`4101`/`4102`/`4103`；`422`+`4202`(`IDEMPOTENCY_KEY_REUSED`/`BIZ_KEY_CONFLICT`)；`409`+`4202`(`IDEMPOTENCY_IN_PROGRESS`/`CONCURRENT_INSERT_CONFLICT`)；`409`+`4106` |
| ⑫ | 审计与日志 | `part_stock_txn.reason_code`/`reason_note`/`operator`/`operated_at`；日志记 `partId/qty/reasonCode` |
| ⑬ | 自动化测试名 | `shouldReturnConsumedPartIncrementingOnHand`、`shouldRejectReturnOverConsumed`、`shouldRequireReasonCodeOnReturn`、`shouldRejectReturnAtDelivered` |
| ⑭ | 字段映射 | `qty→part_stock_txn.qty`、`reasonCode→reason_code`、`reasonNote→reason_note`、`returned_qty→part_usage.returned_qty` |

---

## 8. `GET /api/parts` 配件主数据列表

支持按 `deviceKind`、`category` 筛选。传入 `orderId` 时服务端校验工单读取范围，按已确认设备类型给出候选，并返回 `compatibility`、`selectable` 及型号依据。`settlement=true` 返回该工单已有库存记录涉及的配件，供消耗、退回和释放使用。报价配件行与新的预留均重新校验适配，库存结算仍按原来的状态、权限和数量限制处理。

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/parts?current&size&keyword&status` |
| ② | 职责 | 查配件主数据（编码/名称/单位/参考价），供报价选件与库存页 |
| ③ | 认证与权限 | `part:read` |
| ④ | 请求字段 | `current`/`size`（`≤100`）；`keyword`（模糊匹配 `code` 或 `name`，≤64）；`status`（`1`/`0`）。**禁止**：`includeStock`（库存走 §9）、`sort` |
| ⑤ | 服务端业务校验 | 只看 `deleted_at IS NULL`；`keyword` 走 `LIKE '%x%'`（首版接受全表扫，`part` 为小表；数据量增长时改 `FULLTEXT`，记为技术债） |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与预期变更 | 只读 `part`（`uk_part_code`/`idx` 无专用索引）。**零写入** |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 / 重试 | 无需幂等键 |
| ⑩ | 返回结构 | `{records:[{partId,code,name,unit,refPrice,status}],total,current,size,pages}`（`refPrice` 字符串 2 位） |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（`size>100`）；`403`；`401` |
| ⑫ | 审计与日志 | 不写业务表 |
| ⑬ | 自动化测试名 | `shouldListActivePartsOnly`、`shouldFilterPartsByKeyword` |
| ⑭ | 字段映射 | `partId→part.id`、`code→part.code`、`name→part.name`、`unit→part.unit`、`refPrice→part.ref_price`、`status→part.status` |

---

## 9. `GET /api/parts/{id}/stock` 库存余额

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/parts/{id}/stock?branchId` |
| ② | 职责 | 返回某配件在（某网点）的余额：在手 / 预留 / 可用 |
| ③ | 认证与权限 | `part:read`；`branchId` 非本人网点且非 `MGR`/`ADMIN` → `403` |
| ④ | 请求字段 | 路径 `id`；`branchId?`（默认 = 当前用户 `branch_id`；首版全为 `1`）。**禁止**：`recompute`（余额不做实时重算端点） |
| ⑤ | 服务端业务校验 | 配件存在且未删（否则 `404`）；`uk_part_stock(part_id, branch_id)` 无行 → 返回 `qtyOnHand=0, qtyReserved=0` 且 `stockInitialized=false`（**不造行**） |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与预期变更 | 只读 `part_stock`、`part`。**零写入** |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 / 重试 | 无需幂等键 |
| ⑩ | 返回结构 | `{partId,branchId,qtyOnHand,qtyReserved,available,version,stockInitialized,updatedAt}`；`available = qty_on_hand - qty_reserved`（服务端算，客户端不得自算后回传） |
| ⑪ | HTTP + 业务码 | `200`/`0`；`404`；`403`；`401` |
| ⑫ | 审计与日志 | 不写业务表 |
| ⑬ | 自动化测试名 | `shouldReturnZeroStockWhenNoRow`、`shouldReturnAvailableAsDifference`、`shouldRejectCrossBranchQuery` |
| ⑭ | 字段映射 | `qtyOnHand→part_stock.qty_on_hand`、`qtyReserved→part_stock.qty_reserved`、`version→part_stock.version`、`updatedAt→part_stock.updated_at` |

---

## 10. `GET /api/customers` 客户查询

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/customers?current&size&keyword&phone` |
| ② | 职责 | 建单时按姓名/手机号查已有客户（避免重复建档） |
| ③ | 认证与权限 | `customer:read`（`CS`/`TECH`/`MGR`/`ADMIN`/`FIN`）；`CUSTOMER` 主体 → `403` |
| ④ | 请求字段 | `current`/`size`；`keyword`（模糊 `name`）；`phone`（**精确**，≤20）。**禁止**：`includeOrders` |
| ⑤ | 服务端业务校验 | 只看 `deleted_at IS NULL`；`phone` 精确匹配（`uk_customer_phone`）；出网手机号**必脱敏** `138****0000` |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与预期变更 | 只读 `customer`。**零写入** |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 / 重试 | 无需幂等键 |
| ⑩ | 返回结构 | `{records:[{customerId,name,phoneMasked,type,createdAt}],total,current,size,pages}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`；`403`；`401` |
| ⑫ | 审计与日志 | 不写业务表；访问日志**记查询条件但手机号脱敏** |
| ⑬ | 自动化测试名 | `shouldSearchCustomerByExactPhone`、`shouldMaskPhoneInCustomerList`、`shouldRejectCustomerSubject` |
| ⑭ | 字段映射 | `customerId→customer.id`、`name→customer.name`、`phone→customer.phone`（出网脱敏）、`type→customer.type` |

---

## 11. `GET /api/devices` 设备查询

列表返回已保存的 `deviceKind`，未确认时为 `null`。`GET /api/devices/model-match?brand=…&model=…` 返回 `{count,deviceKind}`，仅唯一精确匹配时返回类型。该查询允许持 `device:read`、`order:create` 或 `device:write` 的员工读取公开型号目录。

列表的 `structureKind` 为只读展示模板。已确认类型优先，未确认时按品牌与型号的唯一精确目录匹配生成。无匹配或有多个匹配时返回 `null`，档案不显示结构按钮。

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/devices?current&size&sn&customerId&brand` |
| ② | 职责 | 按 `sn` 精确查设备（建单复用/历史维修查询） |
| ③ | 认证与权限 | `device:read` |
| ④ | 请求字段 | `current`/`size`；`sn`（精确）；`customerId`；`brand`（模糊）。**禁止**：`includeOrders`（订单走 `GET /orders?deviceSn=`） |
| ⑤ | 服务端业务校验 | 只看 `deleted_at IS NULL`；`sn` 精确；`customerId` 与数据范围一致性（客服仅见本网点客户？**否** —— 客户是全局主数据，不加网点过滤） |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与预期变更 | 只读 `device`。**零写入** |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 / 重试 | 无需幂等键 |
| ⑩ | 返回结构 | `{records:[{deviceId,customerId,brand,model,sn,purchaseDate,purchaseChannel,warrantyMonths}],total,current,size,pages}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`；`403`；`401` |
| ⑫ | 审计与日志 | 不写业务表 |
| ⑬ | 自动化测试名 | `shouldFindDeviceByExactSn`、`shouldExcludeSoftDeletedDevice` |
| ⑭ | 字段映射 | `deviceId→device.id`、`sn→device.sn`、`purchaseDate→device.purchase_date`、`purchaseChannel→device.purchase_channel`、`warrantyMonths→device.warranty_months` |

---

## 12. `POST /api/orders/{id}/parts/releases` 释放预留（`C-11` 新增）

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/parts/releases`（`Idempotency-Key` 必填） |
| ② | 职责 | **过度预留的唯一出口**：`part_stock.qty_reserved -= qty`，写 `RELEASE(3)` 流水，`part_usage` 不动（累计口径不含释放，见 ⑨） |
| ③ | 认证与权限 | `part:issue`（`WH`/`MGR`/`ADMIN`） |
| ④ | 请求字段 | `items 必填 1~50`：`{partId, qty >0}`；**`reasonCode?`（省略时服务端默认 `4`「其他」；显式传入须 ∈1~4，否则 `400`）**——`ck_pst_reason` 强制 `txn_type=3` 的 `reason_code` 非空，故服务端**不得**留空；`reasonNote` —— `reasonCode=4`（含取默认）时**必填** ≤255；`requestId 必填`。**禁止**：`txnType`、`branchId`、`before/after*` |
| ⑤ | 服务端业务校验 | `reasonCode` 闭集（`3 RELEASE` 段：`1 报价作废 / 2 订单取消 / 3 换件 / 4 其他`，`09 §4.6`；越界 → `400`；**省略按 `4` 处理**，保证 `ck_pst_reason` 永不落空）；`reasonCode=4` 时 `reasonNote` 必填；`partId` 不重复；释放量不得超过未结预留（由条件 UPDATE 判定，0 行 → `4201`） |
| ⑥ | 状态与动作前置 | 订单 `status ∈ {30,40,50,80}`（`09 §4.5` RELEASE 合法前置）；`70` → `4102`；其它 → `4101` |
| ⑦ | 涉及表与预期变更 | `part_stock`（`qty_reserved -= qty`、`version+1`）、`part_stock_txn`（INSERT `txn_type=3` + `reason_code` + `reason_note` + 五列 `before/after` 快照 + `biz_key`）、`idempotency_record`。**不写 `part_usage`** |
| ⑧ | 事务边界 | 单事务、逐行：`UPDATE part_stock SET qty_reserved=qty_reserved-#{n}, version=version+1 WHERE part_id=? AND branch_id=? AND qty_reserved >= #{n}`（0 行 → `4201` 整事务回滚）；`ck_pst_after_nonneg` 要求 `after_reserved <= after_on_hand`（释放只会减小 reserved，天然满足） |
| ⑨ | 幂等 / 并发 / 重试 | 外层 `scope=part:release`；内层 `biz_key = "{orderId}:{partId}:3:{requestId}"`；`1062` → 先读后判（一致 `200` 回放 / 不一致 `422`+`BIZ_KEY_CONFLICT`）。**不改 `repair_order` → 不要求 `expectedVersion`**（`C-08`）。**`part_usage.reserved_qty` 是累计值，不含"释放"**（`V9-3`），故未结预留在任何判断中一律用台账聚合（见 `endpoints-order §12` 第 4 行） |
| ⑩ | 返回结构 | `{orderId,released:[{partId,qty,qtyReserved,txnId}],outstanding:[{partId,outstanding}]}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（`reasonCode` 越界/缺 `reasonNote`/重复 `partId`）；`403`；`404`；`200`+`4101`/`4102`/`4201`；`422`+`4202`(`BIZ_KEY_CONFLICT`)；`409`+`4202`(`IDEMPOTENCY_IN_PROGRESS`) |
| ⑫ | 审计与日志 | `part_stock_txn.reason_code`/`reason_note`/`operator`/`operated_at`；日志记 `partId`/`qty`/`reasonCode`/`requestId` |
| ⑬ | 自动化测试名 | `shouldReleaseReservationDecreasingReservedOnly`、`shouldRejectReleaseOverReserved`、`shouldRequireReasonCodeOnRelease`、`shouldComputeOutstandingFromTxnLedger`、`shouldBeIdempotentByBizKeyOnRelease` |
| ⑭ | 字段映射 | `qty→part_stock_txn.qty`（正数绝对值）、`txnType→txn_type`（`3`）、`reasonCode→reason_code`、`reasonNote→reason_note`、`requestId→biz_key` 第 4 段、`branchId→part_stock.branch_id`（取订单 `branch_id`） |

> **为什么必须单独开这个端点**：`RELEASE` 原来只作为 `B2`/`B3`/`E4`/`D-I4` 的内部副作用存在，于是"仓管多预留了 2 件、订单还在 40"这种**正常业务**没有任何出口——只能等回退/取消才释放，或被逼用 `RETURN` 冒充（会让 `qty_on_hand` 虚增）。本端点只改 `qty_reserved`，**不碰 `qty_on_hand`**，不会虚增库存。

---

## 13. 本册与 DDL 的偏差自查

| 检查项 | 结论 |
|---|---|
| 请求是否含 `remark` | **否**（`C2`：`quote_version` 无 `remark` 列；已从 `v1` 请求移除） |
| `name`/`unit` vs `name_snapshot`/`unit_snapshot` | 请求用 `name`/`unit`，服务端写 `*_snapshot`；配件行强制取 `part` 主数据（`C3`） |
| `reason_code` | `RETURN` 由客户端选 `1~4`；`RELEASE` 由动作码确定性映射（1 报价作废 / 2 订单取消）（`C5`） |
| `biz_key` | `"{orderId}:{partId}:{txnType}:{requestId}"`，服务端生成（`C16`） |
| 是否有 DDL 不存在的表/列 | **无**（本册仅用 `part`、`part_stock`、`part_stock_txn`、`part_usage`、`quote_version`、`quote_item`、`customer`、`device`、`repair_order`、`order_status_log`、`attachment`、`approval_record`、`idempotency_record`） |

### 配件页库存

`GET /api/parts/stocks?ids=1,2` 要求 `part:read`。一次接受 1 至 100 个正整数，网点来自当前员工。按 partId 关联单项库存同形结果，不保证顺序，已删除或不存在的配件不返回。未建账时 stockInitialized 为 false，已建账的零库存为 true。
## 到货入库

POST /api/parts/receipts 需要 Idempotency-Key、part:read、part:issue 和 WH 或 ADMIN 角色。网点从登录态取。receiptNo 为到货单号，code 为配件编码，qty 为正数，最多两位小数。新编码同时提供 name、unit、deviceKind、category、refPrice，可成对提供 compatibleBrand 和 compatibleModel。已有编码仅传前三项，不修改目录。成功返回 partId、qtyOnHand、receiptNo。重复单据的同一配件行返回 409，原键原请求重试回放成功，流水类型 1 不关联工单。
