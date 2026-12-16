# TODO.md · 任务台账

> **只放活任务与最近完成的任务**。完成任务细节进 `docs/journal/`，超 30 条批量移入 `docs/archive/todo/`。
> 规则：编号一经分配**不得复用、不得重排**；每个任务必须有 **依赖 / 涉及文件 / 验收标准**，缺一项不得开工。
> 状态机：`⬜待办` → `🔵进行中(Owner)` → `✅完成(日期 证据)` / `⏸阻塞(原因)` / `🚫取消(原因)` / `❓待决策(问题)`
> 规模预算 ≤ 250 行。最后更新 2026-12-16。
## P0 · 项目考古与治理基线（已全部完成，表格归档）

> `T-P001`~`T-P012` 全部 ✅；逐条验收证据见 `docs/archive/todo/p0-completed.md`。
## P1 · 领域建模与工程骨架（下一轮起点）

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| T-P101 | **领域模型与状态机设计（v2：四张边表 + 售后事件）** | T-P109,T-P110 | `docs/design/07-domain-arch.md`、`docs/api/api-spec.md` | 8 态 + 四张白名单 + 每态可写字段矩阵 + 非法边 ≥12 + 不变量 + 数据字典 + API 契约 + 5 张映射表 | ✅完成(2026-10-27 07=600 行/api=378 行；非法场景 14 条；核心10+支持7+基础6) |
| T-P102 | **数据库 DDL 与单一迁移链** | T-P101 | `db/migrations/V1..V8`、`db/seed/R__seed_reference.sql`、`db/pom.xml`、`db/scripts/*`、`db/verify/*`、`db/README.md` | 唯一迁移链；`wxxm_test` 首跑 9 条成功；二跑 `No migration necessary` 且指纹不变；61 条矩阵 55✅/3❌/3❌仅服务层 | ✅完成(2026-10-27 24表/7触发器/6生成列/65CHECK；`docs/test/2026-10-27-t-p102-mysql-verification.md`) |
| T-P103 | **API 契约首批（认证/报修/工单）** | T-P102 | `docs/api/api-spec.md`、`docs/api/endpoints-{order,quote-part,qc-report}.md`、`docs/api/api-acceptance-matrix.md` | 每端点 14 项要素齐全（路径/职责/权限/请求字段/校验/状态前置/表与变更/事务/幂等并发/响应/错误码/审计/测试名/字段映射）；动作码唯一入口；幂等与并发协议可实施；报价/库存/报告/售后边界完整；HTTP 与业务码分层统一 | ✅完成(2026-10-27 `api-spec` 584 行 + 三册 357/319/253；37 端点=首批 36+后置 1；13 action/17 边；35 权限码；16 幂等 scope；QA 独立审计 `docs/test/2026-10-27-t-p103-contract-audit.md`、矩阵 `docs/api/api-acceptance-matrix.md`；冻结 sha1 见 `docs/api/README.md`) |
| T-P104 | 后端工程骨架 | T-P016,T-P103,**T-P111** | `backend/pom.xml`、`common/R.java`、`handler/GlobalExceptionHandler.java`、`config/SecurityConfig.java` | 启动成功；`/api/auth/login` 可用（**第 0 步硬门禁见 `T-P112`**）；401/403 返回真状态码；`409`/`422` 与 `data.reason` 按 `ADR-0044` 落地；骨架单测 ≥ 3；**不得把 `T-P112` 写成前置任务**——它依赖骨架本身，加依赖边会成环（见 `HANDOFF §0`） | ✅完成(2026-10-28 37 单测 + 23 集成全绿；真 401/403/409/422；双入口 diff=0；证据 `docs/test/2026-10-28-t-p104-backend-skeleton.md`) |
| T-P105 | 前端工程骨架（端口 5174） | T-P103 | `frontend/vite.config.ts`、`styles/tokens.css`、`api/client.ts`、`router/` | `vue-tsc` 0 错；主包 gzip ≤ 500KB；401 单飞续期有单测 | ✅完成(2026-10-29 Vue3+TS+Vite/Pinia/Router；typecheck 0；首屏 gzip≈60KB；33 条单测含 401 单飞续期；证据 `docs/test/2026-10-29-p3-frontend.md`) |
| T-P106 | 确定性规则引擎（保修资格） | T-P101 | `service/rule/WarrantyEngine.java` + 测试 | 纯函数；闭集矩阵；三态区分；边界值用 `BigDecimal`；单测覆盖全分支 | ✅完成(2026-10-29 `WarrantyEngine` 纯函数 + `WarrantyEngineTest` 10 条 + `WarrantyFlowIT` 七组 `W-01`~`W-07` 逐条真 HTTP) |
| T-P107 | RBAC + 网点数据权限 | T-P104 | `security/`、`service/DataScope*.java` | 越权访问返回 403 而非空列表；有越权回归测试；**规格补充**：`sys_menu.status=0` 的语义未定义，V9 一律 `status=1`，拦截器**只查 `sys_role_menu` 关联、不过滤 `status`**，须在 `T-P107` 明确否则会出现"菜单隐藏但接口仍通" | ✅完成(2026-10-28 `ADR-0053` 定语义；`DataScope`/`DataScopeResolver`/`ForbiddenException` + `GET /parts`、`GET /parts/{id}/stock`；七角色正反例、跨网点真 403；独立 QA R2 §B 通过（附 7 条 P3）) |
| T-P108 | 链路集成测试基线 | T-P104,T-P102 | `backend/src/test/java/**`、`docs/test/` | 至少 1 条真库端到端（`-Pit` + `wxxm_test`）；`mvn test` 全绿并记录数字；**必须含 `shouldAllowTechSubmitDiagnosis` 接口层用例**（`T-P111` 只做到 DB 层断言，方法级/端到端鉴权在此关闭） | **拆分为两段**：`T-P108a`（通用认证/授权集成基线）= ✅完成（`-Pit` 真库 23 条既有 + 本轮扩到 44 条，含真 socket HTTP）；`T-P108b`（**层 3：真实 `/orders/{id}/actions` 上的 `diagnosis:write` 鉴权**，正式定义见 `2026-10-28-p1-exit-gate.md §5.2`）= ✅完成(2026-10-30 由两条**在 `/actions` 上**共同满足：`NffCloseIT` TECH 调 `NFF_CLOSE`（权限码正是 `diagnosis:write`）→ 200；`OrderActionIT#shouldReturn403WhenMissingPermission` CS 调同一端点 → 真实 403 + 零流水。`P2GateIT` 两条 `/diagnoses` 端点鉴权（TECH 200 落库回写 / CS 403 零落库）为**补充证据、不替代本条**。**后续增强建议（非正式要求）**：`/actions` 未认证 401、跨网点 403 的端点级专项 → 归 P3 测试增强) |
| T-P109 | **技术栈 spike：Boot 4.1.2 + JDK 21(编译 17) + MP 3.5.18** | 无 | 仓库外 `D:\wxxm-spike\p109`（不入库） | 启动/分页/`@PreAuthorize`/事务 4 项 + 5 类关键依赖运行验证 | ✅完成(2026-10-27 13/13 通过，`docs/test/2026-10-27-t-p109-spike.md`) |
| T-P110 | **命名迁移：去除自有 `ai` 标识** | 无 | 全仓文档与后续代码 | `grep` 无项目自有 `ai_*`/`Ai*`/`ai.` 标识（工具目录与上游路径除外） | ✅完成(2026-10-27 15 项迁移，自有 0 遗留；`docs/test/2026-10-27-t-p110-naming-migration.md`) |
| T-P111 | **V9 权限收敛：RBAC 权限点补齐 + 角色授权纠正 + 附件/配件语义裁决** | T-P103 | `db/migrations/V9__rbac_reconcile.sql`、`db/seed/R__seed_reference.sql`、`db/verify/{01,05,06}*`、`db/README.md`、`docs/design/10-rbac-v9-design.md` | ① `sys_menu` 37 行（5 目录 + 32 权限行）、`sys_role_menu` 111 对，与 `api-spec §4.2` **逐码零差集**；② `TECH` 持 `diagnosis:write`=1、`FIN` 持 `quote:confirm`=0；③ 全新库与存量库（V1–V8+旧种子→V9）**逐码一致**；④ 二跑 `No migration necessary`、手工重跑 `V9` 全列 MD5 不变；⑤ `wxxm`/`lims` 前后快照 diff 空 | ✅完成(2026-10-28 `applied 10 migrations`；37/32/111；`run-verify` PASS=11/FAIL=0；QA P0=0/P1=0/P2=4（4 条已登记或修复）；证据 `docs/test/2026-10-28-t-p111-qa-audit.md`、`docs/journal/2026-10-28-qi-round8-t-p111.md`) |
| T-P112 | **开发期口令置备与登录可达性** | T-P104 骨架可编译（**第 0 步，不得作为 `T-P104` 的前置任务**） | `backend/`（仅开发 profile）、`.gitignore` | ① 种子 `password_hash='CHANGE_ME'` **不得**被改成可用密文入库；② 提供环境变量/一次性脚本两种置备方式，文档写清；③ `POST /api/auth/login` 对占位口令返回 `401` 且不泄露差异；④ 单测覆盖"占位口令不可登录" | ✅完成(2026-10-28 七道闸门 + 只更新不建号；`CHANGE_ME` 恒真 401；二跑不重复；`ADR-0047`；证据同上 §5) |
| T-P113 | **迁移专用数据库账号（最小权限）** | T-P111 | `db/scripts/*`、`db/README.md` | 建 `wxxm_migrator` 只授 `wxxm_test.*`；`migrate.sh` 默认用它；**来源**：`T-P111` QA `D-2`（当前 root `ON *.*`，隔离只靠脚本内库名断言） | ✅完成(2026-10-29 `wxxm_migrator` 8 项 schema 级权限/0 条全局授权/无 GRANT OPTION；隔离库 `wxxm_t113` 全新迁移 10 版本成功、二次运行 `up to date`；缺权限 exit=1；15 条越权全拒；`ADR-0056`；证据 `docs/design/13-db-migrator-least-privilege.md §5`) |
| T-P114 | **验收脚本夹具与种子隔离（`04`）** | T-P111 | `db/verify/04-transaction-and-concurrency.sh` | `04` 改为自建夹具配件（`part_id ≥ 9900`）并在 `cleanup` 里 `DELETE`，**不再改种子行** `part_stock(3)`、不再让 `version` 漂移；**来源**：`T-P111` QA `D-16`（`06` 已在 `T-P111` 内按同一原则改完） | ⏸**风险接受**（P1 出口报告 §5.4）；只影响验收脚本可复现性，不影响 P2 门禁；`T-P207` 另建独立脚本、不复用 `04` |
| T-P115 | **`T-P104` 独立 QA 复核** | T-P104 | `docs/test/`（只增）、必要时 `backend/**` | 冻结待审版本的 **LF 归一化内容哈希**（沿用 `docs/api/README.md` 口径）；QA 独立复跑 `mvn -o test` / `mvn -o -Pit test` 与 §7 的 G-05 步骤；**P0/P1 收敛到 0**；作者不得自任审核者。**来源**：`T-P104` 验收第 15 条（本轮单 Agent 未做，见 `docs/test/2026-10-28-t-p104-backend-skeleton.md` §9） | ✅完成(2026-10-28 两轮：R1 发现 `QA115-D01`(P1)→ 修复 → R2 独立复验 **P0=0/P1=0** 判定通过；证据 `docs/test/2026-10-28-t-p115-independent-qa.md`、`…-r2-independent-qa.md`、`2026-10-28-p1-exit-gate.md`) |

## P2 · 核心业务闭环

> **P2 重划（2026-10-28，依据 `docs/design/11-p2-core-loop-arch.md §4`）**：编号**不重排、不复用**（`T-P201`~`T-P213` 语义一律保留）；补齐两个缺口 `T-P214`/`T-P215`；`T-P208` 移出 P2；`T-P106` 作为 P1 欠账并入 P2 关键路径。**任务号不代表执行顺序，以依赖列为准。**
> **状态口径（2026-10-29 稳定化后）**：`✅完成` 必须有真 HTTP 测试证据；**实现已落地但缺独立验收用例**的记为 `🔵进行中`，不得记 `✅`（判据归 `T-P215`）。

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| **T-P214** | **业务骨架与统一状态机入口**（新增） | — | `domain/order/*`、`common/exception/{IllegalTransitionException,TerminalStateException}`、`service/order/OrderActionService` | 13 动作码/17 条边白名单；`event_type` 为 action 单值函数；**非法迁移=真实 HTTP 400**（`ADR-0052`）；`BusinessException.illegalTransition` **物理删除**；状态+流水+指针同事务；幂等接线 | ✅完成(2026-10-29 `OrderStateMachineTest` 13 码/17 边 + `OrderActionIT` 12 条真 400/4102；门禁 `grep illegalTransition`=0、Controller `badRequest()`=0) |
| T-P201 | 客户与设备档案 | T-P214、T-P102 | `service/master/`、`entity/{Customer,Device}`、`GET /customers`、`GET /devices` | 一机一档；`sn` 活跃唯一；手机号/SN 复用不重建；历史工单可回溯 | ✅完成(2026-10-29 `OrderCreateIT` 11 + `PageAndQueryGuardIT` 4 + `GET /customers`/`/devices` 参数闸门；**"手机号/SN 复用不重建"仍无独立用例**，归 `T-P215`) |
| T-P202 | 报修受理与诊断派单 | T-P214、T-P201 | `service/order/`、`controller/{Order,OrderAction,Diagnosis}Controller` | 建单→S10、`/actions` 跑通 V1/V2/R2/B1/B2/E3/E4；`GET /orders` 网点数据范围；非法流转 400 | ✅完成(2026-10-29 `OrderCreateIT` 11 + `OrderActionIT` 12 + `P2EndToEndIT` 建单段) |
| T-P203 | 保修判定与报价确认 | T-P202、**T-P106** | `service/{rule,quote}/`、`WarrantyEngine` | 七组规则 `W-01`~`W-07` 可解释；报价版本+快照哈希；`CONFIRM_QUOTE` 单条 UPDATE 三列；拒修落检测费常量 | ✅完成(2026-10-29 `WarrantyFlowIT` 9（七组逐条）+ `QuoteFlowIT` 7 + `WarrantyEngineTest` 10) |
| T-P204 | 维修执行与配件消耗 | T-P203 | `service/{repair,part}/`、`PartStockService` | 配件出库与工单绑定；条件 UPDATE 不为负；库存不足阻断并留痕 | ✅完成(2026-10-29 `PartLedgerIT` 消耗/未预留 4103/不足 4201/幂等；`PartConcurrencyIT` 并发超卖恰一方成功；证据 `docs/test/2026-10-29-t-p204-t-p210-part-ledger.md`) |
| T-P205 | 质检与退回 | T-P204 | `service/qc/`、`QcResultDeriver` | 质检不合格退回维修，**原轮次不覆盖**（`uk_qc_order_round`）；终态限制可测 | ✅完成(2026-10-29 `QcRoundIT` 5：首轮不可改写 + 第二轮独立 + 必检覆盖度 + 权限) |
| T-P206 | 交付与质保追溯 | T-P205、**T-P212** | `service/delivery/` | 交付前四项校验；`DELIVER` 单条 UPDATE 写六列 + 同事务生成报告草稿；质保期内二次报修可关联原单 | ✅完成(2026-10-29 `DeliverIT` 3 + `P2EndToEndIT` 1：8 列一次写完/质保 +3 月/草稿复用/终态 400-4102；**售后侧返修单属 `T-P211`，未做**) |
| T-P207 | 可重复演示数据 | **T-P206** | `db/seed/demo/`、`scripts/reset-demo.sh` | 一条命令重建；覆盖 8 态各至少 1 单 + 双场景；只清演示夹具；库名断言 `wxxm_test` | ✅完成(2026-10-29 `wxxm_demo` 18 条表级授权；二跑 29 项 diff 全等；`--clean` 回基线（含报价明细 0/孤儿 0）；6 类越权全拒；证据 `docs/test/2026-10-29-t-p207-demo-data.md`、`ADR-0058`) |
| T-P208 | 运营看板 | — | `views/dashboard/`、`api/stat` | — | 🔵**P3 客户端版已落地**（8 态 COUNT + 4 个列表请求 + 3 个库存请求 = 15 个真实请求）；**无 `/stat/overview` 聚合端点**，数据量增大后转后端；证据 P3 报告 §3 |
| T-P209 | **报价版本化与授权阈值** | T-P203 | `entity/Quote*`、`service/quote/` | CONFIRMED 后不可改；改价生成新版本；折扣超阈值需审批并留痕 | 🔵进行中（实现已落地：`uk_qv_active` + `supersedeOneShot` + 折扣审批；**"新建即取代旧版"无独立用例**，归 `T-P215`） |
| T-P210 | **配件台账（预留/消耗/退回）** | T-P204 | `entity/Part*`、`service/part/` | 三段流水只追加；库存不为负；错件走退料单 | ✅完成(2026-10-29 预留/退回/释放 + `ReservationReleaser#releaseOne` 复用；`PartLedgerIT` 20 + `PartConcurrencyIT` 4；`ADR-0041`（七值流水）/`ADR-0035`（条件更新与幂等）；证据同 P204 报告) |
| T-P211 | **售后事件 after_sales_case** | T-P206 | `entity/AfterSalesCase`、`domain/aftersales/**`、`service/aftersales/**`、`controller/AfterSalesCaseController` | 返修/退款/投诉不改原单状态；退款需 `finance:refund` + 双人确认 | ✅完成(2026-10-29 3 端点 + 5 动作/7 边纯函数状态机；`AfterSalesCaseIT` 34 + `AfterSalesCaseConcurrencyIT` 3（真并发）+ `CaseStateMachineTest` 24；原单零写入与 `event_type=5` 为 0 已断言；退款双人闭环 ADMIN 建→FIN 批→ADMIN 关；证据 `docs/test/2026-10-29-t-p211-after-sales-case.md`) |
| T-P212 | **报告版本快照与重打** | T-P205 | `service/report/`、`ReportSnapshotBuilder` | 生成后改原数据，报告内容不变；沿用既有 `report_version`；已签发只从快照读 | ✅完成(2026-10-29 `ReportSnapshotIT` 4：快照字节级不变 + `content_hash` 不变 + 重出版本 `version_no+1` + 客户读草稿 404) |
| T-P213 | **诊断修订与自动退回** | T-P202、T-P203 | `service/diagnosis/` | 修订留原因；实质性变更同事务作废报价；非实质更正不改状态 | 🔵进行中（实现已落地：`MaterialChangeDetector` + `voidOneShot(...,2)` 同事务；**无真 HTTP 用例**，归 `T-P215`） |
| **T-P215** | **P2 全链路验收门禁**（新增） | 上述全部（不含 `T-P208`） | `backend/src/test/java/**`、`docs/test/`、`scripts/p2-demo.sh` | 一条真 HTTP 端到端；17 条边流水断言；非法迁移 400 全覆盖；保修七组；质检历史不覆盖；并发闩锁唯一成功；`S70/S80` 写入必 400；报告快照不随源数据变；**含 `T-P108b` 层 3 鉴权** | ✅完成(2026-10-30 **P2 代码冻结点 `9423db6`**，已通过最终独立 QA 定点确认（`docs/review/06-t-p215-final-confirmation.md`）。证据：17 边 **17/17 逐字段**（`P2TransitionCoverageIT` 21 条）、快照篡改 2 条、QC 触发器双层 2 条；单测 130/130、集成 **228/228 二跑同结果**（于 `16aff18` 独立复现）；三次突变均能失败并定位到具体断言。三项冻结前提：D-10 改为动态口径（远端最后同步点 `1c1194c`，此后提交仅本地）、D-11 `/actions` 上 `diagnosis:write` 正反例齐备、p2-demo **接受 `64a2909` 历史证据 + 等价性证明（非本轮重跑）**。冻结后提交仅涉及 QA 报告、路线图与治理文档，未改 `backend/`/`db/`/`scripts/`。**本状态表示 P2 业务闭环冻结，不代表整个项目完成或已上线**；远端未推送) |

### P2 稳定化（2026-10-29，对应独立审查 `A-01`/`A-02`/`A-07`）

| 审计项 | 缺陷 | 处置 | 证据 |
|---|---|---|---|
| `A-01` | `NFF_CLOSE` 六条前置零测试（仅 1 条 403 反例） | 新增 `NffCloseIT` **15 条**：1 正例（走真实 `POST /approvals` 建审批）+ 六前置逐条反例 + 审批三类反例 + 权限 2 + 状态 1 + 参数 1 | `docs/test/2026-10-29-p2-stabilization.md §3` |
| `A-02` | `POST /orders/{id}/quotes/{vid}/reject` 零测试 | 新增 `QuoteRejectIT` **11 条**：客户本人/员工代拒/越权/串单/错状态/草稿/幂等重放/同键异体/版本冲突无部分修改/历史仍可查 | 同上 `§4` |
| `A-07` | `uk_pst_biz_key` 冲突落 HTTP 500 | `ReservationReleaser` 按契约三分（同参跳过 / 异参 `422`+`BIZ_KEY_CONFLICT` / 并发 `409`）；新增 `BizKeyConflictException` + 唯一出口 handler；**未新增业务码** | 单测 `ReservationReleaserTest` 8 + 集成 `PartBizKeyConflictIT` 3（含真实 1062） |

## P3 · 现代 UI 设计系统

> 2026-11-02（第三轮）：`T-P303`/`T-P312` 仍只剩**真人读屏**（`T-P313` 环境三重阻断，0/11 场景）；`T-P314` 只读审计完成、删除待授权；P3.5 任务台账已按路线图登记（`T-P304`~`T-P309` + 候选 `T-P315`~`T-P319`）。
> **P3 仍未收口**：`T-P303` 的唯一缺口是真人读屏，**不得把 P3 描述为"已完成"**。

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| T-P301 | 设计系统落地（令牌 + 组件） | T-P105 | `frontend/src/styles/tokens.css`、`frontend/src/components/ui/`、`docs/design/20-ui-design-system.md` | 零硬编码色值；对比度 ≥ 4.5:1；组件文档页 | ✅完成(2026-10-29 17 UI + 3 业务组件；对比度实测 4.72–16.84:1；规范 `docs/design/20-ui-design-system.md`；证据 P3 报告) |
| T-P302 | 关键页面重构（工单/档案/质保/助手面板） | T-P301,T-P202 | `frontend/src/views/**`、`components/domain/` | 列表页四态齐全；详情页信息密度达标 | ✅完成(2026-10-29 **写操作主体落地**：报价（建/改/发/确认/拒）、质检（提交/通过/退回）、配件四动作、售后（建/流转）共 8 类；交付与 NFF 因 `R43`/无审批查询**显式未开放**；总览改调度中心；18 张截图；证据 `docs/test/2026-10-29-t-p302-t-p303-p3-write-and-gate.md`) |
| T-P303 | 可访问性与性能门禁 | T-P302 | `frontend/e2e/**`、`docs/test/` | 键盘可达；`prefers-reduced-motion`；Lighthouse 预算达标 | ✅完成(2026-11-02 **P3 收口**：axe 0 violations、**E2E 73/73 本轮真实复跑**（`docs/test/e2e/r16-e2e.json`，0 failed/flaky/skip）、键盘 9/9、CLS 各 3 次全 0、Lighthouse 登录页 3×100、附件审计 30 项、NFF 9 条、独立 QA 通过；**真人读屏未执行，按 `ADR-0063` 产品决策豁免**，不记为通过) |
| **T-P310** | **附件上传与交付闭环**（新增） | T-P302、`ADR-0046`/`ADR-0061` | `backend/service/attachment/**`、`controller/AttachmentController`、`frontend/components/domain/{AttachmentPanel,DeliverDialog,NffCloseDialog}.vue` | 上传（类型/大小/归属/去重）；下载按归属鉴权且 `storageKey` 不出网；交付四要素可从服务端数据构造；NFF 用服务端下发审批 | ✅完成(2026-11-02 `POST /attachments` + `GET /attachments/{id}` + 详情只读补口；`AttachmentIT` 10/10、E2E 4/4（真实 multipart → S70 + 报告草稿）；契约 `v2.3`、端点 37→38；`ADR-0061`) |
| **T-P311** | **运营总览与 CLS 治理**（新增） | T-P302 | `views/DashboardView.vue`、`components/ui/{StatCard,DataTable}.vue`、`e2e/perf.spec.ts` | 首屏能看到"下一步做什么"；口径可解释；CLS ≤ 0.1 且有元素级定位 | ✅完成(2026-11-02 调度优先 + 6 紧凑指标 + 全宽最近工单 + 口径折叠；CLS 总览/列表/详情 **全 0**（各 **3** 次，生产构建；原写 4 次已订正）；`R48` 关闭；126/135 口径公式上屏；`ADR-0062`) |
| **T-P312** | **报告 iframe 与读屏/键盘**（新增） | T-P310、T-P302 | `components/domain/ReportSummary.vue`、`views/OrderDetailView.vue`、`layouts/AppShell.vue`、`e2e/{a11y-tree,a11y,keyboard}.spec.ts` | 沙箱不放宽；读屏有等价文本；键盘可达 | ✅完成(2026-11-02 沙箱保留 + 同源 `ReportSummary`；标签方向键/漫游 tabindex；侧栏两个真实缺陷已修；AX 树 8 条 + 11 份 ARIA 快照；**真人读屏按 `ADR-0063` 豁免**，四件套（axe/AX 树/键盘/E2E）为默认门禁) |
| **T-P313** | **真人读屏实测（NVDA + Edge）**（新增） | T-P312、`T-P303` | `docs/test/2026-11-02-p3-round3.md §2.4`、`docs/test/a11y/ax-tree/` | ~~11 场景记录实际朗读文本~~ **已按产品决策豁免** | 🚫**豁免**(2026-11-02 **`ADR-0063`**：默认验收不要求真人读屏。本机三轮均无法取得环境——未安装/无离线包/7 条路径全断；**未执行，不记通过**。保留 axe+AX 树+键盘+E2E 四件套为默认门禁；11 场景执行包留档，将来作为**增强项**可选) |
| **T-P314** | **E2E 数据清理与隔离**（新增） | 无 | `tools/cleanup-e2e-data.sh`、`docs/test/cleanup/**` | 清理前 dry-run 可核对；`--apply` 需显式确认；单事务；只删 `E2E 客户 *` 及其级联 | 🔵进行中(2026-11-02 第三轮 **只读审计完成**：清单 581 单/210 附件/9 保留/11 种子 + SHA256；**全库 0 外键**；发现 `R58` `quote_item` 303 孤儿、`R59` 3 个种子附件缺文件、6 暂存件漏删、`part_id=2` 流水归零；**删除仍未执行，待授权**) |

## P3.5 · 工程化与安全加固（按 `docs/design/24-p3-p8-roadmap.md §3`，勿按编号猜内容）

> 号段 `T-P304`~`T-P309` **已在路线图定义**，本节仅登记任务台账。
> **前置**：P2 冻结 + `T-P303` 收口（读屏未完成，故 P3.5 暂不启动）。
> **顺序**：`T-P305` **先于** `T-P304`（换账号会使夹具/迁移失败，`DEFINER` 依赖 `wxxm_migrator`/`R34`）。

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| T-P304 | 应用运行账号最小权限（`R16`） | T-P305 | 数据库隔离与备份恢复 | P2 冻结 | `tools/backup-app.sh`、`tools/restore-app.sh`、`tools/lib/table-rows.sh` | 真删一张表 → 恢复 → 行数与校验和一致 | ✅完成(2026-11-03 **R67 修复后重新验证**：新备份 25 表/15712 行/6 项 SHA256 全 OK；隔离库恢复 25/25 逐表行数一致（两侧均过格式校验）+ 5 张关键表逐字段抽样一致 + 12 附件 sha256 一致；旧结论作废) |
| T-P305 | 数据库隔离与备份恢复 | P2 冻结 | `tools/backup-app.sh`、`tools/restore-app.sh`、`docs/test/2026-11-02-p35-t305-backup-restore.md` | 真删一张表 → 恢复 → 行数与校验和一致 | ✅完成(2026-11-02 **隔离库实证**：备份含库+附件+清单+元信息；恢复到 `wxxm_restore_t305` 后 25 表行数全等、7 触发器含 DEFINER 一致、9 附件 sha256 一致；**DROP `branch` → 恢复 → 行数/CHECKSUM 1601757113/列/索引/结构 MD5 全一致**。演练在隔离库而非 `wxxm_test`，差异已显式声明) |
| T-P306 | 并发与容量基线（`R30`/`R31`） | T-P305 | 压测脚本（库存/状态机/幂等三组） | P50/P95/错误率 + 死锁频率；`R30` 写进 ADR | ⬜待办 |
| T-P307 | 可观测性与错误预算 | 无 | 结构化日志、慢查询清单、指标端点 | 一条 `requestId` 串起 HTTP→Service→SQL | 🔵进行中(2026-11-03 **TraceId+脱敏已测**：`TraceIdFilterTest` 4 条、`LogSanitizationTest` 1 条；运行期同 ID 贯穿 audit/service、口令与 JWT 各 0 次。**未做**：HTTP 层异常分类断言、依赖健康端点、模型追踪预留) |
| T-P308 | 配置与启动自检 | 无 | 启动校验器 | 缺任一变量即非零退出并说明缺哪个 | ✅完成(2026-11-03 五查 + **三条失败路径实测**：错误账号/错误 schema/DB 断连均 rc=1 且原因可诊断、无口令泄漏；正常启动 `user=wxxm_app db=wxxm_test v9`) |
| T-P309 | CI 门禁与可复现构建 | 无 | CI 脚本、JDK/Maven 固定说明 | 干净机器按文档一次跑通；失败退出码非零 | ⬜待办 |

### 未分配任务号的风险（本轮建议新增，`T-P315`~`T-P319` 已确认未占用）

> `R42`/`R49`/`R50`/`R51`/`R57` 在 `T-P304`~`T-P309` 中**无对应任务**（逐条核对路线图，只有 `R16` 落在 `T-P304`）。

| ID | 承接 | 任务 | 状态 |
|---|---|---|---|
| T-P315 | R42 | 审计主体可读展示（当前姓名，非历史快照） | ✅完成(2026-11-03 **范围全部覆盖**：时间线/附件/NFF 审批均显示`姓名 (#id)`；客户/系统/停用/不存在/裸 username 全部有正确处理；原值永不替换、未回填。144 单测/42 前端/73 E2E) |
| T-P316 | R49 | 附件病毒扫描接入（ClamAV 优先，`ScanProvider` 抽象） | ✅完成(2026-11-04 **同步拒收，fail-closed**：`ScanProvider` 五值结论 + `ClamAVScanProvider`（`clamd`/`INSTREAM`，unix socket 优先、TCP 仅回环）+ `FakeScanProvider`（仅非 prod）；上传顺序改为"魔数→权限→**扫描**→去重→存储→落库"，非 CLEAN 零落库零落盘；`4501/422`、`4502~4504/503`；无扫描状态列、`db/` 0 变更。证据：单测 217（协议 20/装配 11/fake 7/异常映射 4）、IT 255 执行（250 通过 / 5 skipped）、E2E 75/75。**真实 clamd 未执行**（本机无引擎/无 Docker，`ClamAVLiveIT` Skipped）；`docs/design/31-attachment-scan.md`、`ADR-0069`、`docs/test/2026-11-04-t316-attachment-scan.md`) |
| T-P317 | R50 | `AttachmentStorage` 抽 `StorageProvider` + 对象存储 | ✅完成(2026-11-03 **Provider 抽象 + local 实现**：`AttachmentStorage` 接口 7 方法 + `LocalAttachmentStorage`；业务层零 `Path`/`Files`；`storage_key` 格式与 383 行数据零改写；`wxxm.attachment.storage.provider` 选择（未知/minio/s3 启动失败）；写入边写边校验、下载改流式；契约测试 21 + 单测 179 + 集成 241 + E2E 73/73。**MinIO/S3 未实现**：`docs/design/29-attachment-storage-abstraction.md`、`ADR-0067`) |
| T-P318 | R51 | 库↔盘双向对账（只报告，默认 dry-run） | ✅完成(2026-11-02 **`tools/verify-attachments.sh`** 落地：6 分类、脱敏、`--strict`/`--json`；实测 3 缺失 / 0 孤儿 / 0 大小或哈希不符 / 4 多重引用；`docs/test/cleanup/attachment-reconcile.json`) |
| T-P319 | R57 | `attachment` 加 `owner_type` 或复合校验（兼容双语义） | 🔵进行中(2026-11-02 **定义核对完成**：R57 原文为"`biz_id` 多态外键，可指 order 或 revision，两表 id 同域"；本轮实测 **27 挂 order / 144 挂 revision / 6 暂存 / 0 孤儿、撞号 0**；与 R16/R42/R49/R50/R51 **不重复**；**未改模型**，迁移需解冻 `db/`) |
| T-P320 | R60 | 重建 7 个守卫触发器，DEFINER 由 `root` 改为 `wxxm_migrator` | ✅完成(2026-11-03 **正式整改完成**：7/7 DEFINER=`wxxm_migrator`；最小权限 6 条表级、零全局；`ACCOUNT LOCK` 生效；共享库 14/14 正反向 + E2E 73/73；`check-definer.sh` 门禁 rc=0) |
| T-P321 | E2E 隔离化 | 无 | `tools/e2e/run-e2e.sh`、`frontend/e2e/global-setup.ts`、`frontend/vite.config.ts` | E2E 不写入 `wxxm_test`；专用账号 + 专用 schema；统计自洽 | ✅完成(2026-11-03 **多轮 73/73**：schema `wxxm_e2e_20261103_102109`、账号 `wxxm_e2e_app`（访问共享库 1044 拒绝）；共享库每轮后仍 893/383；统计 expected=73/unexpected=0/skipped=0/rc=0。**R68 已决策**（`ADR-0068`）：每轮写 `run-meta.json` 记录前后计数；默认累积、`--recreate` 为显式开关，本轮未执行重建/清理) |



## P4 · RAG 知识库与评测

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| T-P401 | 知识采集与解析（手册/案例/SOP） | T-P102 | `service/knowledge/parse/**`、`kb_document` | 解析失败可见；checksum 幂等；无版权风险素材 | ✅完成(2026-11-04 **PDF/DOCX/TXT/MD 实际解析**（PDFBox 2.0.31 / POI 4.1.2），按页与标题结构保留；`file_hash+doc_version` 去重（409+4601）；失败落 `status=3 + parse_error`；文件复用 `ScanGate`(T-P316) 与 `AttachmentStorage`(T-P317)；案例强制脱敏。证据 `DocumentParserTest` 3 + `KnowledgeIT` 11) |
| T-P402 | 结构感知分块与元数据 | T-P401 | `service/knowledge/chunk/ChunkSplitter` | 父子块；表格独立成块；噪声标题率 < 10% | ✅完成(2026-11-04 章节分组+父块（`block_type=3`）+子块 `parent_id`；表格独立且超长按行切、重复表头；长段按句切 + 120 字重叠；纯数字/句末标点行判为噪声标题（`ChunkSplitterTest` 6 条固化）) |
| T-P403 | 双路召回（BM25 + 向量）+ 融合 | T-P402 | `service/knowledge/retrieval/`、`embed/` | 向量列/表方案经压测选型；RRF 融合可配置 | 🔵进行中(2026-11-04 二轮 **真实模型已接**：bge-m3/1024 维 + `/api/embed` 批量 + 五类失败分类；**模型一致性下推到 SQL**（`ADR-0071`）；门控改 `cos≥0.55 或 IDF 覆盖率≥0.18`（评测标定）；异步重建 + `kb_index_run`（V11）；工单上下文检索端点。**未做完**：`R74` 2 万块压测选型（验收项仍在）) |
| T-P404 | 检索评测集与指标 | T-P403 | `docs/eval/kb-corpus/`、`docs/eval/kb-queries.json`、`tools/eval/kb_eval.py` | ≥ 50 条标注；recall@5 / nDCG@10 有基线数字 | ✅完成(2026-11-04 **22 篇语料 + 60 条标注**（tune 30/heldout 30，含 6 条无答案）；**Recall@5 0.815 / nDCG@10 0.727**（hashing 基线 0.491/0.427）；分类指标与 6 条失败案例见 `docs/test/2026-11-04-t404-retrieval-eval.md`；拒答 3/6 已登记 `R76`) |
| T-P405 | 引用溯源与免责声明字段 | T-P403 | `disclaimer`、工单维修资料面板 | 标注由后端下发，前端漏渲染也有兜底 | 🔵进行中(2026-11-04 二轮：**工单详情「维修资料」分区**落地——上下文来自工单、可改写重检、类型过滤、展开原文、跳转文档；后端 `disclaimer` 与 `trustLevel` 全链路保留；**未做**：生成式回答的引用卡（属 P5）) |

## P5 · 本地/云端双模型

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| T-P501 | 模型接入层抽象 | T-P403 | `service/model/` | 同一接口多实现；切换只改配置 | ✅完成(2026-11-04 一轮 `LlmProvider`+`OllamaChatProvider`+`FakeChatProvider`；**2026-11-05 二轮**契约只做加法（`generateStream`/`defaultTimeoutMs`/`streaming`），新增 `OpenAiCompatibleChatProvider`（OpenAI 兼容、真实 HTTP、结构化三档、真 SSE、错误闭集、usage 诚实）+ `AssistantProviderRegistry`。**凭据全 absent → 真实云端服务调用未验证**，仅本地 mock 协议测试 8/8；证据 `docs/test/2026-11-05-p5-round2-assistant.md §B`。**2026-11-05 四轮**：`OpenAiCompatibleChatProvider`/`OllamaChatProvider` 的流式读取改为 `BoundedLineStream`（空闲超时 + 总时限，超时映射 4702）；`AssistantPiiEgressIT` 用真实 HTTP stub 验证出站；证据 `docs/test/2026-11-05-p5-round4-remediation.md §B/§E`) |
| T-P502 | 路由、超时、降级与重试 | T-P501 | `service/model/`、`service/assistant/` | 离线/超时/无命中各有确定行为；无静默失败 | ✅完成(2026-11-05 二轮：`LOCAL_ONLY`/`CLOUD_ONLY`/`AUTO` + `allowed-modes` 白名单 + **云端六闸** + `allow-cloud-fallback` 默认 false + 降级原因闭集 + 频率限制 429/4705；`model_call_log` 增 13 列审计（请求模式/生效模式/降级/授权/尝试次数/成本），路由被拒也落审计行；`AssistantRoutingIT` 9/9、`ModelRouterTest` 10/10；`ADR-0074`。**2026-11-05 四轮**：六闸改为消费真实 `SanitizationResult` 与 `OrderAccessGuard.canRead` 结论，删除 `decide(..., true, true)`；预算改为**原子预留**（V15 账本 + 预留，`SELECT ... FOR UPDATE`），单进程 5 并发与**双实例** 6 并发均只放行 1 个；`ModelRouterTest` 14/14、`AssistantPiiEgressIT` 6/6、`AssistantBudgetConcurrencyIT` 3/3；`ADR-0077`/`ADR-0078`) |
| T-P503 | 调用日志与成本统计 | T-P501 | `model_call_log` 表 | 每次调用可追溯到模型/耗时/字符数 | ✅完成(2026-11-05 二轮：V14 增 13 列（34 列总计）；`usage_estimated`/`price_version`/`cost_currency`/`estimated_cost_micros`；价格全为配置数据、本地不计金额；日/月预算 fail-closed；`GET /api/assistant/admin/stats`（`assistant:admin`）按日/按模型 + 成功率/平均延迟/P95/token/估算成本/降级数；前端 `/assistant-stats`；`AssistantStatsIT` 2/2；**估算值不是账单**。**2026-11-05 四轮**：V15 增 5 列（`attempt_no`/`parent_request_id`/`pii_strategy`/`pii_categories`/`cloud_safe`，共 39 列）；每次真实调用单独落行（含被重试/降级替换的尝试）；P95 改最近秩法并返回样本量与可信标记；`AssistantCostAndP95IT` 3/3) |
| T-P504 | 模型辅助与人工确认 | T-P502,T-P203 | `service/assistant/` | 模型产出不落判定字段；确认动作留痕 | ✅完成(2026-11-05 二轮：V14 `assistant_conversation`/`assistant_message`/`assistant_adoption` 三表；多轮持久化 + 四层权限 + 分页 + 历史上下文预算；**真 SSE 流式**（delta 仅预览、服务端完整校验后 `completed`、断连 4706 不落助手消息）；**建议采纳 → 可编辑诊断草稿**（来源消息/建议 ID/真实 chunkId/采纳人/时间 + `uk_aa_source` 幂等），**不改任何业务字段**，正式诊断仍走 `POST /orders/{id}/diagnoses`（可选 `adoptionId` 同事务回填）；`AssistantConversationIT` 8/8、`AssistantAdoptionIT` 3/3、`AssistantStreamServiceTest` 3/3；`ADR-0075`。**2026-11-05 四轮**：出站文本一次组装、一次脱敏（历史 user/assistant 均重新处理），`delta` 改为只发 `receivedChars`；修掉 SSE 在真实容器对所有用户 401（ASYNC 分派）并把跨网点/不存在统一为 403/404；`BoundedLineStreamTest` 3/3；`ADR-0079`) |
| T-P505 | 采纳来源时效校验 | T-P504 | `service/assistant/AssistantAdoptionService` | 文档停用/块失效后不得再采纳历史建议；失效返回 4103 | ⬜待办（四轮审测 P2-4：当前 `resolveChunkIds` 只做标签→chunkId 映射，未校验 chunk 与文档当前是否有效） |


> **P5 二轮未关闭项（不重复造编号，统一在此登记）**：① 真实云端 API 调用与真实计费（本机 8 个凭据变量全 absent）；
> ② 云端价格表/预算标定（默认价格 0、`version=unset`）；③ 对话保留/归档策略（当前不提供删除入口，对话属审计证据）；
> ④ 分布式限流（当前进程内）；⑤ 流式推理级中断（Ollama 无 cancel API）。以上留待阶段审测与后续轮次，见报告 §I.3。

## P6 · 系统管理中心与七角色账户体系（本轮）

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| T-P611 | 员工账户管理 | T-P107 | `controller/AdminUserController`、`service/admin/AdminUserService` | 列表/筛选/详情/新建/改资料/改角色/启停/重置；不能自我提权；最后一个管理员不可停用 | ✅完成(2026-11-06 **78/78 矩阵断言**中账户相关 12 项全过；`role-matrix.py` 实测自我守卫 400/403、重复名 400、弱口令 400、停用后 6s 内旧令牌 401；审计 6 类动作落库) |
| T-P612 | 角色矩阵与网点视图 | T-P611 | `AdminRoleController`、`AdminBranchController`、`AdminRoleService`、`AdminBranchService` | 七角色 × 权限矩阵可读；网点人数与角色分布可读；不提供假编辑 | ✅完成(2026-11-06 只读矩阵 + 权限目录（41 码）；网点 2 个、角色分布与员工清单；设计取舍见 `ADR-0080`/设计 37 §2.1) |
| T-P613 | 七角色业务闭环 | T-P611 | `tools/tests/role-flows.py`、`frontend/scripts/p6r2-browser.mjs` | 每角色至少一条真实业务链路；反例由后端拒绝；审计/时间线可核对 | ✅完成(2026-11-06 **二轮 62/62**：ADMIN 建号/改角色/停用/审计、MGR 特批审批+保修裁决+发报价、CS 建单/确认/报告/交付、TECH 接单/诊断/报价/消耗/完修、WH 预留/退回/释放、QC 质检/通过/签发、FIN 审批退款+字段边界；浏览器 **17/17**；反例含 6 类 403 与 2 类 400) |
| T-P614 | 审计与系统配置视图 | T-P611 | `AdminAuditController`、`AdminSystemController`、`V16` | 审计可检索且只追加；配置只显示就绪状态，密钥不回显，标注重启 | ✅完成(2026-11-06 `sys_audit_log` + 2 触发器；审计筛选 6 维；配置 18 项，敏感项 0 泄漏；`SYS-1/SYS-2/AUD-1` 通过) |
| T-P615 | 在线编辑角色授权 | T-P613 | `service/admin/AdminRoleService`、`JwtService`、`V17` | 权限变更可即时生效（版本号/强制重登），且不能自我突破 | ✅完成(2026-11-06 `auth_version` 双列 + JWT `ver` + 3s 缓存；改角色授权/员工角色/网点/口令/停用/强制下线均失效；401+`X-Auth-Reason`；五条守卫；`AdminPermissionVersionIT` **7/7**；审计 `sys.role.permissions` 含差异与原因) |
| T-P616 | 网点生命周期与配置中心 | T-P614 | `AdminBranchService`、`ConfigCenterService`、`V17` | 网点停用有在途单据规则；配置修改有审计与回滚 | ✅完成(2026-11-06 网点创建/改名/启停（编码不可复用、三道停用前置、审计）；配置 5 键（版本/历史/回滚/5s 生效/密钥黑名单）；`AdminBranchLifecycleIT` 3/3 + `AdminConfigCenterIT` 6/6；契约 `v3.1` +10 端点) |
| **T-P617** | **设备结构图与部件联动**（新增） | T-P602 | `frontend/src/device-graph/*`、`assets/device-graph/*.svg`、`DeviceDiagram.vue`、`DeviceRepairPanel.vue` | 手机/笔记本各两视图；稳定组件 ID；点击/多选/悬停/键盘/缩放不错位；与知识检索/助手/诊断草稿联动 | ✅完成(2026-11-06 4 张可交互 SVG + 2 型号族；浏览器实测 17/17；检索命中真实文档与章节；草稿预填 174 字；`ADR-0083`) |
| **T-P618** | **诊断编制前端入口**（新增，发现于浏览器实测） | T-P202 | `DiagnosisComposer.vue`、`api/write.ts` | 技师可在浏览器完成"草稿 → 审阅 → 正式提交"；NFF 证据约束；版本冲突可读 | ✅完成(2026-11-06 此前**前端无诊断创建入口**，只能接口工具提交；本轮补齐：本地草稿、AI 采纳草稿关联、NFF 证据选择、`expectedVersion`、错误码映射) |

---

## P6-修 · 三轮独立审测缺陷（第四轮集中修复）

> 来源：`docs/test/2026-11-06-p6-round3-qa.md` §J。**编号从 T-P620 起，不复用 T-P611~T-P618**。
> 纪律：P0 单列优先；每条必须补一条**并发/负向**用例，不能只改实现。

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| **T-P620** | **P0-1 并发互停管理员导致零管理员** | — | `service/admin/AdminUserService#setStatus`、`mapper/AdminQueryMapper` | 仅剩 2 个 ADMIN 时并发互停：`active_admin>=1`，失败方 409；DB 层有不可绕过的兜底 | ✅完成(11-09 `_logs/p6r4/admin-concurrency.json` 17/17，双实例 10 轮) |
| T-P621 | P1-1 审计 `targetType` 按二级前缀细分 | T-P620 | `common/audit/DbAuditRecorder#typeOf` | `sys.user→USER`/`sys.role→ROLE`/`sys.branch→BRANCH`/`sys.config→CONFIG`；`targetType=USER` 可查到账户动作；`AdminPermissionVersionIT` 转绿 | ✅完成(11-09 `DbAuditRecorderTypeOfTest` + `AdminPaginationIT` 的 targetType 过滤) |
| T-P622 | P1-2 注册 MyBatis-Plus 分页拦截器 | T-P620 | `config/MybatisPlusConfig` | `current=1&size=3` 与 `current=2&size=3` 返回不同页；`records<=3` 且 `total` 为真实 COUNT | ✅完成(11-09 `AdminPaginationIT` 8/8) |
| T-P623 | P1-3 员工资料/角色并发加 `expectedVersion` | T-P620 | `AdminUserService#update/setRoles`、`AdminRequests.UserUpdate/UserRoles` | 并发修改一方 409；`replaceRoles` 单事务且无混合角色；前端冲突提示可读 | ✅完成(11-09 `AdminPermissionVersionIT#shouldRejectStaleUserRowVersion`) |
| T-P624 | P1-4 FIN 可见范围收敛 | T-P620 | `service/order/OrderAccessGuard`、`AttachmentService#requireReadable`、`OrderService#detail` | FIN 下载业务附件 403；详情只含金额/状态/客户名/时间；客户手机号仍脱敏 | ✅完成(11-09 `AttachmentVisibilityPolicy`；`_logs/p6r4/fin-access.json` 19/19) |
| T-P625 | P1-5 设备匹配加 `deviceTypes` 过滤 | T-P620 | `frontend/src/device-graph/catalog.ts` | iPad/Watch/平板/手环显示"暂无结构图"；手机/笔记本仍正确匹配；补 5 类匹配用例 | ✅完成(11-09 单测 13 项 + 浏览器 iPad/Watch/笔记本) |
| T-P626 | P1-6 结构图→助手 seed 转发 | T-P620 | `views/OrderDetailView.vue`、`device/KnowledgeAssistantPanel.vue` | 点热点→打开助手→输入框含部件名且**不自动发送**；补一条 E2E | ✅完成(11-09 `useAssistSeed`；浏览器 18/18) |
| T-P627 | P1-7 `R__` 断言改下界/差集 | T-P620 | `db/seed/R__seed_reference.sql` | `-Dflyway.target=16` 成功；V16→V17 可分段升级；全新库仍校验终态 | ✅完成(11-09 target=16 / V16→V18 / 重复执行) |
| T-P628 | P1-8 配置生效来源可解释 | T-P620 | `ConfigCenterService`、`AdminViews.ConfigView` | `source` 能表达 `ENV_OVERRIDDEN`；页面提示"被 DB 覆盖"；启动日志打印各键生效值与来源 | ✅完成(11-09 `ADR-0087` 配置来源；19 项助手 IT 转绿) |
| T-P629 | H.2 的 10 条失败 IT 全绿 | T-P621,T-P627 | `it/Assistant*IT`、`it/DevProvisioningIT` | 343 项零失败零 skip；`DevProvisioningIT` 可在任意 `wxxm_it_*` 跑 | ✅完成(11-09 全量 IT 352 项 0F/0E/10S) |
| T-P630 | 审测脚本固化为回归（可选） | T-P620~T-P629 | `tools/tests/`、`frontend/e2e/` | 评审后决定哪些并入；并入的不得依赖固定业务 id | ✅完成(11-09 三脚本并入 `tools/tests/` 与 `frontend/scripts/`) |

## P6-3D · Three.js 3D（有明确场景才做）

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| T-P601 | 3D 场景选型与性能预算 | T-P302 | **`docs/design/23-3d-roadmap.md` + `ADR-0060`**（原写 `08-3d-eval.md`，该文件从未创建，已更正） | 明确"做/不做"及理由；移动端降级方案 | ✅完成(2026-10-30 **技术评估完成，不代表已实现 3D**：`ADR-0060` Accepted 决定"层级一 2D 热点优先，Three.js 仅在合法模型 + `mesh.name↔part.code` 映射同时成立时另立 ADR"；`23-3d-roadmap §2/§3` 给出不做 3D 的理由与三路线对比，`§6` 含按需加载/体积预算/静态图回退（移动端降级）/资源释放/验收项) |
| T-P602 | **设备结构热点与部件联动 MVP** | T-P601 | `DeviceDiagram.vue`、`device-graph/*` | 自制/授权 SVG；热点 ↔ 稳定 `componentId`；路由级分包；可键盘替代 | ✅完成(2026-11-06 由 `T-P617` 交付；组件 ID 不用 `part.code`——结构部件与物料编码不是一一对应，强行绑定会制造假映射；`ADR-0083`) |
| T-P603 | **设备可视化性能与降级验收** | T-P602 | `docs/test/device-visual-perf.md`（待创建） | 低端机可降级为无热点静态图；包体增量有上限；热点坐标不漂移 | ⬜待办 |

## P7 · 微信小程序 / 轻量移动端

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| T-P701 | 小程序架构与登录 | T-P103 | miniprogram/（待创建）、docs/api/mini-auth.md（待创建） | 复用同一套 API；token 作用域独立 | ⬜待办 |
| T-P702 | 客户报修与进度查询 | T-P701,T-P202 | `miniprogram/pages/repair/*` | 上传照片；进度与 Web 同源 | ⬜待办 |
| T-P703 | 技师进度更新与扫码查档 | T-P701,T-P204 | `miniprogram/pages/task/*` | 权限最小化；越权被后端拒绝 | ⬜待办 |

## P8 · QA、论文与答辩闭环

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| T-P801 | 权限与越权测试矩阵 | T-P107 | docs/test/authz-matrix.md（待创建） | 角色×接口矩阵全覆盖；越权即 403 | ⬜待办 |
| T-P802 | 性能与容量验证 | T-P208 | docs/test/perf.md（待创建） | 有真实测量与瓶颈结论，不编造数字 | ⬜待办 |
| T-P803 | 论文材料与演示脚本 | P2~P8 | docs/thesis/（待创建） | 一键起服务 + 一键重建数据 + 演示脚本可复现 | ⬜待办 |
---

## P7-精修 · 角色工作台 / 动效偏好 / 3D 可靠性（2026-11-10）

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| T-P631 | 七角色工作台与 FIN 权限修复 | T-P301,T-P613 | `DashboardView.vue`、`utils/dashboard.ts`、角色浏览器脚本 | 七角色各有真实队列与快捷入口；FIN 不请求 `/parts`；ADMIN/MGR 原口径断言不回退 | ✅完成(2026-11-10 49 张七角色×七分辨率 0 溢出，FIN parts 请求 0，10 项单测) |
| T-P632 | 用户级减少动态效果与登录精修 | T-P301 | `stores/ui.ts`、`motion/gsap.ts`、`AppShell.vue`、`LoginView.vue` | 开关持久化且与 OS 偏好取或；3D/转场同步降级；登录立即可用、主视觉可读 | ✅完成(2026-11-10 浏览器实测持久化、canvas=0、1440/390/360 0 溢出) |
| T-P633 | 3D 平板部件与相机/生命周期修复 | T-P617,ADR-0088 | `three/{builders,DeviceScene}.ts`、`Device3DPanel.vue`、单测 | 平板扬声器有真实网格；正交拾取/聚焦一致；切模型清理 tween；失败无假进度且控件降级 | ✅完成(2026-11-10 浏览器 3D 4 项交互+context lost；3 项结构单测) |
| T-P634 | 全站回归、技能盘点与交付记录 | T-P631~633 | `docs/design/ui-revamp/`、`docs/journal/`、三件套 | build/lint/test 实测；关键页多分辨率截图；记录未做视频/真实 GLB 等边界 | ✅完成(2026-11-10 67/67 单测、build、类型检查；真实 e2e 阻塞登记) |

---

## ROUND-2 · 业务流程闭环 + 双模型 + 全站 UX（2026-11-10）

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| T-P701 | 操作能力模型（服务端下发） | T-P214 | `OrderCapabilityPlanner`、`OrderDetailVO` | 主操作唯一、阻断有原因、终态无动作；10 条单测 | ✅完成(2026-11-10 `OrderCapabilityPlannerTest` 10/10) |
| T-P702 | 工单工作台重构（8 分区 + 单主操作 + 助手侧栏） | T-P701 | `OrderDetailView.vue` | 分区合并；操作后就地刷新；AI 侧栏不丢对话 | ✅完成(2026-11-10 `vue-tsc`/`vite build`) |
| T-P703 | AI Provider 在线配置（加密密钥 + 热更新） | — | `V19`、`SecretVault`、`AiProviderService`、`Reloadable*` | 保存即生效、响应不含 Key、并发 409 | ✅完成(2026-11-10 `AiProviderConfigIT` 6/6) |
| T-P704 | 助手双模型切换控件 | T-P703 | `ModelSwitch.vue`、`AssistantConversationTab.vue` | 真实调用两种 Provider；不可用不可选；上下文保留 | ✅完成(2026-11-10 `AiProviderLiveIT` 3/3) |
| T-P705 | 3D 部件 ↔ 工单关联 | — | `V20`、`OrderFaultPartService`、`Device3DPanel.vue` | 标记落库、幂等、需诊断权限、详情可见 | ✅完成(2026-11-10 `OrderFaultPartIT` 4/4) |
| T-P706 | 3D 工作台增强（搜索/状态/工具栏/阶段轴/详情） | T-P705 | `Device3DPanel.vue` | 八项工具栏可用；搜索命中故障词；模型性质如实标注 | ✅完成(2026-11-10 构建通过；截图未跑) |
| T-P707 | 系统管理首页三段式 + 系统配置重构 | — | `AdminOverviewView.vue`、`AdminSystemView.vue`、`/admin/system/home` | 删 5 导航卡与运维文案；三段均可点处理 | ✅完成(2026-11-10) |
| T-P708 | 全站说明文案清理 | — | 12 个页面/组件 | 开发者词汇清零；保留必要操作提示 | ✅完成(2026-11-10 清单见报告 §4) |
| T-P709 | 全路由截图 + axe 复跑 | T-P702 | `frontend/scripts/*` | 5 档分辨率、0 横向溢出、0 严重违规 | ⬜待办(阶段一独立 axe 发现 2 项 serious，详见报告) |
| T-P710 | DeepSeek 真实生成验证 | T-P703 | `AiProviderLiveIT` | 有效 Key 下的端到端问答 | ⏸阻塞(本机无有效 Key) |
| T-P711 | 部件维护状态（拆卸/维修/更换） | T-P705 | 新映射表 + 新 ADR | 结构部件与库存配件可映射 | ❓待决策(需先定映射口径) |
| T-P712～T-P714 | 已完成 UI 迭代，见 [任务归档](docs/archive/todo/2026-11-26-ui-iterations.md) | — | — | — | ✅归档 |
| T-P715 | 业务闭环修复：阶段收敛 / 建单与导入 / 撤销报错 / 平板结构 | T-P714 | 改造 `OrdersView`、`OrderDetailView`、`OrderActionDrawer`、`Device3DPanel`、`utils/orderStatus.ts`、`api/endpoints.ts`、`device-graph/*`、`three/catalog3d.ts`；新增 `OrderCreateDrawer.vue`、`OrderImportDrawer.vue`、两张平板结构 SVG | 撤销/拒修可提交；已受理不出现报价与质检分区；3D 形态不可人工切换；建单与 CSV 导入可用；开发者文案清零 | ✅完成(2026-11-12 `vue-tsc`/`eslint` 0 error/`vitest 82`/`vite build` + 真实后端联调截图) |
| T-P716 | Round-3：资产清理 + R115 行锁 + 平板 3D 重建 | T-P715 | `docs/maintenance/CLEANUP-MANIFEST.md`、`scripts/clean-artifacts.sh`、`db/verify/duplicate-active-orders.sql`、`ADR-0090`、`OrderService#requireNoActiveOrder`、`three/builders.ts`、`views/DeviceModelLab.vue` | 清理可复现且不误删证据；同设备并发建单只成一张；平板装配体可拆可点选 | ✅完成(2026-11-13 清理 −5.8GB/单测 4-4/`vitest 82`/`build` 通过；**双实例并发实测未做**，见 `ROUND-3-REPORT.md §5.1`) |
| T-P717 | Round-4：隔离库全量迁移 + 双实例并发验收（R118） | T-P716 | `tools/concurrency/*`、`ADR-0090 §9`、`OrderService`、`RepairOrderMapper` | 空库/V15/V18 三条迁移路径通过；两独立 JVM 90 轮同设备建单只成一张，`ACTIVE_DUP=0` | ✅完成(2026-11-16 90 轮全绿 + 锁等待 4670ms；修 2 缺陷) |
| T-P718 | Round-4：EGO 多空间/多账户桌面端业务链 A~G + 权限对抗 | T-P717 | `tools/qa/round4/*`、`docs/qa/round-4/*`、`OrderActionDrawer.vue`、`base.css` | 7 角色 8 空间真实点击跑通 A~G；权限 9 项有后端判定；四档分辨率 0 溢出 | ✅完成(2026-11-16 录像 11 段 + 截图 110+；修 R122，登记 R121/R123) |
| T-P719 | Round-4：笔记本/手机结构重建（R119） | T-P718 | `frontend/src/three/builders.ts`、`DeviceScene.ts`、`resource/models/*` | 笔电/手机独立装配（非盒体堆叠），可拆解/选中/聚焦；实验台可切换 | ✅完成(2026-11-16 笔电 238 网格/手机 86 网格；CAD 获取 BLOCKED) |
| T-P720 | 产品迭代阶段一：能力、现状与验收基线 | T-P718、T-P719 | `docs/maintenance/product-stage-1.md`、`AGENTS.md`、`.agents/skills/` | 启动隔离实例，记录核心页面与自动无障碍结果、风险优先级、工具/资产授权、手机方案与分阶段门槛 | ✅完成(2026-11-25 V20 独立启动、真实 Edge 基线、独立 QA 与 glTF 工具验证，未通过项见报告) |
| T-P721 | 工单状态写入权限与保修裁决闭环 | T-P720 | `OrderActionService`、`OrderAccessGuard`、`OrderDetailView.vue`、`docs/api/endpoints-order.md` | 锁定真实角色和数据范围，浏览器可完成保修评估及有权岗位裁决，隔离库状态/证据/失败语义通过独立 QA | ✅完成(2026-11-27 Edge 管理员在保 S30 回读、经理非保 S70 回读，隔离权限 IT 通过) |
| T-P722 | 手机 GLB 垂直样板与设备扩展门禁 | T-P720、T-P721 | `resource/models/`、`frontend/src/three/`、`Device3DPanel.vue`、`order_fault_part` 契约 | 来源可追踪，真实浏览器可拆解、聚焦、从工单回读故障部件；验收后复用管线至平板和笔记本 | ✅完成(2026-11-27 三类 GLB 实产、独立 Chromium 视觉、工单与诊断回读) |
| T-P723 | 全局工作区与证据链迭代 | T-P720、T-P721 | `frontend/src/views/`、`frontend/src/components/domain/AttachmentPanel.vue`、`frontend/src/styles/tokens.css`、`frontend/e2e/`、管理首页查询 | 同条件截图、核心任务成本不增，严格 axe、键盘与减动验证，补齐干净库管理首页与证据预览 | ✅完成(2026-12-03 V24、退款网页交接、证据回读、概览粘性布局；发布预览 96 通过及剩余用例复测通过，详见 STATUS) |
| T-P724 | 数据库资产字典与结构治理 | T-P720 | `docs/design/09-db-schema.md`、`db/migrations/`、`db/verify/` | 实库全表台账，独立空库/V20 升级、数据与恢复验收 | ✅完成(2026-11-26 41 表资产台账、空库与 V20 增量、数据哈希和恢复实测) |
| T-P725 | 仓库文件盘点与生命周期治理 | T-P720 | `AGENTS.md`、`.gitignore`、`docs/maintenance/CLEANUP-MANIFEST.md` | 分类台账、引用核验、安全整理及前后对照 | ✅完成(2026-11-26 各项处置见 CLEANUP-MANIFEST，预演与参数拒绝通过) |
| T-P726 | 设备类型与档案结构 | T-P721、T-P722 | 设备档案、建单、设备结构、V22 | 三类建单与模板一致，未知、冲突、旧记录与加载失败可解释 | ✅完成(2026-12-03 设备 Edge 5/5，档案带入实测，V22 迁移通过) |
| T-P727 | 用户错误提示治理 | T-P723 | 前端请求错误层、业务页、管理页 | 按模块对照失败原因、权限、库存、表单及不明结果 | ✅完成(2026-12-03 12 条展示层断言和 3 条浏览器验证，其余抽查限制见日记) |
| T-P728 | 配件分类与型号适配 | T-P726、T-P204、T-P210 | 配件、报价、库存、V23 与演示数据 | 三类闭环、拒绝不适配、库存及历史快照验收 | ✅完成(2026-12-03 隔离库存闭环 3/3、快照复验、两次种子一致) |
| T-P729 | 三类设备高质量三维资产升级 | T-P722、T-P726 | `tools/models/`、`resource/models/`、两处三维入口 | 三类同角度 Blender/Web 组装、爆炸、细节及独立视觉评审；真实部件、拆解、选中、复位；逐项授权、来源及可复现加工 | ⬜待办（v4 已制作并通过三类 GLB 重导入、格式和相对视觉门禁；绝对视觉及最终 Web 复验仍未验毕，不降标为完成；不再受单一 Librem 5 限制） |
| T-P730 | 七角色同浏览器并行与业务交接 | T-P718、T-P721、T-P728 | `frontend/e2e/role-sessions.spec.ts`、`AfterSalesPanel.vue`、隔离账号与工单 | 并行登录、刷新和退出互不影响；逐角色业务正例、跨网点和权限拒绝、当前凭据交接 | ✅完成(2026-12-03 常用入口并行测试 1/1、隔离业务与售后回归 6/6、退款结案前后对照) |
| T-P731 | 业务链路审查与确定性缺陷修复 | T-P717、T-P723、T-P728 | 工单建单、售后派生、幂等入口、隔离集成测试 | 复核数据范围、动作、保修、库存及并发；确认缺陷修复有隔离回归 | ✅完成（2026-12-04 `5854040`，提交快照隔离集成 121/121，工作区业务浏览器 19/19） |
| T-P732 | 完整项目按角色显示与阶段交付 | T-P729、T-P730、T-P731 | 路由、工单、库存及员工与管理总览、角色回归 | 七个角色按有效权限显示入口，验证直接访问及跨网点拦截，交付阶段分支 | ✅完成（2026-12-04 `7f37ad1`，定向浏览器 32/32） |
| T-P733 | 存量设备结构与空弹窗 | T-P726、T-P729、T-P732 | 型号目录、工单与档案读模型、结构入口 | 精确命中可预览、未知类型无空弹窗、类型和权限校验可回归 | ✅完成（2026-12-04 两入口同记录截图，终版浏览器 9/9，隔离后端 363 通过） |
| T-P734 | RC1 权限、历史环境、资产恢复与交付 | T-P729、T-P733 | backend、V25、frontend、tools/release | 新旧环境迁移与角色/撤销回归、构建与独立资产/视觉门禁、清洁功能分支提交 | ✅完成（RC1 源码合入 72a4b9c，视觉提升见 T-P729） |
| T-P735 | 工作区与源码交付整理 | T-P723、T-P725 | frontend、README、.gitattributes | 两档视口、前端门禁与源码包检查 | ✅完成（2026-12-14 [记录](docs/journal/2026-12-14-codex-workspace-polish.md)） |
| T-P736 | 配件列表请求整合 | T-P728 | PartsView.vue、配件查询接口 | 保持网点权限与未初始化语义，按页读取库存并校验单项失败 | ✅完成（2026-12-16 [批量及单项余额一致，异网点未建账](docs/journal/2026-12-16-codex-delivery.md)） |
| T-P737 | 独立交付与权限验收 | T-P735 | frontend、backend、db、tools/release | 干净迁移、角色/设备/知识回归、配置可用、无样本入库 | ✅完成（2026-12-16 [V26 无种子、49 项浏览器回归及独立部署](docs/journal/2026-12-16-codex-delivery.md)） |
| T-P738 | 配件到货入库 | T-P736 | V26、PartReceiptService、PartsView | 首次建账、补货、幂等、权限及网点隔离 | ✅完成（2026-12-16 [入库、补货、重放、跨网点及财务拒绝通过](docs/journal/2026-12-16-codex-delivery.md)） |
| T-P739 | 交付可用性 | T-P738 | tools/release、交付配置 | 两入口登录、独立副本首单、服务恢复 | ✅完成（2026-12-16 双环境登录、首单及断线重放通过） |
