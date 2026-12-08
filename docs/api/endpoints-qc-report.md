# 端点册 · 质检 / 报告 / 售后 / 附件

> 上游：`docs/api/api-spec.md`。列级权威：`db/migrations/V1~V8` + `docs/design/09-db-schema.md`；快照口径 `09 §1.7`；报告不变量 `07 §4.5`。
> 实现状态（2026-11-02 `T-P310` 后）：本册 **10 个端点全部已实现**（质检 1 + 报告 4 + 售后 3 + **附件上传 1 + 附件下载 1**）。
> 附件两条端点的安全边界见 `ADR-0061`：上传按魔术字节判类型、下载按归属反查工单鉴权、`storage_key` 永不出网。
> 售后事件的实现口径与已知边界见 `docs/test/2026-10-29-t-p211-after-sales-case.md §4`；其中 §8 ⑤「`CS`/`FIN` 全网点只读」与 §6 ③「`CS` 持 `after_sales:create/handle`（可写）」自相矛盾，实现按 `OrderAccessGuard` 统一口径（`CS` 本网点）并已登记。
> **本册 10 个端点**：`POST /orders/{id}/qc`、`POST /orders/{id}/reports`、`POST .../reports/{vid}/issue`、`GET /api/reports/{id}`、`GET /api/reports/{id}/content`、`POST /api/after-sales-cases`、`POST /api/after-sales-cases/{id}/actions`、`GET /api/after-sales-cases`、`POST /api/attachments`、`GET /api/attachments/{id}`。

**出网枚举**：`qcResult` `ONGOING(0)/PASSED(1)/FAILED(2)`；`conclusion` `PASS(1)/FAIL(2)/PENDING(3)`；`reportStatus` `DRAFT(1)/ISSUED(2)/VOID(3)`；`caseType` `REWORK(1)/REFUND(2)/COMPLAINT(3)/DISPUTE(4)`；`caseStatus` `OPEN(1)/PROCESSING(2)/WAIT_CUSTOMER(3)/CLOSED(4)/REJECTED(5)`；`bizType`（附件）`DIAGNOSIS(1)/QC(2)/DELIVERY_SIGN(3)/AFTER_SALES(4)/CUSTOMER_ID(5)`。

---

## 1. `POST /api/orders/{id}/qc` 提交质检轮次

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/qc`（`Idempotency-Key` 必填） |
| ② | 职责 | 新开一个质检轮次（`round_no+1`），批量写 `qc_item`，由明细**派生** `qc_check.result` |
| ③ | 认证与权限 | `qc:inspect`（`QC`/`MGR`/`ADMIN`） |
| ④ | 请求字段 | `items 必填（覆盖必检项闭集，无重复）`：`{checkCode 必填≤32, checkName 必填≤128, expected?≤255, actual?≤255, conclusion 必填∈{PASS,FAIL,PENDING}, remark?≤500}`；`remark?≤500`（轮次备注）；`attachmentIds?[]`；`requestId 必填`。**只读/禁止**：`result`（**派生值，不接受客户端输入**）、`roundNo`、`inspector`（=token 主体）、`checkedAt`（服务端赋值）、`orderId` |
| ⑤ | 服务端业务校验 | ① `checkCode` 在本请求内唯一（否则 `400`，对齐 `uk_qci_check_code`）；② `conclusion=FAIL` 时 `remark` 必填（否则 `400`，对齐 `ck_qci_fail_remark`）；③ **必检项覆盖度**：请求的 `checkCode` 集合必须 ⊇ 服务端常量 `CHECK_CODES`（首版 6 项），缺项 → `4103` 且 `data.missingCodes[]`（`AGENTS §7.2`：未录入=阻断，不静默通过）；④ 请求含闭集外的 `checkCode` → `400`；⑤ `attachmentIds` 绑定规则：`biz_id=0 AND uploaded_by=本人 AND biz_type=2`（否则 `403`） |
| ⑥ | 状态与动作前置 | 订单 `status=50`（`40` → `4101` 未完成维修；`60+` → `4101`；`70`/`80` → `4102`）。**时序澄清（`T-P103`）**：质检轮次在**进入 `50` 之后**提交 —— `COMPLETE_REPAIR`(40→50) **不要求** `qc_check` 行已存在（否则 40↔50 互锁），质检清单由服务端常量 `CHECK_CODES` 保证；`PASS_QC` 才要求存在 `result=1` 的轮次。**同轮不可覆盖**：`round_no` 每次自增，已提交轮次只读（`07 §3.5`：质检轮次已提交不可覆盖，退回后开新一轮） |
| ⑦ | 涉及表与预期变更 | `qc_check`（INSERT：`round_no=COALESCE(MAX(round_no),0)+1`、`result` 派生、`inspector`、`checked_at`）、`qc_item`（INSERT N 行）、`attachment`（`biz_id: 0 → qc_check.id`，`biz_type=2`）、`idempotency_record` |
| ⑧ | 事务边界 | 单事务：先 INSERT `qc_check`（拿到 id）→ 再 INSERT `qc_item` → 再绑定附件。`ck_qc_checked` 要求 `result≠0` 时 `inspector`+`checked_at` 非空，故 INSERT 时一并写全（**不许先插 `result=0` 再 UPDATE**） |
| ⑨ | 幂等 / 并发 / 重试 | `scope=qc:submit`。**本端点不改 `repair_order` → 不要求 `expectedVersion`、不递增 `version`**（`C-08`）。并发两轮：`uk_qc_order_round` 抛 `1062` → 事务内重算 `round_no` 重试 1 次；仍冲突 → `409`+`4202`+`data.reason="CONCURRENT_INSERT_CONFLICT"`（客户端重读后重试，`C-03`） |
| ⑩ | 返回结构 | `{qcCheckId,roundNo,result,resultLabel,failedItems:[{checkCode,remark}],pendingItems:[{checkCode}]}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（重复 `checkCode`/FAIL 缺 `remark`/非法枚举）；`403`；`404`；`200`+`4101`/`4102`/`4103`；`422`+`4202`(`IDEMPOTENCY_KEY_REUSED`)；`409`+`4202`(`IDEMPOTENCY_IN_PROGRESS`/`CONCURRENT_INSERT_CONFLICT`)；`409`+`4106` |
| ⑫ | 审计与日志 | `qc_check.created_by/at`、`qc_item.created_by/at`；日志记 `qcCheckId`、`roundNo`、`result`、`failedCount`、`pendingCount` |
| ⑬ | 自动化测试名 | `shouldSubmitQcRoundWithDerivedResult`、`shouldDerivePassedWhenAllConclusionPass`、`shouldDeriveOngoingWhenAnyPending`、`shouldDeriveFailedWhenAnyFail`、`shouldRejectMissingRequiredCheckCode`、`shouldRejectFailWithoutRemark`、`shouldRejectQcAtS40` |
| ⑭ | 字段映射 | `items[].checkCode→qc_item.check_code`、`checkName→check_name`、`expected→expected`、`actual→actual`、`conclusion→conclusion`（`PASS→1/FAIL→2/PENDING→3`）、`items[].remark→qc_item.remark`、`remark→qc_check.remark`、`roundNo→round_no`、`result→result`、`inspector→inspector`、`checkedAt→checked_at` |

**`result` 派生规则（`09 §3.18`，写死，不接受客户端传值）**

| 明细情况 | `result` |
|---|---|
| 至少 1 项 `conclusion=2 FAIL` | `2 FAILED` |
| 无 `FAIL`，且至少 1 项 `conclusion=3 PENDING` | `0 ONGOING`（**存在待判定时必须保持 0**；`trg_qc_check_bu` 会拒绝 `result=1` + 存在 `conclusion=3`） |
| 全部 `conclusion=1 PASS` | `1 PASSED` |

> **必检项闭集的存放位置**：全库**没有**定义 `check_code` 闭集的表（无 `qc_template`），首版为**服务层常量 `CHECK_CODES`（6 项，代码内定义）**，"必检项齐全"**只能在服务层校验，不是数据库保证**。已登记为 `api-spec §11.2` **V9-2**（是否建 `qc_template`）。

---

## 2. `POST /api/orders/{id}/reports` 生成报告草稿

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/reports`（`Idempotency-Key` 必填） |
| ② | 职责 | 读取**当前**诊断 / **已确认**报价 / 质检 / 交付，生成不可变快照 `snapshot_json` + `content_hash`，落 `status=1 DRAFT` |
| ③ | 认证与权限 | `report:generate`（`CS`/`MGR`/`ADMIN`） |
| ④ | 请求字段 | `requestId 必填`；`templateCode?`（**只读**：`NFF` 单必须 `NFF`、其余 `NORMAL`，由服务端按 `repair_order.nff` 决定，客户端传值被忽略）。**禁止**：`snapshotJson`、`contentHash`、`reportNo`、`versionNo`、`status`、`diagnosisRevisionId`/`quoteVersionId`/`qcCheckId`（**三列由服务端按当前指针写入，客户端提供即为伪造**） |
| ⑤ | 服务端业务校验 | `nff=1` → `template_code=NFF` 且 `quote_version_id`/`qc_check_id` 必须为 NULL（NFF 单无报价无质检）；`nff=0` → 必须有 `current_diagnosis_revision_id`，且 `current_quote_version_id` 指向 `status=3 CONFIRMED`（否则 `4103`）；质检轮次须存在且 `result=1`（否则 `4103`） |
| ⑥ | 状态与动作前置 | 订单 `status ∈ {60,70}`（`50` 及以前 → `4101`；`80` → `4102`）。**`60` 生成草稿与 `DELIVER` 自动生成草稿都合法**（`C11`） |
| ⑦ | 涉及表与预期变更 | `report_version`（INSERT 或 UPDATE 已有草稿）、`repair_order.current_report_version_id`、`idempotency_record` |
| ⑧ | 事务边界 | 单事务。**同一订单最多 1 个草稿**（服务层约束：DDL 无"单草稿"唯一键，`uk_rv_order_ver` 只管版本号唯一）：<br>· 已存在 `status=1` → **原地重建同版本号**（触发器允许 DRAFT 改内容）<br>· 否则 INSERT `version_no = COALESCE(MAX(version_no),0)+1` |
| ⑨ | 幂等 / 并发 / 重试 | `scope=report:generate`。**必须带 `expectedVersion`**（本端点改 `repair_order.current_report_version_id` → `version+1`；0 行 → `409`+`4106`，`C-08`）。并发两次生成：`uk_rv_order_ver` 抛 `1062` → 重试 1 次（此时走"原地重建"分支）；仍冲突 → `409`+`4202`+`data.reason="CONCURRENT_INSERT_CONFLICT"` |
| ⑩ | 返回结构 | `{reportId,reportNo,versionNo,status:"DRAFT",templateCode,contentHash,traces:{diagnosisRevisionId,quoteVersionId,qcCheckId}}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（客户端传只读字段）；`403`；`404`；`200`+`4101`/`4102`/`4103`；`422`+`4202`(`IDEMPOTENCY_KEY_REUSED`)；`409`+`4202`(`IDEMPOTENCY_IN_PROGRESS`/`CONCURRENT_INSERT_CONFLICT`)；`409`+`4106` |
| ⑫ | 审计与日志 | `report_version.generated_by/generated_at`、`created_by/at`；`repair_order.current_report_version_id`；日志记 `reportId`、`versionNo`、`templateCode`、`contentHash` |
| ⑬ | 自动化测试名 | `shouldGenerateDraftWithThreeTraceColumns`、`shouldReuseExistingDraftInsteadOfCreatingSecond`、`shouldUseNffTemplateWithoutQuoteAndQc`、`shouldRejectGenerateAtS50`、`shouldRejectClientSuppliedSnapshotHash` |
| ⑭ | 字段映射 | `reportNo→report_version.report_no`、`versionNo→version_no`、`status→status`、`templateCode→template_code`、`templateVersion→template_version`（首版常量 `"1"`）、`snapshotJson→snapshot_json`、`contentHash→content_hash`、`generatedBy→generated_by`、`generatedAt→generated_at`、`traces.*→diagnosis_revision_id/quote_version_id/qc_check_id`、`currentReport→repair_order.current_report_version_id` |

**`report_no` 规则（`C11`）**：口径与订单号同源（`C-13`：`branch` 单一计数器 + 前缀区分，SQL 见 `endpoints-order §1 ⑧`）。`WG` + `yyyyMMdd` + 6 位当日序号；**每一版都是新号**（`uk_rv_report_no` 版本级唯一）；`supersedes_version_id` 指向被更正的前一版。`version_no` 递增，**不回收作废版本的号**。

**`snapshot_json` 字段清单（`07 §4.5 R-I2`，全集且仅此；规范化遵循 `09 §1.7`）**

```
specVersion, reportNo, versionNo, templateCode, templateVersion,
orderId, orderNo, customerId, deviceId, deviceBrand, deviceModel, deviceSn,
diagnosis{revisionId, revisionNo, faultType, result, symptom, rootCause, suggestedAction},
quote{versionId?, versionNo?, amountNet?, taxAmount?, amountGross?},     // NFF 单省略整块
repairNote?, parts[{partId, name, unit, qty, unitPrice}],
qc{checkId?, roundNo?, result?, items[{checkCode, checkName, expected, actual, conclusion}]},
delivery{deliveredAt?, receiverName?, inspectionFee, paidAmount?, warrantyMonths?, warrantyEndAt?},
generatedBy, generatedAt
```
- 空值**省略键**；金额 2 位字符串；时间 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`；**数组保持业务顺序、一律不排序**（`09 §1.7` 第 5 条：顺序本身是信息；`parts` 按报价行序、`qc.items` 按录入序，**不得**为"稳定输出"改成按 `partId`/`checkCode` 排序，那样会与 `content_hash` 的复算口径冲突）。
- `content_hash = lower(hex(SHA-256(UTF-8 bytes of 规范化 JSON)))`，`CHAR(64)`。
- **禁止**在快照里放内部备注/审批意见/成本价（快照会对客户出网）。

---

## 3. `POST /api/orders/{id}/reports/{vid}/issue` 签发报告

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/orders/{id}/reports/{vid}/issue`（`Idempotency-Key` 必填） |
| ② | 职责 | `DRAFT → ISSUED`，落签发人/时间，之后内容永久冻结 |
| ③ | 认证与权限 | `report:issue`（`QC`/`MGR`/`ADMIN`） |
| ④ | 请求字段 | 空体。**禁止**：任何快照/内容字段（签发不改内容） |
| ⑤ | 服务端业务校验 | 报告属于本单（否则 `404`）；重算 `content_hash` 与库内一致（否则 `4102`：快照被篡改，不得签发） |
| ⑥ | 状态与动作前置 | `vid.status=1`（`2`/`3` → `4102`）；订单 `status ∈ {60,70}` |
| ⑦ | 涉及表与预期变更 | `report_version`（`status 1→2`、`issued_by`、`issued_at`；`ck_rv_issued` 要求两列同写） |
| ⑧ | 事务边界 | 单事务；条件更新 `UPDATE report_version SET status=2, issued_by=?, issued_at=? WHERE id=? AND status=1`（**0 行 → `4102`**，不是 `500`） |
| ⑨ | 幂等 / 并发 / 重试 | `scope=report:issue`。并发两次签发：第二次 0 行 → `4102` |
| ⑩ | 返回结构 | `{reportId,reportNo,status:"ISSUED",issuedBy,issuedAt,contentHash}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`403`；`404`；`200`+`4101`/`4102`；`422`+`4202`(`IDEMPOTENCY_KEY_REUSED`/`BIZ_KEY_CONFLICT`)；`409`+`4202`(`IDEMPOTENCY_IN_PROGRESS`/`CONCURRENT_INSERT_CONFLICT`)；`409`+`4106` |
| ⑫ | 审计与日志 | `report_version.issued_by/at`、`updated_by/at`；日志记 `reportId`、`reportNo`、`issuedBy` |
| ⑬ | 自动化测试名 | `shouldIssueDraftReportAndFreezeContent`、`shouldRejectIssueTwice`、`shouldRejectIssueWhenHashMismatch`、`shouldRejectIssueByCsRole` |
| ⑭ | 字段映射 | `status→report_version.status`（`2`）、`issuedBy→issued_by`、`issuedAt→issued_at` |

> **签发后修改业务数据不会回溯报告**（`R-I4`）：`GET /orders/{id}` 显示新值，`GET /reports/{id}` 仍是签发时快照。更正只能新版本（`version_no+1`），旧版 `VOID`（`status=3` + `void_reason`）。

---

## 4. `GET /api/reports/{id}` 报告元数据 + 快照

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/reports/{id}` |
| ② | 职责 | 返回报告元数据、三列追溯 id、`content_hash`、`snapshot_json` |
| ③ | 认证与权限 | `report:read` / 客户 `order:read:self`（须报告所属订单客户 = token 主体，且报告 `status=2`；草稿对客户 `404`） |
| ④ | 请求字段 | 路径 `id`。**禁止**：`verifyHash=false`（校验不支持关闭） |
| ⑤ | 服务端业务校验 | 存在（否则 `404`）；出网前**重算 `content_hash`**，与库内不一致 → `4102`（`data.expectedHash/actualHash`） |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与预期变更 | 只读 `report_version`。**零写入** |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 / 重试 | 无需幂等键 |
| ⑩ | 返回结构 | `{reportId,reportNo,orderId,versionNo,status,statusLabel,templateCode,templateVersion,contentHash,traces:{diagnosisRevisionId,quoteVersionId,qcCheckId},supersedesVersionId?,generatedBy,generatedAt,issuedBy?,issuedAt?,voidReason?,snapshot:{...}}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`403`；`404`（含客户读草稿）；`200`+`4102`（hash 不一致） |
| ⑫ | 审计与日志 | 不写业务表；日志记 `reportId`、`contentHash` 校验结果 |
| ⑬ | 自动化测试名 | `shouldReturnReportMetadataWithTraces`、`shouldDetectTamperedSnapshot`、`shouldHideDraftReportFromCustomer` |
| ⑭ | 字段映射 | `reportNo→report_version.report_no`、`status→status`、`contentHash→content_hash`、`traces.*→diagnosis_revision_id/quote_version_id/qc_check_id`、`supersedesVersionId→supersedes_version_id`、`voidReason→void_reason`、`snapshot→snapshot_json` |

---

## 5. `GET /api/reports/{id}/content` 报告正文（下载/渲染）

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/reports/{id}/content` |
| ② | 职责 | 由 `snapshot_json` 渲染报告正文（**前端只是渲染器，服务端是唯一出网来源**） |
| ③ | 认证与权限 | `report:read` / 客户 `order:read:self`（仅 `status=2`） |
| ④ | 请求字段 | 路径 `id`。**禁止**：`format`（首版只 `html`；PDF 后置，传其他值 → `400`） |
| ⑤ | 服务端业务校验 | **渲染前重算 `content_hash`**：不一致 → `4102`（`C20`），**不渲染**；未签发（`status=1`）→ 允许渲染但加 `X-Report-Status: DRAFT` 头且对客户 `404` |
| ⑥ | 状态与动作前置 | 无（`status=3 VOID` 仍可下载，加 `X-Report-Status: VOID` 头） |
| ⑦ | 涉及表与预期变更 | 只读 `report_version`。**零写入** |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 / 重试 | 无需幂等键；`Content-Type` 固定 |
| ⑩ | 返回结构 | **非 JSON**：`Content-Type: text/html; charset=utf-8`、`Content-Disposition: inline; filename="WG20261027000001.html"`；正文为 HTML 文档。失败时**回到 JSON** `{code,msg,data}` |
| ⑪ | HTTP + 业务码 | `200`（HTML）；`400`（`format`）；`403`；`404`；`200`+`4102`（hash 不一致，JSON 体） |
| ⑫ | 审计与日志 | 不写业务表；日志记 `reportId`、`reportNo`、`userId`、`status` |
| ⑬ | 自动化测试名 | `shouldRenderHtmlWithInlineDisposition`、`shouldRejectRenderingTamperedSnapshot`、`shouldMarkDraftContentWithHeader` |
| ⑭ | 字段映射 | 正文 ← `report_version.snapshot_json`；`filename` ← `report_no`；`X-Report-Status` ← `status` |

> **PDF 未实现**（`07 §9` U4，`[假设-D]`）：首版只有 HTML。若将来加 PDF，必须保留 `content_hash` 校验与上述头。

---

## 6. `POST /api/after-sales-cases` 创建售后事件

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/after-sales-cases`（`Idempotency-Key` 必填） |
| ② | 职责 | 在已交付/已取消单上开售后事件（返修/退款/投诉/质保争议），原单**永不改状态**（`A-I1`） |
| ③ | 认证与权限 | `after_sales:create`；**`type=REFUND` 另需 `finance:refund`**（否则 `403`） |
| ④ | 请求字段 | `orderId 必填`、`type 必填∈{REWORK,REFUND,COMPLAINT,DISPUTE}`、`reason 必填 1~500`、`refundAmount?`（**`type=REFUND` 必填**，`C6`）、`attachmentIds?[]`、`requestId 必填`。**禁止**：`status`、`activeCase`、`newOrderId`、`approvalId`（审批在 `CLOSE` 阶段，见 `endpoints-order.md §11` 时序）、`caseNo` |
| ⑤ | 服务端业务校验 | `type=REFUND`：`refundAmount` 必须非空（否则 `400`，对齐 `ck_asc_refund` 的 INSERT 约束）；`0 < refundAmount ≤ repair_order.paid_amount`（`paid_amount IS NULL` → `4103`；超限 → `4401`，跨表校验只在服务层）；`type≠REFUND` 而传 `refundAmount` → `400`（`ck_asc_refund` 要求非退款单该列必须 NULL）；`attachmentIds` 绑定 `biz_type=4` |
| ⑥ | 状态与动作前置 | 原单 `status ∈ {70,80}`（否则 `4103`）；同单同类型已有活跃事件（`status∈{1,2,3}`）→ `4402`（`uk_asc_active` 兜底，`1062` → `4402`） |
| ⑦ | 涉及表与预期变更 | `after_sales_case`（INSERT：`case_no` = `SH` + `yyyyMMdd` + 6 位，**每事件新号，口径同 `C-13`**（`branch` 单一计数器，SQL 见 `endpoints-order §1 ⑧`）；`status=1`、`opened_at`、`refund_amount`）、`attachment`（`biz_id: 0 → case.id`，`biz_type=4`）、`idempotency_record`。**不写 `repair_order`**（`A-I1`） |
| ⑧ | 事务边界 | 单事务：INSERT case → 绑定附件。`active_case` 生成列由 `status` 派生，不手写 |
| ⑨ | 幂等 / 并发 / 重试 | `scope=case:create`。并发同类型：`uk_asc_active` 抛 `1062` → `4402`（**不是** `4202`：这是业务状态而非幂等键冲突） |
| ⑩ | 返回结构 | `{caseId,caseNo,orderId,type,status:"OPEN",refundAmount?,openedAt}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（退款无金额/非退款传金额）；`403`（缺 `finance:refund`）；`404`；`200`+`4103`/`4401`/`4402`；`422`+`4202`(`IDEMPOTENCY_KEY_REUSED`/`BIZ_KEY_CONFLICT`)；`409`+`4202`(`IDEMPOTENCY_IN_PROGRESS`/`CONCURRENT_INSERT_CONFLICT`)；`409`+`4106` |
| ⑫ | 审计与日志 | `after_sales_case.created_by/at`、`opened_at`；日志记 `caseId`、`orderId`、`type`、`refundAmount` |
| ⑬ | 自动化测试名 | `shouldCreateRefundCaseWithAmount`、`shouldRejectRefundWithoutAmount`、`shouldRejectRefundOverPaidAmount`、`shouldRejectSecondActiveCaseOfSameType`、`shouldRejectCaseOnUndeliveredOrder`、`shouldRejectNonRefundCaseWithAmount` |
| ⑭ | 字段映射 | `orderId→after_sales_case.order_id`、`type→type`（`REWORK→1/REFUND→2/COMPLAINT→3/DISPUTE→4`）、`reason→reason`、`refundAmount→refund_amount`、`caseNo→case_no`、`status→status`、`openedAt→opened_at` |

---

## 7. `POST /api/after-sales-cases/{id}/actions` 售后事件流转

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/after-sales-cases/{id}/actions`（`Idempotency-Key` 必填） |
| ② | 职责 | 售后小状态机流转：`START/WAIT/RESUME/CLOSE/REJECT`；`REWORK` 的 `CLOSE` 派生新报修单 |
| ③ | 认证与权限 | `after_sales:handle`；**`type=REFUND` 的 `CLOSE` 另需 `finance:refund`**；**`type=REWORK` 的 `CLOSE` 另需 `order:create`**（派生新单） |
| ④ | 请求字段 | `action 必填∈{START,WAIT,RESUME,CLOSE,REJECT}`；`reason?`（`REJECT` 必填 1~500）；`closeNote?`（`CLOSE` 必填 1~500）；`approvalId?`（`REFUND` 的 `CLOSE` 必填）；`requestId 必填`。**禁止**：`status`/`targetStatus`/`newOrderId`/`orderId` |
| ⑤ | 服务端业务校验 | 边表：`START 1→2`、`WAIT 2→3`、`RESUME 3→2`、`CLOSE 2\|3→4`、`REJECT 1\|2→5`（`09 §4.9`）；`CLOSE` 必须 `closeNote`（`ck_asc_closed`）；`REFUND` 的 `CLOSE` 必须 `approvalId` 且 `approval_record(biz_type=3, biz_id=case.id, decision=1)`（否则 `4107`）；`REWORK` 的 `CLOSE` 生成新单：`repair_order` INSERT（`status=10`、`related_order_id=原单`、`source_case_id=case.id`、同 `customer_id`/`device_id`、新 `order_no`）+ 回填 `case.new_order_id` |
| ⑥ | 状态与动作前置 | 事件 `status∈{1,2,3}`（`4`/`5` → `4402`，且 `trg_after_sales_case_bu` 会拒绝终态任何列变更）；每条边见 ⑤ |
| ⑦ | 涉及表与预期变更 | `after_sales_case`（`status`、`closed_at`、`close_note`、`approval_id`、`new_order_id`）、`order_status_log`（**原单只读，不写**；新单写 `event_type=1` 建单流水）、`repair_order`（仅 `REWORK` 新建一行） |
| ⑧ | 事务边界 | 单事务；条件更新 `UPDATE after_sales_case SET ... WHERE id=? AND status=?`（**0 行 → `4402`**）。`REWORK` 的新单 INSERT 与 `new_order_id` 回填同事务（否则出现"新单存在但无法追溯"的孤儿） |
| ⑨ | 幂等 / 并发 / 重试 | `scope=case:action`。并发两次 `CLOSE`：第二次 0 行 → `4402` |
| ⑩ | 返回结构 | `{caseId,status,statusLabel,closedAt?,newOrderId?,approvalId?}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（缺 `reason`/`closeNote`）；`403`（缺对应权限）；`404`；`200`+`4107`（退款无审批）/`4402`；`422`+`4202`(`IDEMPOTENCY_KEY_REUSED`/`BIZ_KEY_CONFLICT`)；`409`+`4202`(`IDEMPOTENCY_IN_PROGRESS`/`CONCURRENT_INSERT_CONFLICT`)；`409`+`4106` |
| ⑫ | 审计与日志 | `after_sales_case`（`status`/`closed_at`/`close_note`/`approval_id`/`new_order_id`/`updated_by/at`）；`REWORK` 新单的 `order_status_log(event_type=1, action='CASE_REWORK_CREATE')`；日志记 `caseId`、`action`、`fromStatus`、`toStatus`、`newOrderId` |
| ⑬ | 自动化测试名 | `shouldStartCase`、`shouldWaitAndResumeCase`、`shouldCloseRewokCaseCreatingNewOrder`、`shouldRejectRefundCloseWithoutApproval`、`shouldRejectActionOnClosedCase`、`shouldRejectRejectWithoutReason` |
| ⑭ | 字段映射 | `status→after_sales_case.status`、`closeNote→close_note`、`closedAt→closed_at`、`approvalId→approval_id`、`newOrderId→new_order_id`、`reason→`（`REJECT` 时写日志；不改 `reason` 列——该列是开启原因，不可改） |

---

返修结案派生前锁定设备，并与普通报修共用活动工单前置。冲突返回 HTTP `409`、业务码 `4202` 和 `data.reason=ACTIVE_ORDER_EXISTS`，事件状态、派生链接、库存与业务流水保持原值。已有工单字段按[建单契约](endpoints-order.md#1-post-apiorders-建单s10)的读取权限裁剪。

## 8. `GET /api/after-sales-cases` 售后事件列表

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/after-sales-cases?current&size&orderId&type&status&caseNo` |
| ② | 职责 | 按原单/类型/状态查售后事件 |
| ③ | 认证与权限 | `after_sales:read` |
| ④ | 请求字段 | `current`/`size`（`≤100`）；`orderId`；`type`（可多值）；`status`（可多值）；`caseNo`（精确）。**禁止**：`sort` |
| ⑤ | 服务端业务校验 | `size>100` → `400`；数据范围：`CS`/`FIN` 全网点只读，`TECH`/`QC` 无 `after_sales:read` → `403` |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与预期变更 | 只读 `after_sales_case`（`idx_asc_order`/`idx_asc_status`）。**零写入** |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 / 重试 | 无需幂等键 |
| ⑩ | 返回结构 | `{records:[{caseId,caseNo,orderId,type,status,reason,refundAmount?,openedAt,closedAt?,newOrderId?,isActive,refundApprovalDecision,approvedRefundId,canDecideRefund}],total,current,size,pages}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`；`403`；`401` |
| ⑫ | 审计与日志 | 不写业务表 |
| ⑬ | 自动化测试名 | `shouldListActiveCasesByOrder`、`shouldFilterCasesByTypeAndStatus` |
| ⑭ | 字段映射 | `caseNo→after_sales_case.case_no`、`type→type`、`status→status`、`refundAmount→refund_amount`、`isActive→active_case`（生成列 `status IN (1,2,3) → 1`） |

---

工单售后列表使用同一投影。退款优先显示已通过的审批，已结案的记录回读当时使用的审批。获准读取事件的员工可见审批结论，持 `finance:refund` 的员工可取得已通过的引用。活跃退款事件由持权且非申请人的员工审批，服务端锁定事件行并检查是否已有通过记录。

## 9. `POST /api/attachments` 上传附件（`C7`；2026-11-02 已实现）

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/attachments`（`multipart/form-data`；**无 `Idempotency-Key`**，按 `sha256` 去重；**同步病毒扫描**，`ADR-0069`） |
| ② | 职责 | **扫描通过后**上传文件到存储、写 `attachment` 元数据；**支持"业务对象尚未创建"的暂存上传**（建单前先传证据图） |
| ③ | 认证与权限 | `attachment:upload`（全部内部角色；小程序客户由 `order:create:self` 隐式允许，`uploaded_by` 记 `ptype:CUSTOMER:id`） |
| ④ | 请求字段 | `file 必填`（multipart part）、`bizType 必填∈{1,2,3,4,5}`、`bizId?`。**禁止**：`storageKey`、`sha256`、`sizeBytes`、`contentType`（服务端从文件读取，客户端传值即伪造）、`uploadedBy` |
| ⑤ | 服务端业务校验 | **单文件 `0 < size_bytes ≤ 10MB`**（`C-12`：`size=0` 或 `>10MB` 一律写库前 `400`，**不得**让 `ck_att_size` 的 `3819` 冒成 `500`）；`content_type ∈ {image/jpeg, image/png, image/webp, application/pdf}`（首版白名单）；`file_name ≤255`；`bizType` 与目标业务必须匹配（诊断证据=1、质检=2、交付签名=3、售后=4、客户证件=5）；**`biz_type=1` 未传 `bizId` → 写 `biz_id=0` 暂存**（三态生命周期见 `api-spec §1.1`：`0` → `order.id` → `diagnosis_revision.id`）；**其余 `biz_type` 必须带已存在的 `bizId`**（否则 `400`）；**内容必须通过病毒扫描**（`ADR-0069`）：只有 `CLEAN` 才继续，`INFECTED`/`UNAVAILABLE`/`TIMEOUT`/`ERROR` 一律拒收，且**不产生 `attachment` 行、不写正式存储** |
| ⑥ | 状态与动作前置 | 无（暂存上传无状态前置）；`bizId` 提供时目标对象必须存在（否则 `404`） |
| ⑦ | 涉及表与预期变更 | **扫描通过后**才 `attachment`（INSERT：`biz_type`、`biz_id`（0 或目标 id）、`file_name`、`content_type`、`size_bytes`、`sha256`、`storage_key`、`uploaded_by`）。**不写业务表**；**不新增扫描状态列**（`ADR-0069`） |
| ⑧ | 事务边界 | 单事务：**扫描（无 DB 写入）→ INSERT `attachment` → 落盘**；落盘失败 → 事务回滚（不留"有元数据没文件"的行），回滚后仅当"写前对象不存在且无任何行引用该键"时删除本次新写入的对象（`R51` 孤儿清理）。**绑定是另一个事务**：由业务端点（建单/`PATCH`/诊断/质检/售后）用 `UPDATE attachment SET biz_id=? WHERE id IN (...) AND biz_id=?expectedFrom AND uploaded_by=:me AND biz_type=:expected`（条件更新，0 行 → `403`/`4103`）；`biz_type=1` 的 `expectedFrom` 依次为 `0`（建单）→ `order.id`（诊断改绑），**同一时刻 owner 唯一**（`C-01`） |
| ⑨ | 幂等 / 并发 / 重试 | **不用幂等键**：`sha256` 相同 + `uploaded_by` 相同 + `biz_id=0` → 返回已有行（`deduped=true`）。`idx_att_sha` **不是唯一索引**，去重只在服务层（**已知边界**：并发同文件可能插两行） |
| ⑩ | 返回结构 | `{attachmentId,fileName,contentType,sizeBytes,sha256,bizType,bizId,deduped}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（超 10MB / MIME 不在白名单 / `bizType` 非法 / 上传流中断）；`403`；`404`（`bizId` 不存在）；**`422` + `4501`（检出恶意内容，`data.reason=ATTACHMENT_INFECTED`）**；**`503` + `4502`（扫描服务不可用）**；**`503` + `4503` + `Retry-After: 1`（扫描超时）**；**`503` + `4504`（扫描结论不可信）**；`500`（落盘失败）。四种扫描拒绝的 `data` 统一含 `{reason, scanStatus, retryable}`，**不含签名名与协议原文** |
| ⑫ | 审计与日志 | `attachment.uploaded_by`、`created_by/at`；日志记 `attachmentId`（成功时）、`sha256`、`sizeBytes`、`bizType`、**扫描结论类别与耗时**、`stored=true/false`（**不记文件内容、文件名、`storage_key`、绝对路径、socket 路径**）；**绑定失败（`biz_id≠0` 或 `uploaded_by≠本人` 或 `biz_type` 不匹配）以 `403` 记安全日志**（记 `attachmentId` + 尝试绑定的 `biz_id`，用于排查越权绑定） |
| ⑬ | 自动化测试名 | `shouldUploadStagedAttachmentWithBizIdZero`、`shouldDedupeSameContentBySameUploader`、`shouldRejectOversizeFile`、`shouldRejectForgedContentType`、`shouldBindSignatureAndExposeInOrderDetail`、`shouldEnforceDownloadOwnershipAndHeaders`（`AttachmentIT`）；`shouldRejectInfectedFileWithoutAnyTrace`、`shouldRejectWhenScannerUnavailable`、`shouldRejectWhenScannerTimeout`、`shouldRejectWhenScannerProtocolError`、`shouldPersistCleanPdfWithConsistentKeyAndHash`、`shouldClaimStagedAttachmentIntoNewOrder`、`shouldBindCleanAttachmentToDiagnosisRevision`、`shouldRejectBrokenUploadStream`（`AttachmentScanIT`） |
| ⑭ | 字段映射 | `file→storage_key`（服务端生成，规则 `att/{yyyyMMdd}/{sha256}`）、`file.name→file_name`、`file.type→content_type`、`file.size→size_bytes`、`sha256→sha256`、`bizType→biz_type`、`bizId→biz_id`（缺省 `0`）、`uploadedBy→uploaded_by`（=token 主体） |

**`biz_type` → 绑定对象（含三态说明；`N3` 依赖 `biz_type=1` 的终态 owner）**

| `biz_type` | 含义 | 绑定对象的 `biz_id` |
|---:|---|---|
| 1 | 诊断证据 | **终态 owner = `diagnosis_revision.id`**；`0`（暂存）与 `order.id`（本单证据池）是**中间态**，完整生命周期见 `api-spec §1.1`；**N3 只在改绑到 `revision.id` 后成立** |
| 2 | 质检 | `qc_check.id` |
| 3 | 交付签名 | `repair_order.id`（同时写 `repair_order.signature_attachment_id`） |
| 4 | 售后 | `after_sales_case.id` |
| 5 | 客户证件 | `customer.id` |

> **技术债（`C7`）**：`attachment.biz_id NOT NULL` 逼出 `biz_id=0` 暂存约定（`0` 不是合法业务 id，靠约定识别）。`V9` 若允许 `biz_id NULL` 可取消该约定，届时需数据迁移把 `biz_id=0` 置 NULL。

---

保修证据 `bizType=6` 上传至现有工单，要求附件上传权限及工单写权限。附件一直以该工单为归属。可读取工单的授权员工可下载原件，财务专岗沿用财务凭证白名单。

## 9.1 `GET /api/attachments/{id}` 下载/预览附件（`ADR-0061`）

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/attachments/{id}`（可选 `inline=true`；**无幂等键**，只读） |
| ② | 职责 | 按 `attachment.id` 取回文件字节与元数据；**不按路径取文件**，`storage_key` 从不出网 |
| ③ | 认证与权限 | 登录即可（`@PreAuthorize("isAuthenticated()")`），**数据范围按附件归属判定**：<br>· `biz_type=1/2/3/4` → 反查所属工单，复用 `OrderAccessGuard#requireRead`（跨网点 `403`，客户看他人单 `404`）；<br>· `biz_id=0` 暂存件 → **仅上传人本人**（同网点同事也 `403`）；<br>· `biz_type=5` 客户证件 → 仅 `ADMIN`/`MGR` |
| ④ | 请求字段 | 仅有 `id`（路径）与 `inline`（查询，默认 `false`）。**不接受** `storageKey`、`path`、`fileName` 等任何定位参数 |
| ⑤ | 服务端业务校验 | 附件行必须存在（否则 `404`）；`storage_key` 解析后必须仍在存储根目录内（防 `../` 与符号链接逃逸，`AttachmentStorage#resolve`）；文件缺失 → `404`（不是 `500`，避免泄露内部路径） |
| ⑥ | 状态与动作前置 | 无（只读）。已交付单的签名件、终态单的证据件都可读 |
| ⑦ | 涉及表与预期变更 | 只读 `attachment`（+ 反查 `repair_order`/`diagnosis_revision`/`qc_check`/`after_sales_case`）。**零写库** |
| ⑧ | 事务边界 | 无事务（单次读 + 一次文件读） |
| ⑨ | 幂等 / 并发 / 重试 | GET 天然幂等；响应 `Cache-Control: private, no-store`，避免共享缓存缓存他人文件 |
| ⑩ | 返回结构 | **二进制**（不是 `{code,msg,data}` 信封）；`Content-Type` = 入库时嗅探出的 MIME；`Content-Disposition` 默认 `attachment`，仅当 `inline=true` 且类型为 JPEG/PNG/WebP 时改 `inline`（PDF 永不下发 `inline`） |
| ⑪ | HTTP + 业务码 | `200`；`401`；`403`（越权/暂存件非本人）；`404`（不存在或文件缺失）。**无业务码**（不返回信封） |
| ⑫ | 审计与日志 | 读取不写审计表（只读高频，写流水会把 `order_status_log` 淹没）；失败（越权/缺失）记 `ERROR` 日志带 `attachmentId`，**不记文件内容** |
| ⑬ | 自动化测试名 | `shouldEnforceDownloadOwnershipAndHeaders`、`shouldHideStagedAttachmentFromOthers` |
| ⑭ | 字段映射 | `id→attachment.id`；`file_name`→`Content-Disposition` 的 `filename*=UTF-8''…`（RFC 5987 编码）；`content_type→Content-Type`；`storage_key→` 仅服务端解析路径 |

**安全响应头（三件套，缺一不可）**：`X-Content-Type-Options: nosniff`（禁止浏览器把内容猜成 HTML/JS）、
`Content-Security-Policy: sandbox; default-src 'none'`（即便被内联也禁止脚本与外链）、
`Content-Disposition: attachment`（默认下载而非渲染）。

> **为什么不做"签名 URL"**：本项目是单体 + 本地盘存储，签名 URL 需要一个公网可达的静态服务与密钥轮换，
> 收益是"少一次鉴权查询"，代价是新增一条可绕过业务权限的访问路径。首版明确不做，见 `ADR-0061` 排除项。

---

## 10. 本册与 DDL 的偏差自查

| 检查项 | 结论 |
|---|---|
| 是否出现 DDL 不存在的列 | **无**。`qc_check`/`qc_item`/`report_version`/`after_sales_case`/`attachment` 全部按 `V6`/`V7` 逐列核对 |
| `qc_check.result` 是否被当入参 | **否**，服务端派生（`09 §3.18`） |
| `attachment.biz_id` 可否为 NULL | **否**（`NOT NULL`），故用 `biz_id=0` 暂存；已列为技术债 |
| `after_sales_case.refund_amount` 的 `type=2` 约束 | 创建即必填（`ck_asc_refund` 在 INSERT 生效），服务端先拦 `400` |
| `report_version` 是否有 `version` 列 | **无**，故用 `WHERE status=1` 条件更新（`C13`） |
| 是否声称"诊断不可变由触发器保证" | **否**（无触发器，仅服务层） |
