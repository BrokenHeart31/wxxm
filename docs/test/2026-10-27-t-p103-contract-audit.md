# API 契约独立审计报告（T-P103-B · **R2 复验**）

- **审计人**：QA 严过关（`software-qa-engineer`）· 2026-10-27
- **被审对象（R2 基准，第 7 版）**：`api-spec` 576 行 / `endpoints-order` 348 / `endpoints-quote-part` 319 / `endpoints-qc-report` 253；**37 个端点**（首批 36 + `POST /mini/auth/login` 后置）
- **比对基准**：`db/migrations/V1..V8`（唯一事实来源）+ `db/seed/R__seed_reference.sql`，其次 `09`；状态机以 `07` 为准
- **禁令遵守**：**只读**文档；**未连任何数据库、未跑迁移**；只维护本文件与 `docs/api/api-acceptance-matrix.md`
- **性质**：**静态审读 + 跨文档交叉核对**。§6 明确"未做动态验证"，不把审读写成"验证通过"
- **基准规则**：§1~§7 = 首轮全量审计（基准 = 我第 3 次快照 `b4dc9c7e…`）；**§8 = `-R2` 定向复审，基准 = 最终冻结 sha1（`98b85fbb…` 等 4 个）**。两者冲突时以 §8 为准

---

## §0 被审快照（原文输出；共 7 版，R2 以第 7 版为准）

```console
# 第 1 版 08:14（我全量审计的起点）
    26 README / 590 api-spec / 280 order / 253 qc-report / 295 quote-part
# 第 3 版 08:22（架构师称"冻结"的那版，与我第 3 次快照逐字节相同）
7b6ca1c2… api-spec → b4dc9c7e…(597)   order: 1b4cdc34…(284)   quote-part: 8b9b90b6…(296)   qc-report: f3f66e92…(253)
# 第 6 版 08:30（新增 releases 但无正文）
23d3bdf6… api-spec(576)   361b516d… quote-part(296)
# 第 7 版 08:33（R2 基准：14 条修订完成）
1bc8ac15a2cdd0c5882ced914cec99cb32b54728 *docs/api/api-spec.md            (576)
fd5e6a52e66a72fbb664df29c403664f16228857 *docs/api/endpoints-order.md    (348)
9aa87d818eec979f1c1cb742574c4669125fb2a6 *docs/api/endpoints-quote-part.md (319)
a7866e8a3db88be49cfdf833d778b26c96c55951 *docs/api/endpoints-qc-report.md  (253)
```

- **R2 基准**：上表第 7 版（08:33）。**但 08:39 又出现第 8 版**（`api-spec` 584 / `order` 357 / `quote-part` 新 hash），故对第 8 版做了**内容锚点存活复核**（不重跑全量行号定位）：

```console
# 第 8 版 08:39
98b85fbb… api-spec(584)   fb23072b… order(357)   6db9dc4a… quote-part   a7866e8a… qc-report(253，未变)
$ grep -c "### 1.1 附件暂存与绑定" api-spec                → 1   (C-01 修复在)
$ grep -c "receivable = (warranty_status=1)" order          → 1   (C-02 在)
$ grep -c "confirmed_by=:operator" order                    → 2   (C-28 在)
$ grep -c "parts/releases" api-spec quote-part              → 4 / 2 (C-29 在)
$ grep -c "首版不支持免收/减免" order                        → 2   (C-27 在)
$ grep -c "quote:reject:self" api-spec                      → 4   (C-10 在)
$ grep -c "台账聚合" api-spec order quote-part               → 1/2/1 (C-11 在)
$ grep -c "0 < size_bytes ≤ 10MB" qc-report                 → 1   (C-12 在)
$ grep -n "SUBMIT_DIAGNOSIS" order | cut -c1-200            → 第 284 行仍是同一前置 (C-30 在)
```

→ **25 条已修全部存活；`C-30`（P0）与 `C-36`（P1）在第 8 版依然存在**（`qc-report` 未变）。本报告结论对第 7/8 版均成立，仅行号可能漂移。
- **结构搬迁**：`api-spec §7`（动作码总表）→ `endpoints-order.md §12`，`api-spec` 只留指针（已核对两处内容一致）。
- **端点 36 → 37**：新增 `POST /orders/{id}/parts/releases`（`quote-part §12`）。分册合计 5 + 11 + 12 + 9 = 37 ✓ 与 `§8` 自述一致。

---

## §1 结论摘要

| # | 检查项 | 方法 | 结果 | 开缺陷 |
|---:|---|---|---|---:|
| 1 | 端点计数 / 14 项结构完整性 | `§8` 表 37 行；逐册数 ①~⑭ 行块（order 11×14=154、quote-part 12×14=168、qc-report 126、api-spec 4×14=56） | **通过** | 0 |
| 2 | 幽灵字段（契约列 vs `V1..V8`） | 37 端点 ⑭ 映射表 → 迁移列名全量对照 | **通过**（无 DDL 不存在的列；`name/unit` 只作入参并写 `*_snapshot`） | 0 |
| 3 | 必填 / 可空错配 | `NOT NULL` 列 vs 契约可选性 | **通过**（`customer.name` 已改必填；`device.*`/`faultDesc`/`reason` 均对上） | 0 |
| 4 | CHECK / UNIQUE 落契约（16 个必查） | 逐约束找写侧映射/错误码 | **通过**（`ck_qv_confirmed` 已给单条 UPDATE SQL；`ck_att_size` 已前置 `400`） | 0 |
| 5 | 权限码闭环 | 注册表 / 矩阵 / 三册使用 / 种子差集 | **通过**：注册表 **35**、矩阵 **32 = 35−3 self**、三册**用到 35 个全部在册**（`comm` 双向空）；种子 13 码覆盖 17、另 18 无种子行（与 `§4.3` 自述一致） | 0（`C-31` 是注释算术旧值） |
| 6 | 动作码闭环 | `07` 四表 17 边 vs 契约 13 action | **通过**：13/17 对齐；`QC_RETURN` vs B4 由 action 区分；**无端点接受 `targetStatus/fromStatus/toStatus`** | 0 |
| 7 | 幂等闭环 | `08 §3` 16 scope vs `§5.2` 16 | **通过**：`diff` 完全相同；`data.reason` 4 值语义闭合 | 0 |
| 8 | 并发闭环（`expectedVersion`） | `§6.1` 原则+12 行表 vs 各端点 ⑨ | **通过**：原则写死"凡 UPDATE `repair_order` 必带并 `version+1`"，8 个端点逐一落实；无 `version` 列表一律不要求 | 0 |
| 9 | 无 `version` 列端点的条件更新 + 0 行码 | 逐端点 | **通过**（quote `4105` / report `4102` / case `4402` / parts `4201` / qc `409 CONCURRENT_INSERT_CONFLICT`） | 0 |
| 10 | 端点册交叉引用有效性 | `grep -n "quote-part §"` 逐条核对 | **通过**（7 处已改对为 §5~§12） | 0 |
| 11 | 与 `07`（状态机唯一权威）一致性 | 逐 action 对 `07 §3.2/§3.4` | **1 处新引入的逻辑死锁** | **C-30** |
| 12 | `biz_type=1` 三态是否全文档一致 | `§1.1` vs 建单 / 诊断 / `qc-report` 三处 | **1 处仍并存两种说法** | **C-36** |

**总计：1 个 P0 / 1 个 P1 / 7 个 P2 仍开**；**25 条已修**；`C-20`、`C-25` 已撤回/升级（明细 §3）。

> **R1 → R2 净变化**：原 2 P0 + 14 P1 + 11 P2 **全部得到实质处置**（25 条修好、2 条撤回/升级），但**新引入 1 个 P0（死锁）与 1 个 P1（口径并存）**。修得快，但每轮都在同一处（跨表/跨文档语义）产生新问题 —— 这是本轮最值得记的模式。

---

## §2 `T-P102` 三项失败 + 三项「仅服务层」的独立裁决（结论不变）

### 2.1 `F-04/F-05`（`lims` 指纹 ≠ 主理人基线）→ **度量口径不同**
不是数据模型缺陷、也不是断言错误；"`lims` 未被修改"已由 QA **同口径** before≡after 证明（`ddl_md5 2374a404…` 前后同值、`columns_concat_len 23150` 前后同值、28 表逐表 `diff` 全 0、复位后第三次采集仍 IDENTICAL）。**基线数字（`b18677ad…` / `20857`）应撤回**，不再作为事实引用；若要恢复可比性，需主理人回发当初的 SQL。

### 2.2 `G-05`（篡改迁移后 `migrate.sh` exit 0）→ **代码已修（静态可证）；篡改态未复验**
`set -o pipefail`（`:15`）、`if mvn … > log; then MIGRATE_STATUS=0; else MIGRATE_STATUS=$?; fi`（`:127-131`）、`exit "${MIGRATE_STATUS}"`（`:145`/`:176`）。但 `.last-run.log` 最近一次（15:23:54）是 `up to date` 成功路径，**失败路径修复后没有重跑过**。→ 只能写"**代码已修；行为未证**"，不得合成一句"已修复"。

### 2.3 `E-05` → **成立，但需收窄**
DB 能证：① 唯一性（`1062`）；② **业务零写入**（幂等记录在事务开头插入，冲突使整个事务回滚，回滚语义 `E-01` 已实测）；③ 判别位（`request_hash`/`response_body`）**已落库**。DB 不能证的只是"应用是否按 hash 分支并回放首次响应"。

### 2.4 `E-06` → **成立，表述要改方向**
不是"DB 无法区分"，而是 **DB 对两种情形执行同一动作（拒绝插入）、不产生不同语义**；判别数据在库内（`request_hash` 列），判定逻辑在服务层。DB 侧可补证"第二次请求体与第一次不同"这一**事实**（`SELECT request_hash … FOR UPDATE` 后比对）。

### 2.5 `E-07`（`quote_status` 与 `quote_version.status` 错配）→ **技术上可行、工程上不划算**
`BEFORE UPDATE ON repair_order` 触发器可 `SELECT status FROM quote_version WHERE id=NEW.current_quote_version_id` 后 `SIGNAL`（既有 4 个触发器已跨表读，能力没问题）。不选它三条工程理由：① **强制写序**（同事务内必须先改 `quote_version` 再改 `repair_order`，写反即误拒）；② **`quote_status=0` 双语义**（"未生成"与"NFF 无需"）触发器只能判一半，形成假安全；③ **性价比**（覆盖 9 类跨表不变量中的 1 类，却给每次 `repair_order` UPDATE 加跨表读）。**替代保障**：同事务 + `§6.3` 三条巡检 SQL（`should_be_0`，每日跑）+ 集成测试 `shouldKeepQuoteStatusAndCurrentPointerInSyncAcrossAllEdges`（遍历 `§6.3` 20 条路径）。

### 2.6 三支可执行用例（`-Pit`）

| 用例名 | 断言要点 |
|---|---|
| `shouldReplayFirstResponseAndWriteNothingOnSecondCallWithSameKeyAndBody` | 第 2 次 `200` 且 `data` 与首次**逐字段相等（含 `version`）**；`idempotency_record` 恰 1 行 `status=2`；`repair_order`/`order_status_log`/`part_stock_txn` 行数不变 |
| `shouldReturn422KeyReusedAndLeaveIdempotencyRecordUntouchedOnDifferentBody` | `422` + `4202` + `IDEMPOTENCY_KEY_REUSED`；`idempotency_record.request_hash` **仍等于第一次**；业务表零新增；响应体不含资源 id |
| `shouldKeepQuoteStatusAndCurrentPointerInSyncAcrossAllEdges` | 逐条跑 `§6.3` 20 条路径后 `(status, quote_status, qv.status, current_quote_version_id)` 等于表内期望；三条巡检 SQL 全 0 |

---

## §3 缺陷状态

### 3.1 已修（**25 条**，逐条给修复证据）

| ID | 原级别 | 修复证据（R2 实测） |
|---|---|---|
| **C-01** | P0 | 新增 `api-spec §1.1` 三态：`0`（暂存，仅 `uploaded_by`）→ `order.id`（建单/`PATCH` 认领）→ `revision.id`（`POST /diagnoses` 同事务改绑）；建单 ⑤ 只认 `biz_id=0`、诊断 ⑤ 认 `IN (0, order.id)`、**N3 只认 `revision.id`** |
| **C-02** | P0 | `DELIVER` 闭式公式：`receivable = (warranty_status=1) ? 0 : COALESCE(最近 status=3 的 amount_gross, 0) + inspection_fee`；不足 → `4103` + `data.receivableAmount`；`paid_amount` 只落实收、此后不参与计算 |
| C-03 | P1 | qc 并发冲突统一 `409`+`4202`+`CONCURRENT_INSERT_CONFLICT`，与 `§6.1` 一致（原 `422/KEY_REUSED` 消失） |
| C-04 | P1 | `data.reason` 扩为 4 值；`uk_pst_biz_key` `1062` 改**先读流水**：一致 → `200` 回放，不一致 → `422 BIZ_KEY_CONFLICT` |
| C-05 | P1 | `customerId` **或** `customer{}` 二选一；`customer.name` 改**必填**；phone 命中但姓名不同 → `400` + `CUSTOMER_CONFLICT` |
| C-06 | P1 | `PATCH` 三段白名单写清（S10 全字段 / S20 仅 `faultDesc`+附件+`device{sn,model}` 且需 `device:write` / S30+ `4103`），客户信息任何状态不可改 |
| C-07 | P1 | `§8` 的 7 处章节引用全部改对（`§10`/`§11`/`§8`/`§9`/`§5`/`§6`/`§7`） |
| C-08 | P1 | `§6.1` 改**原则 + 12 行表**："凡 UPDATE `repair_order` 必须要求 `expectedVersion` 并 `version+1`"；8 个端点 ⑨ 逐一落实，`/qc`/`parts/*`/`issue`/`case*` 明确不递增 |
| C-09 | P1 | `expires_at` 改为**去重窗口**（命中且过期 → 同事务 `DELETE` 后重插）；7 天清理只定义记录寿命。两个数字各有职责，`expires_at` 有了消费方 |
| C-10 | P1 | 第 35 码 `quote:reject:self`（仅 CUSTOMER scope）；`reject` = `quote:confirm` **或** `quote:reject:self`（并校验 `order.customer_id`） |
| C-11 | P1 | 新增 `POST /parts/releases`（只减 `qty_reserved`）；`COMPLETE_REPAIR` 与 N5 改用**台账聚合**，不再用累计 `reserved_qty` 判未结 |
| C-12 | P1 | 附件改 `0 < size_bytes ≤ 10MB`，写库前 `400`，明确"不得让 `ck_att_size` 的 3819 冒成 500" |
| C-13 | P1 | `WX`/`WG`/`SH` **共用 `branch` 单一计数器** + SQL 原文；禁 `MAX(id)+1` 与第二计数器 |
| C-15 | P2 | `canonical_json` 逐条列 7 条（含布尔小写、NFC） |
| C-16 | P2 | 报告快照数组改"**保持业务顺序、一律不排序**"，与 `09 §1.7` 规则 5 一致 |
| C-17 | P2 | `PATCH_ORDER` 已从 `allowedActions` 删除（`grep` 0 命中） |
| C-19 | P2 | `PATCH ⑭` 补齐 `device.*` 六列 + `appendAttachmentIds` + `field_diff` 结构定义 |
| C-21 | P2 | `status=3 FAILED` 改"本设计从不写入，读到按历史脏数据兜底"，不再诱导无限重试 |
| C-22 | P2 | `§8` 的 `PATCH` 行权限列补 `device:write` |
| C-23 | P2 | `warranty-evaluations` 显式"不要求 `Idempotency-Key`/`requestId`/`expectedVersion`" |
| C-24 | P2 | 由 `CUSTOMER_CONFLICT` 覆盖（禁静默改名/建重复客户） |
| C-26 | P2 | `CANCEL_EARLY` 增 `secondConfirm`（必须 `true`，否则 `400`） |
| **C-27** | P1 | **首版不支持减免**：`REFUSE_REPAIR` 一律写常量 `INSPECTION_FEE=50.00`；`biz_type=4` **唯一语义 = 保修特批**、不得复用为减免凭据（登记 `V9-4`）；常量启动自校验 `≥0` |
| **C-28** | P1 | `CONFIRM_QUOTE` 给单条 UPDATE 原文：`SET status=3, confirmed_by=:operator, confirmed_at=NOW(3) WHERE id=:vid AND status=2`（0 行 → `4105`），并明写"分两步或漏写必 3819→500" |
| **C-29** | P1 | `quote-part §12` 补齐 releases ①~⑭；`08 §3` 登记 `part:release`（15→16，`diff` 与 `§5.2` 完全相同） |

### 3.2 仍开 / 新增

| ID | 级别 | 位置 | 事实 | 证据 | 必修/可延后 |
|---|---|---|---|---|---|
| **C-30** | **P0** | `endpoints-order.md §12` 第 2 行（`SUBMIT_DIAGNOSIS`）"报价已就绪或无需报价：`quote_status ∈ {1,2,3}` 或该单 `nff=1`，其余 → `4103`"；对照 `api-spec §6.3`、`quote-part §1 ⑥`、`§12 #10` | **首次 20→30 不可通过，全流程死锁**：新单 `START_DIAGNOSIS` 后 `quote_status=0`、`nff=0`（`§6.3` 第 1 行）；报价只能在 `S30` 建（`quote-part §1 ⑥`：`20 → 4101`）；`nff=1` 只能由 `NFF_CLOSE` 置，而它要求 `S30` ⇒ 前置**三选一全不可达** ⇒ 任何新单永远 `4103`，走不到 30。且与 `§6.3` 自相矛盾（表里写 SUBMIT **结果**是 `quote_status=0`） | `quote-part.md` ⑥「订单 `status=30`（`10`/`20` → `4101`）」；`api-spec §6.3` 第 1~3 行 | **必修**：删掉该前置（报价本就只能在 `S30` 建），或把 `07 §3.2 V2` 的"报价已就绪"改为"进入 `S30` 后由 `POST /quotes` 生成" |
| **C-36** | P1 | `endpoints-qc-report.md` 的 `biz_type` 映射表：「1 诊断证据 → **`diagnosis_revision.id`**（**不是 `order_id`**）—— NFF 证据计数按此查」，并自称"**唯一映射**，`N3` 依赖它" | **与 `api-spec §1.1` 三态正面冲突**：`§1.1` 明确 `biz_type=1` 有 `0`/`order.id`/`revision.id` 三态且"三者互斥、可在生命周期内迁移"；这张表说"不是 `order_id`"。实现者按 qc-report 实现会把建单绑 `order.id` 判为违规 → **`C-01` 的修复被抵消一半** | `api-spec §1.1` 表 3 行；该表标题"唯一映射" | **必修**（一行）：该行补"三态见 `api-spec §1.1`；N3 只认 `revision.id`" |
| C-14 | P2 | `endpoints-order.md` 建单 ④ `requestId?≤32` | 声称已统一"必填 8~32"，建单仍**可选 ≤32**（其余三处已必填）。建单的 `requestId` 只进 `order_status_log.request_id`，可选可接受，但**声明与实现不一致** | `quote-part` 145/169/190 均必填 | 可延后（改一句或说明豁免理由） |
| C-18 | P2 | `endpoints-order.md` timeline ④「**禁止**：`eventType` 过滤以外的任何写参数；`sort`」 | 句子歧义未改；且 ① 的查询参数表仍无 `eventType` | 同文件 ① | 可延后 |
| C-31 | P2 | `api-spec §4.2` 表下注「**矩阵 32 行 = 注册表 34 − 2 个 `*:self`**」 | 注册表已是 **35**、self 码 **3** 个 → 算术过期（应 `32 = 35 − 3`）。数值本身对（实测 32 行），只是注释 | `§4.1` 第 35 行；`§4.2` 实测 32 行 | 可延后（一行） |
| C-32 | P2 | `endpoints-order.md` 建单 ④：允许 `customerId?`，但同一行"**只读/禁止**"清单**仍列 `customerId`**（命中 → `400`） | 同一行自我矛盾：合法字段会被 `400`。`C-05` 只改了一半 | ④ 与 ⑤ 互证（⑤ 已按 `customerId` 路径校验） | 可延后（删 3 字） |
| C-33 | P2 | `endpoints-order.md §6 ⑦`「`attachment`（`biz_id: 0 → diagnosis_revision.id`）」 | ⑤ 已接受 `biz_id IN (0, order.id)`，⑦ 的变更说明只写 `0 →`，漏了 `order.id → revision.id` 这条路；照 ⑦ 实现会漏改绑 | 同文件 §6 ⑤ | 可延后（补 `{0｜order.id}`） |
| C-34 | P2 | `endpoints-order.md §12` `DELIVER` 应收公式只特判 `warranty_status=1` | `warranty_status=3 WAIVED`（人工特批）按**全额**收；若"特批"语义含免费/减免则冲突。`=3` 的应收口径未定义 | 公式原文；`07` 对 `WAIVED` 无收费口径 | 可延后（明确"`WAIVED` 照常收费，仅免保修判定"） |
| C-35 | P2 | `api-spec §3.1` 顶部表：`409` 行只写 `IDEMPOTENCY_IN_PROGRESS`、`422` 行只写 `IDEMPOTENCY_KEY_REUSED` | 下方 4 值表已含 `CONCURRENT_INSERT_CONFLICT`(409) / `BIZ_KEY_CONFLICT`(422)，上下并列易被误读为"409/422 各只有一种 reason" | 同节两张表 | 可延后（顶部两行补"共 4 值见下表"） |

> **撤回记录**：`C-20`（`inspectionFee≥0`）随"检测费改服务端常量"失效；`C-25`（`SUBMIT_DIAGNOSIS` 偏离 `07` 未记录）**升级为 `C-30`** —— 当时的"偏离"是契约**正确地**删掉了不可满足的前置；本轮为"对齐 `07`"又加回去，反而造出死锁。

---

## §4 权限与动作码闭环（R2 实测）

```console
$ sed -n '/### 4.1 注册表/,/### 4.2/p' api-spec | grep -oE '`[a-z_]+:[a-z_]+(:[a-z_]+)?`' | sort -u | wc -l
35
$ sed -n '/### 4.2 角色矩阵/,/### 4.3/p' api-spec | grep -cE '^\| `[a-z_]+:[a-z_]+'
32                                   # 32 = 35 − 3 个 *:self（注释仍写 34−2 → C-31）
$ comm -13 reg35.txt used.txt ; comm -23 reg35.txt used.txt
（两条均无输出 —— 三册用到的码全在册，注册表的码全部被三册/动作表用到）
$ grep -cE '^\| (V|R|B|E)[0-9]+ \|' 07-domain-arch.md      → 17
$ order §12 action 行数                                     → 13
```

| 项 | 结果 |
|---|---|
| 35 码闭环 | **双向空差集** ✓（`order:deliver`/`order:cancel`/`order:rollback`/`qc:return`/`repair:write` 现在都出现在 `order §12` 动作表，三册内可检索到） |
| 7 个 DB 角色 | 矩阵 7 列齐；`CUSTOMER` 只在 `ptype` 层，不占 RBAC ✓ |
| 3 个 `*:self` | `order:read:self`、`order:create:self`、`quote:reject:self`（均注明"不进 `sys_menu`"）✓ |
| 种子差集 | 13 码 ∩ 注册表 = 8；种子独有 5（2 改名 / 1 废弃 / 2 拆分）→ 覆盖 **17**；`35 − 17 = 18` 无种子行，与 `§4.3` 自述一致 ✓ |
| 动作码 | 13 action / 17 边对齐 `07`；`QC_RETURN` vs `B4` 由 action 区分 ✓ |
| 越权面 | 无端点接受 `targetStatus/fromStatus/toStatus/status`（`§1` 禁止表 + 3 处 ④ 双重覆盖）✓ |

> **`N-2` 仍是硬阻塞**（契约已自陈）：种子 RBAC 只有 13 码、`TECH` 缺 `diagnosis:write`，`V9` 前非 `admin` 一律 `403`。这不是契约缺陷，但**首批 `-Pit` 无法启动**。

---

## §5 幂等与并发闭环（R2 实测）

| 检查点 | 结果 |
|---|---|
| `scope` 15 → **16** | `08 §3` 与 `§5.2` 两处 `diff` **完全相同**（含新增 `part:release`）✓ 未越过"不得新增未登记 scope"红线 |
| `request_hash` 口径 | **7 条逐条列出**（key 升序/无缩进/分隔符无空格、金额 2 位字符串、时间含毫秒偏移、空值省略、数组保序、布尔小写、NFC）✓ |
| `data.reason` 语义 | 4 值 + 可否重试 + HTTP 码一一对应；`4202` 仍是唯一业务码 ✓ |
| `expectedVersion` | `§6.1` 原则 + 12 行表；**8 个端点必须带**（`/actions`、`PATCH`、`/diagnoses`、`/quotes`、`send`、`reject`、`warranty-decisions`、`/reports`），其余**不要求且不递增** ✓ |
| 无 `version` 列端点 0 行映射 | quote `4105` / report `4102` / case `4402` / parts `4201` / qc `409 CONCURRENT_INSERT_CONFLICT` ✓ 五条互不冲突 |
| 双层幂等 | 外层 `uk_idem_scope_key` + 内层 `uk_pst_biz_key`（`{orderId}:{partId}:{txnType}:{requestId}`，txnType 4 处 = 2/3/4/5）✓ |
| 幂等窗口 | 24h 内去重、24h 后 `DELETE` 重插；7 天清理仅寿命 ✓ 但见 R-7（24h 后重放会**重复执行**） |

---

## §6 未覆盖与残余风险（**本轮零动态测试**）

**声明**：全部结论来自静态审读 + 跨文档核对。`wxxm`/`lims`/`wxxm_test` **一次都没连**，未执行迁移/SQL/压测。

| # | 未覆盖 | 影响 |
|---|---|---|
| U-1 | 契约里"服务端校验"的可实现性（`snapshot_hash` 复算、`material_change` 纯函数、舍入顺序、台账聚合 SQL） | 只能在 `-Pit` 证伪 |
| U-2 | `T-P102` `G-05` 篡改态复跑 | `migrate.sh` 仅"代码已修"，行为未证 |
| U-3 | `09`/`07` **全文**对冲 | 只抽检 `09 §1.7/§4.5/§4.6/§4.9/§5`、`07 §3.2/§3.4/§3.5`、`08 §3` |
| U-4 | `POST /mini/auth/login` 细化 | 属 `T-P701`，矩阵仅 3 条 |
| U-5 | 前端"按 `data.reason` 分支"落地 | `code≠0` 但 HTTP 200 是常态，最易出线上事故 |
| U-6 | 契约仍在被作者修改（16 分钟 7 版） | 本报告以第 7 版 `sha1` 锁定；再变需 `-R3` |

**残余风险**

| ID | 风险 | 缓解 |
|---|---|---|
| R-1 | 种子 RBAC 缺 22 码（`V9` 前非 `admin` 全 `403`） | 契约已自陈；`T-P104` 必须先做 `V9` |
| R-2 | `approval_record` 无唯一键，并发可产生两条 `decision=1` | 已如实登记；建议 `V9` 加约束或事务内 `FOR UPDATE` |
| R-3 | `check_code` 闭集（`CHECK_CODES` 6 项）只在服务层 | 已登记 `V9-2` |
| R-4 | `diagnosis_revision` 无不可变触发器（仅服务层） | 已如实标注"不得暗示已解决" |
| R-5 | `attachment.sha256` 非唯一索引，并发可能插两行 | 可接受；`V9` 如要"一文件一行"需迁移 |
| R-6 | `part_usage` 缺 `released_qty`，未结预留只能台账聚合 | 已登记 `V9-3`；聚合 SQL 已在两处写死，**须保证实现与测试用同一 SQL** |
| R-7 | **24h 后同键重放会重新执行业务**（`C-09` 窗口语义） | 契约要求"客户端 key 用 UUID 且不跨 24h 重试"；否则产生重复单据 |

---

## §7 验收矩阵索引

- 文件：`docs/api/api-acceptance-matrix.md`（396 行）
- **条数**：`grep -cE '^\| M-[A-Z]+-[0-9]+[a-z]? \|'` = **196**；重复 ID `uniq -d` = **0**
- **分布**：正例 62 / 反例 94（权限 24 + 状态 22 + 参数 30，部分行一句覆盖两类）/ 幂等 11 / 并发 13 / 其余 16（不变量与 DB 级、NFF 六条分项）
- **37 个端点全部有正文覆盖**（含新增 `parts/releases`：5 条 + 1 条跨端点回归 `M-INV-07`）
- **8 个必测端点**各含 ≥1 幂等 + ≥1 并发；另 `returns`/`reports`/`releases` 也各给幂等+并发
- **6 条业务不变量**：`INV-01a/b`（DELIVER 单条 UPDATE，拆两步必 `3819`）、`INV-02`（签发后改数据报告不变）、`INV-03`（确认后报价不可改，含 `3→1` 必 `1644`）、`INV-04`（已耗件回退 `4108`）、`INV-05a~g`（NFF N1~N6+审批）、`INV-06a/b`（退款 ≤ 实收）、**`INV-07`（过度预留 → `COMPLETE_REPAIR` 死结是否真解开）**
- **`v1 §12` 18 条**：18/18 有落点（6 条迁移专组、1 条拆分、0 删除），对照表在矩阵 §0；`api-spec §9.1` 22 条全部被吸收

---

## 附：本轮实际执行过的核对命令

```bash
wc -l docs/api/*.md ; sha1sum docs/api/*.md                                   # 7 次快照
grep -cE '^\| .* \| [0-9]+ \| (POST|GET|PATCH) \|' docs/api/api-spec.md       # 37
grep -cE '^\| [①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭] \|' docs/api/endpoints-quote-part.md      # 168 = 12×14
grep -cE '^\| (V|R|B|E)[0-9]+ \|' docs/design/07-domain-arch.md               # 17
sed -n '/^### 5.2/,/^### 5.3/p' docs/api/api-spec.md | grep -oE '`[a-z_]+:[a-z_]+`' | sort -u   # 16，与 08 §3 diff 为空
comm -13 reg35.txt used.txt ; comm -23 reg35.txt used.txt                      # 双向空 → 35 码闭环
grep -cE '^\| M-[A-Z]+-[0-9]+[a-z]? \|' docs/api/api-acceptance-matrix.md      # 196
```

---

## §8 `-R2` 定向复审（基准 = **最终冻结 sha1**）

> **基准规则**：§1~§7 是**首轮全量审计**（基准 = 我第 3 次快照 `b4dc9c7e…`，即作者 08:22 称"冻结"的那版）+ 其后的修订追踪；**本节是所有结论的最终版**，基准为下表 4 个 sha1。
> **版本史**：首轮 → `-R2` 之间作者共修订 **3 次**（08:27 结构搬迁 `§7`→`order §12`、08:30 加 releases 无正文、08:33 补 14 条修订），此后 08:39 的落盘即本次冻结版。我共观测 **8 个版本**。

### 8.1 冻结身份与校验结果

```console
$ sha1sum docs/api/api-spec.md docs/api/endpoints-order.md docs/api/endpoints-quote-part.md docs/api/endpoints-qc-report.md
98b85fbb1882dc5204214cec63910934af43acd0 *docs/api/api-spec.md            (584 行)
fb23072b6ec83f1e8a6e8cc0e69240155bf421f2 *docs/api/endpoints-order.md    (357 行)
6db9dc4a9c1fa43e65d39da31c98200c6ac8bdfe *docs/api/endpoints-quote-part.md (319 行)
a7866e8a3db88be49cfdf833d778b26c96c55951 *docs/api/endpoints-qc-report.md  (253 行)
```

**校验结果：4/4 与 team-lead 给的最终 sha1 逐字符一致，行数 584/357/319/253 一致**（`endpoints-order` 以更正后的 `fb23072b…` 为准；`0bd96783…` 是作者保存前的中间态）。结构复核：`§8` **37** 行、`quote-part §12` ①~⑭ **14** 项、分册合计 5+11+12+9 = **37** ✓。

### 8.2 两条 P0 裁决

| P0 | 裁决 | 证据（文件:行 + 关键短语） |
|---|---|---|
| **C-01** `biz_type=1` 双 owner | **已可实施（关闭）**。**不存在两个互斥 owner 同时成立** —— `§1.1` 写明三态**互斥**且按生命周期单向迁移，任一时刻只有一个 owner | `api-spec:52-54`「暂存 `0`（仅 `uploaded_by`）／订单证据池 `order.id`（建单·`PATCH` 认领）／诊断证据 `revision.id`（提交时**同事务改绑**）」；`api-spec:57`「`biz_type=1` 的 `biz_id` 在任何时刻都只有一个 owner」；`endpoints-order:133` 诊断 ⑤ 只接受 `biz_type=1 AND biz_id IN (0, order.id) AND uploaded_by=本人`；`endpoints-order:136` ⑧「先 INSERT 诊断拿到 id，再条件改绑」；`qc-report:234` 已补「**终态 owner = `diagnosis_revision.id`**；`0` 与 `order.id` 是中间态」 |
| **C-02** `DELIVER` 应收 | **已可实施（关闭）**。公式、比较方式、落库范围、派生字段四处齐备 | `endpoints-order:288`「`receivable = (warranty_status IN (1,3)) ? 0 : COALESCE((SELECT amount_gross … status=3 ORDER BY version_no DESC LIMIT 1), 0) + inspection_fee`；`paidAmount >= receivable`（`BigDecimal.compareTo`，入参字符串金额），不足 → `4103` 且 `data.receivableAmount`」；`endpoints-order:73`「`receivableAmount` 是**派生字段（不落库）**」且列在 CUSTOMER 视图**不返回**的字段里 |

> 附带修正：`warranty_status=3 WAIVED` 也被纳入免收（`IN (1,3)`），对应我 R2 报的 `C-34`；`paid_amount` 只落实收、此后不参与计算（`288` 原文「**实收值**」）。

### 8.3 17 条定向复核（**17/17 关闭**）

| ID | 结论 | 证据（文件:行 + 关键短语） |
|---|---|---|
| C-03 | **关闭** | `api-spec:383`「`round_no` 冲突重试 1 次 → 仍冲突 `409`+`CONCURRENT_INSERT_CONFLICT`」；`qc-report §1 ⑨` 同口径，`4103` 已不在该行 |
| C-04 | **关闭** | `api-spec:191-194` 四值表（含 HTTP 与可否重试）；`:196`「`uk_pst_biz_key` 冲突先**读已有流水**——一致 → `200` 回放，不一致 → `422 BIZ_KEY_CONFLICT`」；`:363` 内层同规则 |
| C-05 | **关闭** | `endpoints-order:21`「`customerId` 与 `customer{}` **二选一**（同传 → `400`）」；`:22` 两路径分别校验 + `CUSTOMER_CONFLICT` |
| C-06 | **关闭** | `endpoints-order:112`「按 `07 §3.5` G1 的**三段白名单**（`C-06`）：`S10` 全字段／`S20` 仅 `faultDesc`+附件+`device{sn,model}`（需 `device:write`）／`S30+` `4103`」 |
| C-07 | **关闭** | `grep -c "quote-part §5.3|§4.1"` = **0**；`§8` 现指向 `§10`/`§11`/`§8`/`§9`/`§5`/`§6`/`§7`/`§12` |
| C-08 | **关闭** | `api-spec:370`「**原则**：凡会 `UPDATE repair_order` 的端点**必须**要求 `expectedVersion` 并 `version=version+1`；不改的**不得要求、也不得递增**」+ 12 行表逐行落实 |
| C-09 | **关闭** | `api-spec:346`「`expires_at = locked_at + 24h` 是**去重窗口**（不是记录寿命）：命中且已过期 → 同事务 `DELETE` 后重插」；`:343` 另加「客户端必须用 UUID，**严禁跨 24h 窗口重试同一 key**」 |
| C-10 | **关闭** | `api-spec:247` 第 **35** 码 `quote:reject:self`（仅 `CUSTOMER`）＋`:249` 三个 `*:self` 不进 `sys_menu`；`quote-part:121`「`quote:confirm`（员工）**或** `quote:reject:self`（CUSTOMER，校验 `order.customer_id`）」 |
| C-11 | **关闭** | `quote-part:288-310` releases ①~⑭ 全在（14 项实测）；`endpoints-order:286` `COMPLETE_REPAIR` 前置改「**台账聚合为空**（`part_usage.reserved_qty` 是累计值**不得当判据**）」+ SQL；`:341` N5 同改 |
| C-12 | **关闭** | `qc-report:219`「**`0 < size_bytes ≤ 10MB`**（`C-12`：`size=0` 或 `>10MB` 一律写库前 `400`，不得让 `ck_att_size` 冒成 `500`）」 |
| C-13 | **关闭** | `endpoints-order:25`「三类单号（`WX`/`WG`/`SH`）**共用 `branch` 单一计数器**，靠前缀区分故唯一（`C-13`）」+ `UPDATE branch SET seq_value = IF(seq_date = CURDATE(), …)` 原文 |
| C-14 | **关闭** | `api-spec:33` 全局口径「所有"必幂等"的写端点**必填**，长度 **8~32**，字符集 `[A-Za-z0-9_-]`；**与 `Idempotency-Key`（8~64）是两个东西，不得互替**」→ 各端点 ④ 只需写"必填"，长度由全局约束兜住 |
| C-27 | **关闭** | `grep -c "biz_type=4" endpoints-order` = **1**（仅 `warranty-decisions.WAIVED`）；`:234/238/293` 三处均为「**首版不支持减免**，`biz_type=4` 唯一语义 = 保修特批，不得复用为减免凭据」；`REFUSE_REPAIR` 失败码只剩 `4101/4103`，`4107` 与"不可达的 400 分支"已删；`V9-5` 登记"`approval_record` 无 `purpose`/`amount`" |
| C-28 | **关闭** | 三处同源 SQL：`api-spec:429`、`endpoints-order:285`、`:300`「`UPDATE quote_version SET status=3, confirmed_by=:operator, confirmed_at=NOW(3) WHERE id=:vid AND status=2`」+「缺一列必 `ck_qv_confirmed`→`3819`→`500`」；测试名 `shouldWriteConfirmedByAndAtInSameUpdate`、`shouldRejectConfirmWhenZeroRowsAffected` |
| C-29 | **关闭** | `§8` = **37** 行（实测）；`quote-part §12` 正文 + `§13` 偏差自查；`scope=part:release` 已在 `08 §3`（16 值，与 `§5.2` `diff` 为空）；`reasonCode` 省略默认 `4`、`reasonCode=4` 时 `reasonNote` 必填 → `ck_pst_reason` 不为空 |

**统计：17 条中 17 关闭、0 部分关闭、0 未关闭。**

### 8.4 仍未关闭项

| 级别 | 条数 | 说明 |
|---|---:|---|
| P0 | **0** | `C-30`（`SUBMIT_DIAGNOSIS` 死锁）**已修**：`endpoints-order:284`「**不要求报价已就绪**（`C-30`：报价在 `S30` 才可创建，若作前置则 `20↔30` 闭环死锁；本处**有意偏离** `07 V2` 原文，且 `07 V2` 已同步修正）」；`07-domain-arch.md:118` 已一致 |
| P1 | **0** | `C-36`（`biz_type=1` 口径并存）**已修**：`qc-report:234` 补「终态 owner = `diagnosis_revision.id`；`0`/`order.id` 为中间态」 |
| P2 | **0** | `C-14`（`requestId` 长度）由 `api-spec:33` 全局口径兜住；`C-18` timeline ④ 已改为「可选 `eventType`（多值过滤）…不支持 `sort`/`order`（→ `400`）」；`C-31` 注已改「矩阵 32 行 = 注册表 **35 − 3** 个 `*:self`」；`C-32` 建单 ④ 已注明「`customerId` **不在此列**（合法入参）」；`C-33` 诊断 ⑦ 已改「`0` 或 `order.id` **→ 新 `revision.id`**」；`C-34` 已改 `warranty_status IN (1,3)`；`C-35` 由 `:219` 的"4 个 reason 见 §3.1 表"指针关闭 |

**是否影响"下一轮可直接开工"：不影响（契约侧 0 阻塞）。** 唯一阻塞不在契约：**`V9` 种子 RBAC**（种子 13 码、`TECH` 缺 `diagnosis:write`，非 `admin` 账号一律 `403`），属 `T-P104`。
另：我 R2 提的 R-7（24h 后重放会造成重复单据）也已被采纳写进 `api-spec:343`（UUID + 严禁跨 24h 重试）。

### 8.5 矩阵更新后的条数与覆盖

```console
$ grep -cE '^\| M-[A-Z]+-[0-9]+[a-z]? \|' docs/api/api-acceptance-matrix.md
199
$ grep -oE '^\| M-[A-Z]+-[0-9]+[a-z]? ' docs/api/api-acceptance-matrix.md | sort | uniq -d
（空 —— 无重复场景）
```

- **199 条 / 37 个端点**（全部有正文覆盖）：正例 62 / 反例 94 / 幂等 14 / 并发 13 / 其余 16（不变量与 DB 级、NFF 六条分项）
- **`parts/releases`（第 37 个端点）**：`M-PRT-10~14` 共 5 条 —— 正例 1（只减 `qty_reserved`、`qty_on_hand` 不变、`part_usage` 0 行变更）／反例 2（状态 `4101/4102`；`qty>未结预留 → 4201` 且 0 流水、`reasonCode` 越界 → `400`）／幂等 1（同 `requestId` 重发只 1 条流水）／并发 1（两请求抢同一 `qty_reserved`，恰 1 成功、另 1 `4201`）；另加跨端点回归 `M-INV-07`（过度预留 → `COMPLETE_REPAIR` 死结是否真解开）
- **`data.reason` 四值各 ≥1 条，且 HTTP 与 reason 写进"期望 HTTP/code"列**：`IDEMPOTENCY_IN_PROGRESS`(409)→`M-IDP-13`；`IDEMPOTENCY_KEY_REUSED`(422)→`M-IDP-12`；`BIZ_KEY_CONFLICT`(422)→`M-IDP-14`；`CONCURRENT_INSERT_CONFLICT`(409)→`M-CC-10`（`uk_qv_active`）/`M-CC-07`（`uk_qc_order_round`）
- **`C-03/C-04` 涉及的行已按新语义改写**：`M-IDP-07/08` 由"第 2 次 422/KEY_REUSED"改为"**200 回放**（先读流水、参数一致）"；`M-CC-10` 改为 `409 + CONCURRENT_INSERT_CONFLICT`；新增 `M-IDP-14` 专测 `BIZ_KEY_CONFLICT`
- `v1 §12` 的 18 条：18/18 有落点（`#19→M-IDP-12`、`#20→M-IDP-13`，映射表已修正）

---

## §9 `-R3` 终审（基准 = **第 9 版冻结终版**）

**9.1 冻结身份**（4/4 与 team-lead 给的基准逐字符一致，行数一致；共观测 9 个版本）
```console
$ sha1sum docs/api/*.md
46b777ec22c88527f4336ccc7cf47a835fe182eb  api-spec(584)   158a2eec7bf68a4732790fc9ecdf05d1cd1df77d  order(357)
6db9dc4a9c1fa43e65d39da31c98200c6ac8bdfe  quote-part(319) 983723715a36ebbdd10394103d0cacbeeacbef21  qc-report(253)
```
**9.2 P0/P1 裁决：2/2 关闭**
| ID | 裁决 | 锚点 |
|---|---|---|
| **C-30**（P0 死锁） | **关闭** | `order:284`「**不要求报价已就绪**（`C-30`：报价在 `S30` 才可创建，若作前置则 `20↔30` 闭环死锁；本处**有意偏离** `07 V2`，且 `07 V2` 已修正）」；`grep -c "quote_status ∈"` 两文件 = **0** |
| **C-36**（P1 单码双 owner） | **关闭** | `qc-report:230` 表题改「**含三态说明**」；`:234`「**终态 owner = `diagnosis_revision.id`**；`0`/`order.id` 是**中间态**…**N3 只在改绑后成立**」；`grep -c "不是 order_id"` = **0** |
**9.3 七条 P2 + `§5.3`：8/8 关闭**
| 项 | 锚点 |
|---|---|
| `requestId` 建单必填 | `order:21`「`requestId 必填 8~32`」 |
| timeline 可判定 | `order` timeline ④「排序**固定** `operated_at ASC, id ASC`；**不支持** `sort`/`order`（→`400`）」 |
| `§4.2` 计数注 | `api-spec:289`「矩阵 32 行 = 注册表 **35 − 3** 个 `*:self`」 |
| `customerId` 移出禁止项 | `order:21`「`customerId` **不在此列**（二选一的合法入参）」 |
| 诊断改绑源 | `order:135`「`0` 或 `order.id` **→ 新 `diagnosis_revision.id`**」 |
| `WAIVED` 应收 | `DELIVER` 公式「`(warranty_status IN (1,3)) ? 0 : …`」（实测 2 处：公式 + ⑩ 说明） |
| `§3.1` 四 reason 列全 | `api-spec:183` 409 行含 `IN_PROGRESS`+`CONCURRENT_INSERT_CONFLICT`；`:184` 422 行含 `KEY_REUSED`+`BIZ_KEY_CONFLICT` |
| `§5.3` UUID / 禁跨窗口 | `api-spec:343`「**必须用 UUID**，**严禁跨 24h 窗口重试同一 key**（否则=新请求→重复单据）；失败重试换新 `requestId`」（R-7） |
**9.4 最终未关闭：P0 = 0 / P1 = 0 / P2 = 0**
**9.5 矩阵与结论**
- 矩阵 **200 条 / 37 端点**（`uniq -d` 空）：`M-ACT-19` 改为 **`C-30` 回归用例（期望 200/0）**；`M-ORD-06` 补"缺 `requestId` → `400`"；新增 `M-ACT-21`（`WAIVED` 单 `DELIVER` 应收 = **0**）。
- **结论：契约现为 `0 P0 / 0 P1`，可支撑第一批后端实现。** 唯一前置不在契约：`V9` 种子 RBAC（`TECH` 缺 `diagnosis:write`，非 `admin` 一律 `403`），属 `T-P104`。
- 本轮仍**零动态测试**（未连库、未跑迁移）；`G-05` 仍为"代码已修、篡改态未复验"。
