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
- **Status**: Accepted · **Date**: 2026-10-27 · **正文已归档**（`docs/archive/decisions/implemented-0042-0052.md`）· 现行约束：金额行级 `12,2`/汇总 `14,2`；折扣先于计税；时间 `DATETIME(3)` 应用赋值；布尔 `TINYINT` 不用 `TINYINT(1)`；不可变触发器判据用 `OLD.status<>1` 非枚举白名单；`content_hash` 规范化 7 条。

## ADR-0043 · 迁移工具与唯一迁移链：Flyway 12.4.0 + `db/migrations/`
- **Status**: Accepted · **Date**: 2026-10-27 · 细节见 `db/README.md`
- **现行约束**: 唯一迁移链 Flyway **12.4.0**（与 Boot 4.1.2 托管版本同源）、目录 `db/migrations/`、显式 UTF-8；**禁止** `schema.sql`、手写初始化脚本或第二套链。已执行文件视为不可变历史，改结构只能新增版本。
# 第五轮：API 契约层（2026-10-27 `T-P103`，契约见 `docs/api/api-spec.md`）

## ADR-0044 · HTTP 状态分层、幂等冲突语义与权限码注册表
- **Status**: Accepted · **Date**: 2026-10-27 · 细化见 `api-spec §3`、`ADR-0052`
- **现行约束**: HTTP 表达协议/身份/并发，`code` 表达业务语义；业务拒绝默认 `200 + code≠0`；`409` 仅并发冲突（`4106`/`4202`+`IDEMPOTENCY_IN_PROGRESS`），`422` 仅"幂等键用于不同请求体"（`4202`+`IDEMPOTENCY_KEY_REUSED`）；**权限码唯一权威**是 `api-spec §4`，`CUSTOMER` 是主体类型不是 RBAC 角色。
# 第六轮：数据库权限收敛（2026-10-28 `T-P111`，设计见 `docs/design/10-rbac-v9-design.md`）

## ADR-0045 · RBAC 基础数据由版本化迁移拥有（`V9` vs `R__` 所有权）
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: `ADR-0044 ③` 定了"权限码唯一权威是 `api-spec §4`，由 `V9` 补齐"，但没定 `V9` 与 `R__seed_reference.sql` 谁写 `sys_role`/`sys_menu`/`sys_role_menu`。Flyway 同一次运行里**版本化迁移先跑、可重复迁移后跑**，两者会二次触碰同一批数据；且全新库上 `V9` 执行时 `R__` 尚未运行。
- **Decision**: `sys_role`(7) / `sys_menu`(37 = 5 目录 + 32 权限行) / `sys_role_menu`(111 授权对) **三者全部由 `V9__rbac_reconcile.sql` 拥有**；`R__` 删掉这三段 INSERT、只保留只读断言。否决"留在 `R__`"的两条硬理由：① 全新库上 `V9` 执行时 `sys_role` 是空表，无 role_id 可引用；② 生产 `locations` 不含 `db/seed`，权限矩阵若留在 `R__`，**生产将永远没有角色与权限点**——RBAC 是结构等价物，不是演示数据。收敛方式为"集合差 + 白名单"（只删"实际 ∖ 期望"且经白名单确认的行），**禁止**清空重建。
- **Consequences**: 全新库与存量库（`V1–V8` + 旧种子 → 增量 `V9`）的终态按 `(role_code, perm_code)` 与 `perm_code` 集合逐码一致（判据只认集合，不认 id）；代价是 `V9` 同时承担"纠错 + 补缺 + 收敛"三职，脚本较长且必须自身可重跑。
- **排除**: 权限矩阵留在 `R__`（生产无权限数据 + 全新库无 role_id）；只让 `V9` 补 `sys_menu` 而角色仍归 `R__`（同上）；清空 `sys_menu`/`sys_role_menu` 后重灌（掩盖差异、丢授权历史）。

> **ADR-0046 ~ ADR-0058 正文已归档**（2026-11-05，为 P5 二轮决策腾出预算）：
> 见 `docs/archive/decisions/implemented-0046-0058.md`。以下保留主题索引，细节以归档原文为准：
> 0046 附件单归属三态哨兵 · 0047 开发期口令分层 · 0048 令牌策略 · 0049 统一错误出口 ·
> 0050 集成测试沿用 `wxxm_test` · 0051 运行期安全默认值 · 0052 非法迁移真实 400 ·
> 0053 菜单状态只影响渲染 · 0054 演示数据不进 Flyway · 0055 质保期取政策常量 ·
> 0056 迁移账号最小权限 · 0057 前端栈 · 0058 演示数据受限账号。

## ADR-0059 · 工单详情补 `qcRounds[].qcCheckId`（只读，不加端点）
- **Status**: Accepted · 2026-10-29 · **正文已归档**（`docs/archive/decisions/implemented-0055-0059.md`）· 现行约束：详情 `qcRounds[]` 含 `qcCheckId`、报价列表项含 `snapshotHash`；只增只读字段，不加端点、不改状态机/权限码/错误码。

# 第十三轮：3D 与技术选型的边界（2026-10-29 `T-P611` 前置评估）

## ADR-0060 · 3D 走"2D 热点优先"，Three.js 只在"合法模型 + 节点可映射"同时成立时启用
- **Status**: Accepted · 2026-10-29 · **正文已归档**（`docs/archive/decisions/implemented-0060.md`）· 现行约束：本阶段只做 **2D SVG 热点**（`DeviceDiagram.vue`）；层级二先 `<model-viewer>`；**Three.js 必须另立 ADR** 并附性能预算与降级；**禁止**抓取厂商 `.glb/.gltf/贴图`；3D 元数据**不进 `part` 主表**。

# 第十四轮：P3 前端收口（2026-11-02 `T-P310`/`T-P311`/`T-P312`）

## ADR-0061 · 附件走"本地盘 + 内容寻址 + 只读补口"，不新增归属表、不做签名 URL
- **Status**: Accepted · **Date**: 2026-11-02 · 实施语境见 `docs/design/27`、`docs/design/29`
- **现行约束（四条安全边界，任何存储/扫描改动都不得放松）**：① 存储=本地盘+内容寻址 `att/{yyyyMMdd}/{sha256}{ext}`，`storage_key` **永不出网**；② 类型只信**魔术字节**（JPEG/PNG/WebP/PDF），扩展名由嗅探决定；③ 下载只认 `attachment.id`，反查归属工单复用读权限，暂存件仅上传人；④ 响应固定 `nosniff` + `CSP: sandbox` + `Content-Disposition: attachment`（仅图片可 `inline`）。
- **Consequences**: 契约 `v2.2→v2.3`（端点 37→38，只加下载）；交付/NFF 载荷全部来自服务端。边界：落盘成功而事务提交前崩溃会留孤儿文件（`R51`，由对账工具暴露）。
- **排除**: 新增归属/引用表；签名 URL 或直连静态目录；按扩展名判类型。（"病毒扫描"原属本条排除项，已由 `ADR-0069` 落地）

## ADR-0062 · "交付/NFF"用专用弹窗，不进通用动作抽屉；CLS 用"骨架同形 + 固定槽位"治理
- **Status**: Accepted · 2026-11-02 · **正文已归档**（`docs/archive/decisions/implemented-0062.md`）· 现行约束：`DELIVER`/`NFF_CLOSE` 走专用弹窗（`ACTION_META.dialog`），其它动作仍走抽屉，**最终判定在服务端**；CLS 治理=骨架同形同高 + 固定槽位 + 骨架行数=每页条数。

## ADR-0063 · 真人读屏改为**产品决策豁免**，自动化无障碍为默认门禁
- **Status**: **Accepted**（产品负责人决定，2026-11-02）
- **现行约束**: `T-P313` 记 `🚫豁免`，**不记通过**；默认门禁=axe 0 violations + AX 树快照 + 键盘走查 + E2E 的 role/可访问名断言；全仓统一表述"读屏未执行，按 `ADR-0063` 豁免"，禁止写"已完全验证"；本豁免只覆盖真人读屏一项。**复查条件**：需要 WCAG 合规声明时自动失效。

## ADR-0064 · 应用运行账号与应用测试账号分离（`R16`）
- **Status**: Accepted · 2026-11-02 · 实测见 `docs/test/2026-11-02-p35-r16-account.md`
- **现行约束**: 五类账号不复用（`root` / `wxxm_migrator` / **`wxxm_app`** 仅 4 项 DML / **`wxxm_it`** 独立口令 / `wxxm_demo` 逐表授权），**不授** DDL、`CREATE USER`、`GRANT OPTION`、跨 schema；越权 9/9 被拒；应用口令变量为 `WXXM_DB_PASSWORD`（旧 `DB_PASSWORD` 故意失效）。

## ADR-0065 · 审计主体以稳定 `ptype:id` 为准，显示名不作为身份（`R42`）
- **Status**: Accepted · 2026-11-02 · 分析见 `docs/design/26-audit-identity.md`
- **现行约束**: 审计主体统一 `ptype:id`；**不把 username 放进 JWT 当身份**；显示名只在读取时按 id 关联 `sys_user`，UI 须区分"当前名称"与"操作时名称"；**禁止**把历史 `STAFF:{id}` 批量改写成用户名；需要"操作时名称快照"另立任务加列。

## ADR-0066 · 附件对账工具只读，且只对 `provider=local` 成立（`T-P318` / `T-P317`）
- **Status**: Accepted · 2026-11-02 落地 · 2026-11-03 补适用范围
- **现行约束**: `tools/verify-attachments.sh` 只读、默认 dry-run；只在 `provider=local` 下有效，非 local 直接 `exit 2` **拒绝出报告**；输出脱敏（键前 12 位 + 扩展名），不出绝对路径与原始文件名。

## ADR-0067 · 附件存储抽 `AttachmentStorage` 接口，本轮只交付 local 实现（`R50`）
- **Status**: Accepted · 2026-11-03 · 实施与差异对照见 `docs/design/29-attachment-storage-abstraction.md`
- **现行约束**: 业务层只依赖 `AttachmentStorage`（`store/open/exists/stat/delete/verifyAvailable/provider`），**不出现** `Path`/`Files`/绝对路径；`storage_key` 规则与历史值**一字不改**（非 `att/` 旧键仍可解析）；实现由 `wxxm.attachment.storage.provider` 选择，默认 `local`，**未知值或 `minio`/`s3` 一律启动失败**；写入边写边算 SHA-256 与字节数、失败清临时文件；下载流式；启动探针移入 provider。
- **Consequences/边界**: 换后端时业务层零改动；**多实例共享存储仍不成立**（`R50` 未关闭）；MinIO/S3 无依赖、无空壳类。

## ADR-0068 · E2E 资源默认累积、重建做成显式开关，产物与数据库分开治理（`R68`）
- **Status**: Accepted · 2026-11-03 · 分析与三策比较见 `docs/design/30-e2e-resource-policy.md`
- **现行约束**: 默认累积；重建是显式 `--recreate`（订单 > 2000 或单轮增量 > 2×）；拒绝"逐表重置"；每轮写 `run-meta.json`；产物保留最近 3 轮，清理须显式执行。数据库增长可忽略（+0.3 MB/轮），重点是产物（+211~241 MB/轮）。
# 第十六轮：附件病毒扫描（2026-11-04 `T-P316`）

## ADR-0069 · 附件扫描采用**同步扫描 + 非 CLEAN 即拒收**（fail-closed）
- **Status**: Accepted · **Date**: 2026-11-04 · 全文归档：`docs/archive/decisions/ADR-0069-attachment-scan.md`
- 一句话：上传即扫（≤10MB / 超时 30s），非 CLEAN 一律拒收，不引入"待扫描/已隔离"状态与人工放行队列。

## ADR-0070 · 知识库采用"结构感知分块 + BLOB 向量 + 双路召回"
- **Status**: Accepted（**部分被 0071/0072 取代**）· **Date**: 2026-11-04
- 一句话：复用附件存储与扫描闸门；`kb_document`/`kb_chunk` 两表；按标题分章 + 父/子块；float32 BLOB + 应用层余弦；BM25+余弦 RRF；`kb:read`/`kb:manage`；不引入向量数据库、不做生成。
- 现行修订：门控见 `ADR-0071`；候选生成、型号规范化、重建并发与租约见 `ADR-0072`。
- 全文（含排除项与代价）已归档：`docs/archive/decisions/ADR-0070-knowledge-base.md`。

## ADR-0071 · 模型一致性做成检索条件；门控改为"语义下限或字面覆盖率"（`T-P403` 二轮）
- **Status**: Accepted · **Date**: 2026-11-04 · 实施 `docs/design/33-embedding-migration.md` · 评测 `docs/test/2026-11-04-t404-retrieval-eval.md`
- **Context**: embedding 由 `hashing`（384 维）换成 `bge-m3`（1024 维）：库里会并存两种维度的向量；阈值原按"归一化词法分数"设，而它按本轮最高分归一、恒为 1.0，等于没有门限（6 条无关问题 6 条都有结果）。
- **Decision**:
  1. **模型一致性是检索条件**：`model_id + dimension` 下推到 `findSearchCandidates` 的 SQL，候选集从构造上只含单一模型（Java 侧保留二次校验）。**不**"查回来再过滤"——旧模型块会进 BM25 通道参与排序，产出无法解释的混合结果。
  2. **切换顺序固定**：改配置 → `POST /knowledge/reindex {scope:"STALE"}` → 轮询 `runId` → `index-status` 确认 `consistent=true`。未重建文档**按设计检索不到**，必须由 `staleDocs`/`warning` 与界面明示，不能把覆盖度下降说成"没有相关内容"。
  3. **重建异步 + 逐篇事务**：新增 `kb_index_run`（V11 **只建表**，不触发 ALTER 扩权）；单篇"先删后插"单事务；`STALE` 只挑模型不一致或失败项，中断后原样重跑即续做；重启后残留 `status=0` 标记为"中断"。
  4. **门控**：`cosine≥0.55` **或** `IDF 加权查询覆盖率≥0.18`；归一化 BM25 降级为"仅排序"。两值在 **tune 集**标定，heldout 只汇报。
  5. **工单助手只检索**：上下文由服务端读工单并过 `OrderAccessGuard`，查询再走 `Desensitizer`；不判在保、不报价、不改状态、不生成结论。另修：512 字节头截断落在汉字中间会误判"不是合法 UTF-8"（22 篇里 16 篇被 400 拒），改为只允许末尾截断。
- **Consequences**: 同集 Recall@5 **0.491→0.815**、nDCG@10 **0.427→0.727**。代价：换模型必有重建空窗；余弦阈值与模型强相关（须重标定）；**拒答仍 3/6**，`matched=false` 只能读作"未达下限"（`R76`）。
- **排除**: 加 `embedding_generation` 双索引（多存一份向量）；Java 侧过滤；继续用归一化词法分数当门限；把 0.55 当通用常数；用 LLM 判定拒答（属 P5，会让检索依赖生成服务）。

# 第十八轮：P4 四轮审测问题集中修复（2026-11-04 `R74`/`R76`/`P1-01`~`P1-07`）
## ADR-0072 · 候选全量流式扫描 + 型号规范化列 + 重建租约（替代 ADR-0070 的候选截断与 ADR-0071 的重建单飞）
- **Status**: Accepted · **Date**: 2026-11-04 · 依据 `docs/review/10-p4-round3-independent-audit.md` · 实施 `V12`
- **Context**: 三轮审测实测：`ORDER BY document_id, chunk_no LIMIT 2000` 在 50k 块时只覆盖 40/1001 篇文档（针测试：无过滤 0 命中，加过滤 1 命中）；品牌/型号字符串精确匹配让"小米13"查不到《小米 13 手册》且仍返回通用资料；`scope=ALL` 的 `id ASC LIMIT 500` 到不了 501 篇；三并发重建互标"上次中断"（TOCTOU）；崩溃残留 `status=1` 永不被 STALE 选中；50k 检索 6.4 s 的根因是 `innodb_buffer_pool_size=128MB` 小于 392MB 工作集。
- **Decision**:
  1. **候选不再截断**：按主键游标（`c.id > ?`）**流式扫描全部可见块**，每批只保留统计量（id/余弦/长度/查询词频），Top-K 回表取正文；`STRAIGHT_JOIN` 强制以 `kb_chunk` 为驱动表（否则优化器按 `kb_document` 驱动、每批 filesort 5 万行，实测 25 s → 0.45 s/批）。保留 `maxScanChunks` 安全阀，触发时响应 `truncated=true` 并 WARN——**截断必须可见**。
  2. **型号规范化是列不是函数**：`V12` 增加 `brand_norm`/`device_model_norm`，写入时由应用做 NFKC+去空白+去分隔符+小写（`DeviceModelNormalizer`），检索等值比较。等价类只抹书写差异：`小米 13≡小米13≡ｉＰｈｏｎｅ　１３`，但 `iPhone 13 ≠ 13 Pro`、`Mate 60 ≠ Mate 60 Pro`。响应新增 `scopeMatch`（MODEL/GENERIC/NONE/UNSCOPED），界面标"本机型资料/通用资料"。
  3. **重建是带租约的任务**：`uk_kb_run_single`（`status=0` 生成列唯一键）做**数据库级原子认领**，替代 `countRunning()+abandonRunning()`；`heartbeat_at` 逐篇刷新，只有心跳超期才判中断；`scope=ALL` 改 keyset 游标（`last_document_id`）；超期 `status=1` 文档回收为 `status=3` 并写明原因。
  4. **容量是部署基线**：`innodb_buffer_pool_size ≥ 1.5 × (kb_chunk 体积)`，`db/mysql/my.ini.example` + `db/scripts/check-db-capacity.sh` 把这条变成可断言项。
- **Consequences**: 50k 片段 2 GB 缓冲池下 P50 1.49 s / P95 1.69 s（旧实现 1.05 s 但只覆盖 4% 文档）；128 MB 下 2.04/3.07 s。代价：**每次检索要读全部向量**（50k×4KB≈205MB），这是精确检索的固有成本；到 10 万块以上需要 ANN（届时另立 ADR）。
- **排除**: 提高 LIMIT（只是把悬崖推后）；随机抽样候选（无法证明召回）；SQL `LIKE '%型号%'`（会把 Pro 手册套给非 Pro）；`GET_LOCK` 持连接做互斥（连接池占用不可控）；在应用启动时 `SET GLOBAL` 改 MySQL 参数（越权且不可审计）；为性能砍掉 BM25 或 Dense 任一通道。

# 第十九轮：P5 一轮 生成式维修助手（2026-11-04 `T-P501`/`T-P503`/`T-P504` 生成侧，设计 `docs/design/35-repair-assistant.md`）
## ADR-0073 · 生成式助手：本地 Ollama 生成 + 标签式引用绑定 + 两层拒答；模型产出永不落业务判定字段
- **Status**: Accepted · **Date**: 2026-11-04
- **Context**: P4 已交付检索（bge-m3，Recall@5 0.815），工单详情只有"检索展示"。P5 要求真实生成闭环：结构化分析、真实引用、明确拒答。硬件仅 13.8GB RAM / CPU 推理（780M 集显 Ollama 不用），拒答评测只有 3/6（`R76`），检索候选中的文档正文是不可信内容（提示词注入面）。
- **Decision**:
  1. **`LlmProvider` 抽象（`service/model/`）**：`generate/generateStructured/modelId/modelRevision/capabilities`；错误闭集 `Unavailable/Timeout/ModelNotFound/BadResponse`；本轮只实现 `OllamaChatProvider`（`/api/chat` + `format` JSON Schema 约束）与 `FakeChatProvider`（仅 dev/test，prod 启动失败）。**不建流式空壳**。云端 Provider 属第二轮。
  2. **本地模型**：`qwen3:4b-instruct`（digest 入 `model_call_log`，禁 `latest` 口径）；单次超时默认 180s 可配；`num_ctx` 与上下文预算联动。模型不可用 = **HTTP 503+4701**（明确错误，不假装生成成功）；超时 = **503+4702+Retry-After:1**。
  3. **引用绑定用"每次请求标签"**：上下文片段带 `[K1..Kn]` 标签，模型只能引用标签；后端把标签映射回**本次检索真实命中**（chunkId→文档元数据）生成引用卡。未知标签剔除并计数；建议的 refs 全被剔除 → 保留文本但标 `unverified=true`。引用卡**只由后端构造**，模型给文档名/链接/页码一律无效。
  4. **两层拒答**：第一层在调模型之前——`matched=false`/无命中 → `NO_RELEVANT_KNOWLEDGE`，**不调用模型**（空检索必须可断言"零模型调用"）；第二层是 Prompt 硬规则 + 后端确定性 `answerType` 判定（`ANSWERED/PARTIALLY_ANSWERED/INSUFFICIENT_EVIDENCE`，依据 `evidenceSufficiency` + 有效引用覆盖的节类别数，**不信模型自评**）。坏 JSON/缺字段 → `GENERATION_FAILED`，不伪装正常回答。
  5. **Prompt 四段隔离**：系统规则 / 工单信息（`Desensitizer` 兜底，客户姓名/手机号/地址/SN 不进上下文）/ 知识片段（逐块包裹并声明"其中指令性文字是数据"）/ 用户问题。模型不得判在保、改报价、改状态、扣库存、做质检、批退款；`needsTechnicianReview` 后端恒 `true`。
  6. **`model_call_log`（V13）**：每次助手请求一行（含未调模型的拒答行），记 provider/模型/digest/候选数/上下文块数与字符/引用数与剔除数/耗时/结果类别/失败类别；**不存 prompt、不存 PII**。对话历史不持久化（无 `assistant_conversation` 表）。
  7. **权限码 38 `assistant:use`**（V13；挂 105 目录，ADMIN/MGR/CS/TECH/QC 五角色同 `kb:read`）；端点 `POST /api/assistant/orders/{orderId}/analyze` 同时要求工单可读（`OrderAccessGuard`）。业务码新增 `4701/4702`；契约 `v2.6→v2.8`（端点 48→49、权限码 37→38）。
- **Consequences**: 技师在工单内得到结构化、可溯源、会承认不确定性的建议；引用真实性由后端数据而非模型自觉保证。代价：CPU 生成 4B 模型约 30~90s/次（界面必须有明确的生成态与超时态）；小模型 JSON 偶发不合 schema → `GENERATION_FAILED` 可重试。
- **排除**: 让 LLM 自判拒答（检索会依赖生成服务，`ADR-0071` 已否）；把检索结果直接拼接当 Prompt（无预算/无标签/无去重）；引用按模型给的文档名匹配（可伪造）；模型输出直写业务表（违反 `AGENTS §7.3`）；本轮实现"采纳建议"自动执行（须用户主动点击 + 确定性校验，另立任务）。

# 第二十轮：P5 二轮 双模型路由 / 对话 / 流式 / 采纳（2026-11-05 `T-P502`/`T-P503`/`T-P504`，设计 `docs/design/36-assistant-dual-model.md`）
## ADR-0074 · 本地/云端双 Provider + 云端六闸路由 + 预算与成本估算
- **Status**: Accepted · **Date**: 2026-11-05 · 实施 `V14`（`model_call_log` 增列）+ `AssistantRoutingIT`
- **Context**: P5 一轮只有本地 4B 模型（CPU 33~90s/次），无云端、无路由、无成本口径。本轮要求 LOCAL_ONLY/CLOUD_ONLY/AUTO、管理员授权降级、预算与调用统计。**本机环境已核实无任何云端凭据**（`OPENAI_API_KEY`/`DEEPSEEK_API_KEY`/`DASHSCOPE_API_KEY` 等全部 absent），因此真实云端调用本轮**无法验证**。
- **Decision**:
  1. **云端走 OpenAI 兼容协议**（`OpenAiCompatibleChatProvider`，同一 `LlmProvider` 契约）：`response_format` 三档（`json_schema`/`json_object`/`none`）；错误闭集映射（401/403→Blocked、404→ModelNotFound、429/5xx→Unavailable、超时→Timeout、非 JSON→BadResponse）；**usage 缺失记 null，不估算冒充**；真 SSE 流式；凭据只从 `WXXM_ASSISTANT_CLOUD_API_KEY` 读取，不进日志/异常/DB/前端。
  2. **路由模式是管理员配置**：`routing.mode` + `allowed-modes` 白名单；请求可指定模式但必须在白名单内（否则 400），**不静默改写**。CLOUD_ONLY 未授权/未配置 → 503+4703；预算超限 → 200+4704（CLOUD_ONLY 拒绝生成，AUTO 回落本地）。
  3. **云端六闸**（缺一不可）：配置完整、管理员 `cloud.enabled=true`、数据已脱敏、工单权限成立、预算未超、模型在允许列表。`allow-cloud-fallback` 默认 false；**本地超时绝不默认云端接管**。
  4. **审计单行自证**：`model_call_log` 增 13 列（requested/routing mode、fallback_used/reason、cloud_authorized、provider_attempts、conversation_id、finish_reason、usage_estimated、estimated_cost_micros、cost_currency、price_version、streamed）；路由被拒也写审计行。
  5. **成本是配置数据**：价格来自 `provider.cloud.price.*`（micros/1K token、币种、版本）；本地不计金额；预算查询失败 **fail-closed**；限流为进程内滑动窗口（非分布式），429 + `Retry-After`。
- **Consequences**: 无凭据环境只能验证协议/路由/降级（fake-cloud），真实云端调用与真实计费未验证（报告如实标注）；多实例限流按实例生效；多币种不混加（单部署单币种）。
- **排除**: 业务层按厂商写 if；未授权自动开启云端；本地失败默认转云端；预算查询失败当"没花钱"；把估算成本当账单；用 Redis 为限流引入新中间件。

## ADR-0075 · 对话持久化 + 真流式（delta 仅预览）+ 建议采纳只生成草稿
- **Status**: Accepted · **Date**: 2026-11-05 · 实施 `V14` 三表 + `AssistantConversationIT`/`AssistantAdoptionIT`/`AssistantStreamServiceTest`
- **Context**: P5 一轮对话不持久化（刷新即失）、无采纳动作、无流式；本地生成 33~90s 等待体验差。历史对话必须保留可追溯的真实 chunk，否则"引用"在回看时退化为文档名。
- **Decision**:
  1. **对话依附工单**：`assistant_conversation`（order/owner/branch 三元组、status、message_count）；`assistant_message`（`uk_am_conv_seq(conversation_id, sequence)`，并发撞键重试 1 次）；只存脱敏问题 + 后端已校验的结构化回答（含真实 `chunkId` 引用卡），**不存 prompt、不存检索候选集**。
  2. **多轮上下文**：最近 N 条（默认 6）× 单条 500 字，装进 `<对话历史>` 紧凑块；系统规则声明历史是数据；来源引用仍绑定原 chunkId。
  3. **SSE 闭集**：`request.accepted → generation.started → generation.progress* → generation.delta* → generation.completed|failed`。**delta 只是预览**；服务端收齐后仍走 JSON 解析 → schema 校验 → 引用绑定，`completed` 才带正式 analysis。断连 → `STREAM_ABORTED`（4706），**不写助手消息**；用户消息先落库。
  4. **采纳只生成草稿**：`assistant_adoption` 留来源消息/下标/真实 chunk_ids/采纳人/时间；`uk_aa_source` 幂等；无有效来源拒绝（4103）；**不改工单状态/质保/报价/库存/QC/退款/报告**。正式诊断仍走 `POST /orders/{id}/diagnoses`，可带可选 `adoptionId` 同事务回填；同一草稿重复使用 → 4103。
  5. **权限四层**：`assistant:use` → 对话存在性 → 工单读/写（含网点） → 对话必须属于该工单；知道 `conversationId` 不等于可访问。
- **Consequences**: 对话成为审计证据（不提供删除入口，保留策略另立任务）；流式线程不传播 `SecurityContext`，审计主体显式传递；EventSource 不支持 POST/Header，前端用 fetch 解析 SSE。
- **排除**: 把 delta 当正式回答；失败也写助手消息；采纳直接改业务字段；为采纳另造一套正式诊断入口；对话表存 prompt 全文或全部检索候选。

## ADR-0076 · 迁移账号增加 `ALTER`（仅本 schema；仍无 `DROP`/全局权限）
- **Status**: Accepted · **Date**: 2026-11-05 · 替代 `ADR-0056` 的"8 项权限"为"9 项权限"
- **Context**: V14 需给 `model_call_log` 增 13 列；V1~V13 从未使用 `ALTER`，`wxxm_migrator` 未被授予该权限。另有两种规避方案（新开扩展表 / 重建表）都会破坏"一次调用一行自证"的审计口径或造成数据丢失。
- **Decision**: 迁移账号在**原 schema 白名单**内增加 `ALTER`（`provision-migrator.sh` 的 `PRIVILEGES` 由 8 项改 9 项）；仍**无** `DROP`、`TRUNCATE`、`CREATE VIEW`、无 `ON *.*`、无 `GRANT OPTION`。`verify-migrator-denials.sh` 不再断言 ALTER 被拒，改为继续断言 `DROP`/`TRUNCATE`/`CREATE VIEW` 被拒。存量账号必须由管理员**显式重跑** `provision-migrator.sh`；未扩权时 V14 以 `1142` fail-loud。
- **补充（同日实施）**：`migrate.sh` / `provision-migrator.sh` 的库名白名单按前缀增加 **`wxxm_e2e_*`**（`T-P321` 浏览器 E2E 专用隔离 schema），并要求显式 `WXXM_ALLOW_ISOLATED=1`；`wxxm`/`lims`/`mysql`/`sys` 及任何其它名字仍一律拒绝。起因：E2E 隔离库停在 V13 时无法用受控账号迁移，只能靠 root 旁路，等于在 E2E 场景绕过了 `ADR-0056`。本轮 V14 在 `wxxm_e2e_2026110402` 已由 `wxxm_migrator` 在 `UNLOCK → migrate → LOCK` 窗口内完成（31 表 / 7 触发器）。
- **Consequences**: 迁移面扩大一项（可改表结构，但仍不能跨 schema、不能删表/删库）；多一个受控白名单前缀（仍非通配、仍需显式开关）；变更可审计性依赖 Flyway 历史与 `db/migrations/` 版本文件，不依赖账号权限本身。
- **排除**: 用 root 执行 V14（违反 `ADR-0056`）；新建 `assistant_call_route` 扩展表（拆散单行审计、统计需 join）；`CREATE TABLE ... LIKE` + 拷贝重建（丢历史行且同样需要 DROP）；把任意库名加入白名单。

## ADR-0077 · 出站 PII 脱敏闭环（SanitizationResult 与真实六闸）
- **Status**: Accepted · **Date**: 2026-11-05 · 修复 P5 三审 `P0-1`/`P0-2`
- **Context**: 审测用受控 HTTP stub 捕获到：第二轮追问把第一轮的**完整手机号/姓名/序列号/地址**经 `<对话历史>` 原样发往云端；根因有二：①历史消息从 `assistant_message.content` 取原文，未走出站脱敏；②`RepairAssistantService` 调用路由时把 `desensitized`/`orderAuthorized` **硬编码为 true**，六闸中的第 3 闸运行期不可达。另有脱敏器只认"客户：张伟"这种带冒号写法，自由文本里的姓名/地址漏掉。
- **Decision**:
  1. 把"历史 + 工单 + 知识 + 问题"拼成**一份**出站文本（`AssistantPrompt#userContent`），交给 `PiiSanitizer` 一次处理，得到 `SanitizationResult`；Provider **只发送** `sanitizedText`。结构上排除"检查 A、发送 B"。
  2. 脱敏顺序：**结构化已知值**（本工单客户姓名/手机号、设备序列号、收货人）精确替换 → 模式识别（邮箱/证件/手机/银行卡/IMEI/带标签姓名地址/无标签"客户张伟"/"某某路 88 号"）→ **残留检测**。
  3. `cloudSafe=false` 即**拒绝云端**（不是"尽力而为"）：无法判定类别的 12~14 位长数字、掩码后仍有高置信度 PII、已知值仍原样存在，三种情况一律不外发，提示改用 LOCAL_ONLY。
  4. 路由改为消费 `SanitizationResult` + `OrderAccessGuard.canRead` 的**真实值**；`null` 或 `cloudSafe=false` 一律拒绝（`DATA_NOT_DESENSITIZED`）。
  5. 历史原文仍按工单权限保留在库（审计证据），**不批量改写历史数据**；只在出站时生成安全副本。
- **Consequences**: 云端可用性下降（无法判定就拒绝），但这是"宁可拒绝也不外泄"的必然代价；`model_call_log` 增 `pii_strategy`/`pii_categories`/`cloud_safe` 三列用于事后自证（只记类别不记值）。
- **排除**: 只修当前问题文本（历史仍是旁路）；用通用正则硬猜所有姓名（误伤维修术语）；批量 UPDATE 历史消息（破坏审计证据）；把 `desensitized` 继续作为布尔参数由调用方传（已经证明会被写死）。

## ADR-0078 · 云端预算原子预留（账本 + 预留 + 结算）
- **Status**: Accepted · **Date**: 2026-11-05 · 修复 P5 三审 `P1-1`
- **Context**: 旧实现"SUM 已花费 → 判定 → 出站 → 事后写日志"存在固有竞态：审测实测限额 26970、已用 21970（只够 1 次）时，5 个并发请求全部放行，花费达限额 163%。任何"先查余额再 UPDATE"的写法都无法消除该窗口。
- **Decision**:
  1. 新增 **V15** 两张表：`assistant_budget_account`（按日/按月一行账本，`used_micros` + `reserved_micros`）与 `assistant_budget_reservation`（一次真实调用一条预留）。
  2. `reserve()` 在**同一事务**内 `SELECT ... FOR UPDATE` 锁日、月两行（固定先日后月防死锁）→ 读 `used+reserved` → 判定 → 占额度 → 写预留行，提交后才允许 HTTP 出站。
  3. 调用结束 `settle()`（按真实/估算 usage）或 `release()`（4xx/明确未计费）；两者都是 `WHERE status=1` 条件更新，幂等。
  4. 超时/连接中断等"结果不确定"按**预留上限保守结算**，避免"实际已扣费但账面仍有余量"。
  5. 预留带 `expires_at`，由下次预留懒清扫回收孤儿（进程崩溃不永久占额度）。
  6. 账本首次创建时把当日/当月 `model_call_log` 历史花费并入，上线当天不低估。
  7. **不使用** JVM 锁/本地缓存；并发安全完全由 MySQL 行锁承担，跨实例等价。
- **Consequences**: 每次云端调用多一次事务与两行更新（可接受）；预算口径由"事后汇总"变为"账本 + 预留"，管理页同时展示 `used` 与 `reserved`；`INSERT IGNORE + FOR UPDATE` 的组合被明确禁止（实测会死锁并被映射成 409/4202）。
- **排除**: `synchronized`/本地 AtomicLong（多实例失效）；Redis 分布式锁（项目无 Redis，且行锁已足够）；只在出站前做一次 `SELECT` 预检（就是被修复的写法）。

## ADR-0079 · 流式预览只给进度 + 带超时的行读取
- **Status**: Accepted · **Date**: 2026-11-05 · 修复 P5 三审 `P2-3`/`P2-6`，并修掉 SSE 在真实容器 401 的运行时缺陷
- **Context**: ①`generation.delta` 直接把模型正在拼的 JSON 原文推给浏览器，技师等待 40~90 s 看到的是半截 JSON；②流式读取用 `iterator.hasNext()`，`HttpRequest.timeout` 只覆盖到响应头，对端挂起会**永久占用线程**（线程池只有 2 个核心线程）；③运行时实测发现 `/messages/stream` 对**所有**已登录用户返回 401：Spring Security 对 `SseEmitter` 完成后的 ASYNC 分派再次鉴权，而 `SecurityContext` 不在该线程上。
- **Decision**:
  1. `generation.delta` 只发 `receivedChars`（已生成字数），**不发原文**；前端显示阶段提示 + 字数，正式建议与来源只在 schema 校验 + `CitationBinder` 之后展示。
  2. 新增 `BoundedLineStream`：读线程入有界队列，调用方带空闲超时与总时限取行；超时即关闭底层流并中断泵线程，映射 `4702`。
  3. `SecurityConfig` 放行 `DispatcherType.ASYNC/ERROR`（仅同一请求的后续分派，初次 REQUEST 仍要求认证）；`/messages/stream` 去掉 `produces`（`SseEmitter` 自带 `text/event-stream`）；错误响应显式 `Content-Type: application/json`，避免客户端 `Accept: text/event-stream` 时错误体变空。
- **Consequences**: 流式阶段不再有"逐字预览"，但也不再展示未校验内容；Ollama 无 cancel API 的限制保留（不断言推理级中断，只保证服务端线程/连接/队列受控）。
- **排除**: 前端剥离 JSON 语法继续展示（仍可能误导）；调大线程池掩盖阻塞（治标且更吃内存）；为 SSE 单独放开全部鉴权（会削弱安全边界）。

## ADR-0080 · 系统管理中心的权限与审计模型
- **Status**: Accepted · **Date**: 2026-11-06 · P6 第一轮（对应 P5 审测 §I.5）
- **Decision**: ①新增 6 个权限码（`sys:user:read|write`、`sys:role:read`、`sys:branch:read`、`sys:audit:read`、`sys:config:read`），V16 只授予 ADMIN；②审计落库 `sys_audit_log`（只追加，UPDATE/DELETE 由触发器拒绝），日志文件双写保留；③**角色授权本轮只读**——在线改授权需先让令牌内权限可失效（权限版本号 + 强制重登），不在本轮硬做；角色分配仍可写，但受"不能改自己角色 / 最后一个管理员不可摘除"守卫；④停用账号用每请求状态校验（缓存 5s）实现秒级失效，不宣称瞬时；⑤IT 一律跑隔离 schema（`wxxm_it_*` 等），`IsolatedSchemaGuard` 拒绝共享库。
- **Consequences**: 管理动作全部可检索、可追溯；`sys_menu` 42→49、`sys_role_menu` 124→130；新增 2 个触发器（总 9 个，DEFINER 仍为 `wxxm_migrator`）；在线改授权、网点增删、在线改配置延后到 `T-P614~T-P616`。
- **正文**: `docs/design/37-system-admin.md`。**排除**: 给 `sys_user` 加 `role_code`（破坏一人多角色）；用日志文件充当审计查询源（无法分页/防篡改）；为"页面完整"先做点了不生效的权限编辑器。
