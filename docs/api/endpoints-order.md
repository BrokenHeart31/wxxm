# 端点册 · 报修单 / 诊断 / 保修 / 动作入口 / 审批

> 上游：`docs/api/api-spec.md`（通用约定、错误语义、权限注册表、幂等、并发、动作码）。**本册不重复通用约定义务，只写端点差异**。
> 列级权威：`db/migrations/V1~V8` 与 `docs/design/09-db-schema.md`。**凡本册出现 DDL 不存在的列名即为缺陷**。
> 状态权威：`docs/design/07-domain-arch.md` §3（八态 + 17 条边 / 13 个 action 码）。
> 实现状态（2026-10-29）：**本册 11 个端点均已实现**（Controller/Service/Mapper 齐全），对应真库测试见 `docs/test/` 与 `backend/src/test/java/com/wxxm/it/`。测试名是契约要求的标识，不是"计划"。

**本册 11 个端点**：`POST /orders`、`GET /orders`、`GET /orders/{id}`、`GET /orders/{id}/timeline`、`PATCH /orders/{id}`、`POST/GET /orders/{id}/diagnoses`、`POST /orders/{id}/warranty-evaluations`、`POST /orders/{id}/warranty-decisions`、`POST /orders/{id}/actions`、`POST /api/approvals`。

**枚举出网码**（DB 存 TINYINT，`09 §4`）：`status` 输出 `RECEIVED(10)/DIAGNOSING(20)/PENDING_APPROVAL(30)/REPAIRING(40)/QC_PENDING(50)/READY(60)/DELIVERED(70)/CANCELLED(80)`；`result` 输出 `REPAIRABLE(1)/NFF(2)/UNREPAIRABLE(3)`；`warrantyStatus` 输出 `PENDING(0)/IN_WARRANTY(1)/OUT_OF_WARRANTY(2)/WAIVED(3)`。

---

## 1. `POST /api/orders` 建单（S10）

`device.deviceKind` 可选，取 `LAPTOP`、`PHONE` 或 `TABLET`。新档案优先保存明确选择，省略时仅在品牌与型号唯一精确命中目录时自动填入。按序列号复用已登记设备时使用档案原值。厂商型号、档案类型和展示模板各自独立。

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders`（`Content-Type: application/json`，`Idempotency-Key` 必填） |
| ② | 职责 | 创建报修单落 `status=10`；按手机号解析/新建 `customer`，按 `sn` 解析/新建 `device`；绑定故障证据附件；可选派生自取消单/售后事件 |
| ③ | 认证与权限 | 员工：`order:create`；小程序客户：`order:create:self`（**客户段禁传**，主体取自令牌） |
| ④ | 请求字段 | **`customerId` 与 `customer{}` 二选一**（同传 → `400`）：`customerId?`（须存在且未软删）**或** `customer{name 必填≤64, phone 必填≤20, type?∈{1,2}}`、`device{brand 必填≤64, model 必填≤64, sn 必填 1~64, purchaseDate?`, `purchaseChannel?≤64, warrantyMonths?≥0}`、`faultDesc 必填 1~1000`、`attachmentIds?[]≤9`、`sourceOrderId?`、`sourceCaseId?`、`requestId 必填 8~32`。**只读/禁止**：`orderNo`、`status`、`branchId`、`deviceId`、`orderId`、`operator`（命中 → `400`）；`customerId` **不在此列**（它是与 `customer{}` 二选一的合法入参） |
| ⑤ | 服务端业务校验 | 手机号 `^1[3-9]\d{9}$`；**`customerId` 路径**：必须存在且 `deleted_at IS NULL`（否则 `404`）；**`customer{}` 路径**：`phone` 命中已有活跃客户但 `name` 与库内不同 → **`400` + `data.reason="CUSTOMER_CONFLICT"`**（提示改用 `customerId`，禁止静默改名/建重复客户）；`sn` 无空白字符；`purchaseDate ≤ 今天`；`warrantyMonths ∈ [0,600]`；`attachmentIds` 每个必须 **`biz_type=1 AND biz_id=0 AND uploaded_by=当前用户`**（建单时订单还不存在，只能从暂存态认领；否则 `403`）—— 认领后 `biz_id=order.id`（成为"本单证据池"，见 `api-spec §1.1` 三态）；`sourceOrderId` 前置：原单存在、`status=80`、`customer_id` 相同、`created_at ≥ NOW()-24h`、未被派生（`SELECT 1 FROM repair_order WHERE related_order_id=原单` 为空）→ 否则 `4103`；`sourceCaseId` 前置：事件 `status=4` 且 `type=1` 且属于同一 `customer_id` → 否则 `4103` |
| ⑥ | 状态与动作前置 | 无（建单是唯一无状态前置的写端点）。两条来源字段互斥（同传 → `400`） |
| ⑦ | 涉及表与预期变更 | `customer`（`uk_customer_phone` 命中则复用，否则 INSERT）、`device`（`uk_device_sn` 命中则复用并校验 `customer_id`，否则 INSERT）、`repair_order`（INSERT，`status=10`、`version=0`、`quote_status=0`、`warranty_status=0`、`nff=0`）、`order_status_log`（INSERT 1 行）、`attachment`（`biz_id: 0 → order.id`，`biz_type=1`）、`branch`（发号：`seq_date`/`seq_value`）、`idempotency_record`（INSERT→UPDATE） |
| ⑧ | 事务边界 | **单事务**。`order_no` 发号必须与订单 INSERT 同事务，**三类单号（`WX`/`WG`/`SH`）共用 `branch` 单一计数器、靠前缀区分故唯一**（`C-13`）：`UPDATE branch SET seq_value = IF(seq_date = CURDATE(), seq_value + 1, 1), seq_date = CURDATE() WHERE id = ?;` 然后 `SELECT seq_value FROM branch WHERE id = ?;`（同事务，`UPDATE` 已持行锁；禁 `MAX(id)+1` 猜测、禁第二个计数器）。附件绑定同事务（附件行不存在/已被他人绑定 → 整体回滚） |
| ⑨ | 幂等 / 并发 / 重试 | `scope=order:create`（`api-spec §5.2`）。同 `sn` 并发建 device：`uk_device_sn` 抛 `1062` → **事务内重查一次**再决定复用；不许把 `1062` 直接抛给用户。业务失败（如 `4103`）不落幂等记录，可安全重试 |
| ⑩ | 返回结构 | `{orderId,orderNo,status:"RECEIVED",statusLabel,version:0,allowedActions:["START_DIAGNOSIS","CANCEL_EARLY"]}`（**`allowedActions[]` 只允许 `action` 码**，`PATCH` 不是 action，不得混入）。`status` 数值另给 `statusCode:10` |
| ⑪ | HTTP + 业务码 | 成功 `200`/`code=0`；参数/禁止字段 `400`；无权限 `403`；`sourceOrderId`/`sourceCaseId` 前置不满足 `200`+`4103`；同键异体 `422`+`4202`+`data.reason=IDEMPOTENCY_KEY_REUSED`；处理中 `409`+`4202`+`data.reason=IDEMPOTENCY_IN_PROGRESS`；未认证 `401` |
| ⑫ | 审计与日志 | `repair_order.created_by/at`（应用赋值）；`order_status_log`：`event_type=1`、`action='ORDER_CREATE'`、`from_status=NULL`、`to_status=10`、`operator=当前用户`、`request_id=requestId`、`reason=NULL`、`field_diff=NULL`。应用日志：`orderNo`、`customerId`、`deviceId`、`requestId`（**不打手机号明文**） |
| ⑬ | 自动化测试名 | `shouldCreateOrderAtS10`、`shouldReuseDeviceBySn`、`shouldCreateCustomerWhenPhoneAbsent`、`shouldRejectForeignAttachmentOnCreate`、`shouldDeriveOrderFromCancelledOrderWithin24h`、`shouldRejectDeriveWhenSourceNotCancelled`、`shouldReplaySameIdempotencyKeyWithoutSecondOrder`、`shouldRejectSameKeyDifferentBodyWith422` |
| ⑭ | 字段映射 | `customer.name→customer.name`、`customer.phone→customer.phone`、`customer.type→customer.type`、`device.brand→device.brand`、`device.model→device.model`、`device.sn→device.sn`、`device.purchaseDate→device.purchase_date`、`device.purchaseChannel→device.purchase_channel`、`device.warrantyMonths→device.warranty_months`、`faultDesc→repair_order.fault_desc`、`sourceOrderId→repair_order.related_order_id`、`sourceCaseId→repair_order.source_case_id`、`orderNo→repair_order.order_no`、`statusCode→repair_order.status` |

普通报修和售后返修派生共用设备级互斥。已有活动工单时返回 HTTP `409`、业务码 `4202` 和 `data.reason=ACTIVE_ORDER_EXISTS`。调用者在已有工单的读取范围内时，`data` 附带 `orderId`、`orderNo`、`statusCode` 和 `statusLabel`。其他调用者只收到原因和处理提示。

**`order_no` 形态**：`WX` + `yyyyMMdd` + 6 位**全局**当日序号（`order_seq`，左补零），`VARCHAR(32)` 内（实际 16 字符）。**不解析、不排序、不复用已取消单的号**。序号是全局的而非按网点（`ADR-0084`）：`order_no` 有全局唯一键，按网点发号会让两个网点在同一天撞号。

---

## 2. `GET /api/orders` 列表

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/orders?current&size&status&customerId&deviceSn&orderNo&createdFrom&createdTo&branchId` |
| ② | 职责 | 分页查工单（列表项只含摘要字段，不含诊断/报价明细） |
| ③ | 认证与权限 | `order:read`；小程序客户 `order:read:self`（**服务端强制 `customer_id = token 主体`，忽略入参 `customerId`**） |
| ④ | 请求字段 | `current`/`size`（`size ≤ 100`）；`status`（可多值，如 `status=10,20`）；`customerId`（仅 `customer:read` 持有者有效）；`deviceSn`（精确）；`orderNo`（精确）；`createdFrom`/`createdTo`（含毫秒 ISO-8601）；`branchId`（**仅 `MGR`/`ADMIN`**，其余传 → `403`）。**禁止**：`sort`、`order`、`orderBy`（排序固定，传 → `400`） |
| ⑤ | 服务端业务校验 | `size>100` → `400`；`createdFrom > createdTo` → `400`；`deviceSn` 需 join `device`，返回 `total` 用同一 `WHERE`；数据范围：`TECH/CS/QC/WH` 强制 `branch_id = 本人 branch_id`（`sys_user.branch_id`），`FIN` 只读全网点 |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与预期变更 | 只读：`repair_order`（走 `idx_ro_status_branch`/`idx_ro_created`）、`customer`、`device`。**零写入** |
| ⑧ | 事务边界 | 只读事务（`READ COMMITTED` 语义足够）；`COUNT(*)` 与列表查询**允许**不同快照（首版接受，不做一致性快照读） |
| ⑨ | 幂等 / 并发 / 重试 | 无需幂等键；`GET` 天然可重试 |
| ⑩ | 返回结构 | `{records:[{orderId,orderNo,statusCode,statusLabel,customerName,customerPhoneMasked,deviceBrand,deviceModel,deviceSn,branchId,createdAt,deliveredAt?,warrantyStatus}],total,current,size,pages}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；参数错 `400`；越权 `403`；未认证 `401` |
| ⑫ | 审计与日志 | 不写业务表。访问日志：`userId`、`path`、`query`（**脱敏手机号**）、`resultCount` |
| ⑬ | 自动化测试名 | `shouldPageOrdersWithStableSort`、`shouldForceCustomerScopeForMiniApp`、`shouldRejectSizeOver100`、`shouldRejectBranchFilterForTechnician`、`shouldMaskCustomerPhoneInList` |
| ⑭ | 字段映射 | `status→repair_order.status`、`customerName→customer.name`、`deviceSn→device.sn`、`branchId→repair_order.branch_id`、`createdAt→repair_order.created_at`、`deliveredAt→repair_order.delivered_at`、`warrantyStatus→repair_order.warranty_status` |

排序：`created_at DESC, id DESC`（`api-spec §1`）。`pages = ceil(total/size)`，`total=0 → pages=0`。

---

## 3. `GET /api/orders/{id}` 详情

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/orders/{id}` |
| ② | 职责 | 返回聚合详情：工单 + 客户（脱敏）+ 设备 + 当前诊断 + 当前报价摘要 + 质检轮次 + 报告列表 + `allowedActions` + `blockedReason` |
| ③ | 认证与权限 | `order:read` / 客户 `order:read:self` |
| ④ | 请求字段 | 路径 `id`。**禁止**：`includeInternal`（字段裁剪由主体类型决定，不接受客户端指定） |
| ⑤ | 服务端业务校验 | 资源不存在 → `404`（JSON）。`CUSTOMER` 访问他人工单 → **`404`**（不泄露存在性）；员工跨网点 → `403` |
| ⑥ | 状态与动作前置 | 无。`allowedActions` 由服务端按「状态 + 权限 + 前置」计算，**只是 UI 提示**，服务端仍二次校验 |
| ⑦ | 涉及表与预期变更 | 只读：`repair_order`、`customer`、`device`、`diagnosis_revision`（经 `current_diagnosis_revision_id`）、`quote_version`+`quote_item`（经 `current_quote_version_id`）、`qc_check`+`qc_item`、`report_version`、`attachment`。**零写入** |
| ⑧ | 事务边界 | 只读；多表读取允许不同快照（首版接受） |
| ⑨ | 幂等 / 并发 / 重试 | 无需幂等键 |
| ⑩ | 返回结构 | `{orderId,orderNo,statusCode,statusLabel,version,quoteStatusCode,nff,blockedReason,blockedSince,faultDesc,inspectionFee,paidAmount,receiverName,receiverPhoneMasked,deliveredAt,warrantyStatus,warrantyRuleCode,warrantyBasis,warrantyMonths,warrantyEndAt,customer{...},device{...},currentDiagnosis?,currentQuoteSummary?,qcRounds[]{roundNo,qcCheckId,result,inspector,checkedAt},reports[],allowedActions[],attachments[],nffApproval?}`。`CUSTOMER` 视图**不返回**：`inspectionFee`、`paidAmount`、`receivableAmount`、`blockedReason`、审批信息、技师手机号、`warrantyBasis` 内部说明。**`receivableAmount` 是派生字段（不落库）**，公式见 §12 第 6 行 `DELIVER`（`C-02`）：`warranty_status IN (1,3)` 时恒为 `0`（在保/特批免收），否则 = 最近一个 `status=3` 报价的 `amount_gross` + `inspection_fee` |

> **`attachments[]` / `nffApproval`（`ADR-0061`，2026-11-02 只读补口）**：
> `attachments[]` = `{attachmentId,bizType,bizId,fileName,contentType,sizeBytes,uploadedBy,uploadedByName,uploadedByActive,createdAt}`，口径为「本单证据池（`biz_type=1 AND biz_id=order.id`）∪ 已改绑到本单任一诊断版本的证据 ∪ 本单交付签名（`biz_type=3 AND biz_id=order.id`）」；**不含 `storageKey`**，下载只走 `GET /api/attachments/{id}`。
> `nffApproval` = `{approvalId,approver,approverName,approverActive,approvedAt,comment}`，仅当存在 `approval_record(biz_type=1, biz_id=order.id, decision=1)` 时返回，否则 `null`；它是 `NFF_CLOSE` 的 `payload.approvalId` 唯一合法来源（前端不得手填）。
> **`CUSTOMER` 视图不返回这两个字段**（`attachments` 为空数组、`nffApproval` 为 `null`），与既有裁剪口径一致。
| ⑪ | HTTP + 业务码 | `200`/`0`；不存在/客户越权 `404`；员工跨网点 `403`；未认证 `401` |
| ⑫ | 审计与日志 | 不写业务表。日志：`userId`、`orderId`（客户访问记 `ptype=CUSTOMER`，用于合规追溯） |
| ⑬ | 自动化测试名 | `shouldReturnAggregateDetail`、`shouldHideInternalFieldsForCustomer`、`shouldReturn404WhenCustomerReadsOthersOrder`、`shouldIncludeAllowedActionsByState` |
| ⑭ | 字段映射 | `version→repair_order.version`、`quoteStatusCode→repair_order.quote_status`、`nff→repair_order.nff`、`blockedReason→repair_order.blocked_reason`、`blockedSince→repair_order.blocked_since`、`paidAmount→repair_order.paid_amount`（字符串 2 位）、`warrantyRuleCode→repair_order.warranty_rule_code`、`warrantyBasis→repair_order.warranty_basis`、`warrantyMonths→repair_order.warranty_months`、`warrantyEndAt→repair_order.warranty_end_at`（`DATE`，出网 `yyyy-MM-dd`） |

---

工单详情的 `currentDiagnosis.symptom` 对有权员工返回已提交的故障现象，用于结构定位与诊断回读。客户和财务专岗视图保留原投影。

## 4. `GET /api/orders/{id}/timeline` 状态流水

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/orders/{id}/timeline?current&size` |
| ② | 职责 | 按时间**正序**返回 `order_status_log` 流水（审计事实，只读） |
| ③ | 认证与权限 | `order:read` / 客户 `order:read:self` |
| ④ | 请求字段 | `current`/`size`（`≤100`）；可选 `eventType`（多值过滤）。排序**固定**按 `operated_at ASC, id ASC` 返回；**不支持** `sort`/`order`（传 → `400`）；本端点只读，**不接受任何写参数** |
| ⑤ | 服务端业务校验 | 工单存在且属数据范围（同 §3 的 `404`/`403` 规则） |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与预期变更 | 只读 `order_status_log`（`idx_osl_order(order_id, id)`）。客户视图**不含** `field_diff`（内部字段变更）与 `operator` 实名 |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 / 重试 | 无需幂等键 |
| ⑩ | 返回结构 | `{records:[{id,eventType,eventTypeLabel,action,fromStatus,toStatus,reason,operator,operatorName,operatorActive,operatedAt}],total,current,size,pages}`。**`operator` 是落库原值（`ptype:id`），永不替换**；`operatorName` 是该员工**当前**显示名（读取时关联 `sys_user.real_name` 优先、回落 `username`，查不到为 `null`），`operatorActive` 表示当前是否启用（`false`=停用/软删，`null`=非员工或查不到）。二者仅用于展示，**不是操作时快照**（见 `ADR-0065`/`T-P315`），客户端**不得**回写或用其替换 `operator` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`404`/`403`/`401` 同上 |
| ⑫ | 审计与日志 | 不写业务表 |
| ⑬ | 自动化测试名 | `shouldReturnTimelineInAscendingOrder`、`shouldHideFieldDiffFromCustomer` |
| ⑭ | 字段映射 | `eventType→order_status_log.event_type`、`action→order_status_log.action`、`fromStatus→order_status_log.from_status`、`toStatus→order_status_log.to_status`、`reason→order_status_log.reason`、`operator→order_status_log.operator`、`operatedAt→order_status_log.operated_at` |

> **排序例外（唯一一处）**：本端点用 `operated_at ASC, id ASC`（时间线语义），与 `api-spec §1`「列表一律 `created_at DESC, id DESC`」不同 —— 这是**显式例外**，不适用于任何其他列表端点。

---

时间线支持可选的 `action` 精确过滤，可用 `action=WARRANTY_DECISION` 与 `current/size` 翻页。保修裁决条目对有权员工附加 `warrantyChange{from,to}`，旧流水的理由可为空。客户及财务专岗投影不包含保修裁决的内部理由或原值与新值。

## 5. `PATCH /api/orders/{id}` 改基础信息

有 `device:write` 权限的员工可在已受理或检测中更正 `device.deviceKind`。更正保留版本和数据范围校验。当前工单有报价或配件流水时拒绝修改型号或类型，报 `4103` 并保留历史记录。详情 `device.deviceKind` 可为 `null`，表示待确认。

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `PATCH /api/orders/{id}`（`expectedVersion` 必填；**无** `Idempotency-Key` 要求） |
| ② | 职责 | 按状态白名单修改基础信息，逐字段写审计流水 |
| ③ | 认证与权限 | 员工 `order:update`（**客户不可调**，`403`） |
| ④ | 请求字段 | `expectedVersion 必填`、`faultDesc?≤1000`、`device{brand?,model?,sn?,purchaseDate?,purchaseChannel?,warrantyMonths?}`、`appendAttachmentIds?[]≤9`、`requestId 必填`。**客户信息字段不存在**（`customerName`/`phone` 一律 `400`）**禁止**：`status`、`quoteStatus`、`warrantyStatus`、`paidAmount`、`inspectionFee`、`branchId`、`customerPhone`（改手机号=换客户身份，需新建客户）、诊断/报价/质检/报告字段 |
| ⑤ | 服务端业务校验 | **按 `07 §3.5` G1 的三段白名单**（`C-06`）：**`S10`** → `faultDesc`、`appendAttachmentIds`、`device{brand,model,sn,purchaseDate,purchaseChannel,warrantyMonths}`（改 `sn` 需 `device:write`）；**`S20`** → 仅 `faultDesc`、`appendAttachmentIds`、`device{sn,model}`（**必须 `device:write`**）；**`S30+`** → 一律 `4103`；`70`/`80` → `4102`。**客户信息在任何状态都不可改**（改手机号=换客户身份，须新建 `customer`）。空 PATCH → `400`；`sn` 撞 `uk_device_sn` → `4103`；附件只接受 `biz_type=1 AND biz_id=0 AND uploaded_by=本人`（否则 `403`） |
| ⑥ | 状态与动作前置 | 见 ⑤；`expectedVersion` 不匹配 → `409`+`4106`（`data.currentVersion`） |
| ⑦ | 涉及表与预期变更 | `repair_order`（`fault_desc`/`updated_*`/`version+1`；有 `device` 变更时不动本表）、`device`（`sn`/`model`/`brand`/`purchase_*`/`warranty_months`）、`customer`（`name`）、`attachment`（`biz_id: 0 → order.id`）、`order_status_log`（**每个变更字段 1 行**，`event_type=6`） |
| ⑧ | 事务边界 | 单事务；**N 个字段 → N 行流水**（`order_status_log` 无唯一键，不会 `1062`） |
| ⑨ | 幂等 / 并发 / 重试 | 靠 `expectedVersion`（`UPDATE ... WHERE id=? AND version=?`，0 行 → `4106`）。不要求幂等键；客户端重试必须带新版本号 |
| ⑩ | 返回结构 | `{orderId,version,changedFields:["faultDesc","device.sn"]}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；参数/禁止字段 `400`；无权限 `403`；`404`；`409`+`4106`；`200`+`4102`（终态）/`4103`（状态不允许） |
| ⑫ | 审计与日志 | `order_status_log`：每字段 1 行，`event_type=6`、`action='FIELD_UPDATE'`、`from_status=to_status=当前状态`、`field_diff={"field":"faultDesc","from":"旧","to":"新"}`（`JSON` 列，单字段）、`operator`、`request_id`。`repair_order.version+1` |
| ⑬ | 自动化测试名 | `shouldPatchThreeFieldsWritingThreeLogRows`、`shouldRejectPatchAtS30`、`shouldRejectPatchAtDelivered`、`shouldRejectStaleExpectedVersion`、`shouldRequireDeviceWritePermForSnChange` |
| ⑭ | 字段映射 | `faultDesc→repair_order.fault_desc`、`device.brand→device.brand`、`device.model→device.model`、`device.sn→device.sn`、`device.purchaseDate→device.purchase_date`、`device.purchaseChannel→device.purchase_channel`、`device.warrantyMonths→device.warranty_months`、`appendAttachmentIds[]→attachment.biz_id (0→order.id)`、**`field_diff` 结构** = `{"field":"device.sn","from":"旧值","to":"新值"}`（`JSON` 列，**每行一个字段**；`from`/`to` 为 `null` 时省略该键，遵 `09 §1.7`） |

---

## 6. `POST /api/orders/{id}/diagnoses` 新增诊断版本

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/diagnoses`（`Idempotency-Key` 必填）。**同资源无 `PUT`/`PATCH`**（`C10`） |
| ② | 职责 | 追加一个不可变诊断版本（`revision_no` 递增），计算 `material_change`，必要时作废当前报价 |
| ③ | 认证与权限 | `diagnosis:write`（`TECH`/`MGR`/`ADMIN`） |
| ④ | 请求字段 | `faultType 必填≤32`、`result 必填∈{REPAIRABLE,NFF,UNREPAIRABLE}`、`symptom?≤1000`、`rootCause?≤1000`、`suggestedAction 必填≤500`、`partsPlan?[{partId 必填, qty? >0}]`、`qcRequired 必填 bool`、`attachmentIds?[]`、`changeSummary?≤500`、`requestId 必填`。**只读/禁止**：`revisionNo`、`materialChange`、`orderId`、`supersedesId`（服务端填）、`status`（诊断不得改订单状态） |
| ⑤ | 服务端业务校验 | `result=NFF` 时 `qcRequired` 必须 `false`（`ck_dr_nff_qc`，服务端先拦 → `400`）且 `attachmentIds ≥ 1`（否则 `4104`；**且须在本请求里改绑到本版 `revision.id` 后才计入 N3**，`C-01`）；`attachmentIds` 只接受 **`biz_type=1 AND biz_id IN (0, order.id) AND uploaded_by=本人`**（否则 `403`；见 `api-spec §1.1` 三态）；`partsPlan` 中 `partId` 必须存在且 `part.status=1`（否则 `4103`）；`attachmentIds` 必须 `biz_id=0 AND uploaded_by=本人 AND biz_type=1`（否则 `403`）；`changeSummary` 与上一版实质字段相同但 `changeSummary` 为空 → `400`（提示补修订说明） |
| ⑥ | 状态与动作前置 | 允许 `20`/`30`；`40` 仅**非实质性更正**（`material_change=0`，否则 `4101`）；`50+` → `4101`（`D-I5`）；`70`/`80` → `4102` |
| ⑦ | 涉及表与预期变更 | `diagnosis_revision`（INSERT，`revision_no = COALESCE(MAX(revision_no),0)+1`、`material_change` 纯函数计算、`supersedes_id=上一版 id`）、`repair_order.current_diagnosis_revision_id`（UPDATE）、`attachment`（`biz_type=1` 的 `biz_id`：`0`⁠或`order.id` **→ 新 `diagnosis_revision.id`**，同事务改绑，见 `api-spec §1.1` 三态）、**实质性变更时**：`quote_version`（`SENT/CONFIRMED` → `status=5`、`void_reason=2`）、`repair_order.quote_status=1`、`current_quote_version_id=NULL`、有预留时 `part_stock_txn`（`RELEASE`，`reason_code=1`）+ `part_stock.qty_reserved` 减 |
| ⑧ | 事务边界 | 单事务。**先 INSERT 诊断拿到 id，再条件改绑**：`UPDATE attachment SET biz_id=新revision.id WHERE id IN (...) AND biz_type=1 AND biz_id IN (0, order.id) AND uploaded_by=本人`（`C-01`：暂存态与"本单证据池"都可升级，改绑后 owner 唯一）；报价作废 / 指针清空 / 库存释放必须与诊断 INSERT 同事务（否则出现"报价仍有效但诊断已实质变更"的窗口） |
| ⑨ | 幂等 / 并发 / 重试 | `scope=order:diagnosis`。**必须带 `expectedVersion`**（本端点 `UPDATE repair_order`：`current_diagnosis_revision_id`，实质变更时还改 `quote_status`/指针 → `version+1`；0 行 → `409`+`4106`，`C-08`）。并发两次提交：`uk_dr_order_rev` 抛 `1062` → 事务内重算 `revision_no` 重试 1 次；仍冲突 → `409`+`4202`+`data.reason="CONCURRENT_INSERT_CONFLICT"`（`D-I1`）业务失败不落幂等记录 |
| ⑩ | 返回结构 | `{revisionId,revisionNo,materialChange,quoteVoided,orderStatusCode,currentQuoteVersionId:null}`（`orderStatusCode` 不变，用于向客户端证明"诊断不改状态"） |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（NFF+`qcRequired=true`、非法枚举）；`403`；`200`+`4101`（状态不允许）/`4103`（`partId` 无效）/`4104`（NFF 无证据）；`422`+`4202`+`IDEMPOTENCY_KEY_REUSED`；`409`+`4202`+`IDEMPOTENCY_IN_PROGRESS`；`409`+`4202`+`CONCURRENT_INSERT_CONFLICT`；`409`+`4106` |
| ⑫ | 审计与日志 | `diagnosis_revision.created_by/at`（=技师）；**不写 `order_status_log`**（诊断不迁状态；如需留痕写 `event_type=6`、`action='DIAGNOSIS_APPEND'`、`from=to=当前态`，首版**不写**以免与 `PATCH` 语义混淆）；日志记 `revisionNo`、`materialChange`、`quoteVoided` |
| ⑬ | 自动化测试名 | `shouldAppendFirstRevisionWithMaterialChangeFalse`、`shouldMarkMaterialChangeOnResultChange`、`shouldVoidSentQuoteOnMaterialChange`、`shouldNotVoidQuoteOnSymptomOnlyChange`、`shouldRejectMaterialChangeAtS40`、`shouldRejectNffWithoutEvidence`、`shouldBeIdempotentOnDiagnosisWithSameKey`、**`shouldRejectPutOnDiagnosis`**（路由**不注册** `PUT`/`PATCH`，命中 `405`/`404`；证明"诊断不可变"在契约层没有后门，见 §6 尾注 `C10`） |
| ⑭ | 字段映射 | `faultType→diagnosis_revision.fault_type`、`result→result`（`REPAIRABLE→1`/`NFF→2`/`UNREPAIRABLE→3`）、`symptom→symptom`、`rootCause→root_cause`、`suggestedAction→suggested_action`、`partsPlan→parts_plan_json`、`qcRequired→qc_required`、`changeSummary→change_summary`、`revisionNo→revision_no`、`materialChange→material_change`、`supersedesId→supersedes_id`、`currentDiagnosis→repair_order.current_diagnosis_revision_id` |

**`material_change` 纯函数口径**（`07 §4.1`，写死）：比对字段 = `fault_type`/`result`/`suggested_action`/`parts_plan_json`；比对对象 = 上一 `revision_no` 的行；首版恒 `0`；`parts_plan_json` 先规范化（key 升序 + 数组按 `partId` 升序）再比对。**不由客户端传入**。

> **已知边界（`C10`，不得暗示已解决）**：`diagnosis_revision` **没有 UPDATE 保护触发器**（`V4` 只建了 `quote_version`/`quote_item` 三个触发器），"诊断不可变"**只由服务层保证**（不暴露 `PUT`/`PATCH`）。这比报价/报告弱一档：DBA 直连或误写 SQL 可原地改历史诊断，DB 不会拒绝。

---

## 7. `GET /api/orders/{id}/diagnoses` 诊断版本列表

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/orders/{id}/diagnoses` |
| ② | 职责 | 返回全部诊断版本（含历史），标注哪一版是当前生效版 |
| ③ | 认证与权限 | `order:read` / 客户 `order:read:self` |
| ④ | 请求字段 | 路径 `id`。**禁止**：`onlyCurrent`（客户端自行按 `isCurrent` 过滤） |
| ⑤ | 服务端业务校验 | 工单存在且在数据范围（`404`/`403`） |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与预期变更 | 只读 `diagnosis_revision`（`idx_dr_order`）+ `attachment`（`biz_type=1`，统计每版证据数） |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 / 重试 | 无需幂等键 |
| ⑩ | 返回结构 | `{records:[{revisionId,revisionNo,result,faultType,suggestedAction,materialChange,changeSummary,evidenceCount,isCurrent,createdBy,createdAt}],total,current,size,pages}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`404`/`403`/`401` |
| ⑫ | 审计与日志 | 不写业务表 |
| ⑬ | 自动化测试名 | `shouldListDiagnosisRevisionsInAscendingOrder`、`shouldFlagOnlyOneCurrentRevision` |
| ⑭ | 字段映射 | `revisionId→diagnosis_revision.id`、`evidenceCount→COUNT(attachment WHERE biz_type=1 AND biz_id=revision.id)`、`isCurrent→(repair_order.current_diagnosis_revision_id = id)` |

> **排序例外（第二处）**：本端点 `revision_no ASC`（版本序列语义）。

---

## 8. `POST /api/orders/{id}/warranty-evaluations` 保修资格评估（只算不判）

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/warranty-evaluations`（**显式不要求 `Idempotency-Key`、`requestId`、`expectedVersion`**：纯只读计算、零副作用，客户端可任意重试，`P2`） |
| ② | 职责 | 按闭集规则算出「建议保修状态 + 规则码 + 依据」，供前端解释"为什么在保/超保"。**不写任何表** |
| ③ | 认证与权限 | `order:read`（持 `order:read:self` 的客户**不得**调用 → `403`，避免暴露内部规则码） |
| ④ | 请求字段 | `overrides?{purchaseDate?,warrantyMonths?}`（仅用于"假设值试算"，**不落库**）。**禁止**：`warrantyStatus`、`result`（结论不接受客户端输入） |
| ⑤ | 服务端业务校验 | 输入来自 `device.purchase_date`/`device.warranty_months`（可被 `overrides` 覆盖）；缺 `purchaseDate` 或 `warrantyMonths` → `suggestedStatus=PENDING` + `missingInputs[]` 列出缺项（`AGENTS §7.2` fail-loud：落待判定，**不得静默判合格**） |
| ⑥ | 状态与动作前置 | 允许 `20`~`30`（`40+` → `200`+`4103`：维修已完成，评估无意义） |
| ⑦ | 涉及表与预期变更 | 只读 `device`、`repair_order`。**零写入**（关键断言点） |
| ⑧ | 事务边界 | 只读事务 |
| ⑨ | 幂等 / 并发 / 重试 | 纯函数，天然幂等；无需幂等键 |
| ⑩ | 返回结构 | `{suggestedStatus,warrantyStatusLabel,ruleCode,basis,missingInputs:[],computed:{warrantyEndAt,warrantyMonths,purchaseDate,today}}`。`amount` 无关 |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（`overrides` 非法）；`403`；`404`；`200`+`4103`（状态过晚） |
| ⑫ | 审计与日志 | **不写业务表**；日志记 `orderId`、`ruleCode`、`missingInputs`（用于规则命中率统计） |
| ⑬ | 自动化测试名 | `shouldEvaluateInWarrantyWithinMonths`、`shouldEvaluateOutOfWarrantyAfterMonths`、`shouldReturnPendingWhenPurchaseDateMissing`、`shouldNotPersistAnyWarrantyField` |
| ⑭ | 字段映射 | `purchaseDate→device.purchase_date`、`warrantyMonths→device.warranty_months`、`suggestedStatus→（映射目标）repair_order.warranty_status`（**仅作提示，本端点不写**）、`ruleCode→repair_order.warranty_rule_code`（仅提示） |

**规则码闭集（首版 5 个）**：`IN_WARRANTY_BY_DEVICE` / `OUT_OF_WARRANTY_BY_DEVICE` / `INPUT_MISSING` / `WAIVED_BY_MANAGER`（读到 `warranty_status=3` 时）/ `NOT_EVALUATED`（`purchase_date` 与裁决均缺）。计算：`warrantyEndAt = purchaseDate + warrantyMonths`；`today <= warrantyEndAt → 1`，否则 `2`；比较一律 `LocalDate`（**不用时间戳**）。

---

## 9. `POST /api/orders/{id}/warranty-decisions` 人工裁决 / 特批

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/warranty-decisions`（`Idempotency-Key` 必填） |
| ② | 职责 | 人工改判保修结论并留痕（保留原值、写裁决人/时间/依据/审批） |
| ③ | 认证与权限 | `order:waiver`（`MGR`/`ADMIN`；技师/客服 `403`） |
| ④ | 请求字段 | `decision 必填∈{IN_WARRANTY,OUT_OF_WARRANTY,WAIVED}`、`reason 必填 10~500`、`evidenceAttachmentIds?[]`、`approvalId?`（`WAIVED` 必填）、`requestId 必填`。**禁止**：`warrantyOriginalValue`（服务端写）、`decidedBy`、`decidedAt` |
| ⑤ | 服务端业务校验 | `reason` 长度 ≥10 且 ≤500；`WAIVED` 必须带 `approvalId`，可在有权批准后由评估返回的 `computed.waiverApprovalId` 取得，且该 `approval_record` 满足 `biz_type=4 AND biz_id=本单 AND decision=1`（否则 `4107`）；`evidenceAttachmentIds` 绑定规则同 §6 ⑤；`decision` 与当前值相同 → `400`（无意义裁决） |
| ⑥ | 状态与动作前置 | 允许 `20`/`30`；`10` → `4103`（无诊断即裁决无依据）；`40+` → `4103`；`70`/`80` → `4102` |
| ⑦ | 涉及表与预期变更 | `repair_order`（`warranty_status=新值`、`warranty_original_value=旧值`（**仅当该列为 NULL 时写入，绝不覆盖**）、`warranty_decided_by`、`warranty_decided_at`、`warranty_basis=reason`、`warranty_rule_code='MANUAL_DECISION'`、`version+1`）、`attachment`（绑定）、`order_status_log`（`event_type=6`，`action='WARRANTY_DECISION'`） |
| ⑧ | 事务边界 | 单事务；"读旧值 → 写原值 + 新值"必须在同一事务内（否则并发裁决会把"原值"写成另一次裁决的值） |
| ⑨ | 幂等 / 并发 / 重试 | `scope=warranty:decision`。**必须带 `expectedVersion`**（`UPDATE repair_order` 的 `warranty_*` → `version+1`；0 行 → `409`+`4106`，`C-08`）。并发两次裁决：第二次读到 `warranty_original_value` 已非空 → 保留首次原值（`COALESCE` 语义），业务上以最后一次裁决为准并留两行流水 |
| ⑩ | 返回结构 | `{warrantyStatus,warrantyOriginalValue,ruleCode,basis,decidedBy,decidedAt,version}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（原因过短/同值）；`403`；`404`；`200`+`4102`/`4103`/`4107`；`422`+`4202`+`IDEMPOTENCY_KEY_REUSED`；`409`+`4202`+`IDEMPOTENCY_IN_PROGRESS`；`409`+`4106` |
| ⑫ | 审计与日志 | `repair_order.warranty_*` 六列；`order_status_log`：`event_type=6`、`action='WARRANTY_DECISION'`、`from_status=to_status=当前态`、`field_diff={"field":"warrantyStatus","from":0,"to":3}`，`reason` 记录裁决理由，`operator` 记录服务端身份 |
| ⑬ | 自动化测试名 | `shouldKeepOriginalWarrantyValue`、`shouldRejectShortReason`、`shouldRequireApprovalForWaiver`、`shouldRejectDecisionAtS40`、`shouldRejectTechnicianDecision` |
| ⑭ | 字段映射 | `decision→repair_order.warranty_status`（`IN_WARRANTY→1`/`OUT_OF_WARRANTY→2`/`WAIVED→3`）、`reason→warranty_basis`、`decidedBy→warranty_decided_by`、`decidedAt→warranty_decided_at`、`warrantyOriginalValue→warranty_original_value` |

---

## 10. `POST /api/orders/{id}/actions` 状态动作统一入口

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/actions`（`Idempotency-Key` 必填）。**唯一的状态迁移入口**（`07 §3.2`） |
| ② | 职责 | 按 `action` 路由到 17 条边之一，执行状态迁移 + 流水 + 副作用（报价/库存/报告），返回新状态与 `allowedActions` |
| ③ | 认证与权限 | 先校验工单的写入范围，再判终态与动作权限。本网点员工受对应动作权限约束，具备该权限的 ADMIN/MGR 可跨网点。权限码见 `api-spec §7`。 |
| ④ | 请求字段 | `action 必填`（13 码闭集）、`expectedVersion 必填 int`、`payload`（按 action 逐字段，见 `api-spec §7`）、`requestId 必填`。**禁止**：`targetStatus`/`fromStatus`/`toStatus`/`status`/`operator`/`role`（→ `400`），`payload` 内含未声明字段（→ `400`，`FAIL_ON_UNKNOWN`） |
| ⑤ | 服务端业务校验 | **校验顺序写死（测试按此断言）**，每步后标注**预期 HTTP**（`ADR-0052`）：<br>1) 幂等（匹配的历史请求仍需通过当前数据范围和动作权限，再返回 `200` 回放 / `409` + `4202 IDEMPOTENCY_IN_PROGRESS` / `422` + `4202 IDEMPOTENCY_KEY_REUSED`）<br>2) 资源存在及当前写入范围（`404`/真实 `403`）<br>3) **终态**（`70`/`80` → **`HTTP 400`** + `4102`，**先于权限**）<br>4) 权限（`403`）<br>5) **边合法**（无匹配 → **`HTTP 400`** + `4101` + `allowedActions[]`）<br>6) `expectedVersion`（不符 → `409` + `4106`）<br>7) 业务前置（→ **`HTTP 200`** + `4103`/`4104`/`4105`/`4107`/`4108`/`4201`）<br>**由此推出两条必测推论**：① **数据范围内终态先于动作权限**（跨范围先返回真 `403`，同范围终态仍为 `400`/`4102`）；② **边非法先于版本冲突**（`S10` 上 `PASS_QC` + 过期 `expectedVersion` → `400`/`4101`，**不是** `409`/`4106`） |
| ⑥ | 状态与动作前置 | 见 `api-spec §7` 逐 action 表与 §7.1（`ROLLBACK_STEP` 5 条边）、§7.2（`QC_RETURN` vs `B4`）、§7.3（NFF 六条） |
| ⑦ | 涉及表与预期变更 | 每次必写：`repair_order`（`status`、`version+1`、按动作的指针/标记列）、`order_status_log`（1 行）。按动作追加：`quote_version`（`5`/`6`）、`part_stock` + `part_stock_txn`（`RELEASE`）、`report_version`（`3`）、`repair_order.repair_note`/`receiver_*`/`signature_attachment_id`/`paid_amount`/`delivered_at`/`warranty_months`/`warranty_end_at`/`cancel_reason_code`/`nff`、`attachment`（交付签名绑定） |
| ⑧ | 事务边界 | **单事务**，含流水与全部副作用。`DELIVER` 必须**一条 UPDATE** 同时写 `status=70` + `delivered_at` + `warranty_end_at` + `receiver_name` + `receiver_phone` + `paid_amount`（`ck_ro_delivered`/`ck_ro_warranty_end` 否则 `ERROR 3819`）；报告草稿 INSERT 同事务 |
| ⑨ | 幂等 / 并发 / 重试 | `scope=order:action`。同键同体 → 回放首次响应（**含首次的 `version`**）；同键异体 → `422 4202`(`IDEMPOTENCY_KEY_REUSED`)；处理中 → `409 4202`(`IDEMPOTENCY_IN_PROGRESS`)；版本过期 → `409 4106`。同键且版本冲突：**先判幂等**（重试不得被误报 `4106`） |
| ⑩ | 返回结构 | `{orderId,statusCode,statusLabel,version,allowedActions[],effects?{quoteVoided,releasedParts,reportDraftId,newOrderId,inspectionFee}}`（`inspectionFee` 仅在 `REFUSE_REPAIR` 返回，供前端展示，**不是入参**）。**失败（`HTTP 400`）时 `data={currentStatus,currentStatusLabel,action,allowedActions[],terminal}`**：`4101` → `terminal=false` + 当前状态允许的动作码；`4102` → `terminal=true` + `allowedActions=[]`（`ADR-0052`）。参数类 `400` 的 `code=400`，`data` 建议同带 `allowedActions[]`（前端可直接禁用按钮） |
| ⑪ | HTTP + 业务码 | `200`/`0`；**`400`**+`4101`/`4102`（**非法状态迁移**，`ADR-0052`：边不匹配/跳阶段/越级/重复动作/错 action 用同起终点/终态收动作）；`400`+`400`（禁止字段/未知 action/`payload` 非法/缺 `action`/带 `targetStatus`）；`403`；`404`；`409`+`4106`/`4202`(处理中)；`422`+`4202`(同键异体)；`409`+`4202`(`CONCURRENT_INSERT_CONFLICT`)；**`200`**+`4103/4104/4105/4107/4108/4201`（业务前置，语义不变） |
| ⑫ | 审计与日志 | `order_status_log`：`event_type` 按动作（1 正向 / 2 退回 / 3 回退 / 4 异常）、`action=动作码`、`from_status`、`to_status`、`reason`（回退/退回/取消必填）、`operator`、`request_id`；`repair_order.updated_by/at`。日志记 `action`、`fromStatus`、`toStatus`、`orderId`（**不记 `payload` 全量**） |
| ⑬ | 自动化测试名 | 14 条非法边/动作清单见 `07 §3.6`（`shouldRejectSkipToQc`、`shouldRejectDeliverFromReceived`、`shouldRejectDuplicateStart`、`shouldRejectReturnAtTerminal`、`shouldRejectRollbackFromCancelled`、`shouldRejectForwardApiForReturn`、`shouldRejectConfirmDraftQuote`、`shouldRejectRepairWithoutWarranty`、`shouldRejectNffWithoutEvidence`、`shouldRejectNffWithConsumedParts`、`shouldRejectNffWithoutPermission`、`shouldRejectQcReturnByTechnician`、`shouldRejectStaleVersion`、`shouldRejectIssuedReportMutation`）+ `shouldRejectTargetStatusPayload`、`shouldReturnAllowedActionsOnIllegal`、`shouldBeIdempotentByRequestId`、`shouldDistinguishQcReturnFromRollback`、**`shouldWriteConfirmedByAndAtInSameUpdate`**（`CONFIRM_QUOTE` 单条 UPDATE 同写三列）、**`shouldRejectConfirmWhenZeroRowsAffected`**（版本非 `SENT` → 0 行 → `4105`）、**`shouldCompleteRepairWithoutQcRound`**（40→50 不要求 `qc_check` 行）、**`shouldRejectPassQcWhenNoRound`**（`PASS_QC` 无轮次 → `4103`）、**`shouldComputeInspectionFeeFromPolicy`**（`REFUSE_REPAIR` 落 `50.00`）、**`shouldRejectClientSuppliedInspectionFee`**（payload 带 `inspectionFee` → `400`） |
| ⑭ | 字段映射 | `action→order_status_log.action`（无对应列，仅流水）、`expectedVersion→repair_order.version`、`COMPLETE_REPAIR.payload.repairNote→repair_order.repair_note`、`DELIVER.payload.receiverName→receiver_name`、`receiverPhone→receiver_phone`、`signatureAttachmentId→signature_attachment_id`、`paidAmount→paid_amount`（实收事实；**应收 `receivableAmount` 是派生值、不落库**，公式见 §12 第 6 行）、`REFUSE_REPAIR` **无 `inspectionFee` 入参**：服务端常量 `INSPECTION_FEE`（`[假设-C]`，首版 `50.00`）→`inspection_fee`（**首版不支持减免**，`C-27`；特批审批不得用于检测费）、`CANCEL_*.payload.cancelReasonCode→cancel_reason_code`、`NFF_CLOSE→nff` |

**`cancelReasonCode` 闭集（`ck_ro_cancel` 1~5，`C4`）**：`1` 客户放弃维修 / `2` 重复报修 / `3` 报价未被接受 / `4` 无法联系客户 / `5` 其他（`reason` 必填说明）。**必填**，缺 → `400`。

**检测费口径（`T-P103` 澄清，`C` / `C-27`）**：`inspection_fee` 由服务端常量 `INSPECTION_FEE`（`[假设-C]`，首版 `50.00`；`≥0` 由常量在启动时自校验保证）计算，**客户端任何入口都不得提供**（`order:cancel` 持有者不得自行定价，否则等于绕过 `quote:discount`/`quote:approve` 的价格管控）。**首版不支持免收/减免**：`REFUSE_REPAIR` 一律写入常量值；`NFF_CLOSE`(E1) 不写（保持默认 `0`，`ADR-0034` NFF 免费）。原因：`approval_record` 无 `purpose`/`amount` 列，若让「特批审批」同时承载"保修特批"与"检测费减免"，一张审批单会同时满足两个前置（已登记 `V9-5`）。

---

## 11. `POST /api/approvals` 审批决策（`C12` 时序的落地点）

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/approvals`（**无** `Idempotency-Key`，见 `api-spec §5.1`） |
| ② | 职责 | 记录一次审批决策（通过/驳回）到 `approval_record`，供 `NFF_CLOSE`/折扣确认/退款/特批 引用 `approvalId` |
| ③ | 认证与权限 | **按 `bizType` 映射**：`1 NFF`→`order:exception_close`；`2 折扣`→`quote:approve`；`3 退款`→`finance:refund`；`4 特批`→`order:waiver`。`bizType=5/6` 端点后置（`api-spec §11.2` **V9-1**：`biz_id` 归属未定，首版由服务层校验） |
| ④ | 请求字段 | `bizType 必填∈{1,2,3,4}`、`bizId 必填`、`decision 必填∈{APPROVED,REJECTED}`、`comment?≤500`。**只读/禁止**：`approver`（=token 主体）、`requestedBy`（服务端推导）、`approvedAt`（服务端赋值） |
| ⑤ | 服务端业务校验 | 目标对象必须存在：`bizType=1/4 → repair_order.id`；`bizType=2 → quote_version.id`；`bizType=3 → after_sales_case.id`（否则 `404`）。`requested_by` 服务端推导 = 目标对象 `created_by`（`quote_version`/`after_sales_case`）或 `repair_order.created_by`（`bizType=1/4`，NFF 场景优先取最近 `diagnosis_revision.created_by`）；`approver = requested_by` → `4107`（自审）；同一 `(bizType,bizId)` 已存在 `decision=1` → `4107`（不得重复通过） |
| ⑥ | 状态与动作前置 | `bizType=1`：订单 `status=30` 且最新诊断 `result=2`（否则 `4104`）；`bizType=2`：报价 `status=1`（`SENT` 后不可再批折扣，`4105`）；`bizType=3`：事件 `status∈{1,2,3}`（否则 `4402`）；`bizType=4`：订单 `status∈{20,30}`（否则 `4103`） |
| ⑦ | 涉及表与预期变更 | `approval_record`（INSERT：`biz_type`、`biz_id`、`requested_by`、`approver`、`decision`、`comment`、`approved_at`）。**不改业务对象**：审批只产生凭据，改状态由后续动作消费 `approvalId` |
| ⑧ | 事务边界 | 单事务（仅 1 行 INSERT + 前置校验读取）。"同一对象只允许一条通过"靠事务内 `SELECT ... FOR UPDATE` 或 `index idx_apr_biz` 上的先查后插（**DDL 无唯一键，DB 不拦重复**，这是已知边界） |
| ⑨ | 幂等 / 并发 / 重试 | 不用幂等键；重复提交同一决策 → 第二次 `4107`（已存在通过决策）。并发两个审批人同时通过 → 极端情况下可能两行（DDL 无唯一键），须靠事务隔离级别 + 复查收敛；**如实记录为已知边界** |
| ⑩ | 返回结构 | `{approvalId,bizType,bizId,decision,approver,approvedAt}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`；`403`（`bizType` 与权限不匹配）；`404`（目标对象不存在）；`200`+`4103`/`4104`/`4105`/`4107`/`4402` |
| ⑫ | 审计与日志 | `approval_record` 全行（含 `requested_by`/`approver`/`approved_at`）；日志记 `bizType`/`bizId`/`decision`/`approver` |
| ⑬ | 自动化测试名 | `shouldRecordApprovalWithDistinctApprover`、`shouldRejectSelfApproval`、`shouldRejectDuplicateApprovedDecision`、`shouldRejectNffApprovalWhenResultNotNff`、`shouldBindNffBizIdToOrderId` |
| ⑭ | 字段映射 | `bizType→approval_record.biz_type`（`NFF→1`/`DISCOUNT→2`/`REFUND→3`/`WAIVER→4`）、`bizId→biz_id`、`decision→decision`（`APPROVED→1`/`REJECTED→2`）、`comment→comment`、`approver→approver`、`requestedBy→requested_by`、`approvedAt→approved_at` |

**审批时序（`C12`，写死，`approval_record.biz_id` 要求目标对象先存在）**

```
① 先建对象（报价 DRAFT / 售后事件 OPEN / 订单已存在）
② 审批人调 POST /api/approvals  → 得到 approvalId（biz_id = 对象 id）
③ 业务动作请求体带 approvalId（NFF_CLOSE / CONFIRM_QUOTE / case CLOSE）
④ 服务端在动作内校验 approval_record(decision=1, biz_id=目标对象) → 缺失/驳回 → 4107
```

> **`bizType=1` 的 `biz_id` 写死为 `repair_order.id`**（不是 `diagnosis_revision.id`）：NFF 结案的对象是订单，审批记录必须能在 `GET /orders/{id}` 关联出来。
>
> **契约来源提示**：本端点是 `T-P103` **新增契约**，`07`/`09` 只定义了 `approval_record` 表与「审批必需」的规则、**未登记该端点**。已在 `api-spec §11.3` **A-1** 登记，由主理人在 design 侧补一行索引 —— 不是「漏读」，是新增。

---

## 12. 动作码总表（`07 §3.2` = 13 个 action / 17 条边；本表由 `api-spec §7` 迁入，`api-spec` 只留指针）

> **边数与 action 数均按 `07 §3.2` 四张表逐行数出**：VALID 6 + RETURN 2 + ROLLBACK 5 + EXCEPTION 4 = **17 条边**；去重后 **13 个 action 码**（`ROLLBACK_STEP` 一个码承载 5 条边）。
> 客户端**只传 `action` + `payload`**；`from` 由服务端按当前状态唯一确定，**禁止**传 `fromStatus`/`toStatus`/`targetStatus`。

| # | action | 边 | 最小权限 | payload（**全部字段**） | 服务端前置（可判定） | 失败码 |
|---:|---|---|---|---|---|---|
| 1 | `START_DIAGNOSIS` | 10→20 | `diagnosis:write` | — | `device.sn != ''`；本单无更早未结束诊断 | 4101 |
| 2 | `SUBMIT_DIAGNOSIS` | 20→30 | `diagnosis:write` | `diagnosisRevisionId` | 诊断版本存在且 `order_id` 匹配（否则 `4103`）；`warranty_status ≠ 0`（否则 `4103`）；**不要求报价已就绪**（`C-30`：报价在 `S30` 才可创建，若作前置则 `20↔30` 闭环死锁；**本处有意偏离 `07 V2` 原文，且 `07 V2` 已由主理人修正为"不要求报价已就绪"**）；本端点**不自动建报价** | 4101/4103 |
| 3 | `CONFIRM_QUOTE` | 30→40 | `quote:confirm` | `quoteVersionId`,`snapshotHash` | 版本 `status=2`；重算 hash 一致；`discount` 超阈值需 `approval_record(decision=1)`。**写侧必须是单条 UPDATE（`C-28`）**：`UPDATE quote_version SET status=3, confirmed_by=:operator, confirmed_at=NOW(3) WHERE id=:vid AND status=2;`（0 行 → `4105`）—— `ck_qv_confirmed` 要求 `status=3` 时 `confirmed_by`/`confirmed_at` 非空，**分两步写或漏写必 `3819`→`500`** | 4105/4107 |
| 4 | `COMPLETE_REPAIR` | 40→50 | `repair:write` | `repairNote`（≤1000，可空） | `repairNote` 合法；**未结预留 = 0**，判据为**台账聚合为空**（`C-11`，`part_usage.reserved_qty` 是**累计值不得当判据**）：`SELECT part_id, SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END) AS outstanding FROM part_stock_txn WHERE order_id=? GROUP BY part_id HAVING outstanding > 0;` → 必须返回空集。**不要求 `qc_check` 行已落库**（质检清单由服务端常量 `CHECK_CODES` 保证；质检在进入 50 后由 `POST /qc` 提交 —— `T-P103` 澄清，避免 40↔50 互锁） | 4101/4103 |
| 5 | `PASS_QC` | 50→60 | `qc:inspect` | `qcCheckId` | 存在 `result=1` 的轮次且为指定 `qcCheckId`（无 `conclusion=3`、无 `conclusion=2`）；**无任何轮次 → `4103`** | 4101/4103 |
| 6 | `DELIVER` | 60→70 | `order:deliver` | `receiverName`,`receiverPhone`,`signatureAttachmentId`,`paidAmount`（**实收值**） | **应收（服务端算，`C-02`）**：`receivable = (warranty_status IN (1,3)) ? 0 : COALESCE((SELECT amount_gross FROM quote_version WHERE order_id=? AND status=3 ORDER BY version_no DESC LIMIT 1), 0) + inspection_fee`（`1=IN_WARRANTY` 与 `3=WAIVED` **都免收**：特批在保不应被要求付全款，`C-34`）；`paidAmount >= receivable`（`BigDecimal.compareTo`，入参字符串金额），不足 → `4103` 且 `data.receivableAmount`；签名附件已绑定本单（`biz_type=3 AND biz_id=order.id`）。**`paid_amount` 只落客户端提交的实收值，此后不参与任何计算** | 4101/4103 |
| 7 | `QC_RETURN` | 50→40 | `qc:return` | `qcCheckId`,`reason`（必填） | 该轮 ≥1 项 `conclusion=2` | 4101/4103 |
| 8 | `REQUEST_MORE_DIAGNOSIS` | 30→20 | `diagnosis:write` | `reason`（必填） | 报价未 `CONFIRMED` | 4101/4103 |
| 9 | `ROLLBACK_STEP` | 20→10 / 30→20 / 40→30 / 50→40 / 60→50 | `order:rollback` | `reason`（必填）、`secondConfirm?`（**仅 B3 且已消耗配件时必填 `true`**，缺 → `4108`） | 见 §12.1（4 条附带副作用） | 4101/4102/4108 |
| 10 | `NFF_CLOSE` | 30→60 | **执行** `diagnosis:write`（`TECH`）+ **审批** `order:exception_close`（`MGR`/`ADMIN`，落到 `approval_record`） | `diagnosisRevisionId`,`approvalId` | `07 §3.4` N1~N6 六条；且 `approval_record(biz_type=1, biz_id=本单, decision=1)` 存在且审批人具备 `order:exception_close` | 4104/4105/4107 |
| 11 | `REFUSE_REPAIR` | 30→80 | `order:cancel` | `reason`,`cancelReasonCode`（**无 `inspectionFee`**：服务端**一律**按常量 `INSPECTION_FEE`=50.00 写入 `inspection_fee`） | `cancelReasonCode` ∈1~5（`reason` 必填）。**首版不支持检测费减免**（`C-27`：「保修特批」是 `approval_record` 的专有语义，不得被复用为减免凭据） | 4101/4103 |
| 12 | `CANCEL_EARLY` | 10→80 | `order:cancel` | `reason`,`cancelReasonCode`,`secondConfirm`（**必须 `true`**） | 无预留；`secondConfirm≠true` → `400`（`07 E3` 要求二次确认，`P2`） | 4101 |
| 13 | `CANCEL_DIAGNOSING` | 20→80 | `order:cancel` | `reason`,`cancelReasonCode` | 有预留 → 同事务先 `RELEASE`（`reason_code=2`） | 4101/4201 |

**`CONFIRM_QUOTE` 写侧硬约束（`C-28`，与 `api-spec §6.3` 同源）**：确认报价必须用**一条** `UPDATE` 同时写三列，缺一列必触发 `ck_qv_confirmed`（`3819`→`500`）：

```sql
UPDATE quote_version SET status=3, confirmed_by=:operator, confirmed_at=NOW(3)
 WHERE id=:vid AND status=2;   -- 0 行 → 4105
```

**测试**：`shouldWriteConfirmedByAndAtInSameUpdate`、`shouldRejectConfirmWhenZeroRowsAffected`。

**统一返回**（成功）：`{orderId,status,statusLabel,version,allowedActions[]}`，`version` = 本次更新后的 `repair_order.version`。
**失败（`HTTP 400` + `4101`/`4102`，`ADR-0052`）**：`data` 必须含 `{currentStatus,currentStatusLabel,action,allowedActions[],terminal}`（`07 §3.3 A4`）——`4101`（边不匹配）时 `allowedActions` 为**当前状态允许的动作码**，`4102`（终态）时为空且 `terminal=true`。参数类失败（缺 `action`/带 `targetStatus`）为 `HTTP 400` + `code=400`（**不是** `4101`）。
**审计**（`order_status_log`）：`event_type` 取值 = 1 正向（#1~#6）/ 2 退回（#7、#8）/ 3 回退（#9）/ **4 异常（#10~#13）** / 5 售后（不由 `/actions` 产生）/ 6 字段变更（仅 `PATCH`、`warranty-decisions`）；`action` 列写动作码字符串；`reason` 回退/退回/异常/取消必填；`request_id` 取请求体 `requestId`；`field_diff` 仅 `field_diff` 类流水用。**逐边映射的唯一权威表见 `docs/design/11-p2-core-loop-arch.md §2.2`**（17 行，含 `event_type`/`reason` 必填性/权限码），本处只给口径不重复。

### 12.1 `ROLLBACK_STEP` 的 5 条边（**同 action 不同起点，服务端按当前状态唯一确定**）

| 组 | 边 | 附加副作用（同事务） | 备注 |
|---|---|---|---|
| B1 | 20→10 | 无 | — |
| B2 | 30→20 | 草稿报价 → `status=5 void_reason=1`；`quote_status=0`；`current_quote_version_id=NULL`；若有 `RESERVE` 流水 → `RELEASE`（`reason_code=1`） | 释放原因"报价作废" |
| B3 | 40→30 | 报价 → `status=5 void_reason=4`；`quote_status=1`；`current_quote_version_id=NULL`；**已消耗配件不回滚**（`P-I5`）；**已消耗配件存在时需 `secondConfirm=true`**，缺 → `4108` | 唯一使用 `4108` 的地方 |
| B4 | 50→40 | 保留质检轮次（`result` 不变） | — |
| B5 | 60→50 | 本单 `status=1` 的报告 → `status=3 void_reason='B5 rollback'` | 触发器允许 `1→3` |

### 12.2 `QC_RETURN` 与 `B4` 同为 50→40 的区分（**必须由 action 区分，不由边区分**）

| 维度 | `QC_RETURN` | `ROLLBACK_STEP`(B4) |
|---|---|---|
| 语义 | 上一环节**否定**（质检不合格） | 操作失误**纠错**（误点 `PASS_QC`） |
| 权限 | `qc:return` | `order:rollback` |
| 前置 | 该轮存在 `conclusion=2` | 无额外前置（当前态 50 即合法） |
| `reason` | 必填 | 必填 |
| `event_type` | 2 退回 | 3 回退 |
| 副作用 | 保留质检轮次，下轮 `round_no+1` | 保留质检轮次 |

**测试**：`shouldDistinguishQcReturnFromRollback`（同 `50`，两个 action 都可执行时各自成功且 `event_type` 不同）。

### 12.3 NFF 六条前置的判定来源（`07 §3.4`）

| # | 条件 | 判定 SQL 依据 |
|---|---|---|
| N1 | 当前状态 = 30 | `repair_order.status` |
| N2 | 当前诊断 `result=2` | `diagnosis_revision.result`（经 `current_diagnosis_revision_id`） |
| N3 | 该版本关联证据附件 ≥ 1 | `attachment WHERE biz_type=1 AND biz_id = diagnosis_revision.id` —— **只在"已改绑到本版 `revision.id`"后才计入**（`C-01`；仍在 `order.id` 证据池或 `biz_id=0` 暂存态的图**不计入**） |
| N4 | `qc_required=0` | `diagnosis_revision.qc_required` |
| N5 | 已耗件数 = 0 且无未结预留 | `part_usage.consumed_qty = 0`（累计值）**且**台账聚合 `SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END) = 0`（`C-11`：不用 `reserved_qty` 判未结） |
| N6 | 报价 ∈ {未生成, 已作废} | `quote_status=0` 或 `current_quote_version_id IS NULL` |

> `attachment.biz_type=1` 的 `biz_id` 指向 `diagnosis_revision.id`（**不是 `order_id`**）—— 这是 `biz_type` 唯一确定的绑定规则，见 `endpoints-order.md §6`。


---

## 13. 本册与 DDL 的偏差自查（逐条核对 `V1~V8`）

| 检查项 | 结论 |
|---|---|
| 是否出现 DDL 不存在的列 | **否**。`repair_order` 无 `remark`/`payment_method`/`total_amount`，本册未使用 |
| `quote_version` 无 `remark` | 本册不含报价写端点（见 `endpoints-quote-part.md` §1） |
| `diagnosis_revision` 无触发器 | 已如实写入 §6 "已知边界" |
| `approval_record` 无唯一键 | 已如实写入 §11 ⑧⑨ |
| `order_status_log` 无唯一键 | 已用于 `PATCH` 的 N 行流水设计（§5 ⑧） |
