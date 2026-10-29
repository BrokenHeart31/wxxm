# 11 · P2 核心业务闭环：状态机映射、契约切分与任务分解

- **编制**：架构师 高见远 · 2026-10-28
- **性质**：设计 + 任务分解文档。**本轮不写业务代码、不改 `db/**`、不改 `backend/**`、不改 `TODO.md`/`STATUS.md`/`HANDOFF.md`**
- **上游依据**：`AGENTS.md §6/§7`、`DECISIONS.md`（`ADR-0003/0021/0031/0034/0037/0039/0040/0041/0042/0044`，本轮新增 `ADR-0052/0053`）、`docs/design/07-domain-arch.md §3`、`db/migrations/V1..V9`（**DDL 是唯一真相**）、`docs/api/api-spec.md`（`v2.1`）、三册端点契约、`TODO.md`、`docs/test/2026-10-28-t-p104-backend-skeleton.md`
- **配套文件**：契约增量与待应用 diff 见 `docs/design/12-p2-contract-deltas.md`；新增决策见 `DECISIONS.md` `ADR-0052`（非法状态迁移 = HTTP 400）、`ADR-0053`（`sys_menu.status` / `sys_role.status` 语义）

---

## 0. 本轮结论（先给答案）

| # | 问题 | 结论 |
|---:|---|---|
| 1 | 非法状态迁移怎么切 | **判据改为"是否需要读业务数据"**：只需 `(action, repair_order.status)` 就能判定的 → **HTTP 400**（`4101`/`4102`）；需要读其它表/字段才能判定的 → **HTTP 200 + `code`**（`4103/4104/4105/4107/4108/4201`）。见 `ADR-0052` |
| 2 | `sys_menu.status` / `sys_role.status` | 选 **A**：`sys_menu.status` 只管前端渲染、**不参与鉴权**；`sys_role.status=0` **授权整体失效**（`RbacMapper` 两条 SQL 都要 join `sys_role` 过滤 `status=1`）。已有反例测试 `shouldLoadPermsOfDisabledMenu` **保留断言、改名升格为正例**，并**成对补**一条"停用角色必须无权限"的新测试。见 `ADR-0053` |
| 3 | 17 边 13 动作的 `event_type` 是否一一可判 | **可判，且比要求的更强**：`event_type` 是 **`action` 的单值函数**（13 个动作码 → 恰好 4 个值 `1/2/3/4`），不需要 `(action, from)` 才能确定；`(action, from)` 只用于确定 `to`、`reason` 必填性与副作用。见 §2 |
| 4 | P2 第一段可运行小闭环 | `T-P214`（状态机入口）→ `T-P201`（客户/设备）→ `T-P202`（建单/接单/首版诊断）→ **`T-P106`（保修规则纯函数，P1 遗留）** → `T-P203`（保修判定 + 报价最小可用 + `CONFIRM_QUOTE`），以**一条 curl 脚本 + 一条真库集成测试**收口 |
| 5 | `TODO.md` 编号 | `T-P214`（业务骨架与统一状态机入口）、`T-P215`（P2 全链路验收门禁）为**新增**；`T-P208 运营看板` **移出 P2 转 P3**；`T-P201`~`T-P213` 编号与含义**零改动** |
| 6 | 契约改法 | 我**没有直接改** `docs/api/api-spec.md`，改为在 `12-p2-contract-deltas.md` 给出**可直接应用的整体替换块**。理由见 §3 |

---

## 1. 证据与范围（本轮真实读到的东西）

### 1.1 逐项核实的 DDL 事实（`【已核实】`，行号可复查）

| # | 事实 | 证据位置 |
|---:|---|---|
| 1 | `order_status_log.event_type TINYINT NOT NULL`，注释 `1 正向/2 退回/3 回退/4 异常/5 售后/6 字段变更`，`CHECK event_type IN (1,2,3,4,5,6)` | `db/migrations/V3__order_core.sql:94`、`:111` |
| 2 | `order_status_log` 另有 `action VARCHAR(32)`、`from_status`/`to_status`（均可 NULL）、`reason VARCHAR(500)`（注释"回退/异常/取消必填，服务层校验"）、`field_diff JSON`、`operator`、`operated_at`、`request_id` | 同上 `:95`-`:102` |
| 3 | `order_status_log` **无唯一键**，只有 3 条普通索引（`idx_osl_order`/`idx_osl_req`/`idx_osl_created`） | 同上 `:107`-`:110` |
| 4 | `repair_order.status` 八态闭集 `CHECK IN (10,20,30,40,50,60,70,80)`；`version INT NOT NULL DEFAULT 0` | `V3:73`、`V3:59` |
| 5 | `ck_ro_warranty_end`：`status<>70 OR warranty_end_at IS NOT NULL`；`ck_ro_delivered`：`status<>70 OR (delivered_at, receiver_name, receiver_phone, paid_amount 全非空)` → **`DELIVER` 必须一条 UPDATE 写完** | `V3:79`、`V3:80`-`:84` |
| 6 | `qc_check` 有 `UNIQUE(order_id, round_no)`、`result IN (0,1,2)`、`ck_qc_checked`（`result<>0` 时 `inspector`+`checked_at` 非空）；`trg_qc_check_bu` 禁止"存在 `conclusion=3` 却置 `result=1`" | `V6:36`、`V6:38`、`V6:40`、`V6:117`-`:132` |
| 7 | `report_version` 已存在：`report_no` **版本级唯一**、`version_no`、`status IN (1,2,3)`、`diagnosis_revision_id`/`quote_version_id`/`qc_check_id` 三可空、`supersedes_version_id`、`snapshot_json`、`content_hash CHAR(64)`；`trg_report_version_bu` 判据 `OLD.status <> 1` 即冻结 + 禁回草稿；`trg_report_version_bd` 仅草稿可删 | `V6:71`-`:104`、`V6:96`-`:97`、`V6:134`-`:171` |
| 8 | `part_stock_txn`：`txn_type IN (1..7)`、`qty>0`、`UNIQUE(biz_key)`、`ck_pst_after_nonneg`（`after_reserved<=after_on_hand`）、`ck_pst_reason`（3/5/6/7 必填 `reason_code`）、`ck_pst_approval`（6/7 必填 `approval_id`） | `V5:45`、`V5:49`-`:57` |
| 9 | `part_usage`：`UNIQUE(order_id, part_id)`、`ck_pu_balance`（`returned_qty<=consumed_qty`）；**无 `released_qty`**（`V9-3` 已登记） | `V5:77`、`V5:79` |
| 10 | `idempotency_record`：`UNIQUE(scope, idem_key)`、`status IN (1,2,3)`、`ck_idem_succeeded`（`status=2` 必须 `response_code`+`response_body` 非空）、`expires_at` | `V8:42`、`V8:45`-`:46` |
| 11 | `quote_version` 的 `ck_qv_confirmed`：`status<>3 OR (confirmed_at, confirmed_by 均非空)` → **`CONFIRM_QUOTE` 必须一条 UPDATE 写三列** | `V4:95` |
| 12 | `branch` 有 `seq_date`/`seq_value` 发号器；`sys_user.branch_id` 是数据范围维度 | `V1:24`-`:25`、`V1:48` |
| 13 | `sys_menu.status IN (0,1)`、`uk_sys_menu_perm(perm_code)`；`sys_role.status IN (0,1)`，两表均无 `deleted_at` | `V1:99`、`V1:102`、`V1:71`、`V1:78` |
| 14 | `V9` 写入 `sys_role` 7 行且 **`status` 一律 1** | `V9:67`、`V9:73` |
| 15 | `RbacMapper` 两条 SQL **都不过滤** `sys_menu.status` / `sys_role.status`，只排除 `u.deleted_at IS NULL` | `backend/src/main/java/com/wxxm/mapper/RbacMapper.java:29`-`:52` |
| 16 | 反例测试存在且断言"停用菜单的权限码仍被加载" | `backend/src/test/java/com/wxxm/it/AuthFlowIT.java:219`-`:235` |
| 17 | `GlobalExceptionHandler` 把 `BusinessException` 一律翻成 **HTTP 200**；`BadRequestException` → 400 | `backend/src/main/java/com/wxxm/common/handler/GlobalExceptionHandler.java:50`-`:54`、`:77`-`:80` |
| 18 | `ApiCode` 注释把 `4101` 写成"（HTTP 200）"，`4102` 同 | `backend/src/main/java/com/wxxm/common/ApiCode.java:24`-`:27` |
| 19 | `BusinessException.illegalTransition(...)` 这个静态工厂**就是后门**：它产出的是 HTTP 200 的非法迁移 | `backend/src/main/java/com/wxxm/common/exception/BusinessException.java:32`-`:34` |
| 20 | `IdempotencyService` 只有纯逻辑（`requestHash` / `decide`），**未接任何端点** | `backend/src/main/java/com/wxxm/service/IdempotencyService.java`、`STATUS.md:89`（R23） |

### 1.2 对任务书给的三处订正（以真实文件为准）

| # | 任务书说法 | 真实情况 |
|---:|---|---|
| 1 | 任务书 2.1 把"请求缺 `action` 或携带 `targetStatus`"归入"属非法迁移（→ HTTP 400）" | **HTTP 层面成立**（本来就是 400），但**业务码不是 `4101/4102`**：它是参数类错误，落 `code=400`（`api-spec §1` 的"禁止字段"表 + JSR-303）。`ADR-0052` 把它单列为 **A0 参数类**，避免把两种成因混成一个码。见 §5.5 与 `ADR-0052` |
| 2 | 任务书说 17 边 / 13 动作需要"按 `(action, from)` 唯一确定 `event_type`" | 实际上 **`action` 单独就能唯一确定 `event_type`**（因为一个 action 只属于一张边表）。`(action, from)` 必须用于确定 `to` 与副作用，**但不用于确定 `event_type`**。见 §2.3 |
| 3 | 任务书说"`report_version` 已存在，P2 不需 V10" | ✅ 与本轮核对一致（`V6:71`-`:104`）。**但**契约要求 `DELIVER` 同事务生成 `DRAFT` 报告草稿（`api-spec §9` B6 ⑥、`07 §4.5 R-I5`），因此 **`T-P206` 必须依赖 `T-P212`**（原台账里 `T-P212` 只依赖 `T-P205`）。见 §4.3 |

---

## 2. 动作码 → `event_type` 映射表（P2 实现契约）

### 2.1 映射口径（写死，实现与测试都按此）

```
event_type = f(边表) ：
  VALID     (V1..V6) → 1  正向
  RETURN    (R1..R2) → 2  退回
  ROLLBACK  (B1..B5) → 3  回退
  EXCEPTION (E1..E4) → 4  异常
  —                  → 5  售后   （P2 不产生，见 §2.4）
  —                  → 6  字段变更（仅 PATCH / warranty-decisions，非动作码）
```

**硬约束**：值域只能是 `1..6`（`V3:111`）；本轮**不新增** `event_type` 值、**不新建迁移**；`action` 列写动作码原字符串（`V3:95`，`VARCHAR(32)`，13 个码最长 `REQUEST_MORE_DIAGNOSIS` = 23 字符，未溢出）。

### 2.2 17 条边逐条映射（唯一权威表）

| # | 边表 | `action` | `from → to` | `event_type` | `reason` | 最小权限码 | 幂等 `scope` |
|---:|---|---|---|---:|---|---|---|
| 1 | VALID | `START_DIAGNOSIS` | 10 → 20 | **1** | 否 | `diagnosis:write` | `order:action` |
| 2 | VALID | `SUBMIT_DIAGNOSIS` | 20 → 30 | **1** | 否 | `diagnosis:write` | `order:action` |
| 3 | VALID | `CONFIRM_QUOTE` | 30 → 40 | **1** | 否 | `quote:confirm` | `order:action` |
| 4 | VALID | `COMPLETE_REPAIR` | 40 → 50 | **1** | 否 | `repair:write` | `order:action` |
| 5 | VALID | `PASS_QC` | 50 → 60 | **1** | 否 | `qc:inspect` | `order:action` |
| 6 | VALID | `DELIVER` | 60 → 70 | **1** | 否 | `order:deliver` | `order:action` |
| 7 | RETURN | `QC_RETURN` | 50 → 40 | **2** | **是** | `qc:return` | `order:action` |
| 8 | RETURN | `REQUEST_MORE_DIAGNOSIS` | 30 → 20 | **2** | **是** | `diagnosis:write` | `order:action` |
| 9 | ROLLBACK | `ROLLBACK_STEP` | 20 → 10 | **3** | **是** | `order:rollback` | `order:action` |
| 10 | ROLLBACK | `ROLLBACK_STEP` | 30 → 20 | **3** | **是** | `order:rollback` | `order:action` |
| 11 | ROLLBACK | `ROLLBACK_STEP` | 40 → 30 | **3** | **是**（已耗件时另需 `secondConfirm=true`，缺 → `4108`） | `order:rollback` | `order:action` |
| 12 | ROLLBACK | `ROLLBACK_STEP` | 50 → 40 | **3** | **是** | `order:rollback` | `order:action` |
| 13 | ROLLBACK | `ROLLBACK_STEP` | 60 → 50 | **3** | **是** | `order:rollback` | `order:action` |
| 14 | EXCEPTION | `NFF_CLOSE` | 30 → 60 | **4** | **是**（见 §2.4 注 ③） | 执行 `diagnosis:write` + 审批 `order:exception_close` | `order:action` |
| 15 | EXCEPTION | `REFUSE_REPAIR` | 30 → 80 | **4** | **是** | `order:cancel` | `order:action` |
| 16 | EXCEPTION | `CANCEL_EARLY` | 10 → 80 | **4** | **是** | `order:cancel` | `order:action` |
| 17 | EXCEPTION | `CANCEL_DIAGNOSING` | 20 → 80 | **4** | **是** | `order:cancel` | `order:action` |

**统计**：VALID 6 + RETURN 2 + ROLLBACK 5 + EXCEPTION 4 = **17 边**；去重动作码 **13 个**；出现 `event_type` 值 **4 个**（`1/2/3/4`）。

### 2.3 唯一性论证（这是本轮最容易被写错的地方）

**结论：`event_type` 是 `action` 的单值函数，不存在需要 `(action, from)` 才能消歧的边。**

证明（按"同一 `(from,to)` 出现多次"逐个排查，`07 §3.2`）：

| 重复边 | 边 A | 边 B | 是否歧义 |
|---|---|---|---|
| `50 → 40` | R1 `QC_RETURN` → `2` | B4 `ROLLBACK_STEP` → `3` | **不歧义**（`action` 不同） |
| `30 → 20` | R2 `REQUEST_MORE_DIAGNOSIS` → `2` | B2 `ROLLBACK_STEP` → `3` | **不歧义** |
| `30 → 60` | E1 `NFF_CLOSE` → `4` | —（VALID 无此边） | 唯一 |
| `10 → 80` / `20 → 80` / `30 → 80` | E3 / E4 / E2 | — | 各唯一 |

反向检查：**有没有同一个 `action` 落在两张边表？** 没有——`ROLLBACK_STEP` 5 条边全在 ROLLBACK 表，其余 12 个码各 1 条边，且各自边表唯一。故 `event_type` 可由 `EnumMap<OrderAction,Integer>` **单键**查表。

**必须固化的三条单测**（`T-P214`）：

1. `shouldMapEachActionToSingleEventType`：13 个动作码 → 每个恰好 1 个 `event_type` 值，且值 ∈ {1,2,3,4}。
2. `shouldHave17EdgesAnd13Actions`：`(action, from) → to` 表恰好 17 项、`action` 去重恰好 13 项（对齐 `07 §3.3 A2` 的 `shouldHaveUniqueActionCodes`）。
3. `shouldNeverEmitEventType5Or6FromAction`：任何动作码都不得产出 `5`/`6`（`5` 售后、`6` 字段变更都不属 `/actions`）。

**为什么 `(action, from)` 仍必须作为**主键**存在**：`ROLLBACK_STEP` 一码 5 边，`to` 与副作用各不相同（B2 作废草稿报价 + `RELEASE`；B3 置 `VOID` + 要求二次确认；B5 作废报告草稿）。所以实现是**两层**：`Map<OrderAction, Integer> EVENT_TYPE`（1 层，静态）+ `Map<OrderAction, Map<OrderStatus, Edge>> EDGES`（2 层，含 `to` 与 `SideEffect`）。

### 2.4 三类"非动作码"流水的落法

① **建单首条流水**（`from_status = NULL`）：`event_type=1`、`action='ORDER_CREATE'`、`to_status=10`、`reason=NULL`、`field_diff=NULL`、`request_id=请求体 requestId`。
证据：`V3:96` 注释"建单流水为 NULL"、`endpoints-order.md:29`（⑫ 审计）。
约束：`ORDER_CREATE` **不是** 13 个动作码之一（不得进 `OrderAction` 枚举，否则 `shouldHaveUniqueActionCodes` 与"13 码"口径被破坏）。

② **字段变更流水**（`event_type=6`）：`PATCH /orders/{id}` **每字段 1 行**，`action='FIELD_UPDATE'`、`from_status=to_status=当前状态`、`field_diff={"field":"device.sn","from":"旧","to":"新"}`；`POST /warranty-decisions` 写 1 行，`action='WARRANTY_DECISION'`、`from=to=当前状态`、`field_diff={"field":"warrantyStatus","from":0,"to":3}`。
证据：`V3:97`（`to_status` 注释"event_type=6 与 from 相同"）、`V3:99`、`endpoints-order.md:119`、`:211`。
约束：`order_status_log` 无唯一键（`V3:107`），故 N 个字段写 N 行**不会** `1062`——这是该表删唯一键后的既定用法，不得"为了少写行"合并成 1 行。

③ **售后事件流水**（`event_type=5`）：**P2 不产生 `5`**。理由（`【已核实】`）：`after_sales_case` 的动作**不写**原单流水——`endpoints-qc-report.md:179` 明确"`order_status_log`（**原单只读，不写**；新单写 `event_type=1` 建单流水）"，且 `A-I1`（`07 §4.4`）禁止任何写原单的语句。若将来要在原单时间线上展示售后事件，正确做法是 **join `after_sales_case` 渲染**，而不是补写 `event_type=5` 流水（补写会让"流水 = 状态事实"这条不变量失效）。值 `5` 保留在闭集中不删除（DDL 已 `CHECK IN (1..6)`，删值需迁移，本轮禁止）。

> **注 ③（`NFF_CLOSE` 的 `reason`）—— 主理人 2026-10-28 裁决：服务端合成，客户端禁传**
> `event_type=4` 按 `V3:98` 的口径要求 `reason` 非空，但 `NFF_CLOSE` 的 payload 只有 `diagnosisRevisionId` + `approvalId`（`endpoints-order.md:292`），**没有 `reason`**。定稿实现契约：
>
> ```
> reason = truncate500(
>            "NFF_CLOSE: " + <当前诊断 fault_type>
>            + (approval.comment != null && !blank ? " / 审批:" + approval.comment : "")
>          )
> ```
>
> - `fault_type` 取 **`repair_order.current_diagnosis_revision_id` 指向的 `diagnosis_revision.fault_type`**（`V4:29`，`VARCHAR(32) NOT NULL`，必非空，无需兜底）。
> - `approval.comment` 取**本条 `approvalId` 对应的 `approval_record.comment`**（`V7:58`，`VARCHAR(500) NULL`）；`decision` 必须已校验为 `1`（`V7:57`/`V7:68`）。
> - `truncate500` 按**字符**截断（`VARCHAR(500)` 是字符语义，不是字节），截断后不得再加省略号（会超长）。
> - **客户端不得提供该字段**：`NFF_CLOSE` 的 payload 若携带 `reason` → **HTTP 400 + `code=400`**（`FAIL_ON_UNKNOWN` 未知字段，属 `ADR-0052` 的 **A0 参数类**，不是 `4101`）。
> - 禁止把审批意见直接当 `reason`（必须带 `NFF_CLOSE: ` 前缀与 `fault_type`），否则时间线里无法区分"人工备注"与"系统合成依据"。

### 2.5 既有文档需订正的一处（真实缺陷）

`endpoints-order.md:308` 写：`event_type` 取值 = 1 正向（#1~#6）/ 2 退回（#7、#8）/ 3 回退（#9）/ **4 异常（#10、#11）** —— **漏了 #12 `CANCEL_EARLY` 与 #13 `CANCEL_DIAGNOSING`**（二者同属 `EXCEPTION` 表 `E3`/`E4`，`07 §3.2` 已列）。结论不受影响（映射表本身正确），但该行必须改为 `4 异常（#10~#13）`。已列入 `12-p2-contract-deltas.md §5` 的修改清单。

---

## 3. 契约改法：为什么我选"只给 diff、不改原文"

**结论：本轮我没有直接改 `docs/api/api-spec.md`，改为在 `docs/design/12-p2-contract-deltas.md §6` 给出可直接整体替换的文本块 + 精确的"改哪一段、改哪一行"。**

三条理由（都可复查）：

1. **冻结哈希会被打断，而重冻结不是我的权限范围**。`docs/api/README.md:17`-`:20` 规定契约冻结身份为 **LF 归一化内容哈希**（`api-spec be726460…`），`T-P115`（独立 QA）要求基于该冻结哈希复核；`STATUS.md:16` 记录"`api-spec` 585 行，`sha1=dddff5b6…` 未变"。我改正文会让这两处同时失真，而 `STATUS.md` 本轮明令不得改。
2. **`ADR-0052` 必须先生效**。`api-spec §3.2` 的 `HTTP` 列对 `4101`/`4102` 写的是 `200`，它不是笔误，而是 `ADR-0044 ①` 的直接推论。先改契约、后立 ADR 会形成"文档违反现行 Accepted 决策"的窗口；正确顺序是 **ADR-0052（收窄 0044）→ 契约同步 → 重冻结**。本轮我完成前两步，第三步由收口人一次做完。
3. **改法需要一次性原子落地**。本次要动 `api-spec`（§1/§3.1/§3.2/变更记录）+ `AGENTS §6.2` + `endpoints-order`（§5/§10/§12）+ **验收矩阵 10 行**，分散手改极易出现"契约说 400、矩阵仍写 200"的不一致。给出 diff 比给出一堆碎片指令更安全。

---

## 4. P2 任务重划

### 4.1 编号现状与冲突处置（**不重排、不复用**）

| 现有编号 | 现有含义（`TODO.md`） | 本轮处置 |
|---|---|---|
| `T-P201` | 客户与设备档案 | **含义不变**，补细化见 §4.2 |
| `T-P202` | 报修受理与诊断派单 | 含义不变 |
| `T-P203` | 保修判定与报价确认 | 含义不变（**边界收窄**：只做"最小可用单版本报价"，版本化强化归 `T-P209`） |
| `T-P204` | 维修执行与配件消耗 | 含义不变（`COMPLETE_REPAIR` + `CONSUME`） |
| `T-P205` | 质检与退回 | 含义不变（`POST /qc` + `PASS_QC` + `QC_RETURN`） |
| `T-P206` | 交付与质保追溯 | 含义不变；**新增依赖 `T-P212`**（`DELIVER` 同事务生成报告草稿） |
| `T-P207` | 可重复演示数据 | 含义不变；依赖 `T-P206` |
| `T-P208` | **运营看板** | **⏸ 移出 P2，转 P3**（理由见下） |
| `T-P209` | 报价版本化与授权阈值 | 含义不变（版本化强化 + 折扣审批 + `CONFIRMED` 不可改） |
| `T-P210` | 配件台账（预留/消耗/退回） | 含义不变；**边界澄清**：「消耗（`CONSUME`）」由 `T-P204` 实现，本任务拥有 `PartStockService` 与「预留/退回/释放」 |
| `T-P211` | 售后事件 | 含义不变 |
| `T-P212` | 报告版本快照与重打 | 含义不变；**前移到 `T-P206` 之前执行** |
| `T-P213` | 诊断修订与自动退回 | 含义不变 |
| — | — | **新增 `T-P214` 业务骨架与统一状态机入口** |
| — | — | **新增 `T-P215` P2 全链路验收门禁** |

**为什么 `T-P208` 移出 P2**（写死理由，避免下一轮又被塞回来）：
① **不属核心业务闭环**——看板是**读取派生指标**，不产生任何状态迁移、不携带追溯价值（`03-roadmap.md:17` 的 A 档验收项里没有任何一条依赖看板）；
② **它依赖的数据在 P2 结束时才齐**，此刻做等于对着空库写聚合 SQL，必然返工；
③ **指标口径需要单独裁决**（`03-roadmap.md` 的"指标口径写进文档且与 SQL 一致"是独立设计工作），塞进 P2 会稀释核心闭环的验收强度。
处置：`TODO.md` 该行状态改 `⏸ 移出 P2，转 P3`（附本条理由），编号保留、不得复用。

### 4.2 任务明细（每个任务 8 项：目标 / 非目标 / 前置 / 修改范围 / 契约 / 测试 / 完成定义 / 风险与回退）

#### `T-P214` · 业务骨架与统一状态机入口（**P0，第一个可开工任务**）

- **目标**：把 `07 §3` 的四张边表落成**可执行代码**：13 动作码枚举 + 17 边白名单 + 统一 `/actions` 入口 + 400/200/409/422 分层 + 事务/流水/幂等接线。**不含任何具体业务前置**（那是 T-P202..T-P213 的事）。
- **非目标**：不做诊断/报价/质检/报告/配件的业务校验；不做前端；不新增 DDL。
- **前置**：`T-P103`（契约）、`T-P104`（骨架）、`T-P111`（`V9` 权限数据）、`T-P112`（口令）——**全部已完成**。
- **修改范围**（全部新建，除标注 Δ）：
  - `backend/src/main/java/com/wxxm/domain/order/OrderStatus.java`（枚举 + `@EnumValue`，八态）
  - `.../domain/order/OrderAction.java`（13 码枚举，含 `label` 与 `eventType`）
  - `.../domain/order/EdgeSet.java`（`VALID/RETURN/ROLLBACK/EXCEPTION`）
  - `.../domain/order/OrderStateMachine.java`（**纯函数**：`EnumMap<OrderAction, EnumMap<OrderStatus, Transition>>` + `resolve(action, status)` + `allowedActions(status)`）
  - `.../domain/order/Transition.java`（`to`、`eventType`、`reasonRequired`、`permissionCode`、`SideEffect` 枚举）
  - `.../common/exception/IllegalTransitionException.java`（**新**，携带 `currentStatus`/`action`/`allowedActions`）
  - `.../common/exception/TerminalStateException.java`（**新**，`4102`，携带 `terminal=true`）
  - `Δ .../common/handler/GlobalExceptionHandler.java`（+2 个 `@ExceptionHandler`，均返回 `badRequest()`）
  - `Δ .../common/exception/BusinessException.java`（**删除** `illegalTransition(...)` 静态工厂，防后门）
  - `Δ .../common/ApiCode.java`（只改注释：`4101/4102` 由"（HTTP 200）"改为"（HTTP 400，`ADR-0052`）"）
  - `.../service/order/OrderActionService.java`（编排：幂等 → 条件 UPDATE → 流水 → 副作用 → 幂等收口）
  - `.../service/order/OrderActionGuard.java`（幂等接线，见 §5.3）
  - `.../controller/OrderActionController.java`（`POST /orders/{id}/actions`，**只做参数校验 + 调 service**）
  - `.../dto/OrderActionRequest.java` / `.../vo/OrderActionResponse.java` / `.../vo/AllowedActionsVO.java`
  - `.../mapper/RepairOrderMapper.java`（`Δ` 或新建：条件 UPDATE `WHERE id=? AND version=? AND status=?`；`selectForAction`）
  - `.../mapper/OrderStatusLogMapper.java`（**只 INSERT**，无 UPDATE/DELETE 方法）
- **契约**：
  - 入：`{action, expectedVersion, payload, requestId}` + 头 `Idempotency-Key`（8~64）
  - 出（成功）：`{orderId, statusCode, statusLabel, version, allowedActions[]}`
  - 出（失败 400/4101/4102）：`{code, msg, data:{currentStatus, action, allowedActions[], terminal?}}`
  - 出（409/4106）：`data.currentVersion`；出（409/4202）：`data.reason=IDEMPOTENCY_IN_PROGRESS` + `Retry-After: 1`；出（422/4202）：`data.reason=IDEMPOTENCY_KEY_REUSED`
- **自动化测试**（全部离线单测，不连库）：
  `shouldHave17EdgesAnd13Actions`、`shouldMapEachActionToSingleEventType`、`shouldNeverEmitEventType5Or6FromAction`、`shouldReturnAllowedActionsOnIllegal`、`shouldRejectTerminalBeforePermission`、`shouldRejectUnknownActionAs400`、`shouldRejectTargetStatusPayload`、`shouldRejectEdgeIllegalBeforeVersionConflict`、`shouldRejectRollbackAtCancelled`、`shouldRejectForwardActionForReturnEdge`（50 上 `COMPLETE_REPAIR`）、`shouldRejectDuplicateStart`
- **完成定义**：① `mvn -o test` 全绿且新增单测 ≥ 11；② `OrderStateMachine` 无 Spring 依赖（纯 JUnit 可测）；③ `GlobalExceptionHandler` 是**唯一**产生 400 的出口（`grep -r "badRequest()" controller/` 为空）；④ `BusinessException.illegalTransition` 已不存在（`grep` 0 命中）。
- **风险与回退**：风险 = 误把业务前置写进状态机（会让 400 外溢到 `4103`）。回退 = 保留 `BusinessException`（200 路径）不动，仅新增 2 个异常类；若 400 判定被证明过宽，**只改 `OrderActionService` 的抛点**，不动 `GlobalExceptionHandler` 结构。

#### `T-P201` · 客户与设备档案

- **目标**：`customer`/`device` 的一机一档与复用（`uk_device_sn`），供建单与查询。
- **非目标**：不做前端页面（`frontend/src/views/device/**` 依赖未开工的 `T-P105`，移出 P2 门禁）；不做客户合并/去重迁移。
- **前置**：`T-P214`、`T-P102`。
- **修改范围**：`entity/Customer.java`、`entity/Device.java`、`mapper/CustomerMapper.java`（Δ 已有）、`mapper/DeviceMapper.java`、`service/master/CustomerService.java`、`service/master/DeviceService.java`、`controller/MasterDataController.java`（`GET /customers`、`GET /devices`）、`dto/CustomerQuery.java`、`vo/CustomerRow.java`（Δ）、`vo/DeviceRow.java`。
- **契约**：`GET /api/customers?current&size&keyword&phone`、`GET /api/devices?current&size&sn&customerId&brand`（`endpoints-quote-part.md §10/§11`）；出网手机号**必脱敏** `138****0000`；分页 `{records,total,current,size,pages}`，`size>100 → 400`。
- **自动化测试**：`shouldFindDeviceByExactSn`、`shouldExcludeSoftDeletedDevice`、`shouldMaskPhoneInCustomerList`、`shouldRejectSizeOver100`、`shouldRejectCustomerSubjectOnCustomers`（`CUSTOMER` 主体 → 403）。
- **完成定义**：两个列表端点 4 项（分页/排序 `created_at DESC,id DESC`/脱敏/软删过滤）可复现；`-Pit` 下至少 1 条真库用例。
- **风险与回退**：`customer.phone` 唯一键含生成列 `active_flag`（`ADR-0038`），删除后重建同号客户是**合法**的——测试必须"先删再插"成对执行，只测插入会得到假绿。

#### `T-P202` · 报修受理与诊断派单

- **目标**：建单（S10）+ 查询（列表/详情/时间线）+ `PATCH` + 首版诊断 + `START_DIAGNOSIS`/`SUBMIT_DIAGNOSIS`（10→20→30）。**这是第一条真正跑通的状态机链路**。
- **非目标**：不做诊断修订判定（`material_change` 恒按"首版=0"处理，修订归 `T-P213`）；不做报价。
- **前置**：`T-P214`、`T-P201`。
- **修改范围**：`entity/RepairOrder.java`、`entity/OrderStatusLog.java`、`mapper/OrderStatusLogMapper.java`（Δ 由 T-P214 建）、`service/order/OrderNoGenerator.java`（`branch` 发号，同事务）、`service/order/OrderService.java`（建单/查询/`PATCH`）、`service/order/OrderTimelineService.java`、`controller/OrderController.java`、`service/diagnosis/DiagnosisService.java`（首版）、`controller/DiagnosisController.java`、`dto/CreateOrderRequest.java`、`dto/PatchOrderRequest.java`、`dto/DiagnosisRequest.java`、`vo/OrderDetailVO.java`、`vo/OrderListItemVO.java`。
- **契约**：`POST /orders`（`scope=order:create`）、`GET /orders`、`GET /orders/{id}`、`GET /orders/{id}/timeline`（**唯一排序例外 `operated_at ASC,id ASC`**）、`PATCH /orders/{id}`（`expectedVersion` 必填，N 字段 → N 行 `event_type=6`）、`POST/GET /orders/{id}/diagnoses`（`scope=order:diagnosis`）。
- **自动化测试**：`shouldCreateOrderAtS10`、`shouldWriteOrderCreateLogWithNullFromStatus`、`shouldReuseDeviceBySn`、`shouldRejectForeignAttachmentOnCreate`、`shouldPatchThreeFieldsWritingThreeLogRows`、`shouldRejectPatchAtS30`、`shouldAppendFirstRevisionWithMaterialChangeFalse`、`shouldRejectPutOnDiagnosis`（`404/405`）、`shouldStartDiagnosis`、`shouldSubmitDiagnosisFromCleanS20`（`C-30` 回归：**不得**因"报价未就绪"返回 `4103`）。
- **完成定义**：一条真库集成测试覆盖 `建单 → START_DIAGNOSIS → POST /diagnoses → SUBMIT_DIAGNOSIS`，断言 `status=30` 且 `order_status_log` 恰 3 行（`event_type` = 1/1/1，首行 `from_status IS NULL`）。
- **风险与回退**：发号器（`branch.seq_value`）是**同事务读回**语义，并发下靠 `UPDATE ... SET seq_value=...` 行锁串行；若压测出现重号，回退方案是"`UNIQUE(order_no)` 兜底 + 重试 ≤3 次"（`07 §5.5` 第 4 条已备），不得改成 `MAX(id)+1`。

#### `T-P203` · 保修判定与报价确认（最小可用）

- **目标**：`WarrantyEngine` 纯函数 + `warranty-evaluations`（只算不写）+ `warranty-decisions`（人工裁决留痕）+ `POST /approvals`（`bizType` 1/2/3/4）+ **单版本报价最小闭环**（建草稿 → 发送 → `CONFIRM_QUOTE` 30→40）。
- **非目标**：不做报价版本化强化（新版本/`SUPERSEDED`/折扣阈值/`snapshot_hash` 复算）——归 `T-P209`。
- **前置**：`T-P202`、**`T-P106`（P1 遗留，硬前置）**。
- **修改范围**：`service/rule/WarrantyEngine.java`（纯函数，**7 规则码闭集 `W-01`~`W-07`**；正本由 `T-P106` 交付，本任务只做接线与落列）、`service/rule/WarrantyRuleCode.java`、`controller/WarrantyController.java`、`controller/ApprovalController.java`、`service/approval/ApprovalService.java`、`entity/QuoteVersion.java`、`entity/QuoteItem.java`、`service/quote/QuoteService.java`（最小）、`service/quote/AmountCalculator.java`（纯函数，`HALF_UP` 6 步）、`controller/QuoteController.java`、`dto/QuoteRequest.java`、`dto/WarrantyDecisionRequest.java`、`vo/WarrantyEvaluationVO.java`。
- **契约**：`POST /orders/{id}/warranty-evaluations`（零副作用、不需要幂等键）、`POST /orders/{id}/warranty-decisions`（`scope=warranty:decision`、权限 `order:waiver`、`expectedVersion` 必填）、`POST /api/approvals`（**无幂等键**，`requested_by≠approver`，重复通过 → `4107`）、`POST /orders/{id}/quotes`（`scope=quote:create`）、`.../quotes/{vid}/send`（`quote:send`）、`actions:CONFIRM_QUOTE`（**一条 UPDATE 写 `status=3`+`confirmed_by`+`confirmed_at`**，否则 `ck_qv_confirmed`（`V4:95`）→ `3819` → `500`）。
- **自动化测试**（保修 7 组按 `T-P215` 的定稿口径，**每组一个独立方法名**，矩阵见 `12 §8`）：`shouldReturnInWarrantyWhenPurchaseInfoComplete`、`shouldReturnInWarrantyOnExpiryDay`、`shouldReturnOutOfWarrantyOneDayAfterExpiry`、`shouldReturnPendingWhenPurchaseDateMissing`、`shouldReturnPendingWhenWarrantyMonthsMissing`、`shouldReturnPendingWhenPurchaseChannelMissing`、`shouldReturnWaivedWithApproval`；报价侧：`shouldWriteConfirmedByAndAtInSameUpdate`、`shouldRejectConfirmWhenZeroRowsAffected`（0 行 → `4105`）、`shouldRejectConfirmDraftQuote`、`shouldRejectRepairWithoutWarranty`（`4103`）、`shouldComputeAmountWithDiscountBeforeTax`、`shouldNotPersistAnyWarrantyField`（`evaluations` 零写入）、`shouldKeepOriginalWarrantyValue`（裁决不覆盖原值）。
- **完成定义**：`warranty-evaluations` 前后 `warranty_status` 逐列相等（零写入可证）；`CONFIRM_QUOTE` 后四元组 = `40/3/3/=vid`（`api-spec §6.3`）；折扣 >10% 或 >500 元无审批 → `4107`。
- **风险与回退**：`WarrantyEngine` 必须**脱离 Spring 可测**（`AGENTS §7.2.5`）；若 `T-P106` 未按期完成，不得把规则写进 `QuoteService`（会永久污染报价层），应把 `T-P203` 拆两批：先 `approvals + quote 最小`，后 `warranty`。

#### `T-P204` · 维修执行与配件消耗

- **目标**：`COMPLETE_REPAIR`（40→50）+ `POST /parts/consumptions`（`CONSUME`）。
- **非目标**：预留/退回/释放归 `T-P210`；维修记录独立表不存在（`07 §1.1`），不加表。
- **前置**：`T-P203`。
- **修改范围**：`service/repair/RepairService.java`、`service/part/PartConsumeService.java`（`PartStockService` 由 `T-P210` 拥有，本任务只 `@Autowired` 调 `consume()`）、`controller/PartConsumptionController.java`、`service/part/OutstandingReservationQuery.java`（**台账聚合**判"未结预留"）、`dto/PartConsumeRequest.java`。
- **契约**：`actions:COMPLETE_REPAIR`（`payload.repairNote`；前置 = **台账聚合为空**，`part_usage.reserved_qty` 是累计值**不得**当判据）、`POST /orders/{id}/parts/consumptions`（`scope=part:consume`，内层 `biz_key="{orderId}:{partId}:4:{requestId}"`）。
- **自动化测试**：`shouldCompleteRepair`、`shouldCompleteRepairWithoutQcRound`（40→50 **不要求** `qc_check` 行已存在）、`shouldConsumeDecrementsOnHandAndReserved`、`shouldRejectConsumeWithoutReservation`（`4103`）、`shouldRejectConsumeWithInsufficientOnHand`（`4201` 且 `part_stock_txn` **0 行**）、`shouldBeIdempotentByBizKeyOnConsume`。
- **完成定义**：`qty_on_hand`/`qty_reserved` 同减、`part_usage.consumed_qty` 累加、流水 `txn_type=4`；同 `requestId` 重发只 1 条流水（参数一致 `200` 回放 / 不一致 `422 BIZ_KEY_CONFLICT`）。
- **风险与回退**：并发超发靠**单条条件 UPDATE**（`WHERE qty_on_hand>=? AND qty_reserved>=?`，影响 0 行 → `4201`）+ `ck_pst_after_nonneg` 双保险；**不得**改成先 `SELECT` 再 `UPDATE`。

#### `T-P205` · 质检与退回

- **目标**：`POST /qc`（新开轮次，`result` 派生）+ `PASS_QC`（50→60）+ `QC_RETURN`（50→40，`event_type=2`）。
- **非目标**：不建 `qc_template` 表（`V9-2`）；质检项闭集用服务层常量 `CHECK_CODES`（6 项）。
- **前置**：`T-P204`。
- **修改范围**：`entity/QcCheck.java`、`entity/QcItem.java`、`service/qc/QcService.java`、`service/qc/QcResultDeriver.java`（纯函数）、`service/qc/CheckCodes.java`（常量）、`controller/QcController.java`、`dto/QcSubmitRequest.java`、`vo/QcRoundVO.java`。
- **契约**：`POST /orders/{id}/qc`（`scope=qc:submit`，**不要求也不递增 `expectedVersion`**）、`actions:PASS_QC`（`payload.qcCheckId`，**无轮次 → `4103`**）、`actions:QC_RETURN`（`payload.qcCheckId`+`reason`，≥1 项 `conclusion=2` 否则 `4103`）。
- **自动化测试**：`shouldSubmitQcRoundWithDerivedResult`、`shouldDerivePassedWhenAllConclusionPass`、`shouldDeriveOngoingWhenAnyPending`、`shouldDeriveFailedWhenAnyFail`、`shouldRejectMissingRequiredCheckCode`、`shouldRejectFailWithoutRemark`、`shouldRejectQcAtS40`、`shouldRejectPassQcWhenNoRound`、`shouldDistinguishQcReturnFromRollback`（同 50→40，`event_type` 2 vs 3）。
- **完成定义**：退回后**新一轮 `round_no+1`、旧轮次不覆盖**（`uk_qc_order_round` 保证）；`conclusion=3` 时 `result` 必须保持 0 且 `PASS_QC` → `4103`。
- **风险与回退**：`trg_qc_check_bu`（`V6:117`）会在"有 `conclusion=3` 却置 `result=1`"时 `SIGNAL 45000` → 必须被翻译成 `4103`（**不是** `500`）；`INSERT` 时一次写全 `result`+`inspector`+`checked_at`（`ck_qc_checked`），不许"先插 0 再 UPDATE"。

#### `T-P212` · 报告版本快照与重打（**前移到 `T-P206` 之前**）

- **目标**：`POST /reports`（生成 `DRAFT` 快照 + `content_hash`）、`.../issue`（`DRAFT→ISSUED`）、`GET /reports/{id}`、`GET /reports/{id}/content`（HTML 渲染，**只读 `snapshot_json`**）。
- **非目标**：不做 PDF（`07 §9 U4`）；不做报告列表新端点（契约 37 个里没有）。
- **前置**：`T-P205`。
- **修改范围**：`entity/ReportVersion.java`、`service/report/ReportService.java`、`service/report/ReportSnapshotBuilder.java`、`service/report/ContentHasher.java`（**复用** `common/JsonCanonicalizer`）、`service/report/ReportRenderer.java`（HTML）、`controller/ReportController.java`、`dto/ReportGenerateRequest.java`、`vo/ReportVO.java`。
- **契约**：`scope=report:generate`（`expectedVersion` 必填，改 `current_report_version_id`）、`scope=report:issue`（条件 UPDATE `WHERE status=1`，0 行 → `4102`）、`report_no` **版本级唯一**（`WG`+`yyyyMMdd`+6 位，共用 `branch` 计数器）、快照 7 条规范化口径（`09 §1.7`）。
- **自动化测试**：`shouldGenerateDraftWithThreeTraceColumns`、`shouldReuseExistingDraftInsteadOfCreatingSecond`、`shouldUseNffTemplateWithoutQuoteAndQc`、`shouldIssueDraftReportAndFreezeContent`、`shouldRejectIssueTwice`、`shouldRejectIssueWhenHashMismatch`、`shouldDetectTamperedSnapshot`、`shouldRenderHtmlWithInlineDisposition`、`shouldNotReadLiveTablesWhenRendering`（**渲染期只读 `report_version`**，用 Mapper 调用记录断言）。
- **完成定义**：签发后改订单数据 → 重取 `contentHash` 与正文**均不变**（`R-I4`）；`trg_report_version_bu` 在"非草稿改内容"时 `45000` → 翻译 `4102`。
- **风险与回退**：快照必须在事务内**一次性读取**（避免"读到一半数据变了"）；如 `content_hash` 复算口径出现分歧，**以 `09 §1.7` 为准**，不得为了让测试过而放宽规范化。

#### `T-P206` · 交付与质保追溯

- **目标**：`DELIVER`（60→70，**一条 UPDATE 写全**）+ 质保期算定 + 同事务生成报告草稿 + 质保追溯查询依据。
- **非目标**：不做售后事件（`T-P211`）；不做退款。
- **前置**：`T-P205`、**`T-P212`**（`DELIVER` 要调 `ReportService.createDraft()`，见 §1.2 第 3 条）。
- **修改范围**：`service/delivery/DeliveryService.java`、`service/delivery/WarrantyPeriodCalculator.java`（纯函数：`LocalDate` 加月）、`mapper/RepairOrderMapper.java`（Δ 加 `deliverOneShot(...)` 单条 UPDATE）、`controller/OrderActionController.java`（Δ 挂 `DELIVER` 的 payload 校验）、`vo/DeliverEffectVO.java`。
- **契约**：`actions:DELIVER`（payload `receiverName`/`receiverPhone`/`signatureAttachmentId`/`paidAmount`）；应收 `receivable` 由服务端算（`warranty_status IN (1,3)` → 0，否则最近 `status=3` 报价 `amount_gross` + `inspection_fee`），`paidAmount < receivable` → `4103` + `data.receivableAmount`。
- **自动化测试**：`shouldDeliverAndStampWarranty`、`shouldDeliverWaivedOrderWithZeroReceivable`、`shouldDeliverInSingleUpdateSatisfyingChecks`（否则 `3819`）、`shouldGenerateReportDraftOnDeliver`、`shouldRejectDeliverWithUnpaidAmount`、`shouldComputeWarrantyEndAtByMonths`（含月末/闰年边界）。
- **完成定义**：`status=70` 与 `delivered_at`/`receiver_name`/`receiver_phone`/`paid_amount`/`warranty_end_at` **同一语句**落库（`V3:79`/`:80`-`:84` 不报 3819）；`warranty_end_at` 可按 `idx_ro_warranty_end`（`V3:71`）索引查询。
- **风险与回退**：拆两步写必然 `ERROR 3819` —— 若某 ORM 特性导致"先更新 status 再更新字段"，回退为**手写 XML 单条 UPDATE**，不得用 MP 的 `updateById` 分两次。

#### `T-P207` · 可重复演示数据

- **目标**：一条命令重建演示数据，覆盖 **8 态各 ≥1 单**，可反复执行（幂等）。
- **非目标**：不含真实凭据（`AGENTS §12`）；不覆盖售后事件（可选，后置）。
- **前置**：`T-P206`。
- **修改范围**：`db/seed/R__seed_reference.sql`（Δ 追加演示段）、`db/seed/README`（若有）、`scripts/reset-demo.sh`（**新**，`flyway clean` 禁用，改为删业务行 + 重灌）。
- **契约**：不新增表/列；演示单号用固定前缀（如 `WX20260101****`）以便与真实数据区分。
- **自动化测试**：`shouldSeedEightStatesIdempotently`（连跑两次行数不变）、`shouldNotContainRealCredentials`。
- **完成定义**：`bash scripts/reset-demo.sh` 两次后 `SELECT status, COUNT(*) FROM repair_order GROUP BY status` 8 行齐备且计数一致。
- **风险与回退**：种子会与 `run-verify.sh` 的断言行数耦合（`T-P111` 已踩过种子行漂移，`T-P114` 待做）——演示数据必须**新增独立段落**，不得改动既有 5 行断言依赖的行。

#### `T-P209` · 报价版本化与授权阈值

- **目标**：`SENT` 被取代 → 新版本（旧版 `6 SUPERSEDED` + `void_reason=5`）；`CONFIRMED` 改价只能先 `B3` 置 `VOID` 再重报；折扣 >10% 或 >500 元须 `approval_record`；`snapshot_hash` 提交时校验。
- **非目标**：不建 `quote` 父表（`ADR-0039`）；不做免确认额度（`07 §9 U2` 关闭）。
- **前置**：`T-P203`。
- **修改范围**：`service/quote/QuoteVersionService.java`、`service/quote/QuoteSnapshotHasher.java`、`service/quote/QuoteApprovalPolicy.java`（纯函数）、`mapper/QuoteVersionMapper.java`（条件 UPDATE + `uk_qv_active` 冲突重试）、`dto/QuoteSendRequest.java`、`vo/QuoteVO.java`。
- **契约**：`POST /quotes`（已有草稿 → **原地覆盖同版本号**；已有 `SENT` → 先置旧版 `6` 再插新版，顺序反了必撞 `uk_qv_active`）、`send`、`reject`、`CONFIRM_QUOTE` 的 `snapshotHash` 校验。
- **自动化测试**：`shouldCreateNewVersionSupersedingSent`、`shouldOverwriteDraftInPlace`、`shouldRejectSupersedeConfirmedDirectly`（必须先 `B3`）、`shouldRequireApprovalForDiscountOverThreshold`（`4107`）、`shouldRejectConfirmWhenSnapshotHashMismatch`（`4105`）、`shouldRetryOnceOnUkQvActiveConflict`。
- **完成定义**：`Q-I1`（同单最多 1 个 `DRAFT`/`SENT`）在 DB 级成立（`uk_qv_active`，`V4`），并发两版必有一次 `1062` → 重试 1 次。
- **风险与回退**：`quote_version.status` 与 `repair_order.quote_status` 两处真相必须**同事务**同步（`ADR-0039` 已声明只能服务层保证）；上线前必须跑 `api-spec §6.3` 的 3 条巡检 SQL（`should_be_0`）。

#### `T-P210` · 配件台账（预留/消耗/退回/释放）

- **目标**：`PartStockService` 成为**唯一**库存写入口：`reservations`(RESERVE) / `returns`(RETURN) / `releases`(RELEASE) + 台账聚合查询；`part_stock_txn` 七值闭集只用 2/3/4/5。
- **非目标**：不做采购入库（P2 不做）、不做 `SCRAP`/`ADJUST`（需 `approval_id`，端点后置）。
- **前置**：`T-P204`。
- **修改范围**：`entity/Part.java`、`entity/PartStock.java`、`entity/PartStockTxn.java`、`entity/PartUsage.java`、`service/part/PartStockService.java`、`service/part/ReservationService.java`、`service/part/ReleaseService.java`、`service/part/PartLedgerQuery.java`、`controller/PartController.java`、`mapper/PartStockMapper.java`（条件 UPDATE）、`mapper/PartStockTxnMapper.java`（只 INSERT）。
- **契约**：`scope=part:reserve` / `part:return` / `part:release`；内层 `biz_key="{orderId}:{partId}:{txnType}:{requestId}"`（`V5:45` 唯一）；`RELEASE` 的 `reasonCode` 省略按 `4` 处理（`ck_pst_reason` 要求非空）；`GET /parts`、`GET /parts/{id}/stock`。
- **自动化测试**：`shouldReservePartsAndWriteTxnWithSnapshot`、`shouldRollbackWholeRequestWhenOneLineInsufficient`、`shouldRejectReserveAtS10`、`shouldReleaseReservationDecreasingReservedOnly`、`shouldRejectReleaseOverReserved`、`shouldComputeOutstandingFromTxnLedger`、`shouldReturnConsumedPartIncrementingOnHand`、`shouldRejectReturnOverConsumed`、`shouldBeIdempotentByBizKeyOnRelease`。
- **完成定义**：`qty_reserved <= qty_on_hand >= 0` 恒成立（`ck_pst_after_nonneg`）；`RELEASE` 不碰 `qty_on_hand`（防虚增）；`part_usage` **不计释放**（`V9-3` 已知缺口），未结预留一律用台账聚合算。
- **风险与回退**：`RELEASE` 若被写成 `RETURN` 会让 `qty_on_hand` 虚增 —— 单测必须断言"`RELEASE` 后 `qty_on_hand` 不变"。回退：`4` 条内部释放路径（B2/B3/E4/D-I4）由 `T-P213`/`T-P214` 副作用调用同一 `release()`，不重复实现。

#### `T-P211` · 售后事件 `after_sales_case`

- **目标**：`POST /after-sales-cases`（4 类型）+ `{id}/actions`（`START/WAIT/RESUME/CLOSE/REJECT`）+ 列表；`REWORK` 的 `CLOSE` 派生新单。
- **非目标**：不复活原单（`A-I1`）；不写原单流水（`event_type=5` P2 不产生，§2.4 ③）。
- **前置**：`T-P206`。
- **修改范围**：`entity/AfterSalesCase.java`、`service/aftersales/AfterSalesCaseService.java`、`service/aftersales/CaseStateMachine.java`（5 动作小状态机，纯函数）、`controller/AfterSalesCaseController.java`、`dto/CaseCreateRequest.java`、`dto/CaseActionRequest.java`。
- **契约**：`scope=case:create` / `case:action`；`type=REFUND` 另需 `finance:refund`；边表 `START 1→2`、`WAIT 2→3`、`RESUME 3→2`、`CLOSE 2|3→4`、`REJECT 1|2→5`；同单同类型活跃事件唯一 → `4402`。
- **自动化测试**：`shouldCreateRefundCaseWithAmount`、`shouldRejectRefundOverPaidAmount`（`4401`）、`shouldRejectSecondActiveCaseOfSameType`（`4402`）、`shouldRejectCaseOnUndeliveredOrder`、`shouldCloseRewokCaseCreatingNewOrder`、`shouldRejectActionOnClosedCase`、`shouldNotTouchOriginalOrder`（**售后全流程后原单 `updated_at` 不变**）。
- **完成定义**：原单在售后全流程中**零写入**（用 `updated_at` + 行级 diff 断言）；`REWORK` 新单写入 `related_order_id`+`source_case_id` 并回填 `new_order_id`。
- **风险与回退**：`approval_record` 无唯一键（`V9-1`），"同一对象只允许一条通过"仅服务层保证——必须在文档与本任务验收里**如实写"DB 不拦"**，不得宣称已约束。

#### `T-P213` · 诊断修订与自动退回

- **目标**：`material_change` 纯函数（4 字段比对 + `parts_plan_json` 规范化）、实质性变更**同事务作废报价**（`D-I4`）、`REQUEST_MORE_DIAGNOSIS`（30→20，`event_type=2`）、修订链 `supersedes_id`。
- **非目标**：不自动改订单状态（`07 §4.1` 写死"实质性变更不自动改状态"）。
- **前置**：`T-P202`、`T-P203`。
- **修改范围**：`service/diagnosis/MaterialChangeDetector.java`（纯函数）、`service/diagnosis/DiagnosisRevisionService.java`、`service/diagnosis/QuoteInvalidator.java`（置 `VOID` + `void_reason=2` + 指针 NULL + 有预留则 `RELEASE`）、`dto/DiagnosisRequest.java`（Δ 加 `changeSummary`）。
- **契约**：`POST /orders/{id}/diagnoses`（`D-I5`：实质变更只允许 S20/S30；S40 仅非实质更正；S50+ → `4101`）、`actions:REQUEST_MORE_DIAGNOSIS`。
- **自动化测试**：`shouldMarkMaterialChangeOnResultChange`、`shouldNotMarkMaterialChangeOnSymptomOnlyChange`、`shouldNotMarkMaterialChangeWhenPlanOrderChanges`（规范化防误判）、`shouldVoidSentQuoteOnMaterialChange`、`shouldSetQuoteStatusToOneAndNullPointer`、`shouldRejectMaterialChangeAtS40`、`shouldKeepDraftOnRequestMoreDiagnosis`。
- **完成定义**：改 `result` → `material_change=1` 且 `quote_version.status=5/void_reason=2`、`quote_status=1`、指针 NULL，**全在同事务**；只改 `symptom` → `material_change=0` 且报价不动。
- **风险与回退**：`diagnosis_revision` **无 UPDATE 触发器**（`V4` 只建了 `quote_version`/`quote_item` 三个），"诊断不可变"仅靠不暴露 `PUT`/`PATCH`——必须在实现里**不注册任何写历史的端点**，并在文档里如实标注该边界弱于报价/报告。

#### `T-P215` · P2 全链路验收门禁（**最后一个任务，只做验收不改架构**）

- **目标**：把 P2 的可演示性变成**可复现命令**：端到端 1 条 + 并发 4 组 + 终态 3 组 + 报告快照 3 组 + 保修 7 组 + 质检历史 2 组。
- **非目标**：不新增功能；不动 `db/**` 结构（只可能加测试夹具）。
- **前置**：`T-P201`~`T-P214`（除 `T-P208`）。
- **修改范围**：`backend/src/test/java/com/wxxm/it/P2EndToEndIT.java`、`.../it/P2ConcurrencyIT.java`、`.../it/P2TerminalIT.java`、`.../it/ReportSnapshotIT.java`、`.../unit/WarrantyEngineMatrixTest.java`、`docs/test/2026-MM-DD-t-p215-p2-gate.md`、`scripts/p2-demo.sh`。
- **契约**：不新增端点；全部断言按 `docs/api/api-acceptance-matrix.md` 的既有 ID + 本轮新增 `M-ACT-22..28`。
- **自动化测试**（分 6 组，必须各自计数）：① E2E：建单→诊断→保修→报价→确认→维修→质检→交付→报告签发（1 条）；② 并发：库存超卖 / 同版本双回退 / 同报价双确认 / 同键并发（4 条）；③ 终态：`S70`/`S80` 各 1 条动作 → `400`+`4102`，改已签发报告内容 → `4102`（3 条）；④ 报告：签发后改数据不变 / 重打取快照 / hash 篡改检出（3 条）；⑤ 保修 **7 组**（见下）；⑥ 质检：退回后 `round_no+1` 保留旧轮次 / `conclusion=3` 阻断 `PASS_QC`（2 条）。
- **保修 7 组（主理人 2026-10-28 裁决，本节为唯一权威；测试矩阵见 `12 §8`）**：只用 DDL 真实存在的输入（`device.purchase_date` `V2:53`、`device.warranty_months` `V2:55`、`device.purchase_channel` `V2:54` + `approval_record(biz_type=4, decision=1)`），七组预期输出互不重复。

| # | 输入组合 | 预期 `warranty_status` | 规则码 | 语义 |
|---:|---|---|---|---|
| 1 | `purchase_date` 与 `warranty_months` 均非空，`end_date > today` | `1 IN_WARRANTY` | `W-01` | 在保 |
| 2 | 同上但 `end_date == today` | `1 IN_WARRANTY` | `W-02` | **到期当日边界含当日** |
| 3 | 同上但 `end_date == today - 1d` | `2 OUT_OF_WARRANTY` | `W-03` | 超保（**不是**"待判定"） |
| 4 | `purchase_date` 为 `NULL` | `0 PENDING` | `W-04` | 未录入凭证 → 待判定，阻断进 S40，需人工裁决 |
| 5 | `warranty_months` 为 `NULL` | `0 PENDING` | `W-05` | 政策缺失 → 待判定 |
| 6 | `purchase_channel` 为 `NULL` | `0 PENDING` | `W-06` | 渠道未核验 → 待判定 |
| 7 | 满足 #3 的超保条件，且已有 `approval_record(biz_type=4, decision=1)`、操作者持 `order:waiver` | `3 WAIVED` | `W-07` | 正式授权例外；**不得**自行发明免保条件 |

  **硬要求（实现契约，写进 `T-P106`/`T-P203` 的完成定义）**：① `end_date = purchase_date.plusMonths(warranty_months)`（**日历月**语义，`LocalDate.plusMonths`），比较用 `isAfter`/`isEqual`，**禁止** `ChronoUnit.DAYS` 近似（月末/闰年会漂）；② 三态严格区分——"未录入（阻断）"= #4/#5/#6，"待判定（不阻断但需裁决）"= 由人工走 `warranty-decisions`，"不合格（结论）"= #3；③ #7 必须先过 #3 的超保判定再查审批，**不得**跳过规则直接给 `WAIVED`；④ 7 组各自独立单测名（见 `T-P203` 与 `12 §8`）。
- **完成定义**：`mvn -o test` 与 `mvn -o -Pit test` 双绿且**如实记录数字**；`docs/test/` 报告逐条列命令+输出+三种状态（`✅通过/❌失败/⏸未执行`）；`scripts/p2-demo.sh` 一条命令从空库到 `S70`。
- **风险与回退**：`-Pit` 依赖本地 `wxxm_test`（`ADR-0050`），无库时**必须打印跳过原因并标 `⏸`**，禁止写成"通过"；若时间不足，允许分批交付，但**不得**降低"非法边 ≥10 条被拒"（`03-roadmap.md:17` A 档验收）这条底线。

### 4.3 依赖 DAG（有向无环，文本）

**依赖表（唯一权威，`前置` 列只写 P2/P1 任务号）**

| 任务 | 前置 | 说明 |
|---|---|---|
| `T-P214` | —（`T-P103`/`T-P104`/`T-P111`/`T-P112` 均已完成） | **唯一根**，最先开工 |
| `T-P201` | `T-P214`、`T-P102` | 主数据读取，不碰状态迁移 |
| `T-P202` | `T-P214`、`T-P201` | 第一条真正跑通的状态机链路 |
| `T-P106` | —（P1 遗留） | **`T-P203` 硬前置**，与本轮 P2 排期同期开工 |
| `T-P203` | `T-P202`、`T-P106` | 保修判定 + 报价最小可用 + `CONFIRM_QUOTE` |
| `T-P213` | `T-P202`、`T-P203` | 诊断修订要能作废报价 |
| `T-P209` | `T-P203` | 版本化强化 |
| `T-P204` | `T-P203` | 维修执行需已确认报价 |
| `T-P210` | `T-P204` | 台账依赖消耗路径先存在 |
| `T-P205` | `T-P204` | 质检在维修完成之后 |
| `T-P212` | `T-P205` | 报告快照要读质检结论 |
| `T-P206` | `T-P205`、**`T-P212`** | `DELIVER` 同事务生成 `DRAFT` 报告（§1.2 第 3 条） |
| `T-P211` | `T-P206` | 售后事件只在 `S70`/`S80` 上开 |
| `T-P207` | `T-P206` | 8 态演示数据需全链路可走 |
| `T-P215` | 上述全部（不含 `T-P208`） | 验收门禁 |
| `T-P208` | `T-P206` + P3 设计系统 | **⏸ 移出 P2，转 P3** |

```
主干：  T-P214 → T-P201 → T-P202 → T-P203 → T-P204 → T-P205 → T-P212 → T-P206 → T-P215
旁支（括号内 = 前置）：
        T-P106(—)              → T-P203
        T-P213(T-P202, T-P203)
        T-P209(T-P203)
        T-P210(T-P204)
        T-P211(T-P206)
        T-P207(T-P206)
        T-P107(P1 遗留，可与全流程并行)
        T-P215(上述全部，不含 T-P208)
        T-P208(→ 移出 P2，转 P3)
```

- `*` **`T-P106` 是 P1 遗留且仍未开工**（`TODO.md` 状态 `⬜待办`）。它不在 P2 编号里，但 `T-P203` 的验收（"判定结果可解释、闭集矩阵、纯函数单测"）**无法绕过它**。因此"第一段小闭环"实际是 **5 个任务**：`T-P214 → T-P201 → T-P202 → T-P106 → T-P203`。这一点必须让主理人知道：**P2 的排期里含一个 P1 欠账**。
- **与 `TODO.md` 原依赖的两处差异（显式登记，非"偷偷改"）**：① `T-P206` **新增**前置 `T-P212`（`DELIVER` 要生成报告草稿，理由见 §1.2 第 3 条）；② `T-P207` 原写依赖 `T-P102`，本轮改为依赖 **`T-P206`**（"8 态各至少 1 单"的演示数据不可能在只有 DDL 时造出来，`T-P102` 只能保证表存在）。两者都只**增加**依赖，不放宽任何验收。
- `T-P212` 前移到 `T-P206` 之前（理由见 §1.2 第 3 条）。
- 无环校验：按上表拓扑排序即 `T-P214, T-P201, T-P202, T-P106, T-P203 → {T-P209, T-P213, T-P204} → T-P210, T-P205 → T-P212 → T-P206 → {T-P211, T-P207} → T-P215`，所有边单向，无回边（`T-P206→T-P212` 不存在）。

**关键路径**：`T-P214 → T-P201 → T-P202 → T-P106 → T-P203 → T-P204 → T-P205 → T-P212 → T-P206 → T-P215`（10 个任务）。`T-P209/T-P210/T-P211/T-P213/T-P207` 均不在关键路径上，可与相邻任务并行。

### 4.4 与 P1 遗留任务的耦合（必须显式登记，不得假装不存在）

| P1 任务 | 状态 | 对 P2 的影响 | 处置建议 |
|---|---|---|---|
| `T-P106` 保修规则引擎 | ⬜待办 | `T-P203` 硬前置；规则码定为 **`W-01`~`W-07`**（§4.2 `T-P215` 表） | **P2 开工顺序里必须排进去**（见 §4.3） |
| `T-P107` RBAC + 数据范围 | ⬜待办 | 所有端点的 403 判定与 `branch_id` 过滤 | 与 `T-P214` 并行做；`ADR-0053` 已把它的语义裁决做掉一半 |
| `T-P108` 链路集成测试基线 | ⬜待办 | `T-P215` 的骨架 | 与 `T-P201` 合并开工（先建 `-Pit` 基类） |
| `T-P105` 前端骨架 | ⬜待办 | 所有前端交付物（`views/**`）无法开工 | **P2 门禁只认后端 HTTP + DB**；前端页面顺延到 `T-P105` 之后，本轮不做"前端假绿" |
| `T-P115` 独立 QA | ⬜待办 | 契约冻结哈希需被 QA 复核 | 契约改完后**重冻结**再交 QA |

---

## 5. P2 实现架构

### 5.1 包结构与关键类清单（`com.wxxm`，与 `AGENTS §4` 一致）

```
com.wxxm
├── common/
│   ├── R / ApiCode / JsonCanonicalizer                      （Δ 已有，ApiCode 只改注释）
│   ├── exception/{ApiException, BusinessException(200), BadRequestException(400),
│   │             ConflictException(409), KeyReusedException(422),
│   │             IllegalTransitionException(400·4101), TerminalStateException(400·4102)}   ← 新 2 个
│   └── handler/GlobalExceptionHandler                        （Δ 加 2 个 handler，唯一 400 出口）
├── domain/order/                                             ← 新（纯 Java，无 Spring）
│   ├── OrderStatus（8 态 + @EnumValue）
│   ├── OrderAction（13 码 + eventType + permissionCode）
│   ├── EdgeSet / Transition / SideEffect
│   └── OrderStateMachine（EnumMap×2；resolve/allowedActions/isTerminal）
├── service/
│   ├── order/{OrderService, OrderActionService, OrderActionGuard, OrderNoGenerator, OrderTimelineService}
│   ├── diagnosis/{DiagnosisService, DiagnosisRevisionService, MaterialChangeDetector, QuoteInvalidator}
│   ├── rule/{WarrantyEngine, WarrantyRuleCode}               ← T-P106
│   ├── quote/{QuoteService, QuoteVersionService, QuoteSnapshotHasher, AmountCalculator, QuoteApprovalPolicy}
│   ├── part/{PartStockService, ReservationService, ReleaseService, PartConsumeService, PartLedgerQuery}
│   ├── qc/{QcService, QcResultDeriver, CheckCodes}
│   ├── report/{ReportService, ReportSnapshotBuilder, ContentHasher, ReportRenderer}
│   ├── delivery/{DeliveryService, WarrantyPeriodCalculator}
│   ├── aftersales/{AfterSalesCaseService, CaseStateMachine}
│   ├── approval/ApprovalService
│   ├── master/{CustomerService, DeviceService}
│   └── IdempotencyService                                     （Δ 已有纯逻辑，加 Guard 接线）
├── controller/{OrderController, OrderActionController, DiagnosisController, WarrantyController,
│               QuoteController, PartController, QcController, ReportController,
│               AfterSalesCaseController, ApprovalController, MasterDataController, AuthController}
├── mapper/{RepairOrderMapper, OrderStatusLogMapper(只 INSERT), DiagnosisRevisionMapper, QuoteVersionMapper,
│           QuoteItemMapper, QcCheckMapper, QcItemMapper, ReportVersionMapper, PartStockMapper,
│           PartStockTxnMapper(只 INSERT), PartUsageMapper, CustomerMapper, DeviceMapper, RbacMapper}
├── entity/  dto/  vo/                                        （按表与端点 1:1，VO 必脱敏）
└── security/（已有：JwtService / PermissionService / SecurityConfig）
```

**分层纪律（`AGENTS §6.1`）**：Controller 只做「参数校验 + 调 service + 返回 `R`」；`OrderStateMachine` 与各 `*Detector/*Calculator/*Deriver` 是**纯函数**、可脱离 Spring 单测（`AGENTS §7.2.5`）；Mapper 不写字符串拼接 SQL。

### 5.2 事务边界（写死）

| 场景 | 边界 | 不用什么 |
|---|---|---|
| `POST /orders/{id}/actions` | **单本地事务**：幂等 `PROCESSING` 插入 → 条件 `UPDATE repair_order`（`status`+`version+1`+副作用列）→ `INSERT order_status_log`（1 行）→ 副作用（报价作废 / `RELEASE` / 报告作废）→ 幂等 `SUCCEEDED` 收口 | 不用分布式锁、不用 MQ |
| 库存变更 | `part_stock` **条件 UPDATE** 与 `part_stock_txn` INSERT **同事务**（`P-I1`），且与触发它的 `action` 同事务（`07 §1.2` 跨聚合一致性） | 不用 `SELECT FOR UPDATE` |
| `DELIVER` | 一条 `UPDATE` 写 `status`+`delivered_at`+`receiver_*`+`paid_amount`+`warranty_end_at`（否则 `V3:79`/`:80` 报 `3819`）+ 同事务 `INSERT report_version(DRAFT)` | 不用两次 `update` |
| 报告生成 | 快照读取 + `content_hash` 计算 + `INSERT` 全在**同一事务**（`07 §8` 风险 5） | 不做"先算后补" |
| 售后事件 | 与主单**不同事务**（`07 §1.2`：主单已终态，不得被阻塞）；`REWORK` 新单 INSERT 与 `new_order_id` 回填同事务 | 不写原单任何列 |
| 幂等记录 | 与业务写入**同一事务**（`ADR-0040`/`api-spec §6.2`） | 不用独立事务/独立连接 |

### 5.3 幂等接线点（`IdempotencyService` 目前未接任何端点 —— `STATUS.md:89` R23）

**接线形态**：`OrderActionGuard`（**不是 Servlet Filter**）。理由：`scope` 由**路由固定**（`api-spec §5.2` 16 个），且需要已认证主体与业务事务同连接；Filter 层拿不到、也无法共用事务。

```
① 取 Idempotency-Key（缺失 → 400）；校验 8~64 且 [A-Za-z0-9_-]
② scope = 路由常量表[method+path]（未登记 → 500，说明代码缺登记，不是客户端错）
③ requestHash = IdempotencyService.requestHash(method, path, rawBody)
④ SELECT * FROM idempotency_record WHERE scope=? AND idem_key=?  （同事务）
   ├ 无行 → INSERT (status=1 PROCESSING, expires_at=+24h)
   │          ├ 成功 → Decision.NEW，继续业务
   │          └ 1062 → 回读该行 → 走 ⑤
   └ 有行 → ⑤
⑤ expires_at < NOW(3) → DELETE 旧行后重新 INSERT（视为全新请求，api-spec §5.4 第 4 行）
   否则 decide(existingHash, existingStatus, currentHash)：
     REPLAY      → 直接返回首次 response_code/response_body（不执行业务）
     IN_PROGRESS → IdempotencyInProgressException（409 + 4202 + Retry-After: 1）
     KEY_REUSED  → KeyReusedException（422 + 4202）
⑥ 业务成功后，同事务 UPDATE status=2, response_code=0, response_body=<首次 data 的 JSON>,
   resource_type='repair_order', resource_id=orderId
⑦ 业务抛异常（含 400/4101/4102/4103…）→ 事务回滚 ⇒ **幂等行一并消失**（同事务的必然结果），
   客户端可用同键安全重试（ADR-0040「只落成功」由此自然成立）
```

**必须如实记录的并发语义**：同键**同时**到达时，第二个请求会在 `uk_idem_scope_key`（`V8:42`）上**阻塞等待**，首个事务提交后它读到 `status=2` → 走 `REPLAY`。因此契约 §5.4 的 `IDEMPOTENCY_IN_PROGRESS`（409）在**常规并发下不会出现**，它只在"残留已提交的 `PROCESSING` 行（进程崩溃未收口）"时触发。两类情形**测试构造方式不同**：并发用多线程；`IN_PROGRESS` 用**预置 `PROCESSING` 行**。两者都不矛盾，但文档不得写成"并发必得 409"。

### 5.4 读取路径：实时聚合 vs 快照（一条规则，防历史漂移）

| 读取方 | 数据来源 | 说明 |
|---|---|---|
| `GET /orders/{id}` 详情 | **实时聚合**（join `repair_order`/`customer`/`device`/`diagnosis_revision`/`quote_*`/`qc_*`/`report_version`/`attachment`） | 展示"当前值"，允许随业务变化 |
| `receivableAmount`（应收） | **实时派生，不落列** | 公式见 `endpoints-order.md:73`/`:288`；`warranty_status IN (1,3)` → 0 |
| `report_version.snapshot_json` 生成输入 | **实时聚合，但只在事务内一次性读取** | 生成后与业务数据**脱钩** |
| `GET /reports/{id}/content`（报告正文/重打） | **只读 `report_version.snapshot_json`**，**禁止 join 任何业务表** | `R-I4`：已签发报告不随数据变 |
| `GET /orders/{id}/timeline` | 只读 `order_status_log`（**唯一**状态事实） | 排序例外 `operated_at ASC, id ASC` |

**可测断言**：`T-P212` 的 `shouldNotReadLiveTablesWhenRendering` —— 渲染路径的 Mapper 调用集合**只含** `ReportVersionMapper`。

### 5.5 400 语义的实现落点（防"某个 Controller 私自 return 400"）

```
Controller ──（参数/JSR-303/禁止字段）──→ MethodArgumentNotValidException ─┐
                                                                          ├→ GlobalExceptionHandler → 400
Service ──→ OrderStateMachine.resolve(action,status)                      │
              ├ 无匹配边 → throw IllegalTransitionException(4101, data)   ─┤  （code=4101）
              ├ 终态     → throw TerminalStateException(4102, data)       ─┘  （code=4102）
              └ 需要读业务数据的前置 → throw BusinessException(4103/4104/4105/4107/4108/4201) → 200 + code
```
**三条禁令**（写进 `T-P214` 完成定义）：
1. `controller/**` 内**禁止**出现 `ResponseEntity.badRequest()` / `HttpStatus.BAD_REQUEST`（`grep` 必须 0 命中）；
2. 禁止在 `GlobalExceptionHandler` 里把 `BusinessException` 整体改成 400（那会把 `4103/4104/4105/4107/4201` 全部变成 400，违反 `ADR-0052` 的边界）；
3. 禁止保留 `BusinessException.illegalTransition(...)`（`BusinessException.java:32`，它是 200 版非法迁移的后门）。

**后门必须删除（不是"保留不用"）—— 替代落点（`T-P214` 逐字执行）**

| 项 | 内容 |
|---|---|
| **删除** | `com.wxxm.common.exception.BusinessException.illegalTransition(String)` 这个静态工厂（`BusinessException.java:32`-`:34`）。理由：它把"非法迁移"包装成 `BusinessException` → 被 `GlobalExceptionHandler.handleBusiness` 翻成 HTTP 200，任何人 `import static` 一下就绕过了 `ADR-0052`。**注释"不要用"不构成约束，必须物理删除**（否则 `grep illegalTransition` 永远不为 0，完成定义无法机器验证） |
| **替代类 1** | `com.wxxm.common.exception.IllegalTransitionException extends ApiException`（**新**）：`code = ApiCode.ILLEGAL_TRANSITION(4101)`，构造携带 `data`（`currentStatus`/`currentStatusLabel`/`action`/`allowedActions[]`/`terminal=false`） |
| **替代类 2** | `com.wxxm.common.exception.TerminalStateException extends ApiException`（**新**）：`code = ApiCode.TERMINAL_STATE(4102)`，`data` 同上但 `allowedActions=[]`、`terminal=true` |
| **谁抛** | **只有** `com.wxxm.service.order.OrderActionService`（`grep` 命中数必须 = 1 个文件） |
| **谁翻译** | **只有** `com.wxxm.common.handler.GlobalExceptionHandler`：新增两个 `@ExceptionHandler`，均 `return ResponseEntity.badRequest().body(R.error(ex.getCode(), ex.getMessage(), ex.getData()))`。这是全仓**唯一**把 41xx 映射成 400 的地方 |
| **验证命令** | `grep -rn "illegalTransition" backend/src/main/java` → 0；`grep -rn "badRequest()" backend/src/main/java/com/wxxm/controller` → 0；`grep -rln "IllegalTransitionException\|TerminalStateException" backend/src/main/java/com/wxxm/service` → 仅 `OrderActionService.java` |

---

## 6. P2 明确不做（写死，防范围蔓延）

多网点调度与跨仓调拨 · 配件采购入库 · 财务对账/发票 · RAG 知识库（P4） · 双模型路由（P5） · Three.js 3D（P6） · 微信小程序（P7） · **运营看板（`T-P208` 移 P3）** · PDF 报告输出（`U4`） · 免确认额度（`U2` 关闭） · 客户侧自助改报价 · 通知/短信/邮件 · 幂等键 24h 窗口重置的运维界面 · `SCRAP`/`ADJUST` 库存端点（需 `approval_id`，后置）。

---

## 7. 风险与回归

| # | 风险 | 触发 | 控制 | 验证 |
|---:|---|---|---|---|
| 1 | 400 外溢（把业务前置也改成 400） | 图省事在 service 里一律抛 `BadRequestException` | `ADR-0052` 的"是否需要读业务数据"判据 + `T-P214` 三条禁令 | 单测：`shouldKeepPreconditionAsHttp200`（用 `4103` 场景断言 HTTP 200） |
| 2 | 契约与实现不一致（契约写 200、代码返 400） | 先改代码后改契约 | 落地顺序：`ADR-0052` → 契约 diff → 重冻结 → 代码 | `T-P215` 的 `M-ACT-22..28` 逐条断言 HTTP 码 |
| 3 | `event_type` 写错（把 `QC_RETURN` 记成 3） | 按 `(from,to)` 猜语义 | `EnumMap<OrderAction,Integer>` 单键查表，禁止 `if (from==50)` 分支 | `shouldDistinguishQcReturnFromRollback` |
| 4 | `DELIVER` 分两步写 → `3819` → 500 | 用 MP `updateById` 分两次 | 手写单条 UPDATE，代码注释写明 `ck_ro_delivered` | `shouldDeliverInSingleUpdateSatisfyingChecks` |
| 5 | 幂等记录与业务不同事务 → 失败也占位 | Guard 用独立事务 | 同连接同事务（§5.3 ⑦） | `shouldReleaseIdempotencyRowOnBusinessFailure` |
| 6 | 一机多档 / 重复客户 | 并发建单 | `uk_device_sn`+`uk_customer_phone`+`active_flag`（`ADR-0038`），`1062` 后事务内重查一次 | `shouldReuseDeviceBySn`、并发用例 |
| 7 | 报告随数据变 | 渲染时 join 业务表 | 只读 `snapshot_json`（§5.4） | `shouldNotReadLiveTablesWhenRendering` |
| 8 | 前端假绿（拿前端页面当 P2 完成） | `T-P105` 未开工 | P2 门禁只认后端 HTTP + DB | `T-P215` 报告显式声明"无前端交付" |
| 9 | 种子漂移破坏 `run-verify.sh` | `T-P207` 改既有种子行 | 演示段独立追加，不改既有 5 行断言依赖 | 连跑两次 `run-verify.sh` PASS 数不变 |

---

## 8. 裁决记录（原「待确认」，Q1~Q3 已由主理人 2026-10-28 裁决）

| # | 事项 | 裁决 | 落点 |
|---:|---|---|---|
| Q1 | `NFF_CLOSE` 的 `reason` 由服务端合成还是客户端必填 | **服务端合成**，格式写死为 `"NFF_CLOSE: " + 诊断 fault_type + (" / 审批:" + approval.comment 若非空)`，字符截断至 500；客户端传 `reason` → **400 + `code=400`** | §2.4 注③（实现契约） |
| Q2 | 保修"7 组"的确切清单 | **采纳主理人版 7 组**（`W-01`~`W-07`，输入只用 DDL 真实存在的三列 + `approval_record(biz_type=4)`）；`end_date` 用 `LocalDate.plusMonths` 日历月语义，比较用 `isAfter/isEqual`，禁止 `ChronoUnit.DAYS` | §4.2 `T-P215`（唯一权威表）+ `12 §8`（测试矩阵） |
| Q3 | `P2` 是否包含前端页面 | **不含**。P2 门禁只认 HTTP + DB + 自动化测试；`T-P105` 保持 `⬜待办`、移出本轮 | §4.4、§6 |
| Q4 | `sys_role.status=0` 后 claims 内 `perms` 的最长生效延迟（≤30 分钟，`ADR-0048`）是否接受 | **仍待用户确认**（唯一未决项） | `ADR-0048`、`ADR-0053` |
| Q5 | `docs/api/**` 正文修改（`v2.2` + 重算 `sha1` + 同步 `README`）的放行时点 | **暂缓，等主理人放行**（`T-P115` 独立 QA 正在核对 `docs/api/**` 的冻结清单 `sha256=828302fa…`，此刻改会让"审计对象身份"与"审计时仓库状态"不一致）；diff 已就绪 | `12 §5`/`§9` |
