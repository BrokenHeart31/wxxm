# P2 稳定化验收报告（2026-10-29）

> 范围：`A-01`（NFF 六前置零测试）、`A-02`（拒绝报价端点零测试）、`A-07`（业务唯一键冲突落 500）、
> 以及审计列出的治理文档矛盾。
> 上游依据：`docs/review/02-p2-checkpoint-independent-audit.md`（2026-10-29 独立审查）。
> **本报告所有数字均为本轮实际命令输出**，命令与日志路径见 §8。

---

## 1. 冻结身份

| 对象 | 值 | 说明 |
|---|---|---|
| 分支 | `feat/p1-exit-p2-core` | 无 upstream，**未推送** |
| 起点 | `b6e9809` | 审计时的 HEAD，未变 |
| `2f32059` | 文档/契约/设计/审查报告（15 文件） | 检查点 1 |
| `bea1fa1` | P1 收尾 + P2 核心闭环后端（156 文件） | 检查点 2（代码基线） |
| `4bba53b` | A-01/A-02/A-07 修复 + 新增测试 | 第一轮 QA 对象 |
| **`b353380`** | 修第一轮 QA 的 `P1-1/P2-1/P2-2/P3-3` | 第二轮 QA 对象 |
| **`375b53d`** | 处置第二轮 QA 的 `P3-1/P3-2/P3-3`（死锁映射 409、清理按单限定、异常映射切片测试） | **最终代码提交（§2 的 106/132 即此版本）** |

> 工作区另有文档改动（本报告、`STATUS`/`HANDOFF`/`TODO`、`docs/api/README.md`、`t-p104` 报告），
> 属本轮收口提交，**不含代码**。

---

## 2. 命令与真实结果

环境：JDK 21.0.12.1 + Maven 3.8.8 + MySQL 8.0.44（`127.0.0.1:3306`），`wxxm_test` 独占，
`DB_PASSWORD` 已置备（IT 的 `@EnabledIfEnvironmentVariable` 不会静默跳过）。

| 门禁 | 命令 | Tests | Fail | Error | Skip | 退出码 |
|---|---|---:|---:|---:|---:|---:|
| 单测/切片 | `cd backend && mvn -o -B clean test` | **106** | 0 | 0 | 0 | 0 |
| 集成（真库） | `cd backend && mvn -o -B -Pit test` | **132** | 0 | 0 | 0 | 0 |

- `-Pit` 的 `test.groups=it` 只跑 `@Tag("it")` 的 18 个类，**与单测批次不重叠**（106 + 132 = 238）。
- `clean test` 强制全量重编译：排除"增量编译掩盖编译错误"。
- **`Skipped` 恒为 0**：证明不是"缺 `DB_PASSWORD` 静默跳过"造成的假绿。

### 2.1 与上一轮基线的差异

| 批次 | 审计基线 | 本轮 | 增量 | 来源 |
|---|---:|---:|---:|---|
| 单测 | 96 | **106** | +10 | `ReservationReleaserTest` 8 + `AuthErrorMappingTest` 2 |
| 集成 | 103 | **132** | +29 | `NffCloseIT` 15 + `QuoteRejectIT` 11 + `PartBizKeyConflictIT` 3 |

> 增量全部是**新增用例**，没有修改既有用例的断言来"迁就实现"。唯一被修改的既有测试文件是
> `AuthErrorMappingTest`（新增 2 条，原有 9 条未动）。

---

## 3. `A-01`：`NFF_CLOSE` 完整验收（`NffCloseIT`，15 条）

### 3.1 前置与错误码的权威来源

`docs/api/endpoints-order.md §12` 第 10 行 + §11 ⑥ + `ADR-0034` + `OrderActionService#nffClose`。
**逐条对照后确认的实现口径**（与契约一致，未改写）：

| # | 前置 | 判定位置 | 失败码 | HTTP |
|---|---|---|---|---|
| N1 | 指定诊断=当前生效版 | `OrderActionService:539` | `4103` | 200 |
| N2 | 诊断结论 `result=2`（NFF） | `:548` | `4104` | 200 |
| N3 | 故障证据 ≥ 1（只认已改绑到本版 `revision` 的附件） | `:552` | `4104` | 200 |
| N4 | `qc_required=0` | `:556` | `4104` | 200 |
| N5 | 无已耗件 **且** 无未结预留（台账聚合） | `:560-564` | `4104` | 200 |
| N6 | 报价 ∈ {未生成, 已作废} | `:566-570` | `4105` | 200 |
| — | 审批 `(biz_type=1, biz_id=本单, decision=1)` | `:572-576` | `4107` | 200 |

### 3.2 用例与结果（15/15 通过）

| 用例 | 断言要点 |
|---|---|
| **正例** `shouldCloseNffWithApprovalAndWriteExceptionLog` | 审批走**真实** `POST /approvals`（MGR）→ `NFF_CLOSE`（TECH）→ `S60`、`nff=1`、`quote_status=0`、指针 NULL、`inspection_fee=0.00`、流水恰 1 行 `event_type=4`、`reason` 以 `NFF_CLOSE: ` 前缀、证据仍挂 `revision`、审批行未被改写、**质检/配件/报告三张表零记录** |
| N1 | `4103`，单留 S30，流水不增 |
| N2 | `4104` |
| N3 | `4104`（附件存在但挂在订单池 `biz_id=0`，不算证据） |
| N4 | **库层验证**：`ck_dr_nff_qc` 拒绝插入，且不留半条诊断（见 §3.3） |
| N5a | `4104`（`part_usage.consumed_qty>0`） |
| N5b | `4104`（**只有 RESERVE 流水、`part_usage=0`** → 证明判据是台账聚合而非累计列） |
| N6 | `4105`（已确认报价） |
| 审批缺失 | `4107` |
| 审批被驳回 | `4107` |
| 审批 `bizType` 错 | `4107` |
| 审批权限 | CS 建审批 → **真实 403**；MGR → 200 |
| 执行权限 | CS 执行 `NFF_CLOSE` → **真实 403**，流水不增 |
| 状态前置 | S40 上 `NFF_CLOSE` → **400 + 4101**（`ADR-0052`） |
| 参数 | 缺 `approvalId` → **400 + 400**（参数类，不得返回 4107） |

### 3.3 唯一无法在接口层构造的前置：N4

`V4` 的 `ck_dr_nff_qc CHECK (result <> 2 OR qc_required = 0)` 已禁止"NFF + 要求质检"的行，
因此 `nffClose` 里的 `4104` 分支**从任何 API 入口都不可达**。任务明令"不得为让测试通过而改库约束"，
故改为**隔离验证真正的强制层**：断言插入该组合抛 `DataAccessException` 且消息含 `ck_dr_nff_qc`、
失败后不留半条诊断、订单指针未被改写。

> 结论：不变量的保证**比接口 4104 更强**（删掉服务层判断也仍然成立）。接口层那条分支登记为
> "防御性冗余、无覆盖"，**不谎称已测**。

### 3.4 "不与业务规则矛盾"的证据

正例中显式断言：`qc_check=0`、`part_usage=0`、`part_stock_txn=0`、`report_version=0`、
`diagnosis_revision` 仍 1 行、`inspection_fee=0.00`。即 NFF 结案**不产生**维修记录、质检记录、扣费或报告。

---

## 4. `A-02`：拒绝报价端点（`QuoteRejectIT`，11 条）

### 4.1 真实路径

`QuoteController` 类级 `@RequestMapping("/orders/{id}/quotes")` + 方法级 `@PostMapping("/{vid}/reject")`
→ 实际是 **`POST /api/orders/{orderId}/quotes/{vid}/reject`**。
审计任务书写的 `/api/quotes/{vid}/reject` 与代码不符，**以代码为准**（已在测试类注释记录）。

### 4.2 用例与结果（11/11 通过）

| 用例 | 断言要点 |
|---|---|
| 客户本人拒绝 | `status 2→4`、主单**留 S30**、`quote_status=4`、指针仍指该版本、明细 2 条未删、流水 1 行 `event_type=6 / action=QUOTE_REJECT / 30→30` |
| 拒绝后历史仍可查 | `GET /orders/{id}/quotes` → `total=1`、`status=REJECTED`、`isCurrent=true`、`items.length=2` |
| 员工持 `quote:confirm` 代拒 | 200，状态同上 |
| TECH 越权 | 真实 **403**，报价仍 `SENT`，流水不增 |
| 客户拒他人单 | 真实 **403** |
| 非 S30（S40 已开工） | `200 + 4101`，报价仍 `CONFIRMED` |
| 拒绝 DRAFT | `200 + 4105` |
| 版本不属于本单 | **404** |
| 同键同体重放 | 200 回放，**只 1 行流水** |
| 同键异体 | **422 + 4202 + `IDEMPOTENCY_KEY_REUSED`** |
| `expectedVersion` 过期 | **409 + 4106**，且报价**回滚为 SENT**、流水 0 行 |

### 4.3 "失败不留部分修改"如何证明

`QuoteService#reject` 是"先 `rejectOneShot` 写 4，再按 `expectedVersion` 更新订单"。测试托管事务下，
服务的 `@Transactional` 只是**加入**测试事务，异常仅标记 rollback-only，写入在方法返回前仍可见
——直接断言会得到假的 `4`（本轮实测踩到）。因此该用例在测试事务内再开 **`NESTED`（savepoint）** 边界，
并在**边界内**断言 `status=4`、**边界外**断言 `status=2`：既证明"写了"，也证明"被回滚"。

---

## 5. `A-07`：业务唯一键冲突的错误语义

### 5.1 修复前

`part_stock_txn` 的 `uk_pst_biz_key` 冲突抛 `DataIntegrityViolationException` → 兜底处理器 → **HTTP 500**。
库内无脏数据（事务回滚），但客户端无法区分"该换 requestId"与"服务端故障"，会触发无意义重试。

### 5.2 修复后（`api-spec §3.2` 三分，**未新增业务码**）

| 场景 | 行为 | HTTP / code / reason |
|---|---|---|
| 同键**同参**（同单/同件/同网点/同原因/同数量） | 跳过写入（幂等成功，不重复扣预留） | 动作本身照常 200 |
| 同键**异参** | `BizKeyConflictException` | **422** / `4202` / `BIZ_KEY_CONFLICT` |
| 并发撞键（同参） | `ConcurrentInsertConflictException` | **409** / `4202` / `CONCURRENT_INSERT_CONFLICT` |
| 并发回读遇死锁（`1213/1205`） | 同上（第二轮 QA 发现后补） | **409** / `4202` |

实现要点：
- 预检用**普通读**（省一次无谓扣减）；1062 兜底回读用 **`SELECT … FOR UPDATE` 当前读**，
  否则 `REPEATABLE READ` 快照看不到并发方刚提交的行，409 会永远退化成 422（第一轮 QA `P1-1`）。
- 1062 的失败 INSERT 会留下共享锁，`FOR UPDATE` 求排他锁可能死锁；捕获
  `PessimisticLockingFailureException` 映射为 409，**不让它冒成 500**（第二轮 QA `P3-1`）。

### 5.3 测试证据

| 用例 | 类型 | 证明什么 |
|---|---|---|
| `ReservationReleaserTest` 8 条 | 单测（桩） | 同参跳过 / 异参 422（原因、数量两维）/ 并发同参 409 / 并发异参 422 / 死锁 409 / 正常释放 / 条件更新 0 行 4201 |
| `PartBizKeyConflictIT` 3 条 | 集成 | ① **真实 1062**：手工真事务 + 事务内先建快照 + 另一 autocommit 连接插入并提交 → 预检看不见、`INSERT` 撞 1062 → 当前读命中 → **409**，且预留未被扣第二次、台账仍 2 行；② 预插异参行 → **422 + BIZ_KEY_CONFLICT**，库存/台账/流水全不变；③ 正常释放回归 → 200、预留清零、恰 1 条 RELEASE、在手量不变 |
| `AuthErrorMappingTest` 2 条 | 切片 | 两类新异常的**状态码 + `data.reason`** 映射（422 / 409） |

> "真实 1062"由第二轮 QA 用 `performance_schema` 计数验证：执行该用例后 `ER_DUP_ENTRY` +1、
> `SELECT … FOR UPDATE` digest +1，确认**未被预检短路**。

### 5.4 已知边界（不改，登记）

- `sameRelease` 比较的是"服务端按当前台账算出的 qty"与"库内已记录的 qty"。若两次之间预留被其它
  路径部分消耗，同 `requestId` 重试会被判为异参（422）而不是幂等成功。属"宁可报冲突也不重复扣减"的
  保守取舍，`T-P210` 设计配件三段流水时需重新确认该口径。
- 比较维度（含 `branch_id`/`reason_code`）比 `api-spec §3.2` 列举的更严，可能少见的"误报 422"。

---

## 6. `T-P215` 仍未覆盖的项（**不得**据此认为 P2 完成）

| # | 缺什么 | 现状 |
|---|---|---|
| 1 | 17 条边**逐条**流水断言 | 现有 IT 分散覆盖（正向主链 + 5 条回退 + 2 条退回 + 4 条异常中的 3 条），无单一矩阵证明 |
| 2 | `T-P108b` 层 3 鉴权（`shouldAllowTechSubmitDiagnosis`） | `WarrantyFlowIT` 已用真 HTTP 跑通含 TECH 提交诊断的链路，但台账仍记"未执行"，**需重新判定**而非继续挂账 |
| 3 | `T-P213` 诊断修订（实质变更同事务作废报价） | 实现已落地，**无真 HTTP 用例** |
| 4 | `T-P209` 报价"新建即取代旧版" | 实现已落地，**无独立用例** |
| 5 | `T-P204`/`T-P210`/`T-P211`/`T-P207` | 未开工，按台账保持 `⬜` |
| 6 | `N4` 接口层 `4104` 分支 | 库层已强制，接口分支不可达（见 §3.3），登记为防御性冗余 |
| 7 | 售后事件（返修/退款） | `after_sales_case` 无 Service / 无端点，`T-P211` 未做 |

---

## 7. 夹具隔离与数据库卫生

`wxxm_test` 全量 IT 跑完后实测：

| 表 | 计数 | 期望 |
|---|---:|---|
| `repair_order` / `customer` / `device` | 0 / 0 / 0 | 0 |
| `order_status_log` | 0 | 0 |
| `quote_version` / `quote_item` | 0 / 0 | 0 |
| `part_stock_txn` / `part_usage` | 0 / 0 | 0 |
| `report_version` | 0 | 0 |
| `idempotency_record` | 0 | 0 |
| `part` / `part_stock` | 3 / 3 | 3 / 3（种子） |
| `sys_user`（`it*`） | 0 | 0 |

- 夹具一律 `9xxxxx` 高位 id，**不碰种子行**；`@Transactional` 回滚为主。
- 两条用例需真实事务（savepoint / 真 1062），已按 id 精确清理并在 `finally` 执行；本轮曾因
  "提交了不可删的报价夹具"留下 1 条残留，**已手工清理并复核为 0**（见 journal §4.2）。

---

## 8. 独立 QA（实现者未自任审核者）

| 轮次 | 对象 | 结论 | 主要发现 |
|---|---|---|---|
| R1 | `4bba53b` | **有条件通过** | `P1-1` 并发回读在快照下必为 null → 409 死代码、两条单测假绿；`P2-1` 未覆盖真 1062；`P2-2` NESTED 用例缺中间断言；`P3-3` N5a 悬空 `part_id` |
| R2 | `b353380` | **有条件通过（可作稳定检查点）** | 三项均已实测证实修复（含两会话实测与 `ER_DUP_ENTRY` 计数）；新发现 `P3-1` 死锁→500、`P3-2` 幂等清理范围过宽、`P3-3` 缺 HTTP 级 409 证明 |

R2 之后的处置：
- `P3-1` **已修**（捕获 `PessimisticLockingFailureException` → 409）+ 单测钉住；
- `P3-2` **已修**（清理按 `resource_id` 限定）；
- `P3-3` **已部分补**：新增 2 条切片用例证明 `409/422 + data.reason` 映射；释放路径的**端到端**
  409 仍只有服务层证据，登记为 `T-P215` 待补。

> 上述三项修复在 R2 之后落地，故 **R2 的"通过"针对 `b353380`，不覆盖这三处**。最终代码状态
> 以本轮收口提交为准，`T-P215` 需对最终 HEAD 再跑一次全量验收。

### 8.1 证据文件

| 内容 | 路径 |
|---|---|
| 单测 | `_logs/audit-p2/r3-unit.log` |
| 集成 | `_logs/audit-p2/r3-it.log` |
| 定向（NFF / 拒报价 / 业务键） | `_logs/audit-p2/nff2.log`、`qr4.log`、`pbc.log`、`fix1..fix3.log` |

> `_logs/` 已被 `.gitignore` 忽略，**不入库**；需要复现时按 §2 命令重跑即可。

---

## 9. 未做（本轮边界）

| 未做 | 原因 |
|---|---|
| 配件预留/消耗/退回/释放端点 | `T-P204`/`T-P210`，任务明确不在本轮 |
| 演示数据重建 | `T-P207`，须先做 `T-P113` |
| `T-P113` 迁移专用账号 | 任务明确"不要提前开始下一轮的数据库权限工作" |
| 修改 `wxxm` / `lims` 库 | 只操作 `wxxm_test` |
| 向远程推送 | 用户未授权；分支仍无 upstream |
| 宣称 P2 已冻结 | `T-P215` 未过，见 §6 |
