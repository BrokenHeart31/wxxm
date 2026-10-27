# 02 · 目标产品业务模型（v2 · 经第二轮评审修订）

> ⚠️ **本文已被 `docs/design/07-domain-arch.md` 取代（T-P101 定稿，T-P102 修订）**。保留仅为追溯"草案→定稿"的演进过程。
> **凡与 `07`/`09` 冲突，一律以 `07`（模型/边集）与 `09`（列级）为准。** 已知失效点（⟦T-P102⟧）：
> - `order:reopen`（重开已取消工单）—— **作废**，改为 `POST /api/orders` 的 `sourceOrderId` 建单语义（`ADR-0037`）
> - `order:rollback:delivered` 与「已交付回退 S70→S60」—— **作废**，`S70` 为绝对终态（`ADR-0037`）
> - 表数量由本文的草案数 → `07 §5.2` 的 24 张（核心 10 / 支持 7 / 基础设施 7）

- **版本**：v1 2026-10-27 第一轮 → **v2 2026-10-27 第二轮评审修订**
- **修订依据**：`docs/review/01-architecture-review-r2.md`
- **性质**：草案（**已被 `07` 取代**）；状态码/字段名为建议值
- **命名约束**：自有标识不使用 `ai`；模型辅助产物统一用 `assistant_*`

## v2 修订摘要（改了什么、为什么）

| # | v1 问题 | v2 修正 | 依据 |
|---|---|---|---|
| 1 | 取消（S80）被写进正向流转表 | 移入**异常结案表 `EXCEPTION`** | 取消不是"往前走"，权限/审计语义不同 |
| 2 | NFF 快通道 S30→S60 **无对应边**（自相矛盾） | 新增 `EXCEPTION` 表并显式定义该边 | 评审 §2.2 |
| 3 | 已交付后的返修/退款无处安放 | 新增 `after_sales_case`（独立小状态机），不复活工单 | 评审 §2.3 |
| 4 | 报价单字段，无版本 | `quote` + `quote_version`（DRAFT/SENT/CONFIRMED/VOID） | 评审 §2.4 |
| 5 | 配件只有"消耗"概念 | `part`/`part_stock`/`part_stock_txn`/`part_usage` 四表 | 评审 §2.5 |
| 6 | 诊断可被覆盖 | `diagnosis_revision` + 触发退回 S30 重新确认 | 评审 §2.6 |
| 7 | 缺退款/特批/重开/终态回退权限 | 新增 4 个独立权限码 + 阈值/双人确认 | 评审 §2.7 |
| 8 | 报告"保留机制" | 上游无报告实体 → 新建 `report`/`report_version` 快照 | 评审 §1.4 |
| 9 | `ai_suggestion` 等命名 | 改 `assistant_suggestion` 等 | 用户命名要求 |

---

## 1. 业务闭环

> 客户报修 → 接机受理 → 诊断 → **保修判定 + 报价（双确认项）** → 派单维修（配件台账）→ 质检 → 交付 → 质保追溯；已交付后的问题走**售后事件**，不复活工单。

## 2. 角色与权限矩阵

| 角色 | 职责 | 关键权限 |
|---|---|---|
| 客服 `CS` | 受理、跟进确认、交付 | `order:create` `order:read` `customer:*` `device:read` `quote:send` `order:deliver` |
| 技师 `TECH` | 诊断、维修、领料、提交质检 | `diagnosis:write` `repair:write` `part:consume` `qc:submit` `diagnosis:revise` |
| 质检 `QC` | 质检、退回 | `qc:inspect` `qc:return` |
| 仓管 `WH` | 入库/出库/盘点/退料 | `part:stock` `part:issue` `part:return` |
| 网点主管 `LEAD` | 审批、异常、看板 | `quote:approve` `order:cancel` `order:exception_close` `order:reassign` `stat:view` |
| 财务 `FIN` | 退款、费用调整 | **`finance:refund`**（阈值 + 二次确认） |
| 售后管理员 `ADMIN` | 用户/角色/知识库/规则参数 | `sys:*` `kb:*` `rule:config` |
| 客户 `CUSTOMER` | 报修、查进度/质保 | `order:create:self` `order:read:self` `warranty:read:self` |

**高危动作必须独立权限码**（不得靠"角色默认拥有"）：

| 动作 | 权限码 | 附加约束 |
|---|---|---|
| 退款/费用调整 | `finance:refund` | 金额阈值 + 二次确认 + 独立审计流水 |
| 人工特批（超保免费/免单） | `order:waiver` | 必填依据 + 主管审批 |
| 重开已取消工单 | `order:reopen` | 仅 S80 且 24h 内；超时走新单 |
| 已交付回退 | `order:rollback:delivered` | 敏感边 + 双人确认 |

## 3. 状态机（8 态 · **四张边表** + 终态限制）

### 3.1 状态

| code | 枚举 | 名称 | 进入条件 |
|---:|---|---|---|
| 10 | `S10_RECEIVED` | 已受理 | 客服建单并录入设备 |
| 20 | `S20_DIAGNOSING` | 诊断中 | 技师接单 |
| 30 | `S30_PENDING_APPROVAL` | 待确认（保修结论 + 报价） | 诊断完成，两个确认项均已提交 |
| 40 | `S40_REPAIRING` | 维修中 | 确认项均通过（或规则允许自动通过） |
| 50 | `S50_QC_PENDING` | 待质检 | 维修完成 |
| 60 | `S60_READY` | 待交付 | 质检通过，或 NFF 免修直交 |
| 70 | `S70_DELIVERED` | 已交付（终态） | 客户签收 |
| 80 | `S80_CANCELLED` | 已取消（终态） | 拒修/不可修/重复单 |

> "等配件""等客户回复"仍是**阻塞标记**（`blocked_reason` + `blocked_since`），不是状态。

### 3.2 正向流转 `VALID`（只含"业务向前走"）

| 边 | 触发 | 权限 |
|---|---|---|
| S10→S20 | 技师接单 | `diagnosis:write` |
| S20→S30 | 提交诊断 + 保修判定 + 报价 | `diagnosis:write` |
| S30→S40 | **两个确认项均通过**（见 §4.2） | `quote:confirm` |
| S40→S50 | 维修完成提交质检 | `qc:submit` |
| S50→S60 | 质检通过 | `qc:inspect` |
| S60→S70 | 交付签收 | `order:deliver` |

### 3.3 退回 `RETURN`（上一环节否定，保留数据）

| 边 | 语义 | 必填 |
|---|---|---|
| S50→S40 | 质检退回 | 不合格项 + 原因 |
| S30→S20 | 需补充诊断（客户/主管质疑） | 补充说明 |

### 3.4 异常结案 `EXCEPTION`（v2 新增，**不得并入 VALID**）

| 边 | 语义 | 前置条件 | 权限 |
|---|---|---|---|
| S30→S60 | **NFF 免修直交** | `diagnosis.result=NFF` + `qc_required=false` + 主管审批 | `order:exception_close` |
| S30→S80 | 客户拒修 / 不可维修 | 取消原因 + 费用结算（检测费）确认 | `order:cancel` |
| S10/S20→S80 | 重复单 / 客户撤单 | 原因 + 二次确认 | `order:cancel` |

> 为什么单独一张表：这三条边的**前置条件、权限、审计语义**与"修好了往前走"完全不同。并入 `VALID` 会让任何新代码都能从 S30 跳到 S60/S80。

### 3.5 回退 `ROLLBACK`（操作失误纠错，逐级一步）

| 边 | 分组 | 二次确认 |
|---|---|---|
| S20→S10、S30→S20、S50→S40、S60→S50 | 常规 | 否 |
| S40→S30 | 常规 | 是（已产生配件消耗） |
| S70→S60 | **敏感** | 是 + 双人确认（`order:rollback:delivered`） |

**终态限制**：`S70`/`S80` 无正向出边；`S80` 无回退出边（重开走 `order:reopen` 独立流程）。

### 3.6 非法边（测试必须固化，≥10 条）

`S10→S40`、`S10→S70`、`S20→S10`（走正向接口）、`S30→S50`、`S40→S70`、`S50→S70`、`S60→S40`、`S70→S40`、`S80→S10`、`S70→S80`、`S30→S60`（不满足 NFF 前置）、`S50→S40`（走正向接口）。

## 4. 确认项与报价（v2 新增）

### 4.1 为什么拆确认项而不是加状态

保修结论与报价是**两个独立决策**，组合有 4 种（在保免单/在保收费/超保收费/超保但客户拒付）。若用状态表达会变成 12+ 态；用**并列确认项**只需 2 个字段 + 1 条"两者都终结才前进"的规则。

### 4.2 确认项

| 字段 | 取值 | 谁推进 |
|---|---|---|
| `warranty_status` | `PENDING / IN_WARRANTY / OUT_OF_WARRANTY / WAIVED` | 规则引擎给出，人工可裁决（留痕） |
| `quote_status` | `NOT_REQUIRED / DRAFT / SENT / CONFIRMED / REJECTED` | 客服发送，客户/客服确认 |

**前进条件**：`warranty_status != PENDING` **且** `quote_status ∈ {CONFIRMED, NOT_REQUIRED}`。任一为 `REJECTED` → 只能走 `EXCEPTION`（S80）或新报价版本。

### 4.3 报价版本

```
quote(id, order_id, current_version_id)
quote_version(id, quote_id, version_no, status, amount_net, tax_rate, amount_gross,
              discount_pct, approval_by, approved_at, supersedes_version_id, snapshot_json)
quote_item(version_id, part_id, name_snapshot, unit_price_snapshot, qty, amount)
```

规则：
- `CONFIRMED` 后**不可修改**，只能新建版本；
- 名称/单价**冗余快照**，不 join 现价；
- 折扣超阈值 → `approval_by` 必填；
- 金额一律 `DECIMAL(12,2)`，Java 侧 `BigDecimal`。

## 5. 规则边界：谁来决定

| 判定对象 | 由谁决定 | 载体 | 可测 |
|---|---|---|---|
| 保修是否成立 | **确定性规则** | `WarrantyEngine`（纯函数 + 闭集 + 日期/金额比较） | ✅ 必须 |
| 报价金额 | **确定性计算** | `QuoteCalculator`（工时×单价 + 配件×数量 − 折扣 + 税） | ✅ |
| 质检是否合格 | **确定性规则** + 人工裁决留痕 | `QcEngine` + `qc_item.manual_conclusion` | ✅ |
| 库存扣减 | **确定性事务**（预留/消耗/退回） | `part_stock_txn` | ✅ |
| 故障原因建议 | **模型辅助** | `assistant_suggestion`（`source=MODEL, confirmed=false`） | ⚠️ 不参与判定 |
| 责任归属/赔付 | **人工决策** | 审批 + 理由 | ❌ 不进规则引擎 |

**硬约束**：模型产出只落 `assistant_suggestion`；**不得**写 `warranty_decision.result`、`quote_version.amount_*`、`qc_item.conclusion`、`part_stock.qty`、任何状态字段。

### 5.1 保修判定矩阵（草案）

| 条件 | 结果 | 依据码 |
|---|---|---|
| 无购买凭证 且 无出厂日期 | **待判定** | `W_PENDING_NO_PROOF` |
| 购买日 + 质保月数 < 今日 | 超保 | `W_OUT_EXPIRED` |
| 人为损坏（进水/摔伤/私拆，有证据） | 超保（有偿） | `W_OUT_MANUAL` |
| 非授权渠道且品牌不支持联保 | 超保（有偿） | `W_OUT_CHANNEL` |
| 在保 + 非人为 + 属保修范围 | 在保 | `W_IN` |
| 在保 + 故障类型不在范围（耗材等） | 超保 | `W_OUT_SCOPE` |
| 输入缺失/闭集外 | **待判定 + WARN** | `W_PENDING_*` |

> 关键：**"人为损坏"不是布尔输入**，而是需要证据（照片/检测报告）与人工裁决的结构化记录。规则只能给"疑似"，最终由人定，且必须留痕。

## 6. 核心实体

| 实体 | 关键字段 | 说明 |
|---|---|---|
| `customer` | 姓名/手机（出网脱敏）/类型 | — |
| `device` | 品牌/型号/序列号（唯一）/购买日/渠道 | 一机一档 |
| `repair_order` | `order_no`/状态/故障描述/`blocked_reason`/`related_order_id` | 状态机载体 |
| `diagnosis` | 结论(NFF/可修/不可修)/故障码 | 当前有效版本 |
| **`diagnosis_revision`** | 版本/原因/操作人/差异 | v2 新增；修改后触发退回 S30 |
| `warranty_decision` | 结果/命中规则码/依据/裁决人/原值 | 原值/派生值分层 |
| `quote` + `quote_version` + `quote_item` | 见 §4.3 | v2 新增版本化 |
| **`part` / `part_stock` / `part_stock_txn` / `part_usage`** | 主数据/余额/流水/工单绑定 | v2 新增台账 |
| `qc_check` + `qc_item` | 检查项/标准/实测/结论 | — |
| `order_status_log` | `event_type`/from/to/操作人/时间/原因/批次 | **单表**，只追加 |
| **`after_sales_case`** | 类型(返修/退款/投诉)/关联原单/小状态机 | v2 新增；不复活工单 |
| **`report` + `report_version`** | 版本/快照 JSON/生成人/冻结时间 | v2 新增；交付/打印以快照为准 |
| `warranty_cert` | 起止日/范围/凭证号 | 质保追溯 |
| `attachment` | 归属(工单/诊断/质检)/类型/大小/哈希 | 照片与单据 |

## 7. 异常分支（必须设计）

| 异常 | 处理 | 状态/字段 | 测试 |
|---|---|---|---|
| 设备信息不完整 | 阻断建单（序列号/型号必填）；可存草稿 | `draft=true` | 草稿不可进入 S20 |
| 设备重复登记 | 序列号唯一 + 命中时提示"已有档案，是否新建工单" | `device.sn` 唯一键 | 重复建单必须走确认 |
| 无法复现（NFF） | `EXCEPTION` S30→S60，免检交付 | `diagnosis.result=NFF` | 不满足前置必须 400 |
| 超保 | 转报价；未确认不得进 S40 | `warranty_status=OUT_*` | 无 CONFIRMED 报价进 S40 必须 400 |
| 客户久不确认 | 保持 S30；超时提醒；超 N 天需主管确认关闭 | `blocked_reason=WAIT_CUSTOMER` | 不得自动推进 |
| 配件缺货 | 保持 S40 阻塞；预留失败要回滚报价确认 | `blocked_reason=WAIT_PART` | 预留失败不得留半成品 |
| 错件/换件失败 | `part_stock_txn` 退料 + 重新领料 | `txn_type=RETURN` | 库存不为负 |
| 质检退回 | S50→S40（RETURN），记录不合格项 | `qc_item.conclusion=FAIL` | 原质检记录不可覆盖 |
| 维修失败 | S40→S30 重报价，或 S30→S80（主管审批） | `cancel_reason=UNREPAIRABLE` | 取消留原因+审批 |
| 重复报修 | 新工单 + `related_order_id` | — | 关联链可追溯 |
| 诊断修订 | 新建 `diagnosis_revision` → 退回 S30 | `revision_no++` | 修订后原报价自动失效 |
| 已交付退款 | `after_sales_case(type=REFUND)` + `finance:refund` | 不改工单状态 | 双人确认 + 金额阈值 |
| 已交付返修 | `after_sales_case(type=REPAIR)` → 生成新工单并关联 | 原单不变 | 关联可追溯 |

## 8. 流程总览

```mermaid
flowchart LR
    A[客户报修] --> B[S10 已受理]
    B --> C[S20 诊断中]
    C --> D[S30 待确认<br/>保修结论 + 报价]
    D -->|两者通过| E[S40 维修中<br/>配件台账]
    D -->|NFF| G[S60 待交付]
    D -->|拒修/不可修| H[S80 已取消]
    E -->|提交质检| F[S50 待质检]
    F -->|退回| E
    F -->|通过| G
    G -->|签收| I[S70 已交付]
    I --> J[质保凭证]
    J -->|质保内再次故障| K[售后事件]
    K -->|返修| A
    K -->|退款| L[财务流程]
```

## 9. 待 `T-P101` 定稿（不得拍脑袋）

| # | 问题 | 影响 |
|---|---|---|
| Q1 | 质保按月数配置还是按合同？部件质保是否独立？ | `warranty_policy` / `warranty_cert` 粒度 |
| Q2 | 免确认额度（如 <50 元自动通过）是否启用？ | S30 是否可跳过 |
| Q3 | 网点是否跨网点可见工单？ | 数据权限模型 |
| Q4 | 检测费在"拒修"时如何计价？ | `EXCEPTION` 的前置与报价关系 |
| Q5 | 报告是对外 PDF 还是内部打印？ | `report_version` 存 HTML 还是 PDF |
| Q6 | 配件是否按序列号管理（同型号不同批次）？ | `part_usage` 粒度 |
