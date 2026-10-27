# 08 · 数据库实施前一致性审查与终裁（T-P102 前置）

- **版本**：2026-10-27 · `T-P102`（架构侧）
- **输入**：`docs/design/07-domain-arch.md`（T-P101 定稿）、`docs/api/api-spec.md`（T-P101 定稿）、`DECISIONS.md`（ADR-0001~0036）、`docs/audit/03-data-and-test-audit.md`
- **输出**：本文（裁决与证据）+ `docs/design/09-db-schema.md`（数据字典，唯一权威）
- **性质**：**裁决文档**。本文每条结论都已落到 `07` / `api-spec` 的具体修改，或落到 `09` 的列级定义。**本轮不写 `.sql`、不执行 SQL、不连库。**
- **证据前缀**：`AGENTS.md §3.2`。标 `【已核实】` 的条目由主理人在真实 MySQL 8.0.44 上实跑得到，本文直接采信、不重复验证。

---

## 0. 结论摘要

| 编号 | 问题 | 终裁 | 影响文件 | 改表数 |
|---|---|---|---|---:|
| C1 | 已交付终态与 `B6` 自相矛盾 | **删除 `B6`** 与权限 `order:rollback:delivered`；`REOPEN` 降级为**建单语义**（不进状态机） | `07 §3.1/§3.2/§3.3/§7`、`api-spec §2.2/§4.1/§5.1` | 否 |
| C2 | 报价父表：ADR-0022 vs ADR-0032 | **不建 `quote` 父表**；`quote_version` 直挂 `order_id`；收窄 ADR-0022 | `07 §5.4.3`、`api-spec §7`、ADR-0022 文字 | 否（保持 2 张） |
| C3 | 幂等只覆盖状态动作 | **新增 `idempotency_record`**；`order_status_log` 去幂等职责 | `09 §3.24`、`07 §5.5`、`api-spec §1/§4.3`、ADR-0033/0035 | **是（+1）** |
| C4 | `repair_order` 缺列 | 补 **9 列**（签收 3、金额 2、维修说明 1、`source_case_id` 1、`warranty_end_at` 1、`cancel_reason_code` 1） | `07 §5.4.1` | 否 |
| C5 | 配件流水枚举三处不一致 | 闭集 **7 值**：`IN/RESERVE/RELEASE/CONSUME/RETURN/SCRAP/ADJUST` | `07 §4.3/§5.5`、ADR-0023 枚举段 | 否 |
| C6 | 诊断修订语义粗细不一 | 保留 `material_change` 布尔，**不加 `change_kind`**；ADR-0024 收窄到与 `07 §4.1` 同口径 | ADR-0024 文字、`07 §4.1` 补 `change_summary` | 否 |
| C7 | 逻辑删除 + 唯一键的 NULL 陷阱 | 生成列 `active_flag` + `UNIQUE(业务键, active_flag)`（已实测） | `07 §5.3/§5.4.7`、`09 §1` | 否 |
| C8 | 报告快照缺可追溯列 | **加 3 列**（`diagnosis_revision_id`/`quote_version_id`/`qc_check_id`）+ **触发器**保证不可变 | `07 §5.4.5/§4.5`、`api-spec §9.1` | 否 |
| C9 | 表数口径 | **24 张 = 核心 10 / 支持 7 / 基础设施 7** | ADR-0033 口径、`09 §2` | **是** |

**一句话总线**：`07` 的**状态机边集**只做减法（删 B6），`07` 的**数据模型**只做加法（补列、补表、补约束），`api-spec` 做**语义对齐**（删一个权限、删一个 action 的取值域、改一个 `sourceOrderId` 入口）。**三条 Accepted 决策（ADR-0022/0023/0024）被收窄，不改其有效部分。**

---

## 1. C1 · 已交付终态与 B6 回退自相矛盾

### 现象
同一个"终态"被写成两种性质：

| 位置 | 原文 |
|---|---|
| `07 §3.1` L103 | `S70_DELIVERED` 终态列 = **是**，退回列 = 敏感回退→S60 |
| `07 §3.1` L106 | "`S70` 仅允许一条**敏感回退**（`B6`，双人确认）" |
| `07 §3.2` L139 | `B6 ROLLBACK_STEP 70→60` 敏感 / 是+双人确认 |
| `07 §3.3` L160 | A5：终态收到任何 action **（除 B6/REOPEN）** → 4102 |
| `api-spec §4.1` L145 | `ROLLBACK_STEP` 的 B6 需 `order:rollback:delivered` |
| `07 §3.1` L104 | `S80` 允许操作 = "仅 24h 内可重开（`order:reopen`）" |

同时 `REOPEN` **不在**四张边表的任何一条里（`07 §3.2` 全文只有 V1~V6/R1~R2/B1~B6/E1~E4），与 `ADR-0031`「每个 action 唯一映射 `(edgeSet, from, to)`」直接冲突。

### 裁决
1. **删除 `B6`**。`ROLLBACK` 边表由 6 条降为 **5 条**（B1~B5）。`S70` 退回列改为「无」。`S70` 成为**绝对终态**。
2. **删除权限 `order:rollback:delivered`**（`api-spec §4.1` L145 同步改）。
3. **`REOPEN` 不是状态动作**，裁决为「由已取消单派生新单的创建操作」：它属于 `POST /api/orders` 的 `sourceOrderId` 语义，**不属于** `POST /orders/{id}/actions`。`S80` 的「允许操作」改为「发起新单（`sourceOrderId` 指向本单），**不改本单状态**」。
4. **"错误交付纠错"的落点**（三档，按频率从高到低）：
   - 常规：`after_sales_case` 的 `REWORK` → **生成新单**（`related_order_id` + `source_case_id`），原单只读。`07 §4.4 A-I3` 已有此机制，无需新增。
   - 退款/赔偿：`after_sales_case` 的 `REFUND`（`finance:refund` + 审批）。
   - 极端（签收人录错、单号串单、金额录错等**纯录入错误**）：定义为 **仅 DBA/管理员直线修正 + 双人审批 + 审计留痕**，写 `approval_record(biz_type=9 数据修正)` + `order_status_log(event_type=6)`。**不进业务状态机、不提供 HTTP 动作**。理由：录入错误的概率低、影响面窄、纠错动作不可枚举；为它开一条业务边，等于给所有已交付单开一个可回退的后门。

### 理由
- `ADR-0021` 已明确「已交付后的问题走 `after_sales_case`，**不复活工单**」。`B6` 与这条 Accepted 决策正面冲突，是 T-P101 的落地失误，不是新需求。
- 终态一旦有出边，`07 §3.3 A5`「先判终态再判权限」的安全价值被削弱：`4102` 从"绝对拒绝"退化为"按 action 白名单拒绝"，回归测试的断言强度下降。
- 用户本轮明确要求「已交付主工单保持终态，返修/退款/争议由独立 `after_sales_case` 处理」。
- `REOPEN` 若做成状态动作（80→10），会覆盖原单的取消原因与结算结论，`after_sales_case` 与 `order_status_log` 的历史将无法解释"这单到底被取消过没有"。派生新单则两者都保留。

### 排除了什么
- ❌ **保留 B6 + 双人确认**：双人确认解决的是"操作风险"，不是"语义错误"。且需新增第 4 层权限维度（`order:rollback:delivered`），权限矩阵复杂度上升而收益为负数。
- ❌ **把 `REOPEN` 加进 `EXCEPTION` 边表（80→10）**：会让 `S80` 失去终态性，`07 §3.6 #5`（`shouldRejectRollbackFromCancelled`）与 `api-spec §12 #13`（已交付执行 `QC_RETURN` → 4102）的对称性被破坏。
- ❌ **为纠错新建 `order_correction` 表**：违反 `ADR-0033`「新增表必须归类并说明必要性」；`approval_record` + `order_status_log` 已能承载。

### 影响文件与改动
| 文件 | 位置 | 改法 |
|---|---|---|
| `07` | §3.1 表 L103 `S70` 行 | 退回列 `敏感回退→S60` → `无` |
| `07` | §3.1 表 L104 `S80` 行 | 允许操作 `仅 24h 内可重开（order:reopen）` → `发起新单（sourceOrderId 指向本单），不改本单状态` |
| `07` | §3.1 终态语义 L106 | 删除"`S70` 仅允许一条敏感回退"，改写为"`S70`/`S80` 无任何业务出边；`S80` 的重开是**建单**不是**流转**" |
| `07` | §3.2 ROLLBACK 标题 | `6 条` → `5 条`，删 B6 行 |
| `07` | §3.3 A5 | 去掉"除 B6/REOPEN"，改为"终态收到任何 `action` → `4102`" |
| `07` | §7 | 合法边 `12 条` → `11 条`（删 B6） |
| `api-spec` | §4.1 L145 | 权限 `order:rollback`；删"B6 需 `order:rollback:delivered`"；B1~B6 → B1~B5 |
| `api-spec` | §2.2 L63 | `4108` 语义：`需要二次确认（已消耗配件的回退 B3）` |
| `api-spec` | §5.1 | `POST /orders` 请求体加 `sourceOrderId?`/`sourceCaseId?`，并说明其校验 |

> **B3 保留**：`§3.6` 第 13 条（40 两次 `ROLLBACK_STEP` 同 `expectedVersion` → `409/4106`）依赖 B3，本条不动。`§3.6` 其余 13 条全部不受影响（#4/#5/#14 均针对终态拒绝，删除 B6 只让结论更硬）。

---

## 2. C2 · 报价父表：ADR-0022 与 ADR-0032 正面冲突

### 现象
| 位置 | 原文 |
|---|---|
| `DECISIONS.md` ADR-0022 L165 | "`quote` + `quote_version`（DRAFT/SENT/CONFIRMED/VOID）+ `quote_item`" |
| `DECISIONS.md` ADR-0032 L233 | "只保留版本表（`diagnosis_revision`/`quote_version`/`report_version`），订单持有 `current_*_id`" |
| `07 §1.1` L28 | 报价版本 = "版本表 + 明细 + 订单 `current_quote_version_id`" |
| `07 §5.2` L378 | 核心 10 表中只有 `quote_version`、`quote_item`，**无 `quote`** |
| `api-spec §7.1` | 端点是 `POST /api/orders/{id}/quotes`，父是 **order**，不是 quote |

两条 `Accepted` 同时有效 = 治理缺陷（`AGENTS.md §3.2` 只给了"文档 vs 代码"的裁决顺序，没给"两个 Accepted ADR"的顺序）。

### 裁决
**保留 `ADR-0032`，把 `ADR-0022` 收窄为「报价版本化规则」，删除其中的 `quote` 父表。**终局模型：

```
repair_order ──1:N──> quote_version ──1:N──> quote_item
     └── current_quote_version_id（指针）
```

1. **关联方式**：`quote_version.order_id` **直挂**（`NOT NULL`），**不存在 `quote_id` 列**。
2. **当前有效版本定位**：`repair_order.current_quote_version_id` **不够**，需要两个指针合起来看：
   - `repair_order.current_quote_version_id` → 指向"最近一次进入 `SENT`/`CONFIRMED` 的版本"，即**客户看到的那一版**；
   - `repair_order.quote_status`（0 无需/1 草稿/2 已发送/3 已确认/4 已拒绝/5 已作废）→ 订单维度的**报价语义状态**。它比 `quote_version.status` 多一个 `0=NOT_REQUIRED`（NFF 场景没有报价行），**这是不能合并的原因**。
   - `SENT` 时指针指向 `status=SENT` 的那个版本；`CONFIRMED` 后指针不变；`DRAFT` 时指针指向草稿。
   - 两者必须**同一事务**同步（`ADR-0035` 本地事务内）。一致性由服务层 + 迁移末尾自检保证（无法用单条 `CHECK` 跨表表达）——这条在 `09 §5` 明确标注为"**仅服务层可验证**"。
3. **确认后不可变**：`quote_version` 用 **触发器**（不是纯应用层），理由与 C8 相同（应用层可被 Mapper 直写绕过）。规则见 `09 §3.14`：
   - `BEFORE UPDATE`：`OLD.status IN (3=CONFIRMED, 5=VOID, 6=SUPERSEDED)` 且任一内容列变化 → `SIGNAL 45000`；
   - **允许**只改 `status`（`CONFIRMED→SUPERSEDED`、`SENT→VOID` 都是合法的一次性转换）；
   - `BEFORE UPDATE/DELETE ON quote_item`：父版本 `status <> 1(DRAFT)` → `SIGNAL 45000`（草稿可覆盖，符合 `api-spec §7.1`「若存在 DRAFT → 覆盖（同版本）」）。
4. **历史版本引用**：`supersedes_version_id` 链**不够**。它只能回答"新版本取代了谁"，回答不了"上一版为什么没了"。补 `void_reason TINYINT`（1 客户拒绝/2 诊断实质变更/3 订单取消/4 人工作废/5 被新版本取代）+ `void_note VARCHAR(255)`。
5. **Q-I1 的 DB 落实**：见 C7 的生成列手法，`quote_version` 加 `active_flag`，`UNIQUE(order_id, active_flag)` 把"同一订单最多 1 个 `DRAFT`/`SENT`"变成数据库约束。`uk_qv_order_ver(order_id, version_no)` **仍需要**，两者互补（前者保"活跃唯一"，后者保"版本号唯一"）。

### 理由
- `quote` 父表与 `repair_order` 是 **1:1**，正是 `07 §1.1` L35 判定原则里"1:1 且无独立生命周期 → 字段"的情形。
- `ADR-0022` 想守的四条不变量（版本化、快照冗余、折扣阈值审批、`DECIMAL`）**全部落在 `quote_version`/`quote_item` 上**，`quote` 头不承载任何一条。因此删掉 `quote` 不削弱 ADR-0022。
- `ADR-0032` 后立（同文档第三轮领域建模）、且已被 `07 §1.1`/§5.2 与 `api-spec §7` **两处独立落地**（一个数据模型、一个接口契约）。按"实际落地"优先于"更早的文字"，保留 ADR-0032。
- 不建父表省掉一次 join 与一个恒等 1:1 的写事务。

### 排除了什么
- ❌ **保留 `quote` + `quote_version`**：会为 1:1 关系引入一个空壳表，且 `quote_version.order_id` 与 `quote.order_id` 必然 100% 重复 —— 两份真相。
- ❌ **`quote_version` 挂 `quote_id` 而不挂 `order_id`**：`ADR-0031` 的动作入口是 `POST /orders/{id}/actions`，所有校验以 `order` 为主键；多绕一层需额外 join 才能做"版本属于本单"校验（`api-spec §7.3` 第 1 步）。
- ❌ **只靠 `supersedes_version_id` 表达作废原因**：无法区分"客户拒绝"与"诊断变更"，而这两者的后续处理不同（前者可重报同价，后者必须重新诊断）。

### 影响文件
`07 §5.4.3`（补 `void_reason`/`void_note`/`active_flag`、删掉"部分唯一由服务层保证"这句）、`api-spec §7.1`（"覆盖草稿"改为"同版本 UPDATE，受触发器约束"）、`DECISIONS.md` ADR-0022 文字（交主理人汇编，见 §11.1）。

---

## 3. C3 · 幂等只覆盖状态动作

### 现象
| 位置 | 原文 / 事实 |
|---|---|
| `api-spec §1` L23 | "所有 `POST` 动作必须带 `Idempotency-Key`（UUID）；同键重复 → 返回首次结果" |
| `api-spec §4.3` L159 | "返回首次响应（含首次 `version`），不重复写流水" |
| `07 §5.5` L526 | 唯一幂等载体 = `UNIQUE(order_id, request_id)`（仅状态动作，且仅当 order 已存在） |
| `07 §4.3` P-I2 L314 | `part_stock_txn.biz_key` 唯一（仅库存） |

以下写接口**没有任何持久化幂等载体**：`POST /orders`（建单时 order 还不存在）、`POST /orders/{id}/diagnoses`、`/quotes`、`/qc`、`/reports`、`/after-sales-cases`、`/quotes/{vid}/send|reject`、`/warranty-decisions`。
且 `order_status_log` **没有 `request_hash`**：无法拒绝"同键不同请求体"；**没有 `response_body`**：无法回放首次响应（`api-spec §4.3` 的承诺无法实现）。

### 裁决
**新增 `idempotency_record` 表**（基础设施表，第 24 张）。列定义见 `09 §3.24`，要点：

| 决策点 | 结论 |
|---|---|
| 唯一键 | `UNIQUE uk_idem_scope_key(scope, idem_key)` |
| `scope` 取值 | `order:create` / `order:action` / `order:diagnosis` / `quote:create` / `quote:send` / `quote:reject` / `qc:submit` / `report:generate` / `report:issue` / `case:create` / `case:action` / `part:reserve` / `part:consume` / `part:return` / **`part:release`**（`T-P103` 增补：`POST /api/orders/{id}/parts/releases`，释放未结预留）/ `warranty:decision` |
| `request_hash` | `CHAR(64)` = `SHA-256( method + "\n" + path + "\n" + canonical_json(body) )`，规范化口径同 `09 §1.7` |
| 同键同 hash | 若 `status=SUCCEEDED` → **原样回放** `response_code` + `response_body`（HTTP 200）；若 `status=PROCESSING` → `4202`「处理中，请稍后重试」 |
| 同键不同 hash | `4202`，`msg="幂等键已用于不同请求"`（**复用现有 4202，不新增码**，遵守 `api-spec §2.2` L71 的"不新增只为凑数的码"） |
| `PROCESSING` 并发 | 靠 InnoDB **唯一索引插入的锁等待**天然串行化：第二个事务的 `INSERT` 会等待第一个事务结束，提交则得 `1062`、回滚则插入成功 |
| 事务边界 | **同一本地事务**：事务开头 `INSERT ... status=PROCESSING`，业务写入，末尾 `UPDATE ... status=SUCCEEDED, response_*`；业务异常 → 整事务回滚，记录消失 |
| 失败是否落记录 | **只落成功**（`SUCCEEDED`）。业务失败不产生副作用，重试天然安全；落失败记录会引入"必须先清理才能重试"的运维负担 |
| 过期策略 | `expires_at = created_at + 24h`（去重窗口）；清理用 **应用侧 `@Scheduled` 每日物理 `DELETE WHERE expires_at < NOW() - INTERVAL 7 DAY`**。**不建 MySQL `EVENT`**（`event_scheduler` 本地默认 OFF，不可复现） |
| 逻辑删除 | **不设 `deleted_at`**。理由：软删除会让 `(scope, idem_key)` 永久占位，同键再也无法重用；本表存的是"请求去重凭据"而非业务事实，物理删除不破坏审计（审计在 `order_status_log`） |

**同时降级 `order_status_log` 的幂等职责**：去掉 `UNIQUE(order_id, request_id)`，改为普通索引 `KEY idx_osl_req(order_id, request_id)`。`request_id` 改为 `NULL` 允许（系统自动日志无 requestId）。幂等职责**上移唯一一张表**，不做双轨（`ADR-0006` 的教训）。

### 理由
- `api-spec §1` L23 的承诺覆盖"所有 POST"，但载体只覆盖"有 order 的状态动作"—— 这是**契约大于实现**的典型缺口，必须在写 SQL 之前补。
- 建单没有 `order_id`，`order_status_log(order_id, request_id)` 从结构上不可能承载。
- 没有 `request_hash` 时，"同键不同体"会被当成"重试"而回放**错误的**结果 —— 这比不幂等更危险（用户改了金额点两次，第二次静默返回第一次的价）。
- 没有 `response_body` 时，回放只能靠重查业务表拼响应，而业务表已变（例如订单已到 S50），拼出来的是"当前值"不是"首次结果"，`api-spec §4.3` 的 `version` 会错。
- 替代方案（给 `order_status_log` 加 `request_hash`/`response_body`）不可行：① 建单仍无载体；② 事件流水表承担"可回放的响应缓存"违反 `AGENTS §6.3`「只追加流水表记录 from/to/operator/time/reason」的定位；③ 一次动作可能多个字段 diff 写多行，`response_body` 会重复存 N 份。

### 排除了什么
- ❌ **只加 `scope` 到 `order_status_log`**：建单场景无解。
- ❌ **把幂等记录放进 Redis**：`ADR-0035`/`AGENTS §1` 明确不引入 Redis。
- ❌ **`response_body` 存 TEXT 而非 JSON**：JSON 列可让运维直接 `JSON_EXTRACT` 排查，且校验"回放的 code 与 body 是否自洽"。
- ❌ **用 `SELECT ... FOR UPDATE` 做幂等**：无行可锁（首次请求），锁不住不存在的行。

### 影响
新增表 → `ADR-0033` 表数口径 23→24（见 C9 / ADR-0040）。`07 §5.5` `order_status_log` 行的"UNIQUE 幂等"改写。`api-spec §1` L23 补"幂等实现见 `09 §3.24`"。`api-spec §4.3` 增加"同键不同体 → 4202"。

---

## 4. C4 · `repair_order` 缺列

### 现象
| 契约要求 | 位置 | `07 §5.4.1` 现状 |
|---|---|---|
| `DELIVER` 需 `receiverName`/`receiverPhone`/`signatureAttachmentId`/`paidAmount` | `api-spec §4.1` L142 | **无对应列** |
| `COMPLETE_REPAIR` 需 `repairNote` | `api-spec §4.1` L140 | **无** |
| 返修新单带 `source_case_id` | `api-spec §9.2` L316 | **无**（只有 `related_order_id`） |
| `REFUSE_REPAIR` 带 `inspectionFee` | `api-spec §4.1` L147 | **无** |
| "质保起算"需要到期日 | `07 §5.4.1` L419 只写 `delivered_at`（起算） | 只有 `warranty_months`，到期日靠算 |

### 裁决
`repair_order` 补 **9 列**（完整列清单见 `09 §3.11`）：

| 新增列 | 类型 | NULL | 默认 | 用途 |
|---|---|---|---|---|
| `receiver_name` | `VARCHAR(64)` | Y | NULL | 签收人 |
| `receiver_phone` | `VARCHAR(20)` | Y | NULL | 签收电话 |
| `signature_attachment_id` | `BIGINT` | Y | NULL | 签名图 `attachment.id` |
| `paid_amount` | `DECIMAL(14,2)` | Y | NULL | **实收总额**（含检测费）。**收款级精度与汇总级同为 `14,2`**（见 §10 S9） |
| `inspection_fee` | `DECIMAL(14,2)` | N | `0.00` | 检测费（E2/拒修场景）；同属收款级 `14,2` |
| `repair_note` | `VARCHAR(1000)` | Y | NULL | 维修说明（`COMPLETE_REPAIR`） |
| `source_case_id` | `BIGINT` | Y | NULL | 来源售后事件（返修新单） |
| `warranty_end_at` | `DATE` | Y | NULL | 质保到期日（`DELIVER` 时算定并落库） |
| `cancel_reason_code` | `TINYINT` | Y | NULL | 取消原因闭集码（`S80` 列表筛选需要可索引列） |

**`paid_amount` 与 `quote_version.amount_gross` 的关系（不重复记账，写死口径）**：

| 概念 | 载体 | 语义 |
|---|---|---|
| **应付** | `quote_version.amount_gross`（`status=CONFIRMED` 那一版） | 客户确认的报价总额，**只读历史** |
| **检测费** | `repair_order.inspection_fee` | 未成交时的检测费（NFF/拒修）；成交时通常为 0 |
| **应收合计** | `COALESCE(amount_gross,0) + inspection_fee` | **派生，不落列** |
| **实收** | `repair_order.paid_amount` | 交付时点实际收到的钱，**历史事实，永不回写** |
| **净收** | `paid_amount − Σ(after_sales_case.refund_amount WHERE type=REFUND AND status=CLOSED)` | **派生，不落列** |

- 退款**不回写 `paid_amount`**。理由：`paid_amount` 是"交付那一刻的收款事实"，退款是独立售后事实（`07 §4.4 A-I1`「原单状态永不改变」，同理金额也不改）。否则一条售后事件就会篡改已签发报告引用的金额。
- 不加 `amount_due`/`payment_status` 列：两者均可从上面派生，落列即第二个真相。
- `paid_amount` 校验：`CHECK (paid_amount IS NULL OR paid_amount >= 0)`；交付完整性的组合 `CHECK` 见 `09 §3.11` `ck_ro_delivered`。

### 理由
- 契约里出现的字段必须有落点，否则 Engineer 只能塞进 `remark` 或 JSON，而 `09` 的定位就是"唯一权威、照抄能写 SQL"。
- `warranty_end_at` 落列是**真实收益**：`WHERE warranty_end_at >= CURDATE()` 可走索引；若每次算 `DATE_ADD(delivered_at, INTERVAL warranty_months MONTH)`，MySQL 无法用索引，质保查询会全表扫。代价是多一列冗余（`DELIVER` 时一次写入）。
- `cancel_reason_code` 用 `TINYINT` 而非 `VARCHAR`：`AGENTS §9`「枚举用 TINYINT + 字典，不用 MySQL ENUM」；且 `S80` 列表按原因筛选是高频查询。
- `source_case_id` 与 `related_order_id` **同时保留**：前者表达"来自哪个售后事件"，后者表达"关联哪张原单"。`ADR-0034` 的重复报修只用 `related_order_id`，`api-spec §9.2` 的返修两者都有 —— 不能合并。

### 排除了什么
- ❌ **把签收信息塞 JSON 扩展列**：无法做"交付完整性"的 DB 级 `CHECK`，也无法索引"按签收人查"。
- ❌ **`payment_status` 枚举列**：与 `paid_amount`/`amount_gross` 构成三处真相互相打架。
- ❌ **`warranty_end_at` 用生成列 `GENERATED ALWAYS AS (DATE_ADD(...))`**：生成列表达式不能含 `INTERVAL` 与动态月数组合（`warranty_months` 为 NULL 时行为不确定），且 `DATE_ADD` 不允许出现在 STORED 生成列的确定性表达式中（`【推断】`，未在本轮实测——为避免风险直接用普通列 + 服务层赋值）。
- ❌ **退款回写 `paid_amount`**：破坏报告快照与已签发凭证的金额一致性。

### 影响
`07 §5.4.1` 重写列清单（由 22 列扩到 31 列 + 审计四字段）。`api-spec §8.3` `DELIVER` 的"落 `delivered_at`、`warranty_months`"补 `warranty_end_at`、签收三字段、`paid_amount`。

---

## 5. C5 · 配件流水枚举三处不一致

### 现象
| 位置 | 枚举集 |
|---|---|
| `07 §4.3` L298/L301 | `IN` / `RESERVE` / `RELEASE` / `CONSUME` / `RETURN` / `ADJUST`（6） |
| `ADR-0023` L171 | `IN` / `RESERVE` / `CONSUME` / `RETURN` / `SCRAP`（5） |
| `07 §5.5` L528 | 只写"`txn_type`"，未列值 |

集合差：`RELEASE`、`ADJUST` 只在 `07`；`SCRAP` 只在 `ADR-0023`。`RELEASE`（取消/作废时释放预留）是**必需语义**（`ADR-0023` 漏项）；`SCRAP`（件报废）与 `ADJUST`（盘点调整）**语义不同，不是同义词**。

### 裁决
闭集 **7 值**，`TINYINT` 编码 + 方向 + 前提（完整表见 `09 §4.5`）：

| 码 | 枚举 | `qty_on_hand` | `qty_reserved` | 原因 | 审批 | 合法前置（订单状态） |
|---:|---|---|---|---|---|---|
| 1 | `IN` | `+qty` | — | 否 | 否 | 任意（采购入库/客户退件入库）；`order_id` 可空 |
| 2 | `RESERVE` | — | `+qty` | 否 | 否 | `S30`（随报价确认）/ `S40` |
| 3 | `RELEASE` | — | `-qty` | **必填闭集码** | 否 | `S30` / `S40` / `S50` / `S80` |
| 4 | `CONSUME` | `-qty` | `-qty` | 否 | 否 | `S40` |
| 5 | `RETURN` | `+qty` | — | **必填闭集码** | 否 | `S40` / `S50` / `S60` |
| 6 | `SCRAP` | `-qty` | — | **必填闭集码** | **必需** | `S40` / `S50` / `S60`；独立报废时 `order_id` 可空 |
| 7 | `ADJUST` | `±qty` | — | **必填闭集码** | **必需** | **无订单**，`order_id` **必须为 NULL** |

三条写死的规则：
1. **`qty` 一律存正数绝对值**（`CHECK qty > 0`），方向由 `txn_type` 决定。禁止用负 `qty` 表达方向 —— 否则"`CONSUME` 且 `qty=-1`"这种双重否定会产生歧义，且对账 SQL 要写 `CASE`。
2. **`ADJUST` 是唯一允许 `order_id IS NULL` 的值**，用 `CHECK` 表达：
   `CHECK ((txn_type = 7 AND order_id IS NULL) OR (txn_type <> 7 AND order_id IS NOT NULL))`。
3. **`before_*` / `after_*` 四个快照列必填**（`NOT NULL`），是"条件 UPDATE 影响 0 行"能否被发现的对账基础（`07 §4.3` 的条件 UPDATE 只改余额不返回旧值，必须应用侧先读后写，并把读到的旧值落进流水）。

### 理由
- 三个集合的**并集**恰是 7 个语义独立的值，收敛成并集没有冗余。
- `RELEASE` 不可省：`B2`（30→20 报价草稿作废）、`E4`（有预留时撤单须先释放）、`B3`（40→30 报价置 VOID）、`D-I4`（诊断实质变更作废报价）**四条路径**都要求释放预留，缺 `RELEASE` 只能拿 `RETURN` 冒充，导致 `qty_on_hand` 被虚增。
- `SCRAP` 不可省：报废是"件已损坏、不可再用"，必须留痕并计入损耗统计；`ADJUST` 是"账实不符的盘点修正"，无物理损耗语义。二者混用会让"损耗率"统计永久失真。
- `ADJUST` 可正可负而其它必须单向 —— 用一个值承载双向语义，靠 `order_id IS NULL` 与审批标记把它与业务路径隔离。

### 排除了什么
- ❌ **合并 `SCRAP` + `ADJUST` 为 `ADJUST`**：丢失"损耗 vs 记账错误"的区分，且 `ADJUST` 需 `order_id` 可空，与"报废必须挂工单"矛盾。
- ❌ **删 `ADJUST`（盘点归到 `IN`/`RETURN`）**：盘亏无法表达。
- ❌ **加 `TRANSFER`（网点间调拨）**：`U3` 首版单网点（`07 §9`），无场景。加进闭集等于预留一条永远走不到的分支，违反"枚举必须可穷举测试"。多网点时再立 ADR。

### 影响
`07 §4.3` 的枚举行 + 状态机描述（补 `SCRAP`、补 `ADJUST` 的审批与 `order_id NULL`）、`07 §5.5` `part_stock_txn` 列清单、`ADR-0023` 的枚举段（见 §11.1）。

---

## 6. C6 · 诊断修订语义

### 现象
| 位置 | 原文 |
|---|---|
| `ADR-0024` L177 | "**任何修改**生成 `diagnosis_revision`，并**自动退回 S30 重新确认**（走 `RETURN`，不进 `ROLLBACK`）" |
| `07 §4.1` D-I5 L266 | "实质性变更只允许在 S20/S30；S40/S50 必须先回退到 S30"（`4101`） |
| `07 §4.1` D-I6 L267 | "非实质性变更允许在 S20/S30/S40，不改变状态、不作废报价" |
| `07 §3.5` G3 注释② L215 | S40 为 `△²`：仅"非实质性更正"，实质性须先 `B3` |

`ADR-0024` 与 `07 §4.1` 的差别不是"粗细"，是**结论相反**：ADR-0024 说"任何修改都退回 S30"，`07` 说"非实质性变更**不**改状态"。且 `07` 的退回路由是 `B2`(30→20) 还是 `R2` `REQUEST_MORE_DIAGNOSIS`(30→20) 未写死。

### 裁决
1. **以 `07 §4.1` 为准，收窄 `ADR-0024`**。`ADR-0024` 的"任何修改"改为"实质性修改"。
2. **`diagnosis_revision` 只用 `material_change TINYINT`（0/1 布尔），不加 `change_kind` 枚举。**
3. **`material_change` 的计算口径写死**（纯函数，可单测）：
   - 比对集 = `fault_type`、`result`、`suggested_action`、`parts_plan_json`（`D-I3` 已定，本轮固化实现）；
   - 比对对象 = 同 `(order_id, revision_no-1)` 的行；
   - 首版（`revision_no=1`）**`material_change=0`**（无前序可比，不构成"变更"）；
   - `parts_plan_json` 比对前先做**规范化**（`09 §1.7` 同款 key 排序、数组按 `partId` 升序），否则顺序不同会被误判为实质变更。
4. **补 `change_summary VARCHAR(500) NULL`**（修订说明，人工填写，`D-I3` 之外的第四个可写字段）。
5. **状态语义写死**：
   - 实质性变更 + 存在 `SENT`/`CONFIRMED` 报价 → 同事务把该 `quote_version.status` 置 `VOID`（`void_reason=2`）、`repair_order.quote_status` 置 `1`（草稿待重报）、`current_quote_version_id` 置 NULL；
   - **不自动改订单状态**。S40/S50 上做实质性变更 → `4101`，必须先 `B3 ROLLBACK_STEP(40→30)` 或 `B5 ROLLBACK_STEP(60→50)`+`B4`；
   - S30 上做实质性变更后，若需回到 S20 重做诊断，走 `R2 REQUEST_MORE_DIAGNOSIS`（`07 §3.2 R2`），**不是** `B2`。`B2` 是"操作失误纠错"，`R2` 是"业务要求补充"。两者都是 30→20，但 `action` 不同（`ADR-0031` `A3` 已允许）。

### 理由
- `AGENTS §7.1` 第 3 条「不同语义的流转必须用不同白名单」+ `ADR-0031`「状态机已定稿」→ **不得改四张边表**；只能让 ADR 的文字向已定稿的状态机靠。
- 不加 `change_kind`：`material_change` 是**二值判定**（实质/非实质），加一个枚举会造出第三个取值（"既非实质也非非实质"），引入不可判定的状态。`AGENTS §7.2` 的三态要求针对的是"判定输入缺失"（未录入/待判定/不合格），而这里的输入总是齐的（前后两版都在库里），不存在第三态。
- `material_change` 由纯函数计算而非人工勾选：`AGENTS §7.2` 第 5 条要求判定逻辑是纯函数可单测；让人工声明"这是实质性变更"等于把判定权交给操作者，可被滥用（勾"非实质"以规避重新报价）。

### 排除了什么
- ❌ **`change_kind TINYINT`（1 实质/2 非实质/3 更正说明）**：第 3 个值是伪概念。
- ❌ **保持 ADR-0024 原样（任何修改都退回 S30）**：会让"补一句客户风险告知"也退流程，`07 §4.1` L270 已明确反对（"会逼出大量无意义重报"）。
- ❌ **实质性变更自动改订单状态**：状态流转必须经动作码入口（`ADR-0031`），否则 `order_status_log.from/to` 会出现无 action 的行。

### 影响
`07 §4.1` 补 `change_summary` 与计算口径；`ADR-0024` 文字收窄（§11.1）。

---

## 7. C7 · 逻辑删除与唯一键的真实陷阱

### 现象
- `ADR-0007` L53："统一 `deleted_at DATETIME NULL`；唯一键只含业务键（**或在需要的表上含 `deleted_at`**）"。
- MySQL 唯一索引**把 NULL 视为互不相等**：`UNIQUE(phone, deleted_at)` 下，两条 `deleted_at IS NULL` 的相同 `phone` **不会**冲突 —— 约束形同虚设。
- `07 §5.4.7` L517-518 给了 `uk_customer_phone`、`device.sn` UNIQUE、`part.code` UNIQUE，全部未处理删除位。

### 裁决
采用**生成列方案**（主理人已在 8.0.44 实测）：`【已核实】` `active TINYINT GENERATED ALWAYS AS (IF(st IN (1,2),1,NULL)) STORED` + `UNIQUE(oid,active)` → 第二条活跃行报 `ERROR 1062`；`st=3` 的行因 `active=NULL` 不受约束。落到本项目：

```sql
active_flag TINYINT GENERATED ALWAYS AS (IF(deleted_at IS NULL, 1, NULL)) STORED,
UNIQUE KEY uk_customer_phone (phone, active_flag)
```
- 生效语义：**最多 1 条未删除行**拥有该 `phone`；已删除行因 `active_flag=NULL` 互不冲突，**可以任意多条**。
- 适用范围（5 处）：`customer.phone`、`device.sn`、`part.code`、`sys_user.username`、`quote_version` 的 `active_flag`（后者判据是 `status` 而非 `deleted_at`，见 C2）。
- DDL 级表达方式、代价、验证方法见 `09 §1.3` 与 `09 §5`。

### 理由
- 唯一一条能让"软删除 + 业务唯一"同时成立的**数据库级**约束方案，且已在目标版本实测。
- 生成列是 `STORED` 而非 `VIRTUAL`：`VIRTUAL` 生成列不能建 `UNIQUE` 索引的前缀？—— 实际 MySQL 8 允许 `VIRTUAL` 生成列建二级索引，但 `UNIQUE` 在 `VIRTUAL` 列上可用性在早期版本有坑；`STORED` 是稳妥选择，代价是多 1 字节/行 + 一次写放大。本项目数据量级（万级）无影响。
- `active_flag` 命名不含 `ai`（`AGENTS §14`），且语义自明。

### 排除了什么
- ❌ **`UNIQUE(phone, deleted_at)`**（`ADR-0007` 原文字暗示的方案）：NULL 互不相等，**约束不生效**。这是必须纠正的原文。
- ❌ **上游方案 `deleted BIGINT = 行自身 id`**：`ADR-0007` 已明确排除（实体 `Integer` vs DDL `BIGINT` 类型不一致，且"禁止用 `baseMapper.delete()`"这条隐性约束不可强制）。
- ❌ **物理删除**：审计不允许（`ADR-0007`）。
- ❌ **靠 `UNIQUE(phone)` 不做删除位 + 删除时改 phone 为 `_deleted_<id>`**：污染业务数据，客户手机号在历史单上再也查不到。
- ❌ **纯服务层校验唯一**：并发下必然漏（两个请求同时 `SELECT` 都不存在 → 都 `INSERT`）。数据库约束是唯一可靠层。

### "二次删除不撞键"的验证方法（写进 `09 §5`）
1. 插入 3 条同 `phone` 的记录，逐条 `UPDATE ... SET deleted_at = NOW(3)` → **3 条全部成功**（第 2 条起 `active_flag` 已为 NULL，与已删除行的 NULL 不冲突）。
2. 再插 1 条同 `phone` 的未删除行 → **成功**。
3. 再插第 2 条同 `phone` 的未删除行 → **`ERROR 1062`**（证明约束真的生效，不是"看起来生效"）。
4. 步骤 2 与 3 必须成对执行，**只做步骤 2 会得到"约束不生效也能通过"的假绿**。

### 影响
`07 §5.3` 通用列规范补 `active_flag`；`07 §5.4.7` 的唯一键描述改；`09 §1.3` 给出完整 DDL 形态。

---

## 8. C8 · 报告快照的可追溯列缺失

### 现象
| 要求 | 位置 | `07 §5.4.5` 现状 |
|---|---|---|
| 快照含诊断版本号、已确认报价版本号与金额、质检结论 | `07 §4.5` R-I2 L339 | 只在 `snapshot_json` 里当字符串 |
| 生成时"读取当前诊断版本、已确认报价、质检、交付" | `api-spec §9.1` L301 | 无列承载 |
| `report_version` 列 | `07 §5.4.5` L486-496 | 只有 `report_no`/`order_id`/`version_no`/`status`/`template_*`/`snapshot_json`/`content_hash`/`generated_*`/`issued_*`/`void_reason` |

后果：无法 join，无法做完整性校验（"报告引用的诊断版本是否存在且属于本单"），也无法回答"这份报告是基于哪一版质检出的"。

### 裁决
1. **加 3 列（均可空）+ 1 列（`supersedes_version_id`）**：`diagnosis_revision_id BIGINT NULL`、`quote_version_id BIGINT NULL`、`qc_check_id BIGINT NULL`、`supersedes_version_id BIGINT NULL`。
   - 可空理由：NFF 单无报价、无质检（`07 §3.4` "不生成维修/质检记录"）；`S60` 生成草稿时尚未 `DELIVER`。
2. **`content_hash` 规范化口径写死**（7 条，见 `09 §1.7`）：JSON key 按 UTF-8 字节序升序、无缩进、无空格分隔符；金额固定 2 位小数字符串；时间 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`；**空值省略 key**（不写 `null`）；数组保序不排序；布尔小写；字符串做 NFC 归一化。`SHA-256(UTF-8)` 小写 hex，存 `CHAR(64)`。
3. **"已签发不可变"用触发器，不用纯应用层。** 规则：`BEFORE UPDATE ON report_version`，若 `OLD.status IN (2=ISSUED, 3=VOID)` 且任一内容列（`snapshot_json`/`content_hash`/`report_no`/`version_no`/`template_*`/`diagnosis_revision_id`/`quote_version_id`/`qc_check_id`/`generated_*`）变化 → `SIGNAL SQLSTATE '45000'`。**必须覆盖 `OLD.status IN (ISSUED, VOID)` 两种状态**：只看"内容列变化"不够——`status` 2→3（作废）之后 `OLD.status` 不再是 2，内容随后就可被改写（主理人已证实此漏洞）。另加 `BEFORE DELETE` 禁止删除 `ISSUED`/`VOID` 行。

### 理由
- 三列的价值：① 可 join 出"报告 vs 当前数据"的差异视图（答辩演示"报告不随数据变"时需要并排展示两侧）；② 迁移末尾可跑一条自检 `SELECT COUNT(*) FROM report_version rv LEFT JOIN diagnosis_revision dr ON dr.id = rv.diagnosis_revision_id WHERE rv.diagnosis_revision_id IS NOT NULL AND (dr.id IS NULL OR dr.order_id <> rv.order_id)` → `should_be_0`（`ADR-0006` 的 fail-loud 模式）。
- 触发器而非应用层：`AGENTS §9` 的"改表五件套"只覆盖正常路径；Mapper 直写、DBA 手改、未来的批量修复脚本都能绕过 Service。`R-I1` 是"必须被测试证明"的不变量，只能由 DB 层强制。`【已核实】` Flyway 12.4.0 支持在迁移里 `DELIMITER $$ ... $$` 建触发器，`SIGNAL 45000` → `ERROR 1644 (45000)`。
- `content_hash` 必须写死规范化：否则"同一份快照算出两个 hash"会让 `R-I1` 的验证变成不可复现的谜题（`AGENTS §0` 第 3 条"可验证优先于好看"）。

### 排除了什么
- ❌ **只靠 `snapshot_json` 内部字符串**：无法 join，抽取 JSON 内部字段做 join 会退化为全表扫 + 无类型安全。
- ❌ **纯应用层不可变（不写触发器）**：无法回答"绕过 Service 写会不会改"这个审计问题。
- ❌ **用 `CHECK` 代替触发器**：`CHECK` 不能引用 `OLD` 行。
- ❌ **触发器只判 `OLD.status = 2`**：漏掉 `VOID` 后仍可改的漏洞（已证实）。
- ❌ **`content_hash` 用"JSON 原文字节"**：原文含缩进/顺序，不同序列化库结果不同，不可复现。

### 影响
`07 §5.4.5` 补 4 列 + 唯一键调整（`uk_rv_report_no(report_no)` 去掉 `version_no`）；`07 §4.5` R-I2 补"三列可 join 校验"；`api-spec §9.1` 生成逻辑补"同时落三列"。

---

## 9. C9 · 表数口径与分类

### 裁决
**24 张 = 核心 10 / 支持 7 / 基础设施 7**。完整清单与职责见 `09 §2`。变化只有一处：

| 类别 | T-P101 | 本轮 | 变化 |
|---|---:|---:|---|
| 核心业务表 | 10 | 10 | — |
| 支持表 | 7 | 7 | — |
| 基础设施表 | 6 | **7** | **+`idempotency_record`** |
| 合计 | 23 | **24** | +1 |

`idempotency_record` 归**基础设施**而非支持表，判据（写死，供以后新增表复用）：
- **支持表** = 承载某条业务不变量（流水/余额/审批/附件），**删掉会破坏某条 `07 §4` 的不变量**；
- **基础设施** = 承载横切运行时能力或配置主数据，**清空不影响业务不变量**（`order_status_log` 才是审计事实，`idempotency_record` 只是请求去重凭据，清空后最坏结果是"重试不再被识别"）。

### 理由
- 不为凑 23 合并实体：`ADR-0033` 已明确"不为凑数字删版本表"；本轮同理不为凑 23 把 `idempotency_record` 塞进 `order_status_log`（见 C3 的排除项）。
- 不为凑 24 硬拆：`quote_item`/`qc_item` 已经是分离的明细表，没有可拆的。

### 影响
`ADR-0033` 表数口径（§11.1）、`09 §2`。

---

## 10. 次要项裁决（逐条一句话结论）

| # | 事项 | 结论 | 理由 |
|---:|---|---|---|
| S1 | `quote_version` 的 Q-I1（同订单最多 1 个 `DRAFT`/`SENT`）能否 DB 层落实 | **能**。`active_flag TINYINT GENERATED ALWAYS AS (IF(status IN (1,2),1,NULL)) STORED` + `UNIQUE(order_id, active_flag)` | 与 C7 同一手法；`CONFIRMED` 后 `active_flag=NULL`，正好允许"确认后重新报价"再建新版。**`uk_qv_order_ver(order_id, version_no)` 仍需要**（保版本号唯一），两者互补不重复 |
| S2 | `order_status_log.UNIQUE(order_id, request_id)` 是否与"一次动作多条日志"冲突 | **冲突，删除该唯一键**，改普通索引 `idx_osl_req(order_id, request_id)`；幂等职责移交 `idempotency_record` | `PATCH /orders/{id}` 的字段级 diff 一次写多行（`api-spec §5.3` L194），共用 `request_id` 必撞唯一键。且 `order_status_log` 是"只追加流水"（`AGENTS §6.3`），不该兼幂等 |
| S3 | `branch` 单网点（U3）的 `branch_id` 职责与种子 | `branch_id BIGINT NOT NULL DEFAULT 1`；首版**固定为 1**；种子插 1 行 `(id=1, code='MAIN', name='总店', status=1)`，用 `INSERT ... ON DUPLICATE KEY UPDATE code=code` 保证幂等 | 字段保留是为多网点不改表结构；`DEFAULT 1` 让所有 `INSERT` 不必显式传（建单接口也不收 `branchId`，`api-spec §1` L33 已禁客户侧传 `branchId`）。数据范围首版只校验"用户 branch = 订单 branch"，多网点时扩展 `scope` |
| S4 | `qc_item.conclusion` 三态 vs `qc_check.result` 语义边界 | **`qc_check.result` 是派生值，不是人工填的**：全项 `1(合格)` → `1`；存在 `2(不合格)` → `2`；存在 `3(待判定)` → **不得为 `1`**（保持 `0 进行中` 并阻断 `PASS_QC`） | "未录入" = `qc_item` 行不存在（不落库）；"待判定" = `conclusion=3`；"不合格" = `conclusion=2`（`AGENTS §7.2` 第 3 条三态）。`result=1` 时若存在 `3` 就是"把待判定当通过"，由触发器 `trg_qc_check_bu` 硬拦 + `PASS_QC` 服务层校验 |
| S5 | U1 质保口径 | **首版默认 `[假设-A]`**：设备级统一 `warranty_months`，不做品牌/品类/部件差异化；`warranty_end_at = delivered_at + warranty_months` 在 `DELIVER` 时算定落库 | `ADR` 无结论，`07 §9` U1 只给了建议默认。字段设计已兼容差异化（`warranty_rule_code` + `warranty_basis`），规则表后置不阻塞 DDL |
| S6 | U2 免确认额度 | **首版默认 `[假设-B]`：关闭**（必须客户确认）。**不新增列** | 加 `auto_confirm_threshold` 列而无消费方 = 死列；开启时用 `quote_version.approval_id` + 配置项即可，不需要表结构变更 |
| S7 | U5 NFF 收费 | **首版默认 `[假设-C]`：NFF 免费**；`inspection_fee` 列存在但 NFF 路径写 0；收费场景走 E2 `REFUSE_REPAIR` 的 `inspectionFee` | `ADR-0034` L248 已写"NFF 不收费"，属已有结论，不算未决；`inspection_fee` 列是 E2 的需要 |
| S8 | U6 单号规则 + 并发安全生成 | `order_no = 'WX' + yyyyMMdd + LPAD(seq,6,'0')`（16 字符）；`report_no = 'WG'+...`、`case_no='SH'+...`，**三种单据共用同一个日序列**（不要求各自连号）；并发安全靠 `branch` 行的原子计数 + `UNIQUE(order_no)` 兜底重试（≤3 次） | 不引入 Redis（`ADR-0035`）；不加序列表（不扩表数）。SQL 见下方 |
| S9 | 金额 `DECIMAL(12,2)` 上限够不够 | **不够（对汇总列）**。核算：行金额上限 `999,999.99 × 9,999.99 ≈ 9.99999e9` 已贴死 `DECIMAL(12,2)` 上限 `9,999,999,999.99`；100 行汇总必然溢出 → **汇总列升到 `DECIMAL(14,2)`**，行级保持 `12,2` | 见下方"金额分级"表。这修订 `ADR-0035` 的"金额 `DECIMAL(12,2)`"为两级 |
| S10 | 舍入与折扣计税顺序 | 写死：①`amount = HALF_UP(unit_price × qty, 2)`；②`amount_net = Σamount`；③`discount_amount` 若按比例则 `HALF_UP(amount_net × discount_pct / 100, 2)`；④`taxable = amount_net − discount_amount`（须 ≥0）；⑤`tax_amount = HALF_UP(taxable × tax_rate, 2)`；⑥`amount_gross = taxable + tax_amount` | `07 §4.2` 完全没写 `discount` 在税前还是税后 —— 这是**第 10 处遗漏**。裁决"折扣先于计税"：税基应是实收额，且客户看到的是折后总价 |
| S11 | 时间字段默认值口径 | **全库统一口径，对齐 `ADR-0042` ⑥**：`created_at`/`updated_at` 均为 `DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)`，**`updated_at` 不加 `ON UPDATE CURRENT_TIMESTAMP(3)`**；**应用赋值为主**（MP `MetaObjectHandler`），DDL 默认值只作手工 SQL 兜底；业务时间列（`delivered_at`/`generated_at`/`issued_at`/`confirmed_at`/`sent_at`/`closed_at`）同样由应用赋值。`operated_at`（流水表）用 DDL 默认值 | **`ON UPDATE` 的四条危害**（比"单一写者"更硬）：① 审计时间出现**第二写者**，排查"谁打的戳"永远说不清；② **数据修正脚本会静默改写业务审计**（一条 `UPDATE … SET remark=…` 就推进了 `updated_at`，而该 SQL 往往不在审计范围内）；③ **让"不该发生的写入"不可见** —— `09 §5` 有一条验证「售后全流程后原单 `updated_at` 不变」（`A-I1`），开启 `ON UPDATE` 后任何误触都被"正常时间推进"掩盖，测试更难发现越界写；④ 把审计可信押在流程（runbook：谁改的、为什么、写变更单）上比押在 DB 默认值上更稳 —— **DB 偷偷补戳反而让责任人隐没**。**代价（可接受）**：裸 SQL 修复后 `updated_at` 会陈旧 —— 这正是"该走 runbook 而非靠 DB 补戳"的体现；另可用"事务开头取一次时间"避免同事务多表毫秒差 |
| S12 | 是否建物理外键 + 如何验证"非法关联被拒绝" | **不建物理外键**（沿用 `ADR-0017`/`07 §5.1`）。**正面回答：无物理外键时数据库不会拒绝非法关联**，这是必须承认的事实 | 非法关联的拒绝由三层承担：① **服务层**写前 `exists` 校验（可测，`4103`/`403`）；② **迁移末尾 orphan 自检**（fail-loud，`should_be_0`）；③ **集成测试**（`ADR-0025` 的 `-Pit` profile）。`09 §5` 为每条不变量标注"**DB 可验证 / 仅服务层可验证**"。若验收标准必须是"真库插入非法外键被拒绝"，则唯一满足方式是加 `FOREIGN KEY`，需推翻 `ADR-0017` —— 列为 §13 `N1` 待用户裁决 |
| S13 | 是否加 `enum`/`SET` 类型 | **禁止**（`AGENTS §9`）。全部 `TINYINT` + `CHECK (col IN (...))` 白名单 | `CHECK` 在 8.0.44 强制生效（`【已核实】`），因此"状态禁止字符串"可在 DB 层落地 |
| S14 | `TINYINT(1)` 还是 `TINYINT` | **统一 `TINYINT`，不用显示宽度**；布尔语义列加 `CHECK (col IN (0,1))` | `【推断】` MySQL Connector/J 9.7.0 的 `tinyInt1isBit` 默认 `true`，会把 `TINYINT(1)` 映射成 `Boolean`，与 MP 实体 `Integer` 冲突。`TINYINT` 避开该坑，语义由 `CHECK` 保证 |
| S15 | `order_status_log.event_type` 是否够用 | 从 5 值扩到 **6 值**：`1` 正向 / `2` 退回 / `3` 回退 / `4` 异常 / `5` 售后 / **`6` 字段变更（`FIELD_UPDATE`）** | `api-spec §5.3` L194 的 `event_type=1, action=FIELD_UPDATE` 会把"改故障描述"混进"正向流转"统计，导致状态机漏斗图失真 |

**S8 的发号 SQL（写进 `09 §3.1` 与 §7）**：
```sql
-- 同一事务内，第一步（branch 行锁 + 原子自增，跨天归 1）
UPDATE branch
   SET seq_value = IF(seq_date = CURDATE(), seq_value + 1, 1),
       seq_date  = CURDATE()
 WHERE id = 1;
-- 第二步（行锁仍在本事务内，读到的一定是刚写入的值）
SELECT seq_value, seq_date FROM branch WHERE id = 1;
-- 应用侧：order_no = CONCAT('WX', DATE_FORMAT(seq_date,'%Y%m%d'), LPAD(seq_value,6,'0'))
```
代价：`branch` 行成为全局热点（单网点无所谓，多网点按 `branch_id` 分片天然分散）；`UNIQUE(order_no)` 兜底，冲突时重试 ≤3 次（理论上不发生）。

**S9/S10 的金额分级表（写进 `09 §1.5`）**：

| 层级 | 列 | 类型 | 业务上限 | 理由 |
|---|---|---|---:|---|
| 单价 | `quote_item.unit_price`、`part.ref_price` | `DECIMAL(12,2)` | `999,999.99` | 单件配件/单小时工时 |
| 数量 | `quote_item.qty`、`part_stock.qty_on_hand`、`part_stock_txn.qty` | `DECIMAL(12,2)` | `9,999.99` | 支持 0.5 米线材 |
| 行金额 | `quote_item.amount` | `DECIMAL(12,2)` | `9,999,999,999.99` | `unit_price × qty` 上界 ≈ `9.99999e9`，贴死但**不溢出** |
| 汇总 | `quote_version.amount_net`/`tax_amount`/`amount_gross` | **`DECIMAL(14,2)`** | `999,999,999,999.99` | 100 行 × `9.99999e9` ≈ `1e12`，`12,2` 必溢出 |
| 收款 | `repair_order.paid_amount`、`inspection_fee`、`after_sales_case.refund_amount` | **`DECIMAL(14,2)`** | 同上 | 与汇总同级 |
| 比率 | `tax_rate` / `discount_pct` | `DECIMAL(5,4)` / `DECIMAL(5,2)` | `1.0000` / `100.00` | — |

行数上限 **100 行/报价**（服务层校验 + `4103`），这是让 `14,2` 足够的前提，必须与类同级校验一起写进代码。

---

## 11. 需要新增的 ADR（完整正文，交主理人汇编入 `DECISIONS.md`）

### ADR-0037 · 已交付工单为绝对终态：删除 B6，REOPEN 降级为建单语义

- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `07 §3.1` 把 `S70` 标为终态，同表又给出"敏感回退→S60"，`§3.2` 有 `B6 ROLLBACK_STEP 70→60`，`api-spec §4.1` 为此配了 `order:rollback:delivered`。这与 `ADR-0021`「已交付后的问题走 `after_sales_case`，不复活工单」直接冲突。同时 `07 §3.1` 的 `S80` 写"仅 24h 内可重开（`order:reopen`）"，但 `REOPEN` 不在四张边表任何一条里，违反 `ADR-0031`「每个 action 唯一映射 `(edgeSet, from, to)`」。
- **Decision**: ① 删除 `B6`，`ROLLBACK` 降为 5 条（B1~B5），`S70` 无任何业务出边；② 删除权限 `order:rollback:delivered`；③ `REOPEN` 定义为**建单语义**：`POST /api/orders` 的 `sourceOrderId` 参数（原单必须 `S80`、同一 `customer_id`、24h 内），**不属于** `POST /orders/{id}/actions`；④ 交付后纠错三档落点：常规走 `after_sales_case.REWORK` 生成新单，退款走 `after_sales_case.REFUND`，纯录入错误的极端场景走 **DBA/管理员直线修正 + 双人审批 + `approval_record(biz_type=9)` + `order_status_log(event_type=6)`**，**不进业务状态机、不提供 HTTP 动作**。
- **Consequences**: `S70`/`S80` 成为不可被业务流篡改的终态，`4102` 的断言强度回到"绝对拒绝"；`07 §7` 合法边由 12 条降为 11 条。代价是"交付后发现录错签收人"必须走运维通道，不能由客服自助处理 —— 接受，因为该场景频率低且影响面窄。
- **排除了什么**: 保留 `B6` + 双人确认（双人确认解决操作风险，不解决语义错误；且需新增第 4 层权限维度）；把 `REOPEN` 加进 `EXCEPTION`（80→10）会让 `S80` 失去终态性，并覆盖取消原因与结算结论；新建 `order_correction` 表（违反 `ADR-0033`，`approval_record` 已够用）。

### ADR-0038 · 逻辑删除下的"活跃唯一"用 STORED 生成列表达

- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `ADR-0007` 写"唯一键只含业务键（或在需要的表上含 `deleted_at`）"。但 MySQL 唯一索引把 `NULL` 视为互不相等：`UNIQUE(phone, deleted_at)` 下两条 `deleted_at IS NULL` 的相同手机号**不会冲突**，约束形同虚设。`customer.phone`、`device.sn`、`part.code`、`sys_user.username` 都要求"未删除行内唯一、已删除行可重复"。
- **Decision**: 统一用 **STORED 生成列** `active_flag TINYINT GENERATED ALWAYS AS (IF(deleted_at IS NULL, 1, NULL)) STORED`，唯一键改为 `UNIQUE(业务键, active_flag)`。同一手法用于 `quote_version` 的"部分唯一"：`active_qv TINYINT GENERATED ALWAYS AS (IF(status IN (1,2), 1, NULL)) STORED` + `UNIQUE(order_id, active_qv)`，把 Q-I1（同订单最多 1 个 `DRAFT`/`SENT`）变成数据库约束。
- **Consequences**: 约束真正生效（`【已核实】` 8.0.44 上第二条活跃行报 `ERROR 1062`，非活跃行可多条）；代价是每表多 1 列 + 1 索引 + 一次写放大，万级数据量可忽略。验证必须"先删除再插入"成对执行，只测插入会得到假绿。
- **排除了什么**: `UNIQUE(phone, deleted_at)`（NULL 互不相等，不生效）；上游 `deleted BIGINT = 行自身 id`（`ADR-0007` 已排除，类型不一致 + 隐性约束不可强制）；删除时改写业务键（污染历史数据）；纯服务层校验（并发必漏）。

### ADR-0039 · 报价模型终局：不建 `quote` 父表，`quote_version` 直挂 `order_id`

- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `ADR-0022`（Accepted）写 `quote` + `quote_version` + `quote_item` 三表；`ADR-0032`（Accepted）写"不建 `diagnosis`/`quote`/`report` 父表，只保留版本表 + 订单指针"。两条 Accepted 同时有效，是治理缺陷；`07 §5.2` 与 `api-spec §7` 均已按 `ADR-0032` 落地。
- **Decision**: ① **不建 `quote` 父表**；`quote_version.order_id` 直挂（`NOT NULL`），无 `quote_id` 列；② 当前报价由两列共同定位：`repair_order.current_quote_version_id`（指向客户看到的那一版）+ `repair_order.quote_status`（0 无需/1 草稿/2 已发送/3 已确认/4 已拒绝/5 已作废，其中 `0=NOT_REQUIRED` 是 `quote_version.status` 无法表达的 NFF 语义）；③ `quote_version` 不可变由触发器保证（`OLD.status IN (3,5,6)` 时禁止改内容列，允许只改 `status`）；④ 补 `void_reason`/`void_note`，不依赖 `supersedes_version_id` 单链表达作废原因；⑤ `ADR-0022` 的其余部分（版本化、快照冗余、折扣阈值审批、金额规范）**继续有效**。
- **Consequences**: 少 1 张恒等 1:1 的空壳表，少一次 join；`07 §1.1`「1:1 且无独立生命周期 → 字段」的判定原则自洽。代价是 `repair_order.quote_status` 与 `quote_version.status` 需同事务同步，该一致性**无法用单条 SQL 约束表达**，只能服务层 + 集成测试。
- **排除了什么**: 保留 `quote` + `quote_version`（1:1 冗余、`order_id` 两份真相）；`quote_version` 挂 `quote_id`（`ADR-0031` 的动作入口以 order 为主键，多绕一层需额外 join 才能校验"版本属于本单"）；只靠 `supersedes_version_id` 表达作废（无法区分"客户拒绝"与"诊断变更"）。

### ADR-0040 · 统一幂等表 `idempotency_record`（表数口径 24）

- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `api-spec §1` 承诺"所有 `POST` 必须带 `Idempotency-Key`，同键重复返回首次结果"，但持久化载体只有 `order_status_log(order_id, request_id)` 与 `part_stock_txn.biz_key`。前者在**建单时还没有 `order_id`**，且没有 `request_hash`（无法拒绝同键不同体）与 `response_body`（无法回放首次响应）。`POST /orders`、`/diagnoses`、`/quotes`、`/qc`、`/reports`、`/after-sales-cases` 全部裸奔。
- **Decision**: 新增基础设施表 `idempotency_record`：`UNIQUE(scope, idem_key)`；列含 `request_hash CHAR(64)`、`status`（1 PROCESSING/2 SUCCEEDED/3 FAILED）、`response_code`、`response_body JSON`、`resource_type`、`resource_id`、`locked_at`、`expires_at` + 审计四字段。语义：同键同 hash → 回放首次 `code`+`body`（`PROCESSING` 则 `4202` 处理中）；同键不同 hash → `4202`；幂等记录与业务记录**同一本地事务**（事务开头插 `PROCESSING`，靠唯一索引锁等待串行化）；**只落成功**；`expires_at = created_at + 24h`，应用侧 `@Scheduled` 物理清理 7 天前的记录（**不设 `deleted_at`、不建 MySQL `EVENT`**）。同时删除 `order_status_log.UNIQUE(order_id, request_id)`，改普通索引，幂等职责单点收敛。表数口径更新为 **24 = 核心 10 / 支持 7 / 基础设施 7**。
- **Consequences**: "所有 POST 幂等"从承诺变为可验证事实；代价是多一张表与每次写多一次 `INSERT`+`UPDATE`，以及同一幂等键的并发请求会阻塞在锁等待（可接受，本来应返回首次结果）。
- **排除了什么**: 只给 `order_status_log` 加列（建单场景无解，且让只追加流水表兼幂等职责）；把幂等放 Redis（`ADR-0035` 明确不引入）；失败也落记录（引入"必须先清理才能重试"的运维负担）；`SELECT ... FOR UPDATE` 做幂等（首次请求无行可锁）。

### ADR-0041 · 配件流水七值闭集与方向语义

- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `07 §4.3` 写 6 值（含 `RELEASE`/`ADJUST`、缺 `SCRAP`），`ADR-0023` 写 5 值（含 `SCRAP`、缺 `RELEASE`/`ADJUST`），`07 §5.5` 未列全。`RELEASE` 是"取消/作废时释放预留"的必需语义（`B2`/`B3`/`E4`/`D-I4` 四条路径都用到），`SCRAP`（报废）与 `ADJUST`（盘点调整）语义不同不可合并。
- **Decision**: 闭集 **7 值**：`1 IN`(+on_hand)、`2 RESERVE`(+reserved)、`3 RELEASE`(−reserved)、`4 CONSUME`(−on_hand −reserved)、`5 RETURN`(+on_hand)、`6 SCRAP`(−on_hand)、`7 ADJUST`(±on_hand)。三条硬规则：① `qty` 一律存**正数绝对值**（`CHECK qty > 0`），方向由 `txn_type` 决定；② `ADJUST` 是唯一允许 `order_id IS NULL` 的值，`CHECK ((txn_type=7 AND order_id IS NULL) OR (txn_type<>7 AND order_id IS NOT NULL))`；③ `RELEASE`/`RETURN`/`SCRAP`/`ADJUST` 必须填 `reason_code` 闭集码，`SCRAP`/`ADJUST` 必须有 `approval_id`。合法前置状态见 `09 §4.5`。
- **Consequences**: 所有四条"释放预留"路径有专有枚举值，`qty_on_hand` 不再被虚增；损耗统计可与记账修正分离。代价是枚举值从 5 增至 7，`txn_type` 的 `CHECK` 白名单与单测矩阵需覆盖 7 值 × 前置状态。
- **排除了什么**: 合并 `SCRAP`+`ADJUST`（丢失损耗 vs 记账错误的区分）；删 `ADJUST`（盘亏无法表达）；加 `TRANSFER`（首版单网点无场景，加进闭集等于预留永远走不到的分支）；用负 `qty` 表达方向（双重否定产生歧义，对账 SQL 要写 `CASE`）。

### ADR-0042 · 数据字典口径：快照可追溯列、不可变触发器、金额分级与列类型

- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `07 §4.5` R-I2 要求报告快照含诊断版本号/已确认报价版本号与金额/质检结论，但 `report_version` 只有 `snapshot_json` 内的字符串，无法 join 与完整性校验；`ADR-0036` 只写了"`ISSUED` 后不可改"没有实现层裁决（应用层还是 DB 层）；`ADR-0035` 的"金额 `DECIMAL(12,2)`"对汇总列不够用（行金额上界 ≈ `9.99999e9`，100 行汇总到 `1e12` 必溢出）；`07 §4.2` 未规定折扣在计税前还是后；时间列默认值与 `TINYINT(1)` 的 JDBC 映射未统一。
- **Decision**: ① `report_version` 加可空三列 `diagnosis_revision_id`/`quote_version_id`/`qc_check_id` + `supersedes_version_id`，支持 join 与迁移末尾 orphan 自检；② `content_hash` 规范化口径写死 7 条（key 按 UTF-8 字节序、无缩进无空格、金额固定 2 位小数字符串、时间 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`、**空值省略 key**、数组保序、字符串 NFC）；③ "已签发不可变"用 **`BEFORE UPDATE`/`BEFORE DELETE` 触发器**，必须覆盖 `OLD.status IN (ISSUED, VOID)` 两种状态（只看"内容列变化"会漏掉"作废后仍可改"）；报价版本同理；质检结论一致性用触发器拦"`result=1` 且存在待判定项"；④ 金额**两级**：行级 `DECIMAL(12,2)`（单价 ≤ `999,999.99`、数量 ≤ `9,999.99`、行数 ≤ 100），汇总级 `DECIMAL(14,2)`；⑤ 折扣**先于计税**，公式写死（见 `09 §1.5`）；⑥ 时间一律 `DATETIME(3)`，应用侧 `Asia/Shanghai`；`created_at`/`updated_at` 用 `DEFAULT CURRENT_TIMESTAMP(3)`，**`updated_at` 不加 `ON UPDATE`**，应用赋值为主、DDL 默认值兜底（理由见 `09 §1.4` 的四条）；业务时间列由应用赋值；⑦ 布尔语义列统一 `TINYINT` + `CHECK (col IN (0,1))`，**不用 `TINYINT(1)`**（Connector/J 9.7.0 的 `tinyInt1isBit` 默认 `true` 会映射成 `Boolean`）。
- **Consequences**: `R-I1`（报告不随数据变）有可复现的验证方式；金额不会在 100 行报价上静默溢出；报告/报价的不可变不依赖 Service 层的自律。代价是 7 个触发器需随迁移维护，且触发器内的错误只返回 `ERROR 1644 (45000)`，应用侧必须把它翻译成 `4102`/`4105`。
- **排除了什么**: 只靠 `snapshot_json` 内部字符串（无法 join、无类型安全）；纯应用层不可变（Mapper 直写/DBA 手改可绕过）；`CHECK` 代替触发器（`CHECK` 不能引用 `OLD`）；触发器只判 `OLD.status = ISSUED`（已证实的漏洞）；汇总列沿用 `12,2`（必溢出）；折扣在计税之后（税基不等于实收）；`updated_at` 用 `ON UPDATE`（会让数据修正脚本静默改写审计时间）。

### 11.1 对既有 ADR 的文字修订建议（交主理人汇编，本轮不改 `DECISIONS.md`）

| ADR | 修订点 | 改成 |
|---|---|---|
| ADR-0022 | Decision 中的 "`quote` + `quote_version` …" | "`quote_version` + `quote_item`（**不建 `quote` 父表**，见 ADR-0039）；`CONFIRMED` 不可改由触发器兜底" |
| ADR-0023 | Decision 中的枚举 "`IN/RESERVE/CONSUME/RETURN/SCRAP`" | "七值闭集 `IN/RESERVE/RELEASE/CONSUME/RETURN/SCRAP/ADJUST`（见 ADR-0041）" |
| ADR-0024 | Decision 中的 "**任何修改**生成 … 并**自动退回 S30**" | "**实质性修改**（`material_change=1`）生成修订并**同事务作废当前报价**（`void_reason=2`），**不自动改订单状态**；非实质性更正在 S20/S30/S40 允许且不改状态。状态回退仍走 `R2`/`B2`/`B3` 动作码。" |
| ADR-0033 | 表数与分类 | "24 = 核心 10 / 支持 7 / 基础设施 7；`idempotency_record` 属基础设施（清空不破坏业务不变量）" |
| ADR-0035 | 幂等载体 | "`requestId` 作幂等键（`order_status_log(order_id,request_id)` 唯一）" → "统一 `idempotency_record(scope, idem_key)` 唯一（见 ADR-0040）；`order_status_log.request_id` 降级为审计字段" |
| ADR-0035 | 金额 | "金额 `DECIMAL(12,2)`" → "行级 `DECIMAL(12,2)`，汇总/收款级 `DECIMAL(14,2)`（见 ADR-0042）" |
| ADR-0036 | 不可变实现层 | 补一句"`ISSUED`/`VOID` 后的不可变由 `BEFORE UPDATE`/`BEFORE DELETE` 触发器强制，覆盖 `OLD.status IN (ISSUED, VOID)`（见 ADR-0042）" |
| ADR-0007 | 唯一键 | Decision 中"（或在需要的表上含 `deleted_at`）" → "唯一键含 **STORED 生成列 `active_flag`**，不含 `deleted_at`（`NULL` 互不相等，含 `deleted_at` 的联合唯一键不生效，见 ADR-0038）" |

---

## 12. 对 `07-domain-arch.md` 与 `api-spec.md` 的逐处修改清单

> 已在本轮直接落盘。下表为可追溯对照（"原文片段"为修改前文字）。

### 12.1 `docs/design/07-domain-arch.md`

| 章节 | 原文片段 | 改成 |
|---|---|---|
| §3.1 表 `S70` 行 | 退回列 `敏感回退→S60` | `无` |
| §3.1 表 `S80` 行 | `仅 24h 内可重开（order:reopen）` | `发起新单（sourceOrderId 指向本单），不改本单状态` |
| §3.1 终态语义 | "`S70` 仅允许一条敏感回退（B6，双人确认）；`S80` 无回退出边，重开走独立动作 `REOPEN`（生成新单并关联，不改原单）" | "`S70`/`S80` **无任何业务出边**。`S80` 的"重开"是**建单语义**（`POST /api/orders` 的 `sourceOrderId`），不是状态流转。交付后纠错见 `ADR-0037` 三档落点。" |
| §3.2 ROLLBACK 标题 + B6 行 | `ROLLBACK（…，6 条）` + `B6 | ROLLBACK_STEP | 70→60` | `ROLLBACK（…，5 条）`，删 B6 行 |
| §3.3 A5 | "终态收到任何 `action`（除 B6/REOPEN）→ `4102`" | "终态收到任何 `action` → `4102`" |
| §4.1 诊断版本 | 无 `change_summary` | 补行：`change_summary VARCHAR(500) NULL`；补"`material_change` 计算口径"小节 |
| §4.2 报价与金额 | 未写折扣位置 | 补"S-10 折扣先于计税"的 6 步公式；金额改两级 |
| §4.3 配件台账 | 枚举行 6 值、无 `SCRAP` | 枚举改 7 值；补"`qty` 存绝对值"、"`ADJUST` 的 `order_id` 必须 NULL"、"`SCRAP`/`ADJUST` 需审批" |
| §4.5 报告快照 | R-I2 只写"快照含…" | 补"三列可 join 校验"；`content_hash` 规范化口径移到 `09 §1.7` 并在此引用 |
| §5.1 无物理外键注释 | "跨表一致性由服务层事务 + 迁移自检保证" | 补"**无外键时数据库不拒绝非法关联**，拒绝由服务层 + 迁移 orphan 自检 + 集成测试三层承担（见 `09 §5`）" |
| §5.2 表清单 | 基础设施 6 / 合计 23 | 基础设施 **7**（+`idempotency_record`）/ 合计 **24** |
| §5.3 通用列规范 | 无 `active_flag`、无 `TINYINT` 口径、无时间赋值口径 | 补 `active_flag` 生成列规则、`TINYINT` 不用 `(1)`；**审计时间列写死为"应用赋值为主 + DDL 默认兜底，`updated_at` 不加 `ON UPDATE`"**（对齐 `ADR-0042` ⑥） |
| §5.4.1 `repair_order` | 22 列 | 重写为 31 列 + 审计四字段（见 `09 §3.11`）；`paid_amount`/`inspection_fee` = **`DECIMAL(14,2)`**（收款级，与 §4.2 一致） |
| §5.4.3 `quote_version` | 无 `void_reason`/`active_flag` | 补 3 列；"部分唯一由服务层 + 查询保证，MySQL 8 不建部分索引" → **改由生成列 + 唯一键保证** |
| §5.4.5 `report_version` | 无三列 + `uk_rv_report_no(report_no, version_no)` | 补 `diagnosis_revision_id`/`quote_version_id`/`qc_check_id`/`supersedes_version_id`；唯一键改 `uk_rv_report_no(report_no)` |
| §5.5 支持表 | `order_status_log` 的 **UNIQUE(order_id, request_id)** | 改普通索引 `idx_osl_req(order_id, request_id)`；`request_id` 可 NULL；`event_type` 补 `6 字段变更` |
| §5.5 支持表 | 基础设施"6 张" | +`idempotency_record` |
| §7 | 合法边 12 条 | **11 条**（删 B6） |
| **§5.4 / §5.5（结构瘦身）** | `quote_item`、`qc_check`/`qc_item`、`after_sales_case`、`customer`/`device` 各自整份列字典 | **删列字典，改成"指针到 `09 §3.x` + 只保留不变量"**（`AGENTS §3.1`：同一内容不在两处各写一份）。留存 4 张本轮有变更的表的列清单。行数 720 → **619**（预算 ≤ 620） |

### 12.3 其他文件（非清单内，主动修）

| 文件 | 改动 | 理由 |
|---|---|---|
| `docs/design/02-domain-model.md` | 头部加"已被 `07` 取代"横幅，并逐条列出失效点：`order:reopen`、`order:rollback:delivered`、表数 | 该文件是 T-P101 的草案输入，仍留着两条被 `ADR-0037` 作废的权限，下一个人会误读。**不改正文，只加横幅**（保留演进追溯） |
| `docs/review/01-architecture-review-r2.md` | **头部加一行状态注记**：§3 关于"已交付可回退（`B6` / `order:rollback:delivered`）"的建议已被 `ADR-0037` 否决，现行口径为 `S70` 绝对终态、交付后问题走 `after_sales_case`；**正文一字不动** | 评审记录不可篡改，但也不能让后人照着它去实现一个已被删掉的权限。注记只陈述"哪条失效、依据哪条 ADR"，不改评审的原始判断与证据 |

### 12.2 `docs/api/api-spec.md`

| 章节 | 原文片段 | 改成 |
|---|---|---|
| §1 幂等行 | "所有 `POST` 动作必须带 `Idempotency-Key`（UUID）；同键重复 → 返回首次结果（`code=0`）" | 补"实现载体为 `idempotency_record`（`scope`+`idem_key` 唯一）；同键不同 `request_hash` → `4202`；`PROCESSING` 中重复 → `4202`（见 `09 §3.24`）" |
| §2.2 `4108` | `需要二次确认` / 典型场景 `敏感回退、已耗件回退` | `需要二次确认` / `已消耗配件的回退（B3）` |
| §2.2 `4202` 补充 | `重复操作` | 补典型场景 `幂等键重用且请求体不同`、`幂等键正在处理中` |
| §4.1 `ROLLBACK_STEP` 行 | `B1~B6` … `B6 需 order:rollback:delivered` | `B1~B5`；删 `order:rollback:delivered`；二次确认条件改为"B3 且已消耗配件" |
| §4.1 `DELIVER` 行 | payload 4 字段 | 补 `receiverPhone` 必填标注 + 说明落 `repair_order` 的 4 列 + `warranty_end_at` |
| §4.3 | "同 `Idempotency-Key` 重复请求：返回首次响应…" | 补"同键不同 `request_hash` → `4202`；`PROCESSING` → `4202`；幂等记录与业务写入同一本地事务" |
| §5.1 `POST /orders` | 请求体无来源单 | 补 `sourceOrderId?`/`sourceCaseId?` + 校验规则（原单 `S80`/同客户/24h） |
| §5.3 `PATCH` | `event_type=1, action=FIELD_UPDATE` | `event_type=6（字段变更）, action=FIELD_UPDATE` |
| §7.1 | "若存在 `DRAFT` → 覆盖（同版本）" | 补"覆盖受 `trg_quote_item_bu` 约束；`status<>1` 的版本任何内容列不可改（触发器 `SIGNAL` → `4105`）" |
| §8.3 `DELIVER` | "落 `delivered_at`、`warranty_months`" | 补 `warranty_end_at`、`receiver_*`、`signature_attachment_id`、`paid_amount`；补"一条 `UPDATE` 同写（否则违反 `ck_ro_delivered`）" |
| §9.1 报告生成 | "读取当前诊断版本、已确认报价、质检、交付 → 落 `snapshot_json` + `content_hash`" | 补"同时落 `diagnosis_revision_id`/`quote_version_id`/`qc_check_id` 三列"；签发后不可变由触发器强制 |
| §13 未决编号 | 自建的 U1~U6（与 `07 §9` 编号冲突） | 改为引用 `07 §9` 的编号：`U1`（质保）/`U4`（报告输出）/`U6`（单号）等，不再自建 |

---

## 13. 仍然未决且不阻塞 DDL 的事项

| # | 事项 | 影响 | 首版默认 | 谁定 |
|---|---|---|---|---:|
| N1 | 是否在**叶子明细表**（`quote_item`/`qc_item`/`part_stock`/`part_stock_txn`）引入物理外键 | 若用户要求"真库插入非法关联必须被拒绝"，则 `ADR-0017` 的"无外键"必须推翻 | **已裁决：不加外键，维持 `ADR-0017` / `07 §5.1` 不变。** 三条理由：① `repair_order.source_case_id ↔ after_sales_case.order_id` **构成环**，加外键必须拆成延迟 `ALTER`，在验证前引入额外失败面；② `attachment.biz_id` / `approval_record.biz_id` 是**多态关联，永远无法加外键** —— 只给一半关系加键，得到的"数据库保证"是残缺的，比明确的"不保证"更容易误导后人；③ 用户的深层要求是**不许把应用层保证冒称为数据库约束**，不是"必须有外键"。**但边界必须测出来**：`09 §1.8` 已给标准动作 —— (a) 直接 `INSERT` 孤儿行**数据库会接受**（如实记录），(b) 迁移末尾 orphan 自检 `should_be_0` 能抓出；两者结果都要写，**禁止**把 (b) 表述为"数据库拒绝了非法关联" | 主理人（已定） |
| N2 | 质保口径（U1，`07 §9`） | `warranty_months` 是否按品牌/品类/部件差异化 | `[假设-A]` 设备级统一月数，`warranty_end_at` 落库 | 用户 |
| N3 | 免确认额度（U2） | `S30` 是否可跳过客户确认 | `[假设-B]` 关闭，不新增列 | 用户 |
| N4 | NFF 是否收检测费（U5） | `inspection_fee` 在 NFF 路径是否写非 0 | `[假设-C]` 免费（`ADR-0034` 已有结论，不算真未决） | 用户 |
| N5 | 报告输出格式（U4） | `GET /reports/{id}/content` 的 `Content-Type` | `[假设-D]` 服务端渲染 HTML（`text/html`），PDF 后置；`snapshot_json` 已够，**不阻塞 DDL** | 用户 |
| N6 | 是否需要单据类型连号 | 当前三种单据共用 `branch.seq_value` 日序列，号码不连续 | 共用日序列（唯一 + 可读已满足）；若要求连号则 `branch` 加 2 列 | 业务方 |
| N7 | 幂等记录保留期 | 去重窗口 24h / 清理阈值 7 天 | 24h 去重 + 7 天物理清理 | 运维 |
| N8 | `attachment` 的存储后端 | `storage_key` 的编码规则 | 本地文件系统 `db/../storage/{yyyyMM}/{sha256 前 2 位}/`，只存 `storage_key`；**不阻塞 DDL** | 工程师（P1） |
| **N9** | **时间口径冲突 → 已裁定：维持 `ADR-0042` ⑥** | 上一轮 08/09 曾一度改为"`updated_at` 加 `ON UPDATE`"，与 `DECISIONS.md` `ADR-0042` ⑥ 冲突 | **已回改，`DECISIONS.md` 不动**：`09 §1.4`、`09 §1.2`、`07 §5.3`、`08 §10 S11`、`08` 的 `ADR-0042` ⑥ 全部恢复为"应用赋值为主 + DDL `DEFAULT CURRENT_TIMESTAMP(3)` 兜底，**`updated_at` 不加 `ON UPDATE`**"。`ADR-0042` 是 Accepted 级约束，`09` 是它的展开，**不能反向覆盖**。四条理由已写入 `09 §1.4` | 主理人（已裁定：不改 ADR） |
| **N10** | `09` 行数超建议区间 400~700 | 是否拆成 `09a` / `09b` | **已裁定（第二次确认）：不拆。** `09` 是列级参考手册，体量随表数线性增长，属字典的正常形态；拆分会制造"两份都要读才算读完"的负担，破坏唯一权威定位。主理人已在 `.workbuddy-ai/memory/INDEX.md` 把 `09` 预算**登记为 ≤1400 行**（真闸门：**超 1400 必须按 核心/支持/基础设施 三册拆分**）。`09` 开头已加"规模说明"行，并写明**不得以"超篇幅"为由删减列定义** | 主理人（已定） |

---

## 14. 自检

- [x] 每条 C1~C9 均给出「现象 / 证据（文件:行号）/ 裁决 / 理由 / 排除了什么 / 影响文件」六要素。
- [x] 每条结论都落到具体文件的具体章节，或落到 `09` 的列级定义。无"参考 07"式的悬空结论。
- [x] 6 条新 ADR（0037~0042）正文完整，含 Status/Date/Context/Decision/Consequences/排除了什么。
- [x] 对既有 ADR 的修订以"建议"形式列出（`§11.1`），未直接改 `DECISIONS.md`。
- [x] 证据前缀按 `AGENTS.md §3.2` 使用；`【已核实】` 条目均标注"由主理人实测"。
- [x] 未写任何 `.sql` 文件、未执行 SQL、未连数据库。
- [x] 未引入 Drools / Redis / 消息队列 / 第二套迁移工具。
