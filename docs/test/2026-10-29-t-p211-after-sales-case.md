# T-P211 售后事件 · 实现与验收报告

> 执行日期：2026-10-29 · 执行者：主理人 Agent（单写入者）· 分支 `feat/p1-exit-p2-core`
> 依据：`docs/design/11-p2-core-loop-arch.md §4.2 T-P211`（任务定义）、`docs/api/endpoints-qc-report.md §6~§8`（契约）、`09-db-schema.md §4.9`（状态机）、`ADR-0021`/`ADR-0031`/`ADR-0052`。
> 结论：**实现完成、测试通过**；`T-P211` 从 `⬜待办` → `✅完成`。**P2 仍未冻结**（`T-P215` 未执行）。

---

## 1. 范围与不做的事

| 项 | 结论 |
|---|---|
| 端点 | 新增 3 个契约端点（创建/流转/列表）+ 1 个非契约只读端点（按原单查，详情页用） |
| 状态机 | 新设 5 动作 / 7 条边的小状态机（**独立于工单 8 态**，不复用 `OrderStateMachine`） |
| 数据库 | **零 DDL**：`after_sales_case` / `trg_after_sales_case_bu` / `uk_asc_active` 在 `V7` 已就绪；`db/**` 本轮未改动 |
| 原单 | **零写入**（`A-I1`）：无 `UPDATE repair_order`，无原单流水（`event_type=5` 不由任何端点产生） |
| 不做的 | 附件上传端点（`POST /attachments`，归 `T-P302` 前置）；售后事件的审批入口（复用既有 `POST /approvals`） |

## 2. 代码清单

| 层 | 文件 | 说明 |
|---|---|---|
| domain | `domain/aftersales/CaseStatus.java` | 5 态 + `@EnumValue` + `isTerminal`/`isActive`（`isActive` 与 DDL 生成列同一集合） |
| domain | `domain/aftersales/CaseAction.java` | 5 动作；`CLOSE` 必 `closeNote`、`REJECT` 必 `reason` |
| domain | `domain/aftersales/CaseStateMachine.java` | `Map<CaseAction, Map<CaseStatus, CaseStatus>>`；`EDGE_COUNT=7`；纯函数、无 Spring |
| entity | `entity/AfterSalesCase.java` | 只映射事件自身列（**不含任何 `repair_order` 字段**，从形状上排除误改原单） |
| mapper | `mapper/AfterSalesCaseMapper.java` | 唯一写入口 `applyAction`（`WHERE id=? AND status=?`）；`page/countPage` 按原单网点过滤 |
| mapper | `mapper/AttachmentMapper.java` | 新增 `bindCaseAttachments`（`biz_type=4 AND biz_id=0 AND uploaded_by=本人`） |
| service | `service/aftersales/AfterSalesCaseService.java` | 创建/流转/列表；退款金额与审批前置；REWORK 派生新单 |
| controller | `controller/AfterSalesCaseController.java` | `after_sales:create/handle/read`；请求体以原始串接收（幂等哈希基于原文） |
| 既有接线 | `OrderActionGuard` | 新增 `SCOPE_CASE_CREATE` / `SCOPE_CASE_ACTION` |
| 既有接线 | `OrderStatusLogWriter` | 新增 `writeCaseReworkCreated`（`action='CASE_REWORK_CREATE'`） |

## 3. 测试结果（真实命令与数字）

| 门禁 | 命令 | 结果 | 退出码 |
|---|---|---|---|
| 后端单测（全量） | `cd backend && mvn -o -B clean test` | ✅ **130/130**（基线 106 + 状态机 24） | 0 |
| 后端集成（全量） | `cd backend && mvn -o -B -Pit test` | ✅ **193/193**（基线 156 + 售后 34 + 并发 3） | 0 |
| 售后定向 | `-Dtest=AfterSalesCaseIT` | ✅ 34/34 | 0 |
| 售后并发定向 | `-Dtest=AfterSalesCaseConcurrencyIT` | ✅ 3/3 | 0 |
| 状态机定向 | `-Dtest=CaseStateMachineTest` | ✅ 24/24 | 0 |

> 说明：跑 `-Pit` 前按 `R36` 互斥规则执行了 `reset-demo.sh --clean`，`wxxm_test` 回到种子基线（`orders=0`）。
> 该脚本在**数据清理完成后**、退出前删除临时文件时被本机 safe-delete 包装拦截
> （`[safe-delete][SAFE_DELETE_INVALID_PATH] embedded drive prefix is not allowed`），
> 数据结果已验证正确（`orders/customers/stock_txn/cases` 均为 0）。属**环境侧限制**，未绕过、未改脚本。

### 3.1 用例覆盖对照（任务定义 §自动化测试）

| 任务定义要求的用例 | 本报告用例 | 结果 |
|---|---|---|
| `shouldCreateRefundCaseWithAmount` | `shouldCreateRefundCaseWithAmount` | ✅ |
| `shouldRejectRefundOverPaidAmount`（`4401`） | 同名 + `shouldRejectZeroRefundAmount` | ✅ |
| `shouldRejectSecondActiveCaseOfSameType`（`4402`） | 同名 + `shouldAllowNewCaseAfterPreviousClosed`（反证活跃唯一不是永久唯一） | ✅ |
| `shouldRejectCaseOnUndeliveredOrder` | 同名（`S40` → `4103`） | ✅ |
| `shouldCloseRewokCaseCreatingNewOrder` | 同名（新单 `S10` + `related_order_id` + `source_case_id` + `CASE_REWORK_CREATE` 流水） | ✅ |
| `shouldRejectActionOnClosedCase` | 同名（`4402` + `terminal=true` + `allowedActions=[]`） | ✅ |
| `shouldNotTouchOriginalOrder` | 同名（`status`/`version`/`updated_at`/流水条数逐列不变，`event_type=5` 为 0） | ✅ |
| （契约 §6 ⑬ 追加）`shouldRejectRefundWithoutAmount` | 同名（`400`） | ✅ |
| （契约 §6 ⑬ 追加）`shouldRejectNonRefundCaseWithAmount` | 同名（`400`） | ✅ |
| （契约 §7 ⑬ 追加）`shouldStartCase` / `shouldWaitAndResumeCase` | `shouldStartWaitResumeCase` | ✅ |
| （契约 §7 ⑬ 追加）`shouldRejectRefundCloseWithoutApproval` | 同名（`4107`）+ 驳回审批反例（`4107`） | ✅ |
| （契约 §7 ⑬ 追加）`shouldRejectRejectWithoutReason` | 同名（`400`） | ✅ |
| （契约 §8 ⑬ 追加）`shouldListActiveCasesByOrder` / `shouldFilterCasesByTypeAndStatus` | 同名 | ✅ |
| **本报告新增**：双人退款闭环 | `shouldCompleteRefundWithTwoPersonApprovalFlow`（ADMIN 建 → 自审被拒 → FIN 批 → ADMIN 关） | ✅ |
| **本报告新增**：真并发 | 并发创建同类型恰一方成功 / 并发关闭恰一方成功 / 并发返修关闭只派生 1 张新单 | ✅ |

## 4. 五条关键判断（含被排除的备选）

### 4.1 售后事件的非法迁移用 `4402`，不用 `4101`、也不返回 HTTP 400

- **依据**：`api-spec §3` 错误码表第 274 行「`4402` 售后事件状态不允许 / 已关闭事件再动作 / 200」；`ADR-0052` 明确只收窄 `POST /orders/{id}/actions` 的 `4101/4102`，售后事件**不是**工单迁移入口。
- **做法**：终态动作、非法边、条件更新 0 行，一律 `HTTP 200 + 4402`，`data` 带 `currentStatus` / `allowedActions[]` / `terminal`。
- **排除**：复用 `4101`（语义是"工单状态迁移非法"，会让客户端无法区分两类对象）；返回 400（`ADR-0052` 的判据是"只需 `(action, status)` 即可判定"的**工单**迁移入口，扩到售后会把例外变成常态）。

### 4.2 列表数据范围按**原单网点**收敛，与 `OrderAccessGuard` 同口径

- **冲突**：契约 §8 ⑤ 写「`CS`/`FIN` 全网点只读」，但 §6 ③ 又要求 `CS` 持 `after_sales:create/handle`（可写）。**"全网点只读"与"可写"在 `CS` 身上自相矛盾**。
- **裁决**：按 `OrderAccessGuard` 的统一口径实现——`CS` 本网点、`FIN` 全网点只读、`MGR`/`ADMIN` 全网点。理由：`OrderAccessGuard` 的类注释明确要求"不要两个端点两套网点口径"，而工单端点 §2/§3 的口径已被 QA 验收（跨网点真 403）。
- **实现方式**：`accessGuard.listBranchFilter(null, principal)` + SQL `JOIN repair_order o ON o.id = c.order_id WHERE o.branch_id = ?`（事件表无网点列，范围必须落在原单上）。
- **已登记**：本条属契约表述缺陷，需在下一轮契约维护时修正「`CS`/`FIN` 全网点只读」这一句（**只改表述，不改端点/字段/错误码**）。

### 4.3 审计主体标识是 `STAFF:{sys_user.id}`，不是 username

- **事实**：`JwtService.parse` 构造 `AuthPrincipal` 时 `username=null`（令牌 claims 不含 username，`ADR-0048` 只放 `perms`），因此 `AuditActor.current()` 回退为 `STAFF:{id}`。
- **影响面**：`created_by`/`updated_by`/`operator`/`uploaded_by` 等列全部按此口径落库 —— 这是**既有全局事实**（非本轮引入），既有 156 条集成测试与 `QcService.bindAttachments` 均按此工作。
- **本轮处置**：售后附件夹具按 `STAFF:{id}` 写，**未改令牌内容**。理由：把 username 放进 claims 是全局审计口径变更，会影响所有既有数据与 `/auth/me` 的实时口径，超出 `T-P211` 范围。
- **登记**：若产品要求审计日志显示 username，需单独立项（改 `JwtService.issue/parse` + 迁移历史数据的 `created_by`，或改为查询时 join `sys_user`）。

### 4.4 退款闭环的真实形态：ADMIN 建单、FIN 审批、ADMIN 关闭

`V9` 授权矩阵（与 `api-spec §4.2` 逐码一致）的事实：

| 动作 | 需要 | 谁同时具备 |
|---|---|---|
| 创建 `REFUND` | `after_sales:create` + `finance:refund` | **仅 ADMIN** |
| 审批退款（`bizType=3`） | `finance:refund` | ADMIN / FIN |
| 关闭 `REFUND` | `after_sales:handle` + `finance:refund` | **仅 ADMIN** |

因 `ApprovalService` 禁止自审（`approver ≠ requested_by`），**审批人只能是 FIN**。`shouldCompleteRefundWithTwoPersonApprovalFlow` 用真实 `POST /approvals` 走通了"ADMIN 建 → FIN 批 → ADMIN 关"，证明闭环**可达且强制双人**。

> 这是设计意图（职责分离）而非缺陷，但**必须在答辩时能解释**：退款不是客服一个人能闭环的动作。

### 4.5 `uk_asc_active` 冲突按**约束名**判别，不在 1062 之后回查

- **现象（本轮实测）**：并发创建同类型事件时，若在 `1062` 之后用 `countActive` 判断，**第二个请求会落 500**。
- **根因**：方法运行在 `REPEATABLE READ` 事务内，事务快照在请求进入时建立，看不到并发方刚提交的行 → 回查得 0 → 走 `throw conflict` → `500`。这与 `T-P204` 踩过的"快照读重试"是同一个坑。
- **修法**：直接读驱动异常的 `mostSpecificCause().getMessage()` 是否包含 `uk_asc_active`（MySQL 1062 消息会点名约束），命中即转 `4402`。
- **排除**：`SELECT ... FOR UPDATE` 回查（多一次锁等待，且此时已无需再判定）；无条件把所有 1062 转 4402（`case_no` 重复也会 1062，会给出误导消息）。

## 5. 已知边界（不得宣称已解决）

| ID | 边界 | 影响 | 归属 |
|---|---|---|---|
| `V9-1` | `approval_record` **无唯一键**，"同一事件只允许一条通过"由 `ApprovalService` 先查后插保证，DB 不拦并发双批 | 极端并发下可能两条通过记录；本端点只校验"存在一条通过"，仍能关闭 | 已登记（`DECISIONS`/`ApprovalService` 注释） |
| — | 幂等回放只校验"记录属于当前主体"，**不等于**重跑数据范围授权 | 同一会话内主体被调离网点后，回放仍返回首次响应 | `T-P215` 复核 |
| — | `REWORK` 派生新单的 `fault_desc` 取事件 `reason` | 若售后原因写的是"客户投诉态度"而非故障，新单故障描述会不专业 | 产品口径，暂不改 |
| — | 非退款事件传 `approvalId` → `400` | 契约未明说；本实现按"审批只对退款有意义"从严 | 已在 §4 登记，若前端需要可放宽 |
| — | 列表 `refundAmount` 出网为 2 位小数字符串 | 与 `PartItem.refPrice` 同口径；契约未规定类型 | 已登记 |

## 6. 未做的事

| 未做 | 原因 |
|---|---|
| `POST /attachments` 上传端点 | 归 `T-P302` 的前置后端补口；本轮附件只能由夹具写入 |
| 售后事件的工单详情页时间线合并 | 前端未接（`T-P302`）；本端点已提供 `by-order` 只读查询 |
| 改 `V9` 角色矩阵 / 新增 `V10` | 授权矩阵是契约事实，改动需新 ADR；本轮只如实记录事实 |
| 把 username 放进令牌 claims | 全局审计口径变更，超范围（见 §4.3） |

## 7. 下一入口

`T-P215`（P2 全链路验收门禁）：`T-P211` 已完成，`T-P209`/`T-P213` 的独立用例与 `T-P108b` 层 3 鉴权待补。
