# P2 Checkpoint 独立审查报告（2026-10-29）

> **审查者角色**：独立审计（非本轮实现者）。**本轮未修改任何被审查的业务文件、未提交、未推送。**
> **审计对象身份**：`HEAD=b6e9809249229fbe2902ec084c62f1a9f9991c04`，分支 `feat/p1-exit-p2-core`（无 upstream）。
> **对象指纹**：173 个改动/新增文件的 `git hash-object` 清单，汇总 `sha256=8363c7572e3b30dd93a5b5fd247baaaaed785d88a4480469bb1215103df99488`。
> 审查开始与结束时各算一次，**`diff` 为空（IDENTICAL）**——审计期间工作区未被任何人（含其他 Agent）改动。

---

## 1. 当前工作区与分支事实【已核实】

| 项 | 实测值 | 与历史报告是否一致 |
|---|---|---|
| 仓库根 | `D:/wxxm` | 一致 |
| 分支 | `feat/p1-exit-p2-core` | 一致 |
| HEAD | `b6e9809`（`docs(governance): 同步 T-P104 本地提交号并对齐交接状态`） | 一致 |
| upstream | **无**（`git rev-parse @{u}` 报错） | 一致（HANDOFF 已写明"从未推送"） |
| 与 `origin/main` | 领先 **14** 提交，落后 0 | — |
| `origin/main` 内容 | 仅 `b619c07 Initial commit` | 说明远程主干仍是空壳 |
| `origin/docs/p0-archaeology` | `f11bfee`，落后本地同名分支 5 提交 | 本地未推送的提交不止 P2 |
| 工作区稳定性 | 15 分钟内无文件变动；无 Maven/测试进程指向 `D:\wxxm` | 稳定 |
| 其他进程 | 仅 2 个 `java.exe` 属**上游 LIMS**（`C:\Users\142005\Desktop\lims`，8080 端口） | 与本项目无关 |

> **判定**：分支与 HEAD 与历史报告一致；但**"从未推送"导致远程无任何备份**，本轮所有成果只存在于本机工作区。

---

## 2. 实际文件清单与数量【已核实】

历史报告称"131 项改动（约 11 修改 + 120 新增）"。**实测不符**：

| 口径 | 历史报告 | 实测 | 差异 |
|---|---|---|---|
| 已跟踪文件修改 | ~11 | **22** | +11 |
| 未跟踪新增 | ~120 | **151** | +31 |
| 合计 | ~131 | **173** | **+42** |

> 注：`git status` 默认把未跟踪**目录**折叠为 1 行（显示 126 项）；`-uall` 展开后为 151 项。历史报告的 120 很可能取自折叠视图，**低估了 31 个文件**。

### 2.1 新增文件构成（151 项）

| 类别 | 数量 | 行数 | 说明 |
|---|---|---|---|
| 主代码 `.java`（`src/main`） | **123** | 12,300 | vo 32 / service 31 / mapper 16 / entity 14 / controller 11 / common 11 / domain 5 / security 2 / dto 1 |
| 测试代码 `.java`（`src/test`） | **22** | 4,340 | IT 13 / unit 9 |
| 文档 `.md` | **6** | 2,114 | 设计 2 / 测试 3 / ADR 归档 1 |
| 二进制 / 日志 / 环境文件 | **0** | — | ✅ 无一例 |

### 2.2 已跟踪文件修改（22 项）按职责

| 组 | 文件 | 归属 |
|---|---|---|
| 治理 | `AGENTS.md`（+1 行，`ADR-0052` 例外）、`DECISIONS.md`、`STATUS.md`、`HANDOFF.md`、`TODO.md`、`.gitignore`（+`_qa115/`） | P1 收尾 + P2 裁决 |
| 契约 | `docs/api/{api-spec,endpoints-order,README,api-acceptance-matrix}.md` | P2（v2.2） |
| 测试文档 | `docs/test/2026-10-28-t-p104-backend-skeleton.md` | P1 收尾 |
| P1 收尾代码 | `service/AuthService.java`、`service/PermissionService.java`、`mapper/RbacMapper.java`、`it/AuthFlowIT.java` | P1（`QA115-D01`、`T-P107`） |
| **P1/P2 混合** | `common/ApiCode.java`、`common/exception/{Business,BadRequest,Conflict}Exception.java`、`common/handler/GlobalExceptionHandler.java`、`mapper/CustomerMapper.java` | **同一个文件同时承载两阶段改动** |

> **判定**：173 项中**没有一项是构建产物、日志、快照或凭据文件**；`backend/target/`、`_logs/`、`_qa115/`、`_reference/` 的已跟踪文件数均为 **0**。
> 但"120 项新增 ≈ 120 个交付物"的推论不成立：13 个 IT + 9 个 unit 是验证载体，32 个 VO 是响应契约映射，实际**业务能力**集中在 31 个 service 与 11 个 controller。

---

## 3. 96/96 与 103/103 的复验结果【已核实】

**执行条件**：无其他测试进程；`wxxm_test` 库独占；JDK 21.0.12.1 + Maven 3.8.8；`DB_PASSWORD` 已置备（IT 的 `@EnabledIfEnvironmentVariable` 不会跳过）。

| 门禁 | 命令 | 首次 | 二次（`clean` 后） | 判定 |
|---|---|---|---|---|
| 单测 | `cd backend && mvn -o -B test` | **96 / 0 / 0 / 0**，exit 0 | `mvn -o -B clean test` → **96 / 0 / 0 / 0**，`BUILD SUCCESS`，**0 编译告警** | ✅ 与报告一致，且**不是增量编译的假绿** |
| 集成 | `cd backend && mvn -o -B -Pit test` | **103 / 0 / 0 / 0**，exit 0 | 重跑 → **103 / 0 / 0 / 0**，exit 0 | ✅ 与报告一致，可重复 |

> 格式：`Tests / Failures / Errors / Skipped`。**Skipped 恒为 0**，说明不是"环境缺失静默跳过"造成的假绿。

### 3.1 集成测试实际执行的类与数量

`AuthFlowIT 17`、`DataScopeIT 16`、`OrderActionIT 12`、`OrderCreateIT 11`、`WarrantyFlowIT 9`、`QuoteFlowIT 7`、`AuthLiveHttpIT 6`、`QcRoundIT 5`、`PageAndQueryGuardIT 4`、`ReportSnapshotIT 4`、`ConcurrencyIT 3`、`DeliverIT 3`、`DevProvisioningIT 3`、`AuthAuditIT 2`、`P2EndToEndIT 1` = **103**。

### 3.2 测试数据库状态【已核实】

- `flyway_schema_history` 10 行（`1`~`9` + `R__seed_reference`），**`success=1` 全绿**；表数 **25**（24 业务 + flyway）。
- 跑完后残留检查：`repair_order=0`、`customer(id≥900000)=0`、`order_status_log=0`、`report_version=0`、`idempotency_record=0`、`it*` 账号 `=0`。**夹具自清理有效，未污染基线**。

### 3.3 数字对得上，但**证据链有洞**【已核实】

- `docs/test/2026-10-28-p1-exit-gate.md` 的 mtime 为 **16:11:58**，而 P2 第二段的测试类（`QcRoundIT`/`DeliverIT`/`ReportSnapshotIT`/`P2EndToEndIT`）建于 **17:10~17:15**。
- 因此 **P1 出口报告不可能覆盖 96/103**；这两个数字只出现在 `STATUS.md` 与 `HANDOFF.md`（17:18 写入），**`docs/test/` 下没有任何 P2 测试报告**。
- `docs/journal/` 最新为 `2026-10-28-qi-round9-t-p104.md`，**无 P2 轮次日记**——违反 `AGENTS §3.3` 第 1 条。

> **判定**：数字**真实且可复现**（本轮独立复跑两次一致），但**当时并未留下可独立复核的报告**。这属于治理缺陷，不是测试造假。

---

## 4. P2 核心不变量审计

图例：✅ 代码+测试双证 ｜ ⚠️ 部分 ｜ ❌ 有实现但**无测试证据**

| # | 不变量 | 源码 | 测试 | 结论 |
|---|---|---|---|---|
| 1 | 每次成功迁移写正确流水 | `OrderActionService.java:224-231`（条件 UPDATE 成功后**唯一一次** `writeAction`）；`OrderStatusLogWriter.java:86-96` | `OrderCreateIT`（首条 `from_status=NULL`）、`QuoteFlowIT`（`event_type=4`）、`P2EndToEndIT` | ✅ 全仓仅 `OrderActionService:220` 一处设置 `update.status`，无旁路 |
| 2 | action→`event_type` 符合 DDL 闭集 | `OrderAction.java:24-61`（13 码 → 1/2/3/4）；DDL `V3:111` `CHECK IN (1..6)` | `OrderStateMachineTest`（13 码映射 + 5 条回退边） | ✅ 代码只产 1~4，`5/6` 由售后与 `PATCH` 承担，边界正确 |
| 3 | 非法迁移 = 真实 400 | `GlobalExceptionHandler.java:67-80`（唯一出口）；`BusinessException.illegalTransition` **已物理删除** | `OrderActionIT` M-ACT-22/23/24/25/26/27 + "边非法先于版本冲突" | ✅ 门禁复核：`grep illegalTransition = 0`、Controller 内 `badRequest() = 0` |
| 4 | 403 / 401 为真实状态码 | `RestAccessDeniedHandler`、`GlobalExceptionHandler:157-170` | 403：`OrderActionIT`、`DataScopeIT`、`QcRoundIT`；401：`AuthFlowIT`、`DataScopeIT` | ⚠️ **`/actions` 本身的 401 无专项断言**（靠安全过滤器链保证，属框架级）；403 已充分 |
| 5 | 同状态竞争不产生双成功副作用 | `RepairOrderMapper:78-114` 条件 UPDATE + `version` | `ConcurrencyIT` 3 例（两线程同 `START_DIAGNOSIS` 恰一成功；同键并发只 1 单 1 流水） | ✅ 但**仅覆盖无边副作用动作**；带副作用动作（如 `REFUSE_REPAIR`）无并发用例 |
| 6 | **NFF 证据归属/审批/前置** | `OrderActionService:533-593`（N1~N6 六条前置逐条实现） | **仅 `OrderActionIT` 一条 403 用例** | ❌ **六条前置零测试**（无正例、无 `4104/4105/4107` 反例）→ **未验证** |
| 7 | **客户拒报价→取消保留历史报价与诊断** | `QuoteService:539-589`（`rejectOneShot` 只改 `status=4`，不删行）；`OrderActionService:604-610`（作废时 `void_reason=3`） | **`/quotes/{vid}/reject` 端点零测试**；无 `void_reason`、无"行仍存在"断言 | ❌ **未验证**：契约端点 + 核心不变量同时缺证据 |
| 8 | 质检退回不覆盖第一轮 | `QcService`（**只有 INSERT**，无 `UPDATE qc_check`） | `QcRoundIT.shouldKeepFirstRoundImmutableAcrossReturnAndRepair` | ✅ |
| 9 | 第二轮独立记录 | `QcService:132-141` + `uk_qc_order_round` | 同上（断言 `round_no=2` 新行） | ✅ |
| 10 | 交付后终态；返修/退款走售后事件 | `OrderStatus:isTerminal`；`DeliverIT` 断言 `4102` | `DeliverIT`（8 列一次写完 + 终态 `400/4102`） | ⚠️ 终态 ✅；**`after_sales_case` 无任何实现**（`T-P211` 未做，登记正确） |
| 11 | 报告读 `report_version` 快照，不实时聚合 | `ReportService:333-361`（`detail`/`content` 只读 `snapshot_json`） | `ReportSnapshotIT`（生成→签发→改源数据→GET 仍是旧快照） | ✅ |
| 12 | 改源数据后已签发报告与 `content_hash` 不变 | 同上 + DB 触发器 | 同上（**字节级** `snapshot_json` 相等 + hash 相等 + `version_no` 不变） | ✅ 证据强度足够 |
| 13 | 库存不绕过条件更新/幂等/非负 | `PartLedgerMapper:77-90`（`WHERE qty_reserved >= ?`）；DDL `ck_ps_nonneg`、`ck_ps_balance`、`uk_pst_biz_key` | `QuoteFlowIT`/`P2EndToEndIT` 间接覆盖释放 | ⚠️ **仅"释放"一条路径**；`T-P204/T-P210` 的预留/消耗/退回未实现，本轮**不应判通过** |
| 14 | 幂等与并发语义可区分 | `OrderActionGuard`（`REPLAY`/`IN_PROGRESS`/`KEY_REUSED`）；`GlobalExceptionHandler:99-111`（422 vs 409 + `Retry-After`） | `OrderCreateIT`（同键同体重放、同键异体 422）、`ConcurrencyIT`（同键并发回放） | ✅ 409+`IDEMPOTENCY_IN_PROGRESS` 与 422+`IDEMPOTENCY_KEY_REUSED` 语义清晰且被断言 |

---

## 5. 双写事故相关文件检查【已核实】

| 检查项 | 方法 | 结果 |
|---|---|---|
| 重复方法 / 重复签名 | 编译即证明（同签名必 `duplicate method`）；`mvn clean test` 全量重建 | ✅ 0 错误 |
| 临时补丁残留 | `grep -niE 'TODO|FIXME|HACK|临时|待补'` 全量主/测代码 | ✅ 仅 3 处无害命中（日期 pattern `XXX`、注释引述、`"hacker"` 测试字符串） |
| 同一业务动作重复实现 | 反查写入口：`order_status_log` 仅 `OrderStatusLogMapper:31` 一处 SQL；`update.status` 仅 `OrderActionService:220` 一处；400 仅 `GlobalExceptionHandler` 一处 | ✅ 单写入口成立 |
| `RepairOrderMapper` 两条 UPDATE | `applyUpdate`（通用条件更新）vs `applyWarrantyDecision`（保修 6 列 + 只写一次原值） | ✅ 职责不同，非重复 |
| 测试通过但契约未同步 | 逐项比对权限码、13 动作码、17 边、37/32/111、契约哈希 | 代码与契约**集合零差集**；但见下方文档矛盾 |
| 孤儿进程 / 后台脚本 | `tasklist` + 端口 8081 + 15 分钟文件变动 | ✅ 无本项目进程；无脚本会改动工作区 |
| 其他 Agent 并发编辑 | 审查前后 blob 清单 diff | ✅ **IDENTICAL**（`8363c757…` 两次相同） |

### 5.1 治理文档互相矛盾（**影响冻结判定**）

| # | 矛盾 | 证据 | 性质 |
|---|---|---|---|
| D-1 | `TODO.md` 中 `T-P214`/`T-P201`~`T-P206`/`T-P212`/`T-P213`/`T-P215` 全部标 **`⬜待办`**；`STATUS.md:13` 与 `HANDOFF.md:50-51` 却称"第一段/第二段已交付" | 两处原文对照 | 违反 `AGENTS §3.3`（每轮必须同步 `TODO.md`）；**台账是任务状态唯一权威，现在它说"没做"** |
| D-2 | `HANDOFF.md §0` 写"第一条闭环……**正在实现，尚未验收**"，同文件 `§3` 写"P2 第一段/第二段 **✅ 已交付**" | 同一文件自相矛盾 | 交接文档不可作为下一轮可靠入口 |
| D-3 | `docs/api/README.md:16` 写"**全部端点均未实现**：本目录只有契约，没有 Controller/Service/Mapper"，实际已实现 **28 个端点方法** | 计数对照 | 契约目录首页失真；`v2.2` 重冻结时该行就在旁边却未改 |
| D-4 | `STATUS.md:16` 记契约冻结 `sha256=84de5c8d…`；`docs/api/README.md:18` 的权威口径是 **LF 归一化 `sha1`** = `e5a4fd91…` | 复算 4 个文件全部与 README 一致 | **算法与值都写错**，按 STATUS 无法复现冻结校验 |

> D-4 的另一面是好消息：**契约本身零漂移**——`api-spec e5a4fd91…`、`endpoints-order c1563141…`、`endpoints-quote-part 6cda0a68…`、`endpoints-qc-report 4b5b249d…` 与 README 声明**逐字符一致**。

---

## 6. 凭据、配置与生成物扫描【已核实】

**扫描范围**：173 个计划入库文件全量。

| 类别 | 命中 | 人工判定 |
|---|---|---|
| 真实口令 / Token / API Key | **0** | ✅ |
| 占位符 | `backend/README.md` 与 `docs/test/…t-p104…md` 中 `'<本机口令>'`、`'<>=32 字节随机串>'` | ✅ 占位，非值 |
| 公开测试常量 | `ItTestPassw0rd!2026`（3 处）、`wxxm-integration-test-secret-key-…`（`application-test.yml` + 1 份 QA 报告） | ✅ `ADR-0047` 明确允许；仅 `src/test` 与测试 profile |
| 环境变量名 | `DB_PASSWORD`、`WXXM_JWT_SECRET`、`WXXM_DEV_PASSWORD`、`WXXM_DB_*` | ✅ 只有名字，无值 |
| `application.yml` 默认口令 | `password: ${DB_PASSWORD}`（**无缺省**）；`jwt-secret: ${WXXM_JWT_SECRET:}`（空默认 → 启动失败，`ADR-0051`） | ✅ 符合"缺配置即失败" |
| 机器绝对路径 | **2 处**：`backend/README.md:57`、`docs/test/2026-10-28-t-p104-backend-skeleton.md:209` 的 `export JAVA_HOME=/d/lims-tools/jdk-21.0.12.1+1` | ⚠️ 不影响安全，但**降低可移植性**（换机即失效） |
| 构建产物 / `_logs` / `_qa115` | 已跟踪数 **0 / 0 / 0**；`.gitignore` 覆盖 `backend/target/`、`db/target/`、`_logs/`、`_reference/`、`*.env`，本轮新增 `_qa115/` | ✅ |
| 一次性数据库凭据 / 快照 | 无 | ✅ |
| 文档引用不存在的文件 | 6 处为**未来交付物**（`mini-auth.md`、`08-3d-eval.md`、`3d-perf.md`、`authz-matrix.md`、`perf.md`、`rag-eval.md`），`TODO.md` 均标 `⬜待办`；`scripts/reset-demo.sh`/`p2-demo.sh` 为 `ADR-0054` 计划产物 | ✅ 属"计划未做"，非坏链 |
| 未使用类 / 失效脚本 | 抽查 `AfterSalesCaseMapper`、`ApprovalRecord`、`TimelineItem` 等均有引用；**无孤儿类** | ✅ |

---

## 7. 已发现缺陷及严重级别

> 级别定义：**高** = 核心不变量无证据或存在功能错误；**中** = 治理失效，阻碍冻结；**低** = 文档/健壮性瑕疵。

| ID | 级别 | 缺陷 | 证据 | 影响 | 建议 |
|---|---|---|---|---|---|
| **A-01** | **高** | `NFF_CLOSE` 六条前置（`result=NFF`/证据≥1/`qc_required=0`/无已耗件/报价未确认/审批通过）**无任何正例与反例测试** | `grep NFF backend/src/test` 仅 1 条 403 用例；`OrderActionService:533-593` 六条前置无对应用例名 | 不变量 6 无法判定；NFF 是"异常结案"高风险路径，误判即错收费/错免单 | 补 `NffCloseIT`：1 正例 + 6 反例（各断言 `4104/4105/4107` 与订单状态不变） |
| **A-02** | **高** | 契约端点 `POST /orders/{id}/quotes/{vid}/reject` **零测试**；"拒报价保留历史报价与诊断"无断言 | 全仓测试无 `/reject` 调用；无 `void_reason` 断言 | 不变量 7 无法判定；客户拒修主路径无回归保护 | 补 3 例：客户本人拒／员工代拒／拒后再 `REFUSE_REPAIR`，断言旧报价行仍在且 `status=4`、`diagnosis_revision` 行数不变 |
| **A-03** | **中** | `TODO.md` 任务台账与 `STATUS.md`/`HANDOFF.md` 状态矛盾（D-1、D-2） | 原文对照 | 下一轮无法判断"到底做完没有"；违反 `AGENTS §3.3` | 冻结前必须把 `T-P201~T-P206`/`T-P212` 按实际证据改为 `✅完成(日期 证据)`，或反之把 STATUS 降级 |
| **A-04** | **中** | 无 P2 测试报告、无 P2 journal（D-3.3 节） | `docs/test/` 与 `docs/journal/` 目录列举 | "已完成"缺可复核载体 | 补 `docs/test/2026-10-29-p2-checkpoint.md` + `docs/journal/2026-10-29-*.md` |
| **A-05** | **低** | `STATUS.md` 契约哈希算法与值写错（`sha256=84de5c8d` vs 实际 `sha1=e5a4fd91`） | 复算 | 按 STATUS 复现冻结校验会失败 | 改为 `sha1=e5a4fd91…` |
| **A-06** | **低** | `docs/api/README.md:16` "全部端点均未实现"已失真 | 28 个端点方法 | 误导新 Agent | 改为"已实现 28/37，剩余见 `TODO.md`" |
| **A-07** | **低** | `ReservationReleaser` 的 `biz_key = orderId:partId:3:requestId`，若客户端在**同一订单同一配件**的两次不同动作中复用同一 `requestId`，`uk_pst_biz_key` 会抛 `1062` → **HTTP 500** | `ReservationReleaser.java:98`；`Idempotency-Key` 不同故幂等层拦不住 | 边界场景 500（非数据损坏，事务回滚） | 在 `releaseAll` 捕获 `DataIntegrityViolationException` → 转 `4202`/`409`；或在契约中明确 `requestId` 全单唯一 |
| **A-08** | **低** | 2 处机器绝对路径 | 见 §6 | 换机不可用 | 改为 `export JAVA_HOME=<你的 JDK21 路径>` |

**未构成缺陷但需记录**：`AuthorizationProbeController` 仍存在（`R24`），已 `@Profile({"dev","test"})` 门控，生产不存在——**符合登记状态，不算隐患**，但 `T-P202` 落地后应删除。

---

## 8. 不能确认的事项与阻塞

| # | 事项 | 原因 | 处置建议 |
|---|---|---|---|
| U-1 | 不变量 10 的"返修/退款走售后事件" | `after_sales_case` 表在库，但**无 Service / 无端点**（`T-P211` ⬜） | 只能验"终态 + `4102`"；售后部分**不得**记通过 |
| U-2 | 不变量 13 的"预留/消耗/退回" | `T-P204`/`T-P210` 未实现，仅有 `RELEASE` 一条路径 | 按台账归入后续任务，本轮**不判通过**（与任务书要求一致） |
| U-3 | `T-P108b`（`shouldAllowTechSubmitDiagnosis` 层 3） | 台账登记"未执行"，但 `WarrantyFlowIT` 已用真 HTTP 跑通 `S10→S20→S30`（含 TECH 提交诊断） | **台账需复核**：可能已实质满足，应重新判定而非继续挂账 |
| U-4 | `db/verify/run-verify.sh` 全量 | 与 `-Pit` 同库互斥，本轮按纪律**未执行** | 保持 `T-P114` 风险接受状态 |
| U-5 | 前端 | `T-P105` 未开工，无 UI 可验 | P2 门禁只认 HTTP+DB，不阻塞 |

> **无阻塞项**：所有不能确认的事项都是"尚未实现并按台账归入后续"，**不是**"实现了但无法验证"。

---

## 9. 推荐的逻辑提交分组（**本轮不执行**）

### 9.1 关键约束

- `git commit -a` **不会**包含 151 个未跟踪文件；必须先 `git add` 指定清单。
- **禁止** `git add -A`：虽然本轮扫描未发现凭据/产物，但 `_logs/`、`_qa115/`、`_reference/` 只是被 `.gitignore` 挡住，一旦规则被改就会误入。
- **P1 与 P2 无法按文件干净拆分**：`ApiCode.java`、`BusinessException.java`、`GlobalExceptionHandler.java`、`ConflictException.java`、`CustomerMapper.java`、`DECISIONS.md` 这 6 个文件同时承载两阶段改动。按文件硬拆会产出**未经编译验证的中间提交**。

### 9.2 推荐方案：按"产物类型"切 3 个提交（顺序即依赖）

| # | 提交 | 内容 | 文件数 | 依赖 |
|---|---|---|---|---|
| **C1** | `docs(governance): P2 契约裁决与记忆收口` | `.gitignore`、`AGENTS.md`、`DECISIONS.md`、`docs/archive/decisions/deferred-*.md`、`docs/api/*`（4 个）、`docs/design/11|12`、`docs/test/*`（3 新增 + 1 修改） | 15 | 无（纯文档，不影响编译） |
| **C2** | `feat(backend): P1 收尾 + P2 核心闭环` | 22 项修改中的 15 个代码文件 + 145 个新增 `.java` | 160 | 依赖 C1 **不成立**（代码不引用文档），但 C2 是唯一经过 `clean test` 验证的完整状态，**必须整块提交** |
| **C3** | `chore(governance): 同步 STATUS/HANDOFF/TODO` | `STATUS.md`、`HANDOFF.md`、`TODO.md` | 3 | 依赖 C2（须先修 A-03/A-04 再提交，否则提交的是自相矛盾的状态） |

> **C3 必须先修 A-03**：现在提交等于把"台账说没做、状态说做完了"永久写进历史。

### 9.3 是否要先把 P1 基线与 P2 分离？

**不建议**。理由：分离需要对 6 个混合文件做 `git add -p` 逐块拆分，拆完的中间态**没有经过任何编译/测试**，而"可验证优先于好看"（`AGENTS §0` 第 3 条）要求每个提交可复现。若负责人坚持要历史清晰，正确做法是：先提交当前完整状态作为 C2，再在后续轮次用"补测试 + 修台账"的小提交补齐，而不是回头拆。

---

## 10. 是否达到可冻结状态

| 维度 | 判定 | 依据 |
|---|---|---|
| 工作区稳定 | ✅ | 审查前后 blob 清单 `IDENTICAL`；无并发写入者 |
| 测试与当前代码一致 | ✅ | `clean` 全量重建后 96/96；`-Pit` 两次 103/103；跳过 0 |
| 无 P0 级缺陷 | ✅ | 未发现数据损坏、越权、金额错算、状态机错边 |
| 无未解决的严重问题 | ❌ | **A-01、A-02 两条核心不变量无测试证据**；A-03 台账自相矛盾 |

### 结论

> **可以建立"代码基线提交"，但不能宣布"P2 已冻结/已交付"。**

- **建议立即做**：按 §9.2 执行 C1 + C2（先落一个可复现的绿色基线，避免成果只存在于本机工作区——当前分支无 upstream、远程无备份，**这是最大的现实风险**）。
- **冻结前必须补**：A-01、A-02 两个测试类（预计 1 个 IT 类 + 6~9 个用例），A-03 台账对齐，A-04 补报告与日记。
- **不建议**把 `T-P205`/`T-P206`/`T-P212` 在台账上标 `✅`，直到 A-01/A-02 关闭——那样会使"完成"失去可验证含义。

---

## 11. 后续 `T-P113` 及配件任务的前置风险

| 风险 | 说明 | 建议 |
|---|---|---|
| **R-A** `T-P113` 与 `T-P207` 的顺序 | 迁移仍以 `root@localhost` + `ON *.*` 执行；演示数据脚本要删数据 | **严格先做 `T-P113`**（建 `wxxm_migrator` 仅授 `wxxm_test.*`），再做 `T-P207`；否则误伤面覆盖全实例 |
| **R-B** 配件实现重复 | `ReservationReleaser` 已实现 `RELEASE` 的 SQL 口径；`T-P210` 若另写一套 `releaseStock`，会出现"同一业务动作两处实现"（正是本轮要防的双写形态） | `T-P210` 必须**复用** `PartLedgerMapper.releaseStock`，只补端点层校验与 `biz_key` 回放；把"不得新增第二条 release SQL"写进任务验收 |
| **R-C** `biz_key` 复用冲突（A-07） | 配件路径一旦扩展到 `RESERVE`/`CONSUME`，`requestId` 复用的 1062→500 概率上升 | 在 `T-P210` 一并修：统一捕获唯一键冲突并映射 `4202` |
| **R-D** `T-P215` 的 17 条边断言 | 当前 `P2EndToEndIT` 只覆盖正向主链（约 8 条边），回退 `B1~B5`、退回 `R2`、异常 `E3/E4` 分散在各 IT，**没有"17 条边逐条流水断言"的单一证据** | `T-P215` 需新增边覆盖矩阵测试，不能拿现有 IT 拼凑 |
| **R-E** 报告快照与配件明细 | `ReportSnapshotBuilder` 已读 `part_usage`；`T-P204` 落消耗后，快照的"配件明细"块才会首次非空 | `T-P204` 完成后必须**重跑 `ReportSnapshotIT`**，验证新块不破坏 `content_hash` 规范化 |

---

## 附录：本轮执行的命令与产物

| 命令 | 结果文件 |
|---|---|
| `git status --porcelain=v1 -uall` | `_logs/audit-p2/changed-files.txt`（173 行） |
| 逐文件 `git hash-object` | `_logs/audit-p2/baseline-blobs.txt` / `after-blobs.txt`（`diff` 空） |
| `cd backend && mvn -o -B test` | `_logs/audit-p2/mvn-test.log`（96/96，exit 0） |
| `cd backend && mvn -o -B clean test` | `_logs/audit-p2/mvn-clean-test.log`（96/96，`BUILD SUCCESS`） |
| `cd backend && mvn -o -B -Pit test`（×2） | `_logs/audit-p2/mvn-it.log` / `mvn-it2.log`（103/103，exit 0） |
| 权限码集合比对 | `_logs/audit-p2/all-perm.txt` vs `db-perm.txt`（差集仅 3 个 `*:self`，与契约 §4.2 注一致） |

> 上述产物均在 `_logs/`（gitignored），**未进入待提交清单**。
