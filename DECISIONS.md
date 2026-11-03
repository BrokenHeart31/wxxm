# DECISIONS.md · 现行有效决策（ADR）

> **只放现行有效的决策**。被取代的移入 `docs/archive/decisions/`，正文留一行 `ADR-xxxx → superseded by ADR-yyyy`。
> 每条必须含：`Status / Date / Context / Decision / Consequences / 排除了什么`。规模预算 ≤ 300 行。
> **Status 语义**：`Accepted`＝现行约束，违反须先改本文件；`Proposed`＝建议，未获用户确认；`Superseded`＝已被取代；`Rejected`＝明确不采用（防反复提出）。

---

## 已归档索引（`superseded` / 失效，原文在 `docs/archive/decisions/`）

> `0001→0020`（后端栈）· `0005`（不建 overview）· `0009→0028`（前端不并存双 UI 栈）· `0013`（临时 Git 身份）· `0014→0029`（3D）· `0015→0030`（小程序）· `0027→0032+0036`（报告快照）· `0002`/`0012`/`0026`/`0029`/`0030`（后置阶段，`T-P104` 归档）。**正文不再重复**；需要细节查归档文件。
> `0010`（前端端口）/`0016`（凭据）/`0018`（后端端口）/`0019`（禁 `ai` 命名）/`0028`（UI 分阶段）/`0033`（表计数）：**已落地为事实或被长期规则覆盖**，2026-10-28 P2 前归档 → `docs/archive/decisions/deferred-0010-0016-0018-0019-0028-0033.md`。**状态仍为 Accepted**，仅移出正文省预算。

## ADR-0003 · 状态机：继承机制，重设值域（**已落地，正文归档** `docs/archive/decisions/implemented-0003-0004.md`）
- **Status**: Accepted · **Date**: 2026-10-27 · 实现：`OrderStateMachine`（13 码/17 边，`T-P214`）。
## ADR-0004 · 规则判定：闭集白名单矩阵 + BigDecimal，禁止规则引擎（**已落地，正文归档** 同上）
- **Status**: Accepted · **Date**: 2026-10-27 · 实现：`WarrantyEngine`（七组 `W-01`~`W-07`，`T-P106`）。

## ADR-0006 · 单一 DDL 真相：只保留迁移链
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游 `_reference/lims/db/init` 与 `_reference/lims/db/migrations` 双轨，导致 `sample_info.void_status` 只存在于 V8 而未回落 init（`docs/audit/03-data-and-test-audit.md` D-1），走 init 建库会 `Unknown column`。
- **Decision**: 新项目只用 `db/migrations/V*.sql` 一条链，禁止并行"全量建表脚本"；每个迁移幂等 + 末尾 `SELECT ... should_be_N` 自检；关键前提用 `SIGNAL SQLSTATE '45000'` fail-loud。
- **Consequences**: 不会再出现"两条建库路径不一致"；迁移文件会变多（用编号纪律管理）。
- **排除**: init + migrations 双轨（已被证明必然腐化）。

## ADR-0007 · 逻辑删除用 `deleted_at DATETIME(3) NULL`（**已落地，正文归档** `docs/archive/decisions/implemented-0007-0008.md`）
- **Status**: Accepted · **Date**: 2026-10-27 · 唯一键写法已由 `ADR-0038` 细化为 `active_flag` 生成列。
## ADR-0008 · 记忆职责唯一 + 四类证据分级（**已落地，正文归档** 同上）
- **Status**: Accepted · **Date**: 2026-10-27 · 现行条文化为 `AGENTS.md §3.1/§3.2`。

## ADR-0011 · 数据权限自建，不假设上游有通用框架（**已落地，正文归档** `docs/archive/decisions/implemented-0011-0017.md`）
- **Status**: Accepted · **Date**: 2026-10-27 · 实现：`DataScope` / `DataScopeResolver` / `OrderAccessGuard`（`T-P107`）。
## ADR-0017 · 本地数据库 `wxxm` / utf8mb4_0900_ai_ci（**已落地，正文归档** `docs/archive/decisions/implemented-0011-0017.md`）
- **Status**: Accepted（用户指定库名）· **Date**: 2026-10-27 · 当前本地开发/测试库为 `wxxm_test`（`ADR-0050`）。

---

# 第二轮评审新增（2026-10-27）

## ADR-0020 · 后端基线升级到 Spring Boot 4.1.2（取代 ADR-0001）
- **Status**: **Accepted** · 2026-10-27 · **正文已归档**（`docs/archive/decisions/implemented-0020-0025.md`）· 现行约束：落地版为 Spring Boot **4.1.2** + JDK 21 + MyBatis-Plus **3.5.18**；`jjwt-jackson` 带入 Jackson 2.21.7 与 Boot 4 的 Jackson 3.1.7 并存，**禁止共用同一个 `ObjectMapper`**；MySQL 驱动 9.7.0。

## ADR-0021 · 状态机四张边表 + 售后事件外置（细化 ADR-0003）
- **Status**: Accepted · 2026-10-27 · **已归档**（`docs/archive/decisions/p1-domain-arch-0021-0036.md`）· 现行约束：VALID / RETURN / ROLLBACK / EXCEPTION 四表分离；`S70/S80` 无正向出边、`S80` 无回退出边；交付后的问题走 `after_sales_case`，不复活工单。

## ADR-0022 · 报价版本化 + 快照 + 授权阈值
- **Status**: Accepted · 2026-10-27 · **已归档**（`docs/archive/decisions/p1-domain-arch-0021-0036.md`）· 现行约束：`quote_version` + `quote_item` + `current_quote_version_id`，不建父表；`CONFIRMED` 不可改，只能新版本；折扣超阈值必须审批。

## ADR-0023 · 配件台账：预留-消耗-退回三态流水
- **Status**: Accepted · 2026-10-27 · **已归档**（`docs/archive/decisions/p1-domain-arch-0021-0036.md`）· 现行约束：`part` / `part_stock` / `part_stock_txn`（只追加、七值闭集）/ `part_usage`；`(order_id, part_id)` 唯一；无批次/序列号列。

## ADR-0024 · 诊断修订而非覆盖
- **Status**: Accepted · 2026-10-27 · **已归档**（`docs/archive/decisions/p1-domain-arch-0021-0036.md`）· 现行约束：实质变更（`material_change=1`）生成新版本并**同事务作废当前报价**、不改订单状态；非实质更正在 S20/S30/S40 允许。

## ADR-0025 · 测试策略：单测离线 + 集成连本地 `wxxm_test`
- **Status**: Accepted · 2026-10-27 · **正文已归档**（`docs/archive/decisions/implemented-0020-0025.md`）· 现行约束：`mvn -o test` 只跑纯单测（不碰 DB）；集成走 `-Pit` 连 `wxxm_test` 并 `@Transactional` 回滚；无 DB 时跳过并打印原因。

## ADR-0031 · 状态机以"动作码"为唯一入口
- **Status**: Accepted · 2026-10-27 · **已归档**（`docs/archive/decisions/p1-domain-arch-0021-0036.md`）· 现行约束：客户端只提交 `action`，每个 action 唯一映射 `(edgeSet, from, to)`；**禁止**传 `targetStatus`；终态判定先于权限判定。

## ADR-0032 · 诊断/报价/报告采用"版本表 + 订单当前指针"
- **Status**: Accepted · 2026-10-27 · **已归档**（`docs/archive/decisions/p1-domain-arch-0021-0036.md`）· 现行约束：只保留版本表（`diagnosis_revision`/`quote_version`/`report_version`）+ 订单 `current_*_id`；历史版本只插入不更新。

## ADR-0034 · NFF 属异常结案：六条前置 + 主管审批
- **Status**: Accepted · 2026-10-27 · **正文已归档**（`docs/archive/decisions/implemented-0034.md`）· 现行约束：`EXCEPTION` 表 `E1 NFF_CLOSE`；前置=状态 30 / `result=NFF` / 证据≥1 / `qc_required=false` / 无已耗件 / 报价未确认 + `order:exception_close` 审批，否则 4104/4105/4107；NFF 不收费、不质检、不生成维修记录。

## ADR-0035 · 金额、并发与幂等基线
- **Status**: Accepted · 2026-10-27 · **已归档**（`docs/archive/decisions/p1-domain-arch-0021-0036.md`）· 现行约束：行级 `DECIMAL(12,2)`、汇总 `DECIMAL(14,2)`、`BigDecimal` + `HALF_UP`；订单 `expectedVersion`；库存条件 UPDATE + CHECK 非负；**不引入** Redis / 分布式锁 / 消息队列。

## ADR-0036 · 报告快照不可变（JSON + SHA-256）
- **Status**: Accepted · 2026-10-27 · **已归档**（`docs/archive/decisions/p1-domain-arch-0021-0036.md`）· 现行约束：签发即冻结 `snapshot_json`/`content_hash`；改原数据不得影响已签发报告；更正只能新版本（`version_no+1`）。

## ADR-0037 · 已交付工单为绝对终态：删除 B6，REOPEN 降级为建单语义
- **Status**: Accepted · 2026-10-27 · **正文已归档**（`docs/archive/decisions/implemented-0037.md`）· 现行约束：`S70` 无任何业务出边（`4102` 绝对拒绝）；`order:rollback:delivered` 已删除；`REOPEN` 是**建单语义**（`POST /api/orders` 带 `sourceOrderId`，原单须 `S80`），不进 `/actions`；交付后纠错走 `after_sales_case` 或双人审批直改，不加状态边。

## ADR-0038 · 逻辑删除下的"活跃唯一"用 STORED 生成列表达
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: MySQL 唯一索引认为 `NULL` 互不相等，`UNIQUE(phone, deleted_at)` 下两条 `deleted_at IS NULL` 的同号行**不会冲突**，约束形同虚设（`ADR-0007` 原写法失效）。
- **Decision**: 统一 `active_flag TINYINT GENERATED ALWAYS AS (IF(deleted_at IS NULL,1,NULL)) STORED` + `UNIQUE(业务键, active_flag)`。同一手法用于 `quote_version`：`active_qv = IF(status IN (1,2),1,NULL)` + `UNIQUE(order_id, active_qv)`，把 Q-I1 变成库级约束。
- **Consequences**: 约束真生效（`【已核实】`8.0.44 第二条活跃行 `ERROR 1062`，非活跃行可多条）；每表多 1 列 1 索引。**验证必须"先删再插"成对执行**，只测插入会得到假绿。
- **排除**: `UNIQUE(phone, deleted_at)`（不生效）；上游 `deleted=id`（类型不一致、隐性约束不可强制）；删除时改写业务键（污染历史）；纯服务层校验（并发必漏）。

## ADR-0039 · 报价模型终局：不建 `quote` 父表
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `ADR-0022` 写三表（含 `quote` 父表），`ADR-0032` 写"不建父表"，两条 Accepted 同时有效属治理缺陷；`07 §5.2` 与 `api-spec §7` 已按 `ADR-0032` 落地。
- **Decision**: `quote_version.order_id` 直挂（`NOT NULL`），无 `quote_id`；当前报价由 `repair_order.current_quote_version_id` + `repair_order.quote_status`（`0=无需`是 `quote_version.status` 表达不了的 NFF 语义）共同定位；不可变由触发器保证：**非草稿即冻结**（`OLD.status <> 1` 时禁改内容列，允许只改 `status`），且**禁止任何状态回到草稿**（`NEW.status=1 AND OLD.status<>1` → `SIGNAL`）；判据必须用 `<>` 而非枚举白名单——枚举本轮已漏 `SENT` 与 `2→1` 两次；补 `void_reason`/`void_note`。
- **Consequences**: 少一张恒等 1:1 空壳表。代价：`quote_status` 与 `quote_version.status` 需同事务同步，该一致性只能服务层 + 集成测试保证。
- **排除**: 保留 `quote` 父表（两份真相）；挂 `quote_id`（校验"版本属于本单"要多绕一层）；只靠 `supersedes_version_id`（无法区分"客户拒绝"与"诊断变更"）。

## ADR-0040 · 统一幂等表 `idempotency_record`（表数口径 24）
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `api-spec §1` 承诺"所有 POST 幂等"，但载体只有 `order_status_log(order_id,request_id)` 与 `part_stock_txn.biz_key`；**建单时还没有 `order_id`**，且缺 `request_hash`（挡不住同键不同体）与 `response_body`（回放不出首次响应）。`/diagnoses`、`/quotes`、`/qc`、`/reports`、`/after-sales-cases` 全部裸奔。
- **Decision**: 新增基础设施表 `idempotency_record`：`UNIQUE(scope, idem_key)`，列含 `request_hash CHAR(64)`、`status`(PROCESSING/SUCCEEDED/FAILED)、`response_code`、`response_body JSON`、`resource_type/id`、`locked_at`、`expires_at` + 审计四字段。语义：同键同 hash → 回放首次 `code`+`body`（`PROCESSING` → `4202`）；同键不同 hash → `4202`；**只落成功**；与业务记录**同一本地事务**（事务开头插 `PROCESSING`，靠唯一索引锁等待串行化）；`expires_at=+24h`，应用侧 `@Scheduled` 物理清理 7 天前记录（**不设 `deleted_at`、不建 MySQL `EVENT`**）。同时删除 `order_status_log.UNIQUE(order_id,request_id)` 改普通索引。
- **Consequences**: "所有 POST 幂等"从承诺变为可验证事实；代价是多一张表与每次写多两条语句。同一键并发会阻塞在锁等待（本就应返回首次结果）。
- **排除**: 只给 `order_status_log` 加列（建单无解，且让只追加流水兼幂等）；幂等放 Redis（`ADR-0035` 禁止）；失败也落记录（引入"先清理才能重试"负担）。

## ADR-0041 · 配件流水七值闭集与方向语义
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `07 §4.3` 写 6 值含 `RELEASE`/`ADJUST` 缺 `SCRAP`；`ADR-0023` 写 5 值含 `SCRAP` 缺 `RELEASE`/`ADJUST`。`RELEASE` 是"取消/作废释放预留"的必需语义（B2/B3/E4/D-I4 四条路径都用），`SCRAP`（报废）与 `ADJUST`（盘点）不可合并。
- **Decision**: 闭集 7 值：`1 IN`(+在手)、`2 RESERVE`(+预留)、`3 RELEASE`(−预留)、`4 CONSUME`(−在手−预留)、`5 RETURN`(+在手)、`6 SCRAP`(−在手)、`7 ADJUST`(±在手)。硬规则：`qty` 一律正数绝对值（`CHECK qty>0`），方向由 `txn_type` 决定；仅 `ADJUST` 允许 `order_id IS NULL`（用 `CHECK` 约束）；`RELEASE/RETURN/SCRAP/ADJUST` 必须填 `reason_code`，`SCRAP/ADJUST` 必须有 `approval_id`。
- **Consequences**: 四条"释放预留"路径有专有枚举值，`qty_on_hand` 不再被虚增；损耗与记账修正可分离。代价是单测矩阵 7 值 × 前置状态。
- **排除**: 合并 `SCRAP`+`ADJUST`（丢失损耗 vs 记账错误之分）；删 `ADJUST`（盘亏无法表达）；加 `TRANSFER`（首版单网点无场景）；用负 `qty` 表方向（对账 SQL 要写 `CASE`）。

## ADR-0042 · 数据字典口径：快照可追溯、不可变触发器、金额分级与列类型
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `R-I2` 要求报告快照可追溯到诊断/报价/质检，但 `report_version` 只有 JSON 内字符串，无法 join 与完整性校验；`ADR-0036` 没定不可变的实现层；`ADR-0035` 的 `DECIMAL(12,2)` 对汇总列不够（行金额上界 ≈ 9.99999e9，100 行汇总到 1e12 必溢出）；`07 §4.2` 未规定折扣在计税前还是后。
- **Decision**: ① `report_version` 补可空列 `diagnosis_revision_id`/`quote_version_id`/`qc_check_id`/`supersedes_version_id`；② `content_hash` 规范化 7 条（key 按 UTF-8 字节序、无缩进、金额定 2 位小数字符串、时间 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`、**空值省略 key**、数组保序、字符串 NFC）；③ "已签发/已确认不可变"用 `BEFORE UPDATE`/`BEFORE DELETE` 触发器，条件用**非草稿即冻结**（`OLD.status <> 1`）+ **禁止回到草稿**（`NEW.status=1 AND OLD.status<>1`）两条独立判据；**禁止用枚举白名单**（本轮实测：只判 `ISSUED` 会留下"作废后仍可改"，枚举 `(3,5,6)` 又漏了 `SENT` 原地改价）；④ 金额两级：行级 `DECIMAL(12,2)`、汇总/收款级 `DECIMAL(14,2)`（单价 ≤ 999,999.99、数量 ≤ 9,999.99、每报价 ≤ 100 行）；⑤ **折扣先于计税**（税基 = 实收）；⑥ 时间一律 `DATETIME(3)` + `Asia/Shanghai`，**应用赋值为主 + DDL `DEFAULT CURRENT_TIMESTAMP(3)` 兜底，`updated_at` 不用 `ON UPDATE`**；⑦ 布尔列用 `TINYINT` + `CHECK (col IN (0,1))`，**不用 `TINYINT(1)`**（Connector/J 9.7.0 的 `tinyInt1isBit` 默认 true 会映射成 `Boolean`）。
- **Consequences**: `R-I1` 有可复现验证；金额不再静默溢出；不可变不依赖 Service 自律。代价是触发器需随迁移维护，`ERROR 1644` 要由应用翻译成 `4102`/`4105`。
- **排除**: 只用 JSON 内字符串（无法 join）；纯应用层不可变（Mapper 直写可绕过）；用 `CHECK` 代替触发器（`CHECK` 不能引用 `OLD`）；触发器只判 `ISSUED`（已实测的漏洞）；汇总沿用 `12,2`（溢出）。

## ADR-0043 · 迁移工具与唯一迁移链：Flyway 12.4.0 + `db/migrations/`
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `ADR-0006` 只规定"只保留迁移链"，未定工具。需要校验和、已执行/待执行识别、漂移检测，且必须与 P1 的 `spring-boot-starter-flyway` 同源，否则将来集成时版本分叉。
- **Decision**: 选定 **Flyway 12.4.0**（= `spring-boot-dependencies-4.1.2` 托管版本，Apache-2.0），迁移目录 `db/migrations/`，由 `db/` 下的 `flyway-maven-plugin` 驱动；**显式 `<encoding>UTF-8</encoding>` + JDBC `characterEncoding=utf8`**（GBK 平台会读坏中文 COMMENT，已实测）。**禁止**再建 `schema.sql`、手写初始化脚本或第二套迁移链。
- **Consequences**: 迁移历史可追踪、可识别校验和不匹配；P1 后端直接复用同一目录与同一版本。代价：改结构必须新增版本文件，已执行文件视为不可变历史。
- **排除**: Flyway 13.x（与 Boot 4.1.2 托管版本分叉）；手写 `schema_version`（无校验和、无法识别漂移）；Liquibase（新 DSL，无额外收益）。

# 第五轮：API 契约层（2026-10-27 `T-P103`，契约见 `docs/api/api-spec.md`）

## ADR-0044 · HTTP 状态分层、幂等冲突语义与权限码注册表
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `AGENTS.md §6.2` 只规定"安全层返回真 401/403、业务异常可 HTTP 200 + body.code"，未覆盖并发冲突与幂等冲突；`api-spec v1` 把所有失败都塞进 200，导致"版本过期可重试"与"请求构造错误不可重试"在客户端无法区分。权限码散落在 `api-spec`、`07`、`db/seed` 三处且互不相同（种子 13 个 vs 契约 32 个进 `sys_menu`），无唯一权威。
- **Decision**: ① **两层分工**：HTTP 状态表达"协议/身份/并发"结果，`code` 表达业务语义。业务规则拒绝（终态、非法边、前置不满足、库存不足、退款超限）一律 **HTTP 200 + `code≠0`**；`409` 仅用于并发冲突（`4106` 版本不匹配、`4202` 幂等处理中），`422` 仅用于"幂等键已用于不同请求体"，`400/401/403/404/500` 语义不变。② **不新增业务码**：幂等两种冲突统一 `4202`，靠 `data.reason`（`IDEMPOTENCY_IN_PROGRESS` / `IDEMPOTENCY_KEY_REUSED`）机器可判别；前者配 `Retry-After: 1`。`request_hash` 统一按 `09 §1.7` 规范化后取 `SHA-256(method\npath\nbody)`。③ **权限码唯一权威**为 `docs/api/api-spec.md §4` 注册表；`db/seed` 的 13 个码是演示骨架、与契约不一致，**必须在 `T-P104` 用 `V9` 补齐 `sys_menu`/`sys_role_menu`**；`CUSTOMER` 是主体类型（小程序令牌 scope），**不是** RBAC 角色。
- **Consequences**: 前端拦截器按 `HTTP + code + data.reason` 三分支（成功 / 提示 / 退避重试 / 报缺陷），禁止"HTTP 200 即成功"；错误码保持稳定，不因语义细分膨胀。代价是 `V9` 成为后端权限落地的前置阻塞项。
- **排除**: 全量语义化 4xx（业务拒绝与请求错误混为一谈，且违反 `AGENTS.md §6.2` 已 Accepted 的约定）；新增 `4203`（与 `ADR-0040`/`08 §3` 的"复用 4202、不新增凑数码"冲突）；把 `CUSTOMER` 塞进 `sys_role`（客户不是内部岗位，会把 RBAC 与主体类型混为一谈）。

# 第六轮：数据库权限收敛（2026-10-28 `T-P111`，设计见 `docs/design/10-rbac-v9-design.md`）

## ADR-0045 · RBAC 基础数据由版本化迁移拥有（`V9` vs `R__` 所有权）
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: `ADR-0044 ③` 定了"权限码唯一权威是 `api-spec §4`，由 `V9` 补齐"，但没定 `V9` 与 `R__seed_reference.sql` 谁写 `sys_role`/`sys_menu`/`sys_role_menu`。Flyway 同一次运行里**版本化迁移先跑、可重复迁移后跑**，两者会二次触碰同一批数据；且全新库上 `V9` 执行时 `R__` 尚未运行。
- **Decision**: `sys_role`(7) / `sys_menu`(37 = 5 目录 + 32 权限行) / `sys_role_menu`(111 授权对) **三者全部由 `V9__rbac_reconcile.sql` 拥有**；`R__` 删掉这三段 INSERT、只保留只读断言。否决"留在 `R__`"的两条硬理由：① 全新库上 `V9` 执行时 `sys_role` 是空表，无 role_id 可引用；② 生产 `locations` 不含 `db/seed`，权限矩阵若留在 `R__`，**生产将永远没有角色与权限点**——RBAC 是结构等价物，不是演示数据。收敛方式为"集合差 + 白名单"（只删"实际 ∖ 期望"且经白名单确认的行），**禁止**清空重建。
- **Consequences**: 全新库与存量库（`V1–V8` + 旧种子 → 增量 `V9`）的终态按 `(role_code, perm_code)` 与 `perm_code` 集合逐码一致（判据只认集合，不认 id）；代价是 `V9` 同时承担"纠错 + 补缺 + 收敛"三职，脚本较长且必须自身可重跑。
- **排除**: 权限矩阵留在 `R__`（生产无权限数据 + 全新库无 role_id）；只让 `V9` 补 `sys_menu` 而角色仍归 `R__`（同上）；清空 `sys_menu`/`sys_role_menu` 后重灌（掩盖差异、丢授权历史）。

## ADR-0046 · 附件单归属采用"`biz_id` 三态哨兵"（方案 A）：数据库只保证单值，不保证语义
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: `api-spec §1.1` 已冻结 `biz_type=1` 的三态生命周期（`0` 暂存 → `order.id` 订单池 → `diagnosis_revision.id` 诊断证据）与"任一时刻只有一个 owner"。但 `biz_id` 是多态列，普通外键指不到两张表，`CHECK` 也不能跨表校验。可选只有"零 DDL + 服务层校验"与"新增 `attachment_ref` 归属表 + 部分唯一索引"。
- **Decision**: 选**方案 A（零 DDL）**：迁移注释固化三态语义，绑定一律走单语句 CAS `UPDATE attachment SET biz_id=:to WHERE id IN (...) AND biz_id=:from AND uploaded_by=:me AND biz_type=1`，影响 0 行 → `403`；所有权/跨单/权限校验留在服务层，由反例测试固化。**方案 B 排除**：需新增表 + 双写 + 改已冻结契约 + 改验收矩阵，而它同样无法保证 `owner_id` 指向的行存在或属于本单，收益仅"多归属可查"，对本场景无新增保证。
- **Consequences**: **数据库保证** ① `biz_id` 单列单值——"同一附件不同时属于订单池与某诊断版本"由列的单值性成立；② CAS 的"判定 + 写入"是单语句原子操作，并发认领至多一方成功。**数据库不保证**：`biz_id` 指向的行存在、属于本单/本网点、转换方向合法、调用方有权限、同 `sha256` 不重复入库（`idx_att_sha` 是普通索引）。**因此不得宣称"数据库已保证单归属语义"。**
- **排除**: 新增 `attachment_ref` + 部分唯一索引（爆炸半径大且仍不保证引用完整性）；靠触发器兜业务归属（读不到"本单"语义，且本轮明令不得以"加个触发器"宣称归属问题已解决）。

# 第七轮：后端公共骨架与开发期口令（2026-10-28 `T-P104` / `T-P112`，验证见 `docs/test/2026-10-28-t-p104-backend-skeleton.md`）

## ADR-0047 · 开发期口令分两层：演示口令与测试口令互不混用
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: 种子 `password_hash='CHANGE_ME'` 不是合法 BCrypt（登录必 401，刻意）。但演示要能登录、测试要可复现——两类混用会与"秘密不进仓库"直接打架。
- **Decision**: **演示口令**（人工联调）：只经环境变量 `WXXM_DEV_USERS` / `WXXM_DEV_PASSWORD` 由 `DevCredentialService` 置备，口令与哈希**均不入库不入日志**；只更新既有账号（不建号，避免 `R__` 的 5 行断言漂移）；七道闸门＝prod profile / 未启用 / 口令策略（拒 `CHANGE_ME` 与弱口令）/ `SELECT DATABASE()` 库名断言 / 账号存在 / BCrypt(10) / 不落日志。**测试口令**（自动化）：夹具自建 `it*` 账号 + 公开测试口令常量，`@Transactional` 回滚。
- **Consequences**: 仓库零凭据、演示口令由使用者自设；代价是首次联调必须先跑一次置备（否则一律 401）。
- **排除**: 种子写死可用密文（等于公开口令）；两类共用同一口令（泄密面＝测试代码）；置备时建号（破坏种子行数契约）。

## ADR-0048 · 令牌策略：权限码进 claims，/auth/me 实时查库
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: 契约 §2 定"无状态 JWT、最坏 30 分钟吊销延迟"；§2.1 `me` 第 5 项又要求 `perms` 每次实时查库。两处必须同时成立。
- **Decision**: ① 端点方法级鉴权（`@PreAuthorize`）用令牌 claims 里的 `perms[]`（快路径，≤30 分钟生效延迟，契约已披露）；② `GET /api/auth/me` **每次实时查库**重算 roles/perms，且拒绝客户端传 `userId`；③ access 30 分钟、refresh 7 天轮换、服务端不存旧摘要、**不实现令牌吊销表**。**refresh 按契约 §2 / §2.1 实现**——任务书"契约未定义"与 §2/§2.1 冲突，以契约为准并在此留痕。
- **Consequences**: 权限变更对 API 授权 ≤30 分钟、对 UI 立即可见；被窃 refresh 在 7 天内可用（首版接受，`V9-6`）。
- **排除**: 每请求查库（与"无状态"矛盾、每请求多 3 次 JOIN）；只认 claims（`/me` 不实时，违反 `M-AUTH-07`）；不做 refresh（契约已定义，跳过即违约）。

## ADR-0049 · 统一错误出口 + 409 由"条件更新 0 行"产生
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: 要求单一出口；而 MP `OptimisticLockerInnerInterceptor` 的失败路径是**返回 0 不抛异常**，与契约"0 行 → 409 + 4106"不同构。
- **Decision**: ① 异常一律经 `RestControllerAdvice` 翻译（业务拒绝＝HTTP 200 + code；409＝`ConflictException`；422＝`KeyReusedException` + `data.reason`），service **不返回 Result 对象**；② 骨架期**不用** MP 乐观锁插件，统一"手写 `WHERE version=?` 条件更新 + 影响 0 行即抛 `ConflictException`"；③ 500 只回 traceId，堆栈只进服务端日志。
- **Consequences**: 切片测试对象单一；409 判据是受影响行数，不依赖插件内部行为。
- **排除**: service 返回 Result 与抛异常并存（两套风格）；依赖 MP 乐观锁插件（0 行静默成功）。

## ADR-0050 · 后端集成测试沿用 wxxm_test（不新建 wxxm_it）
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: 任务书建议选 B（新建 `wxxm_it`）。但 `migrate.sh` 硬断言库名 `wxxm_test`（`db/README.md §6`），本轮 `db/**` 冻结且"唯一迁移入口"是 P0——选 B 只能改 `db/**` 或绕过脚本直调 `flyway:migrate`，两者都违规。
- **Decision**: 选 **A**：集成测试连 `wxxm_test`；能回滚的一律 `@Transactional`；确需提交的夹具（真 socket 用例）用 `itlive_*` 前缀 + `@AfterEach` 显式清理；**禁止**与 `db/verify` 同时运行（窗口互斥沿用 `db/README.md §9-14`）。
- **Consequences**: 与撞库风险共存，由"夹具自建 + 事务回滚 + 串行执行"三重约束兜住；`T-P113` 建专用账号后可升级为 B。
- **排除**: 改 `migrate.sh` 支持任意库名（本轮冻结，且放宽断言会让误连 `lims` 成为可能）；`-Ddb.name=wxxm_it` 绕过脚本（P0 禁令）。

## ADR-0051 · 后端骨架的运行期安全默认值（缺配置即失败）
- **Status**: Accepted · **Date**: 2026-10-28
- **Decision**: ① `WXXM_JWT_SECRET` 缺失或 <32 字节 → `JwtService` 构造即抛异常、启动失败（不提供默认密钥）；② `DB_PASSWORD` 只走环境变量，`application.yml` 不写任何缺省口令；③ 默认连接串**只允许** `wxxm_test`，`wxxm` / `lims` 不得出现在默认值或注释示例中；④ 启动时只读校验 `flyway_schema_history`（缺失或有 `success=0` → 拒绝启动），`spring.flyway.enabled=false` 保证启动不迁库。
- **Consequences**: 新环境首次启动必然"红着失败"，错误信息点名缺哪个变量/哪张表；杜绝静默降级成不安全默认模式。
- **排除**: 代码里给默认密钥/空口令（等于无认证）；启动自动迁移（形成第二入口、checksum 漂移）。

# 第九轮：P2 前置契约裁决（2026-10-28 架构师，设计与任务图见 `docs/design/11-p2-core-loop-arch.md`、增量见 `docs/design/12-p2-contract-deltas.md`）

## ADR-0052 · 非法状态迁移返回真实 HTTP 400（收窄 `ADR-0044 ①`）
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: `ADR-0044 ①` 把"业务规则拒绝"整体定为 HTTP 200 + `code≠0`，使"非法状态迁移"与"业务前置不满足"落在同一层；用户明确要求"所有非法状态迁移必须返回真实 HTTP 400"。两者必须正式协调，且不得靠某个 Controller 私自返回 400 实现（否则其余路径仍 200，客户端无法依赖）。
- **Decision**: ① **判据唯一且可机械检查**：只需 `(action, 当前 status)` 就能判定"这条迁移不合法"的 → 归**非法状态迁移 = HTTP 400**（边不匹配 / 跳阶段 / 越级 / 重复动作 / 用错 action 走同一起终点 → `4101`；终态 `S70`/`S80` 收任何动作 → `4102`）；需要读其它业务数据才能判定的 → 仍归**业务前置不满足 = HTTP 200 + `code`**（`4103/4104/4105/4107/4108/4201`）。② **范围只到迁移入口**：`ADR-0031` 已定状态迁移唯一入口是 `POST /orders/{id}/actions`，故本条 ≡"`/actions` 的 `4101`/`4102` 返回 400"；非迁移端点的 `41xx`（`/diagnoses` 的 `4101`、`PATCH` 与报告的 `4102`）**保持 200**。③ 信封不变 `{code,msg,data}`，`code` 沿用 `4101/4102`（**不新增码**），`data` 必须含 `currentStatus` 与 `allowedActions[]`（终态时 `allowedActions=[]`、`terminal=true`）。④ 必须由**单一异常出口** `GlobalExceptionHandler` 翻译（新增 `IllegalTransitionException`/`TerminalStateException` → `badRequest()`）；**禁止** Controller 自行 400、**禁止**把 `BusinessException` 整体改 400、**禁止**保留 `BusinessException.illegalTransition(...)`（200 版后门）。⑤ 校验顺序不变（幂等→404→终态→权限→边合法→`expectedVersion`→前置），故"终态先于权限"、"边非法先于版本冲突"（`S10`+`PASS_QC`+过期版本 → 400 而非 409）。
- **Consequences**: 客户端可用 HTTP 区分"迁移写错（400，不重试）"与"前置未满足（200+`code`，补齐后可重试）"；代价是 `4101/4102` 出现双 HTTP（`/actions`=400，非迁移端点=200），与 `4202` 的 409/422 双 HTTP 同构，须在契约写明。`AGENTS §6.2` 需加"非法状态迁移例外"一行（本轮只给 patch，由收口人应用）。
- **排除**: 全量把业务异常改 4xx（混同前置与迁移，违反"错误码稳定"）；只在一个端点返回 400；新增 `4109` 专用码（与 `ADR-0040`/`08 §3` 的"不新增凑数码"冲突）；把非迁移端点的 `41xx` 也改 400（那些端点不改 `status`，语义不成立）。
- **不改**: `ADR-0044 ②`（幂等 `4202` 的 409/422、`data.reason`、`Retry-After`）与 ③（权限码唯一权威、权限不足真实 403）**一字不动**。

## ADR-0053 · `sys_menu.status` 只管渲染，`sys_role.status=0` 授权整体失效
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: `STATUS.md R17` 记录"`sys_menu.status=0` 语义未定义"，`T-P107` 要求写死。现状 `RbacMapper` 两条 SQL **都不过滤** `sys_menu.status`/`sys_role.status`，且已有反例测试 `shouldLoadPermsOfDisabledMenu`（`AuthFlowIT.java:219`）把"停用菜单仍加载权限"当预期。若两者都参与鉴权 → 在 UI 里制造"关掉一个按钮就撤掉 API 权限"的隐式耦合；若两者都不参与 → "停用角色"这个动作**完全没有效果**，是真实后门。
- **Decision**: 选 **A**。① `sys_menu.status` **只管前端菜单/按钮渲染，不参与鉴权**——权限码只来自 `sys_role_menu` + `sys_menu.perm_code`（该表同时存目录 `menu_type=1/2` 与权限点 `3`，把 `status` 读成"权限开关"是把两件事混成一个字段）。② `sys_role.status=0` → **该角色授权整体失效**：`RbacMapper` 两条 SQL 均加 `JOIN sys_role r ON r.id = ur.role_id AND r.status = 1`。③ 已有反例测试**断言不变、改名升格为正例**（实现名 `shouldStillLoadPermsOfDisabledMenuRow`；`T-P115` R2 的 `QA115R2-D01` 已把本条原拟名 `…BecauseStatusIsUiOnly` 更正为实际名），并**成对新增**两条：停用角色 → `perms` 为空且接口 403；停用菜单 → `/auth/me` 仍含该权限码且 `GET /api/parts` 仍 200（**用真实业务接口而非 `/probe` 探针**——探针属 `R24` 待删，不该被新测试依赖）。
- **Consequences**: "停用角色"在 DB 层立即生效（`GET /auth/me` 实时，`ADR-0048`）；API 侧仍受 claims 影响，最坏 30 分钟（`ADR-0048` 已披露）。代价：`V9` 之后若有人想用 `sys_menu.status=0` "临时禁用某接口"会失效——必须用"删 `sys_role_menu` 授权"表达，语义更准。`api-spec §4.2` 加一行状态位语义注（不改注册表 35 码 / 矩阵 32 行）。
- **排除**: B（两者都参与鉴权：让渲染状态变成鉴权开关，且推翻已有测试与 `V9` 的"status 一律 1"口径）；只改 `sys_menu` 不改 `sys_role`（停用角色无效果，留后门）；代码里硬编码"停用角色仍可只读"（无业务依据）。

# 第八轮：P2 演示数据的所有权（2026-10-28，草案评审，`T-P207` 开工前定）

## ADR-0054 · 演示数据不得进 Flyway 链：`db/seed/demo/` + 独立脚本 + 非种子配件
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: `11-p2-core-loop-arch.md` 的 `T-P207` 初稿把演示数据写成"在 `db/seed/R__seed_reference.sql` 末尾追加演示段"。`R__` 是**可重复迁移**，每次 `migrate` 都会重跑，而它末尾有 fail-loud 断言 `customer=0 / device=0 / repair_order=0 / part_stock_txn=0 / part=3 / part_stock=3`（`R__seed_reference.sql:96-121`）。一旦库里有演示数据，下次 `migrate.sh` 会因断言不成立直接失败（`ERROR 3819`）——**即"重建演示数据"会把"迁移链"打死**。
- **Decision**: ① 演示数据**不进** `db/migrations/**`、**不进** `db/seed/R__seed_reference.sql`，放 `db/seed/demo/`（幂等 SQL 夹具）+ 入口脚本 `scripts/reset-demo.sh`；② 幂等靠**业务唯一键**（`sys_user.username`、`part.code`、`device.sn`）`INSERT … ON DUPLICATE KEY UPDATE`，不靠 `id`；③ **不新增 `part` 行**——`R__` 断言 `part=3`，多插一行就把迁移打死；若要"库存不足"场景，用 `UPDATE part_stock` 把 `qty_on_hand` 压低，验收后**必须回滚到基线**；④ 夹具标识用可机检前缀（`order_no` 以 `DM` 开头 + `customer.remark` 标记 + `part.code` 前缀），**禁止用 `id` 区间**（自增值受历史数据污染，不可预测）；⑤ 清理只删带标识的行，**禁止全库 `TRUNCATE`**，且必须先断言 `SELECT DATABASE() = 'wxxm_test'`。
- **Consequences**: `migrate.sh` 可反复执行不受演示数据影响；演示数据可随时重建。代价：演示数据与迁移链彻底解耦，若将来 DDL 变更，`db/seed/demo/*.sql` 需同步维护（这是必须付出的成本，不是可选项）。
- **排除**: 写进 `R__`（会打死迁移链，已由 `T-P207` 草案实测断言证明）；写成 `V10` 迁移（演示数据不是结构，且不可重复执行）；用 `id` 区间清理（不可预测）；全库 `TRUNCATE`（违反"不得操作 `wxxm`/`lims` 原有数据"且会清掉 RBAC 基线）。

## ADR-0055 · 交付质保期取"维修质保政策常量"，不取设备出厂质保
- **Status**: Accepted · 2026-10-28 · **正文已归档**（`docs/archive/decisions/implemented-0055-0059.md`）· 现行约束：`WarrantyPeriodCalculator.REPAIR_WARRANTY_MONTHS = 3`（日历月）；**禁止**用 `device.warranty_months` 充当交付质保期；`payload` 不接受客户端传质保月数。

# 第十轮：迁移账号最小权限化（2026-10-29 `T-P113`，设计与实测见 `docs/design/13-db-migrator-least-privilege.md`）

## ADR-0056 · 迁移改用 schema 级最小权限账号，且账号置备与迁移执行分离
- **Status**: Accepted · **Date**: 2026-10-29
- **Context**: `R16`：迁移与日常操作共用 `root@localhost`（`ON *.* WITH GRANT OPTION` + `SUPER`/`FILE`/`CREATE USER`），隔离只靠脚本里的库名断言。真实 SQL 反推显示迁移只需要 8 项 schema 级权限，其中 `CREATE TEMPORARY TABLES`（33 处 fail-loud 临时表）与 `INDEX`（Flyway 历史表二级索引）最易漏。
- **Decision**: ① 新建 `wxxm_migrator@localhost`，只授 `SELECT,INSERT,UPDATE,DELETE,CREATE,CREATE TEMPORARY TABLES,INDEX,TRIGGER ON <目标库>.*`；**不授** `ON *.*`、`GRANT OPTION`、`SUPER`、`CREATE USER`、`DROP`、`ALTER`；只允许 `wxxm_test` 与一次性 `wxxm_t113`。② 置备走独立管理员脚本 `provision-migrator.sh`（含三条反向断言），`migrate.sh` 硬拒绝 `DB_USER=root` 并断言 `CURRENT_USER()=wxxm_migrator`、只读 `WXXM_MIGRATOR_PASSWORD`。③ 触发器权限**不给 SUPER**：改用实例级 `log_bin_trust_function_creators=1`（`SET PERSIST`），代价见 `R2`。
- **Consequences**: 迁移不再具备删库/建号/跨库能力，15 条越权尝试全部被拒；隔离库证明 V1–V9 在新账号下结构等价（25 表/65 CHECK/86 索引/7 触发器）。代价：① 换机必须重设该服务器变量；② 触发器 `DEFINER` 落为 `wxxm_migrator`，**该账号不可删除**；③ 半成品 DDL 清理只能由 DBA 做。
- **排除**: 给迁移账号 `SUPER`（把 R16 换个名字）；授 `ALL PRIVILEGES ON wxxm_test.*`（含 `DROP`/`ALTER`，超出真实 SQL）；继续用 root + 库名断言（无账号级边界）；为通过测试而预先授 `ALTER`（未来 `V10+` 需要时按 §6.1 单独扩权并留痕）。
# 第十一轮：P3 前端与演示数据（2026-10-29）

## ADR-0057 · P3 前端栈：Vue 3 + TS + Vite + Pinia + Router，自建令牌组件
- **Status**: Accepted · **Date**: 2026-10-29
- **Context**: 仓库此前**没有 frontend**（`T-P105` 长期挂起）；P3 要求正式设计系统与可运行页面，不能只交文档。
- **Decision**: 采用 Vue 3.5 + TypeScript 5.9（strict）+ Vite 7 + Pinia 3 + Vue Router 4；自建 `tokens.css` 与 17 个 UI + 3 个业务组件；**不引入** Element Plus / Tailwind / 图表库。新增 devDependencies：Vitest、jsdom、@vue/test-utils、ESLint 9、typescript-eslint、playwright-core（仅截图 QA）；版本锁定在 `frontend/pnpm-lock.yaml`。
- **Consequences**: 令牌/可访问性/包体完全可控（首屏 gzip ≈60KB）；代价是基础组件需自己维护。`playwright-core` 复用本机 Edge，不下载浏览器。
- **排除**: Element Plus（无存量可复用，且覆盖设计令牌成本高）；Tailwind（多一层构建与类名治理）；ECharts（当前只有状态条形图）；无 ADR 直接加依赖。

## ADR-0058 · 演示数据使用独立受限账号，逐表授权 + 业务键幂等
- **Status**: Accepted · **Date**: 2026-10-29
- **Context**: `T-P207` 需要可重复的业务数据，但迁移账号有 `CREATE/TRIGGER`、root 有全局权限；演示脚本一旦复用它们，等于把 DDL 能力带进日常数据灌入。
- **Decision**: 新建 `wxxm_demo@localhost`，只授 18 条**表级**权限（14 表 SELECT/INSERT/DELETE；`part/branch/sys_user` 只读；`part_stock` SELECT/UPDATE），**不授** `ON *.*`/`GRANT OPTION`/`CREATE`/`DROP`/`ALTER`/`CREATE USER`；口令只读 `WXXM_DEMO_PASSWORD`。演示 SQL 的业务行全部 `INSERT ... SELECT ... WHERE NOT EXISTS`（业务键幂等），另有 3 条带守卫的 `part_stock` 余额推进 UPDATE；清理只删 `DM2026*/DM-SN-/DEMO:DM-SEED` 范围并恢复 `part_stock` 基线。
- **Consequences**: 演示写入无 DDL/跨库能力，6 类越权实测全部被拒；连续两次运行 0 重复。代价：演示与 `-Pit` 共享 `wxxm_test`，必须互斥；已签发报告不可删（清理前检测并失败）。
- **排除**: 复用 root/迁移账号；`GRANT ALL ON wxxm_test.*`；用 `TRUNCATE`/重建库实现"可重复"；把演示数据写进 `R__seed_reference.sql`（会打死迁移断言）。
# 第十二轮：P3 写操作的前置补口（2026-10-29 `T-P302`）

## ADR-0059 · 工单详情补 `qcRounds[].qcCheckId`（只读，不加端点）
- **Status**: Accepted · 2026-10-29 · **正文已归档**（`docs/archive/decisions/implemented-0055-0059.md`）· 现行约束：详情 `qcRounds[]` 含 `qcCheckId`、报价列表项含 `snapshotHash`；只增只读字段，不加端点、不改状态机/权限码/错误码。

# 第十三轮：3D 与技术选型的边界（2026-10-29 `T-P601` 前置评估）

## ADR-0060 · 3D 走"2D 热点优先"，Three.js 只在"合法模型 + 节点可映射"同时成立时启用
- **Status**: Accepted · 2026-10-29 · **正文已归档**（`docs/archive/decisions/implemented-0060.md`）· 现行约束：本阶段只做 **2D SVG 热点**（`DeviceDiagram.vue`）；层级二先 `<model-viewer>`；**Three.js 必须另立 ADR** 并附性能预算与降级；**禁止**抓取厂商 `.glb/.gltf/贴图`；3D 元数据**不进 `part` 主表**。

# 第十四轮：P3 前端收口（2026-11-02 `T-P310`/`T-P311`/`T-P312`）

## ADR-0061 · 附件走"本地盘 + 内容寻址 + 只读补口"，不新增归属表、不做签名 URL
- **Status**: Accepted · **Date**: 2026-11-02
- **Context**: `ADR-0046` 已定"`biz_id` 三态哨兵"的单归属语义，但 `POST /api/attachments` 一直是唯一未实现的契约端点（`R43`），交付（`DELIVER`）因此缺签名件、`NFF_CLOSE` 缺审批凭据（`R37`）。同时暴露三个必须一次说清的问题：① 文件存哪里、键怎么生成；② 下载怎么鉴权（`storage_key` 一旦出网就等于给出可枚举路径）；③ 前端拿不到"已绑定本单的签名件"和"已通过的 NFF 审批"，只能伪造 id。
- **Decision**:
  1. **存储**：本地盘 + 内容寻址键 `att/{yyyyMMdd}/{sha256}{ext}`（`endpoints-qc-report §9 ⑭` 原规则），根目录 `wxxm.attachment.root`（默认 `_data/`，gitignored），启动时不可写即**拒绝启动**；先落盘再写库，落盘失败事务回滚（不留"有元数据没文件"的孤儿）；`storage_key` **永不出网**。
  2. **类型判定**：只信**魔术字节**（JPEG/PNG/WebP/PDF），客户端 `Content-Type` 只用于"声明与内容是否一致"的反查（不一致即 `400`），扩展名由嗅探结果决定而非用户文件名。
  3. **下载**：只接受 `attachment.id`，反查归属工单并复用 `OrderAccessGuard#requireRead`；暂存件（`biz_id=0`）**仅上传人本人**；响应固定带 `nosniff` + `CSP: sandbox`，`Content-Disposition` 默认 `attachment`，仅图片在 `inline=true` 时内联。
  4. **读取补口**：`GET /orders/{id}` 增两个只读字段 `attachments[]` 与 `nffApproval`（沿用 `ADR-0059` 的"只读补口、不加端点"模式），前端据此渲染附件列表、选签名件、取 `approvalId`。契约 `v2.2 → v2.3`，端点 37 → 38（仅加下载）。
- **Consequences**: `R43`/`R37` 的"前端无法交付/NFF"闭环；交付与 NFF 的载荷全部来自服务端数据，前端不再有手填 id 的入口。代价：`attachment` 行与磁盘文件的一致性只能靠"先盘后库 + 事务回滚"保证，**已登记边界**——若进程在"落盘成功、事务提交前"崩溃，会留下无库行的孤儿文件（由后续清理任务处理，不在本轮伪造"已自动清理"）。
- **排除**:
  - **新增 `attachment_ref`/`blob` 存储抽象**：与 `ADR-0046` 冲突，且首版没有多归属需求；
  - **签名 URL / 直连静态目录**：需要公网静态服务与密钥轮换，且新增一条绕过业务权限的访问路径；
  - **按扩展名判类型**：`evil.pdf` 可以是 HTML，扩展名来自用户，不能作安全判据；
  - **病毒扫描**：本机无引擎、无隔离沙箱，本轮**不写"已做病毒扫描"**（见 `STATUS §6` 风险）；
  - **上传后立即改绑业务对象**：绑定仍由各业务端点用条件更新完成（`ADR-0046`），上传端点只写 `0` 或已存在的目标 id。

## ADR-0062 · "交付/NFF"用专用弹窗，不进通用动作抽屉；CLS 用"骨架同形 + 固定槽位"治理
- **Status**: Accepted · 2026-11-02 · **正文已归档**（`docs/archive/decisions/implemented-0062.md`）· 现行约束：`DELIVER`/`NFF_CLOSE` 走专用弹窗（`ACTION_META.dialog`），其它动作仍走抽屉，**最终判定在服务端**；CLS 治理=骨架同形同高 + 固定槽位 + 骨架行数=每页条数。

## ADR-0063 · 真人读屏改为**产品决策豁免**，自动化无障碍为默认门禁
- **Status**: **Accepted**（产品负责人决定，2026-11-02）
- **Context**: `T-P313` 连续三轮无法取得读屏环境（未装 NVDA/JAWS、无离线包、7 条获取路径全断、讲述人语音不可捕获）；继续把 NVDA 实测当门槛会使 P3 无限期阻塞，而把"未执行"写成"已通过"会污染证据链。
- **Decision**: ① 默认验收**不要求**真人读屏，`T-P313` 记 `🚫豁免`，**不记通过、不记完成**；② 默认门禁改为四件套：axe 严格 0 violations + 可访问性树快照 + 键盘走查 + E2E 中的 role/可访问名断言；③ 全仓统一表述"读屏未执行，按 `ADR-0063` 豁免"，**禁止**写"已完全验证"；④ 既有无障碍资产**不得删除**；⑤ 本豁免**只覆盖真人读屏一项**，不豁免 `T-P303` 其他条目。
- **Consequences**: P3 可收口。未验证项须作为能力边界声明：播报语序、重复播报、表单错误关联播报、表格行列播报、`aria-live` 打断行为。
- **排除**: 用 AX 树/axe 冒充读屏；用 SAPI 自造朗读器（证明的是自制工具）；继续等外部环境。
- **复查条件**: 进入需要 WCAG 合规声明（对外交付/第三方审计）时自动失效，须重新评估。

## ADR-0064 · 应用运行账号与应用测试账号分离（`R16`）
- **Status**: Accepted · 2026-11-02 · 实测见 `docs/test/2026-11-02-p35-r16-account.md`
- **Decision**: 五类账号互不复用：`root`（DBA/置备）、`wxxm_migrator`（迁移，`ADR-0056`）、**`wxxm_app`**（运行，仅 4 项 DML）、**`wxxm_it`**（集成测试，同权限独立口令）、`wxxm_demo`（逐表授权）。**不授** DDL/`CREATE USER`/`GRANT OPTION`/`SUPER`/`FILE`/`SHUTDOWN`，**不授**跨 schema。
- **Consequences**: 越权 9/9 被拒；代价是换机须先置备、口令变量改为 `WXXM_DB_PASSWORD`（旧 `DB_PASSWORD` **故意失效**以强制 fail-fast）。
- **排除**: 保留 root + 库名断言；授 `ALL PRIVILEGES`；测试与运行共用账号。

## ADR-0065 · 审计主体以稳定 `ptype:id` 为准，显示名不作为身份（`R42`）
- **Status**: Accepted · 2026-11-02 · 分析见 `docs/design/26-audit-identity.md`
- **Decision**: ① 审计主体**统一 `ptype:id`**，不改；② **不把 username 放进 JWT 当身份**（可改可复用）；③ 显示名只在**读取时**按 id 关联 `sys_user`，UI 须区分"当前名称"与"操作时名称"；④ 需要"操作时名称快照"另立任务加列；⑤ 本轮不改 DDL。
- **Consequences**: 历史归属永久可追、改名不污染历史；代价是审计页多一次关联，员工软删后应显示"已停用员工 #id"。
- **排除**: 把 username 补进 JWT；只存 username 不存 id；**把历史 `STAFF:{id}` 批量改写成用户名（明确禁止：会把"当时是谁"篡改成"现在叫什么"）**。

## ADR-0066 · 附件对账工具只读，且只对 `provider=local` 成立（`T-P318` / `T-P317`）
- **Status**: Accepted · 2026-11-02 落地（`T-P318`）· 2026-11-03 补适用范围（`T-P317`）
- **Context**: `tools/verify-attachments.sh` 直接读文件系统、不经 Provider 接口。存储抽象后，"本地目录没有"不再等价于"对象存储里没有"；若不声明，MISSING_FILE 会被误读为全局对象缺失。
- **Decision**: ① 工具**只读**，默认 dry-run，不删除/移动/修复；② 只在 `provider=local` 下有效，检测到非 local 直接 `exit 2` **拒绝出报告**；③ 输出脱敏（键前 12 位 + 扩展名），不输出绝对路径与原始文件名。
- **Consequences**: 对账结论的适用范围可自证；非 local provider 的完整性校验需各自实现（当前未实现）。
- **排除**: 让脚本猜 provider（无凭据无法判断）；对非 local 也输出 MISSING_FILE（会被误读成对象存储缺对象）。

## ADR-0067 · 附件存储抽 `AttachmentStorage` 接口，本轮只交付 local 实现（`R50`）
- **Status**: Accepted · 2026-11-03 · 实施与差异对照见 `docs/design/29-attachment-storage-abstraction.md`
- **Decision**: ① 业务层只依赖 `AttachmentStorage`（`store/open/exists/stat/delete/verifyAvailable/provider`），**不出现** `Path`/`Files`/绝对路径；② `storage_key` 规则与历史值**一字不改**（`att/{yyyyMMdd}/{sha256}{ext}`，0 行数据被改写），非 `att/` 形态的旧键（`demo/`、`p2demo/`）仍可解析；③ 实现由 `wxxm.attachment.storage.provider` 选择，默认 `local`，**未知值或 `minio`/`s3` 一律启动失败**，不静默回退；④ 写入**边写边算** SHA-256 与字节数并与声明比对，失败清理临时文件（不留半成品）；下载改**流式**（不再整文件进堆）；⑤ 启动探针从 `SchemaReadinessChecker` 移入 provider（`verifyAvailable`）；⑥ MinIO/S3 **不实现、不加依赖、不建空壳类**。
- **Consequences**: 换后端时业务层零改动；local 布局与历史一致，`verify-attachments.sh` 与 `security-attachments.spec.ts`（直接改本地文件）继续可用。**代价/边界**：多实例共享存储**仍不成立**（`R50` 未关闭）；上传对大文件要读两遍流（10MB 上限下可接受，换 100MB 需改成 staging + 单遍哈希）。
- **排除**: 保留具体类只加 `@ConditionalOnProperty`（业务层仍认本地盘）；引入 minio-java/aws-sdk 但只写空壳实现（"类名存在"不等于"能用"）；把 `storage_key` 改成 URL 或加 bucket 列（数据与实现耦合）；为兼容非 local 而让业务层分支判断 provider。

## ADR-0068 · E2E 资源默认累积、重建做成显式开关，产物与数据库分开治理（`R68`）
- **Status**: Accepted · 2026-11-03 · 分析与三策比较见 `docs/design/30-e2e-resource-policy.md`
- **Context**: `R68` 的数字口径对不上（+140/+76 vs "每轮 +35/+19"）。实测重建：10:29–10:59 共执行 **4 次**（其中 1 次失败重跑），每次 +35 单 / +19 附件，报告把前 3 次记成了"一轮"。同时测出真正的增长源不是数据库（+0.3 MB/轮）而是 Playwright 产物（**+211~241 MB/轮**，`_logs` 已 899 MB / 37,739 文件）。
- **Decision**: ① **默认累积（策略 C）**，不每轮销毁；② **重建（策略 A）作为显式 `--recreate` 开关**，走 `T-P305` 已验证的备份恢复，触发条件：schema 订单数 > 2000（≈基线+30 轮）或单轮增量异常（>2×）；③ **拒绝策略 B**（复用+逐表重置）：全库 0 外键（`R58`），删错不报错，等于把已知缺陷常态化；④ `run-e2e.sh` 每轮写 `run-meta.json`（前后计数+增量+产物目录）与 `raw-<runId>.json`，口径不再靠事后反推；⑤ 产物四分类（入库证据 / 本地日志 / 可清理临时产物 / 永久报告），`_logs/e2e-run` 保留最近 3 轮，清理须 owner 显式执行。**本轮不执行任何清理**。
- **Consequences**: 计数与归因可自证；数据库增长可忽略，治理重点落在产物轮转。代价：schema 仍会漂移（`R63`/`R64` 类样本依赖型 flaky 需用"固定样本"修，不能靠重建库掩盖）。
- **排除**: 每轮默认重建（为 0.3 MB 销毁上一轮诊断现场）；逐表 DELETE 重置（无外键兜底）；只调大 `_logs` 所在盘/不治理产物（增长是 700 倍量级差）；为省产物体积而关掉 trace（失败时没有现场，等于用可诊断性换磁盘）。
