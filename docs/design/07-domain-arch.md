# 07 · 领域架构、状态机与数据模型（T-P101 定稿）

- **版本**：2026-10-27 · `T-P101`
- **上游依据**：`docs/design/02-domain-model.md`（v2）、`docs/review/01-architecture-review-r2.md`（§2/§3）、`DECISIONS.md`（`ADR-0021`~`ADR-0024`）
- **技术基线**：Spring Boot 4.1.2 + Java 17 + MyBatis-Plus 3.5.18（`ADR-0020`）；MySQL 8.0.44（**无 `VECTOR`**，本设计不使用）
- **性质**：设计定稿。**本轮不建表、不迁移、不写业务代码**；`T-P102` 依据本文生成迁移脚本。
- **命名**：自有标识禁用 `ai`（`AGENTS.md §14`）；模型辅助产物统一 `assistant_*`。

## 0. 本轮解决的四个问题

1. **边表歧义**（`(S50,S40)` 同属退回与回退）→ 状态机入口改为唯一**动作码**（`ADR-0031`）。
2. **NFF 无前置** → 定义为 `EXCEPTION` 边 `E1`，6 条前置 + 6 种拒绝语义（`ADR-0034`）。
3. **表数量 vs 版本化** → 明确核心 10 / 支持 7 / 基础设施 6，并说明不可压回 8（`ADR-0033`）。
4. **金额/并发/幂等散落** → `DECIMAL(12,2)` + 订单乐观锁 + 库存条件更新 + `requestId` 唯一（`ADR-0035`）。

---

## 1. 业务主体与边界

### 1.1 概念区分（哪些是实体、哪些只是字段）

| 概念 | 定义 | 建模方式 | 理由 |
|---|---|---|---|
| **客户** `customer` | 送修/付费的一方（个人或企业） | 独立表 | 一人多设备、多历史工单 |
| **设备** `device` | 被维修的数码产品，以序列号唯一 | 独立表 | 一机一档，质保按设备追溯 |
| **报修单** `repair_order` | 一次服务请求的总体过程 | 独立表（聚合根） | 状态机载体、所有子记录的归属 |
| **诊断版本** `diagnosis_revision` | 技师对故障的可追溯结论 | 仅版本表 + 订单 `current_diagnosis_revision_id` | 无独立"诊断头"生命周期，父表属冗余 |
| **报价版本** `quote_version` + `quote_item` | 费用形成、修改与客户确认 | 版本表 + 明细 + 订单 `current_quote_version_id` | 同上；一次报修同一时刻只有一个报价主体 |
| **维修任务** | 实际维修执行过程 | **不单独建表**，落 `repair_order` 的执行字段 + `order_status_log` 事件 | 当前范围是"单技师单任务"，独立任务表无业务收益；若将来多任务再拆 |
| **配件** `part` / `part_stock` / `part_stock_txn` / `part_usage` | 物料主数据、余额、流水、工单使用 | 4 张表 | 余额可算但必须落库以支持条件更新与对账 |
| **质检** `qc_check` + `qc_item` | 每轮质检的头与检查项 | 2 张表 | 退回后需保留历史轮次，不能覆盖 |
| **报告版本** `report_version` | 交付报告的不可变快照 | 版本表 + 订单 `current_report_version_id` | 与"当前业务数据"解耦 |
| **售后事件** `after_sales_case` | 交付后的返修/退款/投诉/质保争议 | 独立表 + 独立小状态机 | 不复活已交付工单 |

> **判定原则**：1:1 且无独立生命周期 → 字段；1:N 且需历史 → 版本表（`ADR-0032`）；N:N 或需余额/流水 → 独立表。

### 1.2 聚合边界

| 聚合根 | 内部对象 | 事务边界 |
|---|---|---|
| `repair_order` | 状态、诊断指针、报价指针、质检轮次、报告指针、交付信息 | **单库本地事务**：状态变更 + 流水 + 指针更新必须同事务 |
| `part_stock`（按 part×branch） | 余额 | 库存条件更新与 `part_stock_txn` 同事务 |
| `report_version` | 快照 JSON | 生成即插入，**不再更新内容** |
| `after_sales_case` | 事件状态 | 与主工单**不同事务**（主单已终态，不得被其阻塞） |

**跨聚合一致性**：报修单动作与库存变更在同一本地事务内完成（同库）；若将来拆库，改为"预留-确认"两段并引入补偿，不在本轮范围。

---

## 2. 业务闭环

```mermaid
flowchart TD
    A[客户报修] --> B[S10 已受理]
    B --> C[S20 诊断中]
    C --> D[S30 待确认<br/>保修结论 + 报价]
    D -->|报价确认| E[S40 维修中]
    D -->|NFF 证据充分且主管批准| G[S60 待交付]
    D -->|客户拒修/不可修| H[S80 已取消]
    B -->|撤单/重复单| H
    C -->|撤单| H
    E -->|维修完成| F[S50 待质检]
    F -->|质检退回| E
    F -->|质检通过| G
    G -->|客户签收| I[S70 已交付]
    I --> J[报告签发 + 质保凭证]
    J --> K{交付后问题}
    K -->|返修| L[售后事件 REWORK → 新报修单关联原单]
    K -->|退款/投诉/争议| M[售后事件 REFUND/COMPLAINT/DISPUTE]
    L --> A
```

### 2.1 阶段职责表

| 阶段 | 责任角色 | 关键输入 | 输出 | 失败处理 |
|---|---|---|---|---|
| 受理 | 客服 `CS` | 客户、设备序列号、故障描述、照片 | S10 工单 + 设备档案 | 序列号重复 → 提示关联已有设备；信息不全 → 草稿（`draft=true`）不可推进 |
| 诊断 | 技师 `TECH` | 故障现象、复现结果、故障码 | 诊断版本（`result` ∈ 可修/NFF/不可修） | 无法复现 → NFF 分支；需补充 → 退回 S20 |
| 保修判定 | 规则引擎 + 人工裁决 | 购买日、渠道、故障类型、证据 | `warranty_status` + 命中规则码 | 输入缺失 → `PENDING`，阻断进 S40 |
| 报价 | 技师出价、客服发送、客户确认 | 工时、配件、折扣 | `quote_version`（SENT→CONFIRMED） | 客户拒绝 → `REJECTED`，可重报或拒修；超阈值 → 审批 |
| 维修 | 技师 `TECH` | 已确认报价、配件 | 维修记录、配件消耗 | 缺件 → 阻塞标记（不改状态）；维修失败 → 回退 S30 重报价或取消 |
| 质检 | 质检 `QC` | 维修结果、质检项 | `qc_check` 结论 | 不合格 → 退回 S40，保留本轮记录 |
| 交付 | 客服 `CS` | 质检通过、费用结清 | 交付信息 + 质保凭证 | 客户拒收 → 留在 S60，记录原因 |
| 报告 | 系统 + 客服 | 已交付数据 | `report_version` 快照 | 生成失败可重试；**已签发不可改**，只能出新版本 |
| 售后 | 客服/财务/主管 | 原单、故障复发证据 | `after_sales_case` | 退款需 `finance:refund` + 审批；返修生成新单 |

---

## 3. 八态状态机

### 3.1 状态定义

> 编码沿用 `10~80`（与上游 `@EnumValue` 落 TINYINT 的习惯一致），但**语义全部重设**，与 S10~S90 无映射关系。

| 编码 | 枚举 | 名称 | 进入前置 | 允许操作 | 正常离开 | 退回 | 异常分支 | 终态 | 报价可改 | 诊断可改 | 配件可动 | 报告可出 | 审计 |
|---:|---|---|---|---|---|---|---|---|---|---|---|---|
| 10 | `S10_RECEIVED` | 已受理 | 客户+设备+故障描述齐全 | 补录信息、撤单、开始诊断 | →S20 | 无 | 撤单 →S80 | 否 | — | 否 | 否 | 否 | 状态流水 |
| 20 | `S20_DIAGNOSING` | 诊断中 | 已指派技师 | 提交诊断版本、补充证据、撤单 | →S30 | 无 | 撤单 →S80 | 否 | — | 是（新版本） | 否 | 否 | 状态流水 + 诊断版本 |
| 30 | `S30_PENDING_APPROVAL` | 待确认 | 存在诊断版本且 `warranty_status≠PENDING` | 重出诊断、生成报价、发送/确认/拒绝报价、NFF、拒修 | →S40（确认）/→S60（NFF） | →S20 | NFF→S60；拒修→S80 | 否 | 是（新版本） | 是（新版本） | 仅释放 | 否 | 流水 + 版本 + 审批 |
| 40 | `S40_REPAIRING` | 维修中 | 报价 `CONFIRMED` 或 `NOT_REQUIRED` | 记录维修、预留/消耗/退回配件、完成维修 | →S50 | 无 | 回退 →S30 | 否 | 否（已确认） | 仅非实质性更正 | 是 | 否 | 流水 + 库存流水 |
| 50 | `S50_QC_PENDING` | 待质检 | 维修完成且质检项已生成 | 录入质检、退回 | →S60 | →S40 | 无 | 否 | 否 | 否 | 仅退回 | 否 | 流水 + 质检记录 |
| 60 | `S60_READY` | 待交付 | 质检通过或 NFF 关闭 | 登记交付、生成报告 | →S70 | 无 | 无（回退→S50） | 否 | 否 | 否 | 否 | 是（草稿） | 流水 + 报告版本 |
| 70 | `S70_DELIVERED` | 已交付 | 签收信息完整 | 出报告新版本、发起售后事件 | — | 敏感回退→S60 | 无 | **是** | 否 | 否 | 否 | 是（新版本） | 流水 + 报告签发 |
| 80 | `S80_CANCELLED` | 已取消 | 取消原因 + 结算确认 | 仅 24h 内可重开（`order:reopen`） | — | 无 | — | **是** | 否 | 否 | 否 | 否 | 流水 + 原因 |

**终态语义**：`S70`/`S80` 无正向出边；`S70` 仅允许一条**敏感回退**（`B6`，双人确认）；`S80` 无回退出边，重开走独立动作 `REOPEN`（生成新单并关联，不改原单）。

### 3.2 四张边表（以动作码为主键）

> **核心机制**：客户端提交的是 `action`，不是 `targetStatus`。每个 `action` 唯一确定 `(edgeSet, from, to)`；同一起终点出现在多张表也不歧义。

#### VALID（业务向前走，6 条）

| ID | action | from → to | 语义 | 权限 | 业务校验 | 审批 | 审计/版本 | 失败码 |
|---|---|---|---|---|---|---|---|---|
| V1 | `START_DIAGNOSIS` | 10→20 | 技师接单 | `diagnosis:write` | 设备序列号非空；非重复单 | 否 | 流水；订单 `version+1` | `4101` |
| V2 | `SUBMIT_DIAGNOSIS` | 20→30 | 提交诊断与保修结论 | `diagnosis:write` | 存在诊断版本；`warranty_status≠PENDING`；报价或 `NOT_REQUIRED` 已就绪 | 否 | 流水；诊断版本已落库 | `4103` |
| V3 | `CONFIRM_QUOTE` | 30→40 | 客户确认后开工 | `quote:confirm` | 报价 `SENT`；`snapshot_hash` 一致；`warranty_status∈{IN,OUT,WAIVED}` | 超阈值时需已审批 | 流水；报价→`CONFIRMED` | `4105` |
| V4 | `COMPLETE_REPAIR` | 40→50 | 维修完成 | `repair:write` | 质检项已生成；无未结算预留 | 否 | 流水 | `4103` |
| V5 | `PASS_QC` | 50→60 | 质检通过 | `qc:inspect` | 本轮所有必检项有结论且无 `FAIL` | 否 | 流水；质检→`PASSED` | `4103` |
| V6 | `DELIVER` | 60→70 | 交付签收 | `order:deliver` | 费用已结清；签收信息完整 | 否 | 流水；生成质保凭证字段 | `4103` |

#### RETURN（上一环节否定，2 条）

| ID | action | from → to | 语义 | 权限 | 业务校验 | 审批 | 审计 | 失败码 |
|---|---|---|---|---|---|---|---|---|
| R1 | `QC_RETURN` | 50→40 | 质检不合格退回 | `qc:return` | 至少 1 项 `FAIL`；必须填原因 | 否 | 流水 + 质检轮次保留 | `4103` |
| R2 | `REQUEST_MORE_DIAGNOSIS` | 30→20 | 客户/主管要求补充诊断 | `diagnosis:write` | 报价未确认；填补充说明 | 否 | 流水 | `4103` |

#### ROLLBACK（操作失误纠错，逐级一步，6 条）

| ID | action | from → to | 分组 | 二次确认 | 审计 | 失败码 |
|---|---|---|---|---|---|---|
| B1 | `ROLLBACK_STEP` | 20→10 | 常规 | 否 | 流水 + 原因 | `4101` |
| B2 | `ROLLBACK_STEP` | 30→20 | 常规 | 否 | 流水 + 原因；报价草稿作废 | `4101` |
| B3 | `ROLLBACK_STEP` | 40→30 | 常规 | **是**（已消耗配件时） | 流水 + 原因；报价→`VOID` | `4101/4108` |
| B4 | `ROLLBACK_STEP` | 50→40 | 常规 | 否 | 流水 + 原因 | `4101` |
| B5 | `ROLLBACK_STEP` | 60→50 | 常规 | 否 | 流水 + 原因；报告草稿作废 | `4101` |
| B6 | `ROLLBACK_STEP` | 70→60 | **敏感** | 是 + 双人确认 | 流水 + 原因；报告签发记录保留 | `4102/4108` |

> **B3 的库存语义**：已消耗配件**不回滚库存**（已装机），只把报价置 `VOID` 并要求重新报价；如需退料，走独立的 `RETURN` 库存动作并留原因。

#### EXCEPTION（异常结案，4 条）

| ID | action | from → to | 语义 | 权限 | 前置条件 | 审批 | 失败码 |
|---|---|---|---|---|---|---|---|
| E1 | `NFF_CLOSE` | 30→60 | 未发现故障，免修直交 | `diagnosis:write` | 见 §3.4 六条 | **必需**（`order:exception_close`） | `4104/4107` |
| E2 | `REFUSE_REPAIR` | 30→80 | 客户拒修 / 不可维修 | `order:cancel` | 取消原因；检测费已结算或明确免收 | 超阈值需审批 | `4103` |
| E3 | `CANCEL_EARLY` | 10→80 | 撤单/重复单 | `order:cancel` | 原因 + 二次确认 | 否 | `4101` |
| E4 | `CANCEL_DIAGNOSING` | 20→80 | 诊断阶段撤单 | `order:cancel` | 原因；有配件预留时须先释放 | `4101` |

### 3.3 歧义与优先级（可测试规则）

| 规则 | 内容 | 测试 |
|---|---|---|
| A1 | **按 `action` 路由，不按 `targetStatus`**；请求含 `targetStatus` 一律 `400 ACTION_REQUIRED` | `shouldRejectTargetStatusPayload` |
| A2 | `action` 在四张表中**全局唯一**（编译期用枚举约束，测试断言唯一性） | `shouldHaveUniqueActionCodes` |
| A3 | `(from,to)` 允许重复（如 50→40 同时属 R1/B4），但 `action` 不同 | `shouldAllowSameEdgeDifferentActions` |
| A4 | 同一 `action` 在当前状态下无匹配边 → `4101`，并返回 `allowedActions[]` | `shouldReturnAllowedActionsOnIllegal` |
| A5 | 终态收到任何 `action`（除 B6/REOPEN）→ `4102`，且**先判终态再判权限** | `shouldRejectBeforePermissionCheck` |
| A6 | 同一 `requestId` 重复提交 → 返回首次结果，`code=0`（幂等），不重复写流水 | `shouldBeIdempotentByRequestId` |

### 3.4 NFF 专项（修复 v1 矛盾）

**定义**：技师按标准流程检查后，**未发现可复现故障**，且设备功能正常/无维修必要。

**六条前置（全部满足才允许 E1）**

| # | 条件 | 不满足时 |
|---|---|---|
| N1 | 当前状态 = 30 | `4101` |
| N2 | 当前诊断版本 `result = NFF` | `4104 NFF_RESULT_MISMATCH` |
| N3 | 该版本关联**故障证据附件 ≥ 1**（照片/检测截图） | `4104 NFF_EVIDENCE_REQUIRED` |
| N4 | `qc_required = false`（诊断时声明无需质检） | `4104 NFF_QC_REQUIRED` |
| N5 | 本单**已消耗配件数 = 0**，且无未释放预留 | `4104 NFF_PARTS_CONSUMED` |
| N6 | 报价状态 ∈ {`NOT_REQUIRED`, `VOID`}；若为 `CONFIRMED` 须先作废 | `4105 QUOTE_MUST_VOID` |

**审批**：`order:exception_close`（网点主管）生成 `approval_record`；无审批 → `4107`。

**效果**：订单 → 60；`quote_status=NOT_REQUIRED`；`nff=true`；报告模板 `NFF`；不生成维修/质检记录。

**NFF 与后续**：不退款（未收费或仅收检测费，走 E2 而非 E1）；同一设备再次报修时，新单 `related_order_id` 指向原单，详情页展示"NFF 历史"；NFF 计入故障分布统计（单独分类）。

**对照场景**

| 场景 | 输入 | 预期 |
|---|---|---|
| 正例 | S30、`result=NFF`、证据 2 张、`qc_required=false`、无配件、报价 `NOT_REQUIRED`、主管已批 | `code=0`，状态 60，流水 `event=EXCEPTION_NFF` |
| 反例 1 | `result=REPAIRABLE` | `4104`，状态不变 |
| 反例 2 | 证据 0 张 | `4104`，状态不变 |
| 反例 3 | 已消耗 1 个配件 | `4104`，状态不变 |
| 反例 4 | 报价 `CONFIRMED` | `4105`，提示先作废 |
| 反例 5 | 无主管审批 | `4107`，状态不变 |
| 反例 6 | 当前状态 40 | `4101`，返回 `allowedActions` |

### 3.5 写权限矩阵（8 态 × 10 组字段）

> 图例：`✔` 可写；`△` 有条件可写（见注）；`✖` 不可写（服务端拒绝，前端隐藏只是辅助）。
> **服务端实现**：状态 + 角色 + 字段白名单三重校验；任何写接口都先查 `action/字段` 是否在该态允许集合内。

| 字段组 | S10 | S20 | S30 | S40 | S50 | S60 | S70 | S80 |
|---|---|---|---|---|---|---|---|---|
| G1 客户/设备基本信息 | ✔ | △¹ | ✖ | ✖ | ✖ | ✖ | ✖ | ✖ |
| G2 故障现象/附件 | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ | ✖ | ✖ |
| G3 诊断（新版本） | ✖ | ✔ | ✔ | △² | ✖ | ✖ | ✖ | ✖ |
| G4 报价（新版本） | ✖ | ✖ | ✔ | ✖ | ✖ | ✖ | ✖ | ✖ |
| G5 维修记录 | ✖ | ✖ | ✖ | ✔ | ✖ | ✖ | ✖ | ✖ |
| G6 配件（预/耗/退） | ✖ | ✖ | △³ | ✔ | △⁴ | ✖ | ✖ | ✖ |
| G7 质检 | ✖ | ✖ | ✖ | ✖ | ✔ | ✖ | ✖ | ✖ |
| G8 交付信息 | ✖ | ✖ | ✖ | ✖ | ✖ | ✔ | ✖ | ✖ |
| G9 报告版本 | ✖ | ✖ | ✖ | ✖ | ✖ | △⁵ | ✔⁶ | ✖ |
| G10 售后事件 | ✖ | ✖ | ✖ | ✖ | ✖ | ✖ | ✔ | △⁷ |

- **①** 仅允许更正设备序列号/型号（需 `device:write` + 留修订记录）；客户信息不可在 S20 改。
- **②** 仅"非实质性更正"（typo/描述补充），不改变 `fault_type/result/suggested_action/parts_plan`；实质性变更须先 `B3` 回退到 S30。
- **③** 仅**预留**（随报价确认），不得消耗/退回。
- **④** 仅**退回未使用配件**（质检退回后清点），不得新增消耗。
- **⑤** 仅生成**草稿**（`DRAFT`），不可签发。
- **⑥** 仅允许**新版本**（`version_no+1`），已签发版本不可改。
- **⑦** 仅允许"取消待处理的售后事件"，不得修改已关闭事件。

**已确认/已签发/已交付的修改约束**

| 对象 | 约束 | 违反结果 |
|---|---|---|
| 报价 `CONFIRMED` | 任何字段不可改；改价只能新版本，旧版本置 `SUPERSEDED` | `4105` |
| 质检轮次已提交 | 不可覆盖；退回后开新一轮 | `4103` |
| 报告 `ISSUED` | 内容与 hash 不可改；只能出新版本或作废 | `4102` |
| 已交付订单核心字段 | 只读；售后走 `after_sales_case` | `4102` |

### 3.6 非法边与非法动作测试清单（14 条）

| # | 类别 | 原状态 | 请求 | 失败原因 | 预期 | 校验层 | 测试名 |
|---:|---|---|---|---|---|---|---|
| 1 | 非法边 | 10 | `PASS_QC` | 跳阶段 | `4101` + `allowedActions` | 状态机 | `shouldRejectSkipToQc` |
| 2 | 非法边 | 10 | `DELIVER` | 越级 | `4101` | 状态机 | `shouldRejectDeliverFromReceived` |
| 3 | 非法边 | 20 | `START_DIAGNOSIS` | 重复操作 | `4101` | 状态机+幂等 | `shouldRejectDuplicateStart` |
| 4 | 非法边 | 70 | `QC_RETURN` | 终态 | `4102` | 终态优先 | `shouldRejectReturnAtTerminal` |
| 5 | 非法边 | 80 | `ROLLBACK_STEP` | 取消无回退 | `4102` | 终态 | `shouldRejectRollbackFromCancelled` |
| 6 | 非法动作 | 50 | 走 `VALID` 的 `COMPLETE_REPAIR` | 用正向接口做退回 | `4101` | 动作码校验 | `shouldRejectForwardApiForReturn` |
| 7 | 非法动作 | 30 | `CONFIRM_QUOTE` 但报价 `DRAFT` | 未发送 | `4105` | 业务前置 | `shouldRejectConfirmDraftQuote` |
| 8 | 非法动作 | 30 | `CONFIRM_QUOTE` 且 `warranty_status=PENDING` | 保修未定 | `4103` | 业务前置 | `shouldRejectRepairWithoutWarranty` |
| 9 | 非法动作 | 30 | `NFF_CLOSE` 但证据 0 | NFF 前置 | `4104` | 业务前置 | `shouldRejectNffWithoutEvidence` |
| 10 | 非法动作 | 30 | `NFF_CLOSE` 但已消耗配件 | NFF 前置 | `4104` | 业务前置 | `shouldRejectNffWithConsumedParts` |
| 11 | 越权 | 30 | 客服调用 `NFF_CLOSE` | 无 `order:exception_close` | `403` | 权限 | `shouldRejectNffWithoutPermission` |
| 12 | 越权 | 50 | 技师调用 `QC_RETURN` | 无 `qc:return` | `403` | 权限 | `shouldRejectQcReturnByTechnician` |
| 13 | 并发 | 40 | 两次 `ROLLBACK_STEP`（同 `expectedVersion`） | 版本冲突 | `409/4106` | 乐观锁 | `shouldRejectStaleVersion` |
| 14 | 终态修改 | 70 | 改报告内容 | 已签发 | `4102` | 不可变 | `shouldRejectIssuedReportMutation` |

> 统计口径：#1~#5 为**非法状态边**（5 条）；#6~#14 为**非法业务动作**（9 条）。两类分开计数，不混算。

---

## 4. 领域不变量

### 4.1 诊断版本

**模型**：`diagnosis_revision` 只追加；`repair_order.current_diagnosis_revision_id` 指向生效版本。

| 不变量 | 规则 | 违反结果 |
|---|---|---|
| D-I1 | 同一订单 `revision_no` 连续递增，唯一键 `(order_id, revision_no)` | 插入冲突 `4202` |
| D-I2 | 历史版本不可修改（无 UPDATE 接口） | `4102` |
| D-I3 | **实质性字段** = `fault_type`、`result`、`suggested_action`、`parts_plan_json`；任一变化即 `material_change=true` | — |
| D-I4 | 实质性变更时，`current_quote_version` 若为 `SENT/CONFIRMED` → 置 `VOID`，订单必须重新报价 | `4105` |
| D-I5 | 实质性变更只允许在 S20/S30；S40/S50 必须先回退到 S30 | `4101` |
| D-I6 | 非实质性变更（描述/typo）允许在 S20/S30/S40，不改变状态、不作废报价 | — |
| D-I7 | 报告引用**生成时**的诊断版本号，不引用"当前" | 快照测试 |

**为什么不是"改诊断就无条件废报价"**：技师常需补一句"已告知客户风险"，若这也废报价，会逼出大量无意义重报。故以字段白名单界定"实质"。

### 4.2 报价与金额

| 不变量 | 规则 |
|---|---|
| Q-I1 | 同一订单同一时刻最多 1 个 `DRAFT`/`SENT` 版本 |
| Q-I2 | `CONFIRMED` 后任何字段不可改；改价 → 新版本，旧版 `SUPERSEDED` |
| Q-I3 | 确认必须带 `versionId` + `snapshot_hash`；不一致 → `4105` |
| Q-I4 | 折扣 `discount_pct > 10%` **或** `discount_amount > 500.00` → 需 `quote:approve` 审批记录，否则 `4107` |
| Q-I5 | 客户拒绝 → `REJECTED`；可新建版本重报；订单仍留 S30 |
| Q-I6 | 订单取消 → 未确认版本 `VOID`；已确认但未开工 → 需退款流程（售后事件） |

**金额规范**（`ADR-0035`）

| 项 | 规定 |
|---|---|
| 存储 | `DECIMAL(12,2)`；Java `BigDecimal`；**禁止 float/double** |
| 税率 | `DECIMAL(5,4)`（如 `0.1300`） |
| 舍入 | 行金额 = `HALF_UP(unit_price × qty, 2)`；净额 = Σ行；税额 = `HALF_UP(净额 × 税率, 2)`；总额 = 净额 + 税额 |
| 边界测试 | 0.005 进位、0 元报价、负折扣非法、超 12 位整数溢出拒绝 |

### 4.3 配件台账与并发

| 表 | 职责 | 不允许 |
|---|---|---|
| `part` | 物料主数据（编码、名称、单位、参考价） | 存数量 |
| `part_stock` | 按 `part × branch` 的 `qty_on_hand` / `qty_reserved` | 被直接 UPDATE 而不写流水 |
| `part_stock_txn` | **唯一**数量变更来源：`IN/RESERVE/RELEASE/CONSUME/RETURN/ADJUST` | 修改历史行 |
| `part_usage` | 工单维度的预/耗/退汇总与单价快照 | 与流水重复计数 |

**状态机**：`可用 = qty_on_hand − qty_reserved`；`RESERVE` 加预留、`CONSUME` 扣预留并扣在手、`RELEASE` 减预留（报价作废/取消/换件）、`RETURN` 加在手（须原因）、`ADJUST` 盘点（须原因 + 审批）。

**并发与幂等**（`ADR-0035`）

```sql
UPDATE part_stock SET qty_reserved = qty_reserved + #{n}, version = version + 1
 WHERE part_id = #{partId} AND branch_id = #{branchId}
   AND qty_on_hand - qty_reserved >= #{n};   -- 影响 0 行 → 4201（不用 SELECT FOR UPDATE）
```

| 不变量 | 规则 |
|---|---|
| P-I1 | 库存变更与 `part_stock_txn` 插入**同一事务** |
| P-I2 | `part_stock_txn.biz_key` 唯一（`orderId:partId:TYPE:requestId`）防重复扣减 |
| P-I3 | `CHECK (qty_on_hand >= 0 AND qty_reserved >= 0 AND qty_reserved <= qty_on_hand)` |
| P-I4 | 不引入分布式锁/Redis；单库条件更新已足够（答辩可解释） |
| P-I5 | B3 回退**不回滚已消耗配件**（已装机），只作废报价；退料走 `RETURN` |

### 4.4 售后事件

| 不变量 | 规则 |
|---|---|
| A-I1 | 事件必须关联原 `repair_order_id`，原单状态**永不改变** |
| A-I2 | 同一原单可有多条事件，但同类型 `OPEN/PROCESSING` 事件最多 1 条 |
| A-I3 | `REWORK` 必须生成新报修单（`related_order_id` + `source_case_id`），不在原单上开新流程 |
| A-I4 | `REFUND` 金额 ≤ 实收金额；需 `finance:refund` + 审批；写 `approval_record` |
| A-I5 | 关闭事件需结论 + 操作人；已关闭不可改，只能新事件 |
| A-I6 | 不得修改原报告快照或原状态流水 |

**小状态机**：`OPEN → PROCESSING → WAIT_CUSTOMER → CLOSED`；任意处理中可 `REJECTED`（不受理，需理由）。动作码：`START`/`WAIT`/`RESUME`/`CLOSE`/`REJECT`。

### 4.5 报告快照

> 建模依据：`ADR-0036`（快照不可变）；`ADR-0032`（版本表 + 订单指针）。

| 不变量 | 规则 |
|---|---|
| R-I1 | `report_version` 只插入；`ISSUED` 后内容与 `content_hash` 不可变 |
| R-I2 | 快照含：报告号、版本、订单/设备、**诊断版本号**、**已确认报价版本号与金额**、维修项、配件明细、质检结论、交付信息、生成人/时间、模板版本；`content_hash = SHA-256(规范化 JSON)`，查询时校验，不一致 → `4102` |
| R-I4 | 业务数据变化**不回溯**已签发报告；需要更正 → 新版本 `version_no+1`，旧版 `VOID` |
| R-I5 | 交付后自动生成 `DRAFT`；签发需 `report:issue`，签发即冻结；报告不依赖前端打印页存在（前端只是渲染器） |

**验收场景**：签发后修改订单故障描述/配件数量/客户电话 → 重新 `GET /reports/{id}`，`content_hash` 与正文均不变；查"当前数据"显示新值，二者并存。

---

## 5. 数据模型

### 5.1 实体关系

```mermaid
erDiagram
    customer ||--o{ device : owns
    customer ||--o{ repair_order : requests
    device ||--o{ repair_order : serviced_by
    repair_order ||--o{ diagnosis_revision : has
    repair_order ||--o{ quote_version : quotes
    quote_version ||--o{ quote_item : contains
    repair_order ||--o{ qc_check : inspects
    qc_check ||--o{ qc_item : contains
    repair_order ||--o{ part_usage : uses
    part ||--o{ part_usage : referenced
    part ||--o{ part_stock : stocked
    part ||--o{ part_stock_txn : moves
    repair_order ||--o{ report_version : reports
    repair_order ||--o{ after_sales_case : follows
    repair_order ||--o{ order_status_log : logs
    repair_order ||--o{ attachment : attaches
    repair_order ||--o{ approval_record : approves
```

> **无物理外键**（沿用上游并显式保留）：跨表一致性由服务层事务 + `T-P102` 迁移末尾自检保证；逻辑关联列全部建索引。

### 5.2 表清单与计数

| 类别 | 数量 | 表 |
|---|---:|---|
| **核心业务表** | **10** | `customer`、`device`、`repair_order`、`diagnosis_revision`、`quote_version`、`quote_item`、`qc_check`、`qc_item`、`report_version`、`after_sales_case` |
| **支持表** | **7** | `order_status_log`、`part`、`part_stock`、`part_stock_txn`、`part_usage`、`attachment`、`approval_record` |
| **基础设施表** | **6** | `branch`、`sys_user`、`sys_role`、`sys_menu`、`sys_user_role`、`sys_role_menu` |
| 合计 | 23 | — |

**为什么不是 8 张**（`ADR-0033`）：① 诊断/报价/报告要求历史可追溯，必须是"版本表 + 订单当前指针"，合并即失去追溯；② 质检头/行分离是轮次边界（退回后保留多轮）；③ 售后事件与主单生命周期相反，必须独立；④ 支持表是不变量载体（流水/余额/审批/附件），压进核心表会让一张表承担两种一致性职责。
> 结论：把"8 张"当作主数据 + 主流程的规划目标可以，但加上版本化与台账后，**核心 10 张是最小合理集**；再减任何一张都会破坏 §4 的某条不变量。

### 5.3 通用列规范（所有业务表）

| 列 | 类型 | 规则 |
|---|---|---|
| `id` | `BIGINT AUTO_INCREMENT` | 主键；不用 UUID（索引膨胀、可读性差） |
| `created_by/at`、`updated_by/at` | `VARCHAR(64)` / `DATETIME(3)` | 插入/更新自动填充；`*_by` 存用户名 |
| `deleted_at` | `DATETIME(3) NULL` | **仅主数据**（customer/device/part）；流水/版本表不删除 |
| `version` | `INT NOT NULL DEFAULT 0` | 仅并发聚合根/余额（`repair_order`、`part_stock`） |
| 字符集 / 时间 | `utf8mb4` + `utf8mb4_0900_ai_ci`；`DATETIME(3)`，`Asia/Shanghai` | 不用 `TIMESTAMP`（2038 与时区隐式转换） |

### 5.4 核心表数据字典

#### 5.4.1 `repair_order`（报修单 / 聚合根）

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `order_no` | `VARCHAR(32)` | UNIQUE, NOT NULL | 业务单号（如 `WX202610270001`） |
| `customer_id` / `device_id` | `BIGINT` | NOT NULL | 逻辑关联 |
| `branch_id` | `BIGINT` | NOT NULL | 数据权限维度 |
| `status` | `TINYINT` | NOT NULL | 10/20/30/40/50/60/70/80 |
| `fault_desc` | `VARCHAR(1000)` | NOT NULL | 客户描述 |
| `current_diagnosis_revision_id` | `BIGINT` | NULL | 生效诊断 |
| `current_quote_version_id` | `BIGINT` | NULL | 当前报价（含已确认） |
| `current_report_version_id` | `BIGINT` | NULL | 最新报告 |
| `warranty_status` | `TINYINT` | NOT NULL DEFAULT 0 | 0 待判定/1 在保/2 超保/3 特批 |
| `warranty_rule_code` | `VARCHAR(32)` | NULL | 命中规则码（可解释） |
| `warranty_basis` | `VARCHAR(500)` | NULL | 判定依据 |
| `warranty_decided_by/at` | `VARCHAR(64)` / `DATETIME(3)` | NULL | 人工裁决留痕 |
| `warranty_original_value` | `TINYINT` | NULL | 裁决前原值（不覆盖） |
| `quote_status` | `TINYINT` | NOT NULL DEFAULT 0 | 0 无需/1 草稿/2 已发送/3 已确认/4 已拒绝/5 已作废 |
| `blocked_reason` | `VARCHAR(32)` | NULL | `WAIT_CUSTOMER`/`WAIT_PART` 等（不改状态） |
| `blocked_since` | `DATETIME(3)` | NULL | — |
| `nff` | `TINYINT(1)` | NOT NULL DEFAULT 0 | NFF 标记 |
| `delivered_at` | `DATETIME(3)` | NULL | 交付时间（质保起算） |
| `warranty_months` | `INT` | NULL | 交付时落定 |
| `related_order_id` | `BIGINT` | NULL | 关联原单（返修/重复报修） |
| `version` | `INT` | NOT NULL DEFAULT 0 | 乐观锁 |
| 审计四字段 | — | NOT NULL | 见 §5.3 |

索引：`uk_order_no`、`idx_ro_status_branch(status,branch_id)`、`idx_ro_customer(customer_id)`、`idx_ro_device(device_id)`、`idx_ro_created(created_at)`。

#### 5.4.2 `diagnosis_revision`（诊断版本）

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `order_id` | `BIGINT` | NOT NULL | 归属 |
| `revision_no` | `INT` | NOT NULL | 从 1 递增 |
| `fault_type` | `VARCHAR(32)` | NOT NULL | 实质性字段 |
| `result` | `TINYINT` | NOT NULL | 1 可修/2 NFF/3 不可修（实质性） |
| `symptom` / `root_cause` | `VARCHAR(1000)` | NULL | 现象/根因 |
| `suggested_action` | `VARCHAR(500)` | NOT NULL | 实质性 |
| `parts_plan_json` | `JSON` | NULL | 计划更换件（实质性） |
| `qc_required` | `TINYINT(1)` | NOT NULL DEFAULT 1 | NFF 时须为 0 |
| `material_change` | `TINYINT(1)` | NOT NULL | 是否实质变更 |
| `supersedes_id` | `BIGINT` | NULL | 上一版本 |
| 审计四字段 | — | NOT NULL | 创建人=技师 |

唯一键 `uk_dr_order_rev(order_id, revision_no)`；索引 `idx_dr_order(order_id, id DESC)`。

#### 5.4.3 `quote_version` / `quote_item`

| `quote_version` 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `order_id` | `BIGINT` | NOT NULL | 归属 |
| `version_no` | `INT` | NOT NULL | 递增 |
| `status` | `TINYINT` | NOT NULL | 1 草稿/2 已发送/3 已确认/4 已拒绝/5 已作废/6 被取代 |
| `amount_net` / `tax_amount` / `amount_gross` | `DECIMAL(12,2)` | NOT NULL | 见 §4.2 |
| `tax_rate` | `DECIMAL(5,4)` | NOT NULL DEFAULT 0 | — |
| `discount_pct` / `discount_amount` | `DECIMAL(5,2)` / `DECIMAL(12,2)` | NOT NULL DEFAULT 0 | — |
| `approval_id` | `BIGINT` | NULL | 折扣审批 |
| `snapshot_json` | `JSON` | NOT NULL | 提交时的完整快照 |
| `snapshot_hash` | `CHAR(64)` | NOT NULL | SHA-256，确认时校验 |
| `supersedes_version_id` | `BIGINT` | NULL | 上一版本 |
| `confirmed_by/at` | `VARCHAR(64)` / `DATETIME(3)` | NULL | 客户确认留痕 |

唯一键 `uk_qv_order_ver(order_id, version_no)`；部分唯一约束（同一订单仅一活跃版本）由服务层 + 查询保证，MySQL 8 不建部分索引。

| `quote_item` 列 | 类型 | 说明 |
|---|---|---|
| `quote_version_id` | `BIGINT` | 归属 |
| `line_no` | `INT` | 行号 |
| `item_type` | `TINYINT` | 1 工时/2 配件/3 其他 |
| `part_id` | `BIGINT` NULL | 配件行时必填 |
| `name_snapshot` / `unit_snapshot` | `VARCHAR(128)` | 防止改主数据影响历史 |
| `unit_price` / `qty` / `amount` | `DECIMAL(12,2)` | 金额规则见 §4.2 |

#### 5.4.4 `qc_check` / `qc_item`

| 列 | 类型 | 说明 |
|---|---|---|
| `qc_check.order_id` / `round_no` | `BIGINT` / `INT` | 轮次；唯一 `(order_id, round_no)` |
| `qc_check.result` | `TINYINT` | 0 进行中/1 通过/2 不通过 |
| `qc_check.inspector` / `checked_at` | `VARCHAR(64)` / `DATETIME(3)` | — |
| `qc_item.check_code` / `check_name` | `VARCHAR(32/128)` | 检查项（闭集字典） |
| `qc_item.expected` / `actual` | `VARCHAR(255)` | 标准/实测 |
| `qc_item.conclusion` | `TINYINT` | 1 合格/2 不合格/3 待判定（三态分离） |
| `qc_item.remark` | `VARCHAR(500)` | — |

#### 5.4.5 `report_version`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `report_no` | `VARCHAR(32)` | NOT NULL | 与订单号分离（一单多报告） |
| `order_id` / `version_no` | `BIGINT` / `INT` | UNIQUE | — |
| `status` | `TINYINT` | NOT NULL | 1 草稿/2 已签发/3 已作废 |
| `template_code` / `template_version` | `VARCHAR(32)` | NOT NULL | 模板可追溯 |
| `snapshot_json` | `JSON` | NOT NULL | 完整快照（§4.5） |
| `content_hash` | `CHAR(64)` | NOT NULL | SHA-256 |
| `generated_by/at`、`issued_by/at` | `VARCHAR(64)` / `DATETIME(3)` | 生成 NOT NULL | 生成必填；签发时补 |
| `void_reason` | `VARCHAR(255)` | NULL | — |

唯一键 `uk_rv_order_ver(order_id, version_no)`、`uk_rv_report_no(report_no, version_no)`。

#### 5.4.6 `after_sales_case`

| 列 | 类型 | 说明 |
|---|---|---|
| `case_no` | `VARCHAR(32)` UNIQUE | 事件号 |
| `order_id` | `BIGINT` NOT NULL | 原单（不改其状态） |
| `type` | `TINYINT` | 1 返修/2 退款/3 投诉/4 质保争议 |
| `status` | `TINYINT` | 1 待处理/2 处理中/3 待客户/4 已关闭/5 已拒绝 |
| `reason` | `VARCHAR(500)` | 必填 |
| `refund_amount` | `DECIMAL(12,2)` | 退款时必填，≤ 实收 |
| `approval_id` | `BIGINT` | 退款/补偿审批 |
| `new_order_id` | `BIGINT` | 返修生成的新单 |
| `closed_at` / `close_note` | `DATETIME(3)` / `VARCHAR(500)` | 关闭留痕 |

#### 5.4.7 `customer` / `device`

| 表 | 关键列 |
|---|---|
| `customer` | `name`、`phone`（出网脱敏）、`type`(1 个人/2 企业)、`remark`；`uk_customer_phone`；`deleted_at` |
| `device` | `customer_id`、`brand`、`model`、`sn`（**UNIQUE**）、`purchase_date`、`purchase_channel`、`warranty_months`、`deleted_at` |

> `device.sn` 唯一是硬约束：重复报修必须先命中已有档案，避免"一机多档"。

### 5.5 支持表要点

| 表 | 关键列 | 约束/索引 |
|---|---|---|
| `order_status_log` | `order_id`、`event_type`（1 正向/2 退回/3 回退/4 异常/5 售后）、`from_status`、`to_status`、`action`、`reason`、`operator`、`operated_at`、`request_id` | **UNIQUE(order_id, request_id)** 幂等；`idx_osl_order(order_id,id)` |
| `part` / `part_stock` | `part`：`code` UNIQUE、`name`、`unit`、`ref_price`、`status`；`part_stock`：`part_id`、`branch_id`、`qty_on_hand`、`qty_reserved`、`version` | `UNIQUE(part_id,branch_id)`；CHECK 非负 |
| `part_stock_txn` / `part_usage` | `txn`：`part_id`、`branch_id`、`order_id`、`txn_type`、`qty`、`before/after_*`、`operator`、`reason`、`biz_key`；`usage`：`order_id`、`part_id`、`reserved/consumed/returned_qty`、`unit_price_snapshot` | `txn.UNIQUE(biz_key)`、`idx_pst_order`；`usage.UNIQUE(order_id,part_id)` |
| `attachment` / `approval_record` | `attachment`：`biz_type`(诊断/质检/交付)、`biz_id`、`file_name`、`content_type`、`size`、`sha256`、`storage_key`；`approval`：`biz_type`(NFF/折扣/退款/特批)、`biz_id`、`approver`、`decision`、`comment`、`approved_at` | `idx_att_biz(biz_type,biz_id)`；`idx_apr_biz(biz_type,biz_id)` |

**基础设施**：`branch`（`code` UNIQUE、`name`、`parent_id`、`status`）+ RBAC 五表（`sys_user`/`sys_role`/`sys_menu`/`sys_user_role`/`sys_role_menu`）。RBAC 沿用上游结构，但**补齐审计四字段**（上游两张关联表缺失，见 `audit/03 §1.1`）。

### 5.7 并发与事务边界

| 场景 | 机制 | 不用什么 |
|---|---|---|
| 订单状态动作 | `UPDATE ... WHERE id=? AND version=? AND status=?`，影响 0 行 → `409/4106` | 不用 `SELECT FOR UPDATE`（无必要） |
| 库存预留/消耗 | 单条条件 UPDATE（§4.3） | 不用分布式锁/Redis |
| 报告签发 | `UPDATE report_version SET status=2 WHERE id=? AND status=1` | 不用应用层判断 |
| 售后事件关闭 | 条件更新 `WHERE status IN (2,3)` | — |
| 跨表一致性 | 本地事务（订单 + 流水 + 台账 + 指针） | 不引入消息队列 |

---

## 6. 业务规则 → 实现映射

| 规则 | 实现位置 | 可测性 |
|---|---|---|
| 只有 6 条正向边可推进 | `OrderAction` 枚举 + 四张 `EnumMap` | 纯单测穷举 |
| 取消/NFF 不得走正向 | 动作码分表（A2 唯一性断言） | 单测 |
| 终态不可改 | `assertNotTerminal` 先于权限校验 | 单测 + API 测试 |
| 保修判定可解释 | `WarrantyEngine` 返回 `ruleCode + basis`，写订单列 | 纯函数单测 7 组 |
| 报价不可改只能新版本 | `quote_version` 仅插入；`CONFIRMED` 无更新 SQL | 集成测试 |
| 折扣阈值 | `QuoteService` 校验 + `approval_record` | 单测 + API |
| 库存不为负 | CHECK + 条件 UPDATE + 事务 | 并发测试 |
| 重复扣减 | `biz_key` 唯一 | 重复请求测试 |
| 报告不随数据变 | `content_hash` + 只插入 | 快照测试 |
| 售后不改原单 | 外键语义 + 服务层禁止写原单 | 集成测试 |
| 模型不写判定字段 | 字段级守卫（服务层白名单）+ 表分离 | 单测：`assistant_suggestion` 无法写 `warranty_*` |

---

## 7. 状态转换测试矩阵

合法边 12 条 = §3.2 的 V1~V6 + R1~R2 + B3/B6 + E1/E2，逐条按「构造前置 → 执行动作 → 断言状态/流水/版本/库存」测试；非法场景见 §3.6（14 条，测试类 `OrderStateMachineIllegalTest`）。

---

## 8. 数据一致性与并发风险矩阵

| # | 风险 | 触发 | 影响 | 控制 | 验证 |
|---:|---|---|---|---|---|
| 1 | 并发确认同一报价 | 双端同时点确认 | 重复开工 | `WHERE status=2` 条件更新，第二次 0 行 → `409` | 并发 10 次仅 1 成功 |
| 2 | 库存超卖 | 两单同时预留最后 1 件 | 负库存 | 条件 UPDATE + CHECK | 并发测试，成功数 ≤ 库存 |
| 3 | 重复扣减 | 网络重试 | 多扣 | `biz_key` 唯一 | 同 `requestId` 两次 → 一次生效 |
| 4 | 回退与消耗竞争 | 回退同时领料 | 状态与库存不一致 | 同一事务内锁订单行（条件更新）+ 先校验状态 | 交错测试 |
| 5 | 报告签发与数据修改竞争 | 签发同秒改数据 | 快照不一致 | 快照在生成时一次性读取 + 签发条件更新 | 并发签发 1 次成功 |
| 6 | 售后与主单并发 | 交付同时退款 | 主单被改 | 售后只写自己的表，主单只读 | 集成测试 |
| 7 | 诊断实质变更未废报价 | 改 `result` | 用旧价开工 | D-I4 同事务置 `VOID` | 单测 + 集成 |
| 8 | 重复提交动作 | 前端重试 | 双流水 | `(order_id, request_id)` 唯一 | 幂等测试 |

---

## 9. 未决问题（不擅自决定）

| # | 问题 | 影响 | 建议默认 | 谁定 |
|---|---|---|---|---|
| U1 | 质保按月数统一，还是按品牌/品类/部件差异化 | `warranty_months` 与规则表 | 先按"设备级统一月数 + 部件不单列" | 用户 |
| U2 | 免确认额度（如 <50 元自动通过） | S30 是否可跳过 | 先关闭（必须确认），保留字段 | 用户 |
| U3 | 是否多网点库存独立 | `part_stock.branch_id` 语义 | 先做单网点（`branch_id` 固定为 1），字段保留 | 用户 |
| U4 | 报告输出 PDF 还是 HTML 打印 | `report_version` 存 JSON 即可，渲染器待定 | 存 JSON，渲染层后置 | 用户 |
| U5 | NFF 是否收检测费 | E1 与 E2 的边界 | 先"免费"，收费走 E2 | 用户 |
| U6 | 单号规则与质检项字典 | `order_no` 唯一 / `qc_item` 闭集 | 单号：日期 + 6 位序列；质检项先固定枚举 | `T-P102`/`T-P201` |

---

## 10. 与 API 契约的对应

动作码 ↔ `POST /api/orders/{id}/actions` 的 `action` 取值；写权限矩阵 ↔ 接口的"状态前置 + 字段白名单"；错误码 4101~4108/4201/4202 与 `docs/api/api-spec.md §2.2` 完全一致。

