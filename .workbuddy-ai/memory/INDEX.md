# INDEX.md · 记忆入口（唯一）

> **新 Agent 的第一个动作是读这一页，不是读 244MB 参考仓库。**
> 本页只做导航，不复制正文。规模预算 ≤ 120 行。

---

## 1. 五分钟上手（按顺序，读完即止）

| # | 读什么 | 为什么 |
|---|---|---|
| 1 | `STATUS.md` §1~§3 | 现在什么状态？测试基线？有哪些阻塞？ |
| 2 | `HANDOFF.md` | 上一轮停在哪？下一轮第一件事？ |
| 3 | `docs/journal/2026-12-04-codex-legacy-device-structure.md` | 存量档案与结构模板的读写边界 |
| 3 | `DECISIONS.md`（只看 `Status: Accepted`） | 有哪些不能违反的约束？ |
| 4 | `TODO.md`（只找本轮任务 ID） | 依赖满足吗？改哪些文件？验收标准？ |
| 5 | `AGENTS.md` §7 / §10 / §14 | 状态机、模型边界、测试门禁、命名规范 |

**读不出来就说明没读懂，不要开工。**

## 2. 文件地图与新鲜度

| 文件 | 职责（唯一权威） | 最后更新 | 预算 |
|---|---|---|---|
| `AGENTS.md` | 长期规则、权限边界、视觉与设备资产纪律 | 2026-11-27 | 400 行 |
| `STATUS.md` | 当前可验证状态、测试基线、风险 | **2026-12-04** | 150 行 |
| `TODO.md` | 活跃任务台账（ID/依赖/文件/验收） | **2026-12-04** | 250 行 |
| `HANDOFF.md` | 最近一次交接 | **2026-12-04** | 150 行 |
| `DECISIONS.md` | 现行有效决策（ADR，含 Status；最新 `ADR-0096`） | **2026-12-03** | 300 行 |
| `.workbuddy-ai/memory/INDEX.md` | 本页：导航与新鲜度 | **2026-12-04** | 120 行 |
| **`backend/`** | **后端工程（Boot 4.1.2）：统一响应/异常、JWT 认证、RBAC、审计、测试与运行说明** | **2026-10-28** | — |
| `docs/audit/00~05` | 上游 LIMS 考古（只增不改） | 2026-10-26/27 | 单篇 ≤ 600 行 |
| `docs/audit/06-round-1-report.md` | 第一轮完成报告 + 冲突裁决 | 2026-10-27 | ≤ 600 行 |
| `docs/review/01-architecture-review-r2.md` | **第二轮独立评审（含推翻项）** | **2026-10-27** | ≤ 600 行 |
| `docs/design/01~07` | 复用矩阵/业务模型/路线图/知识助手/UI/小程序/**领域架构（状态机/表/不变量）** | **2026-10-27** | 单篇 ≤ 600 行 |
| **`docs/design/08-db-consistency-review.md`** | **数据库实施前一致性审查与终裁（C1~C9 + 次要项 + ADR 正文）** | **2026-10-27** | ≤ 700 行 |
| **`docs/design/09-db-schema.md`** | **数据字典唯一权威（24 表列级定义 + 枚举 + 不变量映射 + 迁移清单 + 失败 runbook）** | **2026-10-27** | **≤ 1400 行**（列级参考手册，长度随表数线性增长；**超 1400 必须按 核心/支持/基础设施 三册拆分**） |
| **`docs/design/10-rbac-v9-design.md`** | **RBAC 收敛设计**：37 行 canonical 菜单表、`V9` 三段式算法、断言 A1–A9、附件/配件六问裁决 | **2026-10-28** | ≤ 230 行 |
| `docs/api/api-spec.md` | **契约主干**（`v3.0`；P6 二轮增量见 `endpoints-admin-p6r2.md` v3.1）：通用约定/认证/错误分层（`ADR-0044`）/**权限注册表 35 码（32 个进 `sys_menu`）/角色矩阵 111 对**/幂等并发协议/动作码指针/端点总览 37/首批顺序 | **2026-10-28** | 单篇 ≤ 600 行 |
| `docs/api/endpoints-order.md` | 报修单/诊断/保修/`actions` 动作码总表（13 码 17 边）/审批（11 端点） | **2026-10-27** | ≤ 600 行 |
| `docs/api/endpoints-quote-part.md` | 报价/配件（预/耗/退/**释放**）/主数据查询（12 端点） | **2026-10-27** | ≤ 600 行 |
| `docs/api/endpoints-qc-report.md` | 质检/报告/售后/附件（9 端点） | **2026-10-27** | ≤ 600 行 |
| **`docs/api/endpoints-assistant.md`** | 智能维修助手 1 端点 + `answerType` 闭集 + 引用真实性（契约 `v2.8`） | **2026-11-04** | ≤ 200 行 |
| **`docs/api/api-acceptance-matrix.md`** | **逐端点验收矩阵（200 条，QA 维护）** | **2026-10-27** | ≤ 600 行 |
| `docs/governance/*` | 启动/收尾清单、日记与交接模板 | 2026-10-26 | — |
| `docs/journal/` | 每轮过程、踩坑、可复用结论，近期见 [角色工作区与阶段交付](../../docs/journal/2026-12-04-codex-role-workspaces.md) | **2026-12-04** | 单篇 ≤ 200 行 |
| **`docs/design/26-audit-identity.md`** | 审计主体口径（`ptype:id`）、显示名与快照的边界（`R42`） | **2026-11-02** | ≤ 200 行 |
| **`docs/design/27-attachment-scan-and-storage.md`** | 附件扫描与存储的技术决策（`R49`/`R50`） | **2026-11-02** | ≤ 300 行 |
| **`docs/design/28-r60-trigger-definer.md`** | 触发器 DEFINER 最小权限方案（`R60`） | **2026-11-03** | — |
| **`docs/design/29-attachment-storage-abstraction.md`** | **存储抽象实施记录**：修改前/后架构、Provider 接口与差异、键兼容、MinIO/S3 边界 | **2026-11-03** | ≤ 300 行 |
| **`docs/design/30-e2e-resource-policy.md`** | **E2E 资源与证据保留策略（`R68`）**：口径重建、三策比较、产物四分类 | **2026-11-03** | ≤ 300 行 |
| **`docs/design/35-repair-assistant.md`** | **P5 生成式维修助手实施设计**：Provider/上下文预算/结构化回答/引用绑定/两层拒答/V13 权限与日志 | **2026-11-04** | ≤ 300 行 |
| `docs/test/` | 测试与验证证据（含 T-P109 spike 报告） | **2026-11-03** | 单篇 ≤ 400 行 |
| `docs/test/e2e/` | 每轮 E2E 原始统计 JSON + stats TSV + `run-meta.json`（入库证据） | **2026-11-03** | — |
| `docs/knowledge/` | 已验证的选型/口径/模板 | **2026-10-27** | 单篇 ≤ 300 行 |
| `.agents/skills/` | 可复用操作技能，新增 `product-visual-qa`、`device-asset-pipeline` | **2026-11-25** | 单篇 ≤ 300 行 |
| `docs/archive/` | 冻结历史（归档后才存在） | — | — |
| `_reference/lims/` | 上游只读副本（**gitignore，禁止提交**） | 固定 `f557e0c` | — |

## 3. 我要做 X → 读这些

| 我要做的事 | 先读（按序） | 再读代码 | 注意 |
|---|---|---|---|
| 设计/修改状态机 | **`design/07-domain-arch.md §3`（定稿：动作码 + 四张边表）** → `AGENTS.md §7.1` | `_reference/lims/.../SampleStatusTransition.java` | 四张表**不得合并**；入口是 `action` 不是 `targetStatus`（`ADR-0031`） |
| 写规则判定（保修/质检） | `design/02-domain-model.md` §5 → `AGENTS.md §7.2` | `.../service/judge/JudgeEngine.java` | 纯函数、`BigDecimal.compareTo`、闭集外 fail-loud |
| 建表 / 改表 | **`design/09-db-schema.md`（24 表列级字典，唯一权威）** → `design/08-db-consistency-review.md`（为什么这么定）→ `AGENTS.md §9` → `ADR-0006/0007/0017/0033/0035/0037~0043` | `db/migrations/V*.sql` | 单一迁移链（Flyway 12.4.0）；`deleted_at` + `active_flag`；**禁止 `IF NOT EXISTS`**；每迁移末尾 `should_be_N` 自检；**库 `wxxm_test` 验证、`wxxm` 是应用库、`lims` 只读** |
| 起后端 / 连数据库 | **`backend/README.md`** → `AGENTS.md §6` → `ADR-0020`（技术栈）→ `ADR-0051`（缺配置即失败） | `backend/src/main/java/com/wxxm/**` | 端口 **8081** + `/api`；后端默认连 **`wxxm_test`**（`ADR-0050`）；需 `DB_PASSWORD` + `WXXM_JWT_SECRET`；`JAVA_HOME` 指 JDK21 |
| 写第一批后端接口 | **`docs/api/api-spec.md §8/§9`（批次与完成条件）→ 对应端点册（14 项要素）→ `api-acceptance-matrix.md`（按 ID 落测试）** | — | `V9` 已落地（37 菜单/111 授权），权限数据可直接用；`T-P112` 已完成（`ADR-0047`），置备命令见 `backend/README.md`；动作只走 `action` 码，禁 `targetStatus` |
| 做认证 / 权限 | `AGENTS.md §6.2` → `ADR-0011` → **`api-spec §2/§4`（JWT 无状态、35 权限码中 32 个进 `sys_menu`、`CUSTOMER` 是主体类型）** → `ADR-0045`（RBAC 数据归 `V9`） | `backend/src/main/java/com/wxxm/security/**`、`service/AuthService.java`、`mapper/RbacMapper.java` | 401/403 必须真状态码；**无状态 JWT 无法即时吊销**（`R11`）；鉴权只查 `sys_role_menu`、不过滤 `sys_menu.status` |
| 做前端路由/菜单 | `design/05-ui-3d-plan.md` §3 → `ADR-0009` | `frontend/src/router/*` | 显式注册表；catch-all 最后；404→403 |
| 接知识助手 / 做 RAG | `design/04-knowledge-assistant-plan.md` → `ADR-0012`/`ADR-0026` | 上游 `_reference/lims/backend/.../service/ai/*`、`.../mapper/GbClauseMapper.xml` | 现状是词法召回；先建评测集；原生 VECTOR 不可用 |
| 做小程序 | `design/06-miniprogram-plan.md` → `ADR-0015` | — | P7 前不动手 |
| 改附件存储 / 接对象存储 | **`design/29-attachment-storage-abstraction.md`** → `ADR-0067`/`ADR-0061` → `design/27 §二` | `service/attachment/{AttachmentStorage,LocalAttachmentStorage,AttachmentDigest}.java`、`config/AttachmentStorageConfig.java` | 键与契约不变；**新 Provider 先过 `AbstractAttachmentStorageContract` 再谈接线**；`storage_key` 不出网；不静默回退 local |
| 跑 E2E / 看资源增长 | **`design/30-e2e-resource-policy.md`** → `ADR-0068` → `docs/test/2026-11-03-e2e-isolation.md` | `tools/e2e/run-e2e.sh` | 只在 `wxxm_e2e_*` 上跑；每轮看 `_logs/e2e-run/run-meta.json`；**`_logs` 已 899MB，别再用批量删除清理** |
| 评估要不要 3D | `design/05-ui-3d-plan.md` §5 → `ADR-0014` | — | 三场景之外一律不做 |
| 接手/交接 | `HANDOFF.md` → `docs/governance/START-CHECKLIST.md` | — | 先跑 `scripts/preflight.sh` |
| 判断"某方案要不要改" | `docs/review/01-architecture-review-r2.md` §0 判决表 | — | 先看是否已被推翻，别重复讨论 |

## 4. 已知的坑（一条一行，别再踩）

1. 上游 `db/init` 缺 `void_status`（V8 才有）→ 双轨 DDL 必然腐化 → 只用迁移链。
2. 上游 `deleted=BIGINT` 存行自身 id，实体却是 `Integer`，且**禁止** `baseMapper.delete()`（无强制）→ 改 `deleted_at`。
3. `from_status/to_status` 无法区分"退回"与"回退"，必须靠 `event_type`。
4. `mvn compile` 在 JDK 8 下报的是**乱码语法错误**，真因是版本（JDK 11 会明确说 `不支持发行版本 17`）→ 别被编码假象误导。
5. 前端 `MainLayout` 的 `keydown` 监听未移除（上游潜伏 bug）→ 新代码用 `useEventListener`。
6. 上游"261 项单测通过"是**文档记载**，本轮无法复跑（无 JDK17）→ 引用必须带前缀。
7. **`UNIQUE(业务键, deleted_at)` 不生效**：MySQL 唯一索引把 `NULL` 视为互不相等，两条"未删除"的同号行不会冲突 → 必须用 STORED 生成列 `active_flag`（`ADR-0038`）。验证要"先删再插"成对跑，只测插入会假绿。
8. **Flyway 12.4.0 的 MySQL 解析器不允许一个文件里出现两次 `DELIMITER` 切换**（报 `Delimiter changed inside statement`）→ 多触发器必须放进**同一对** `DELIMITER $$ … $$`，每个触发器以 `$$` 结尾。
9. **MySQL DDL 非事务**：迁移中途失败，失败前已执行的 `CREATE TABLE` **不会回滚**；`flyway repair` 只删历史里的 `success=0` 行，**不清半成品对象** → 恢复顺序是"手工清对象 → `repair` → `migrate`"。
10. **触发器的"不可变"条件只判 `ISSUED` 会被绕过**：`status` 2→3（作废）后 `OLD.status` 已不是 2，内容随即可改 → 必须 `OLD.status IN (已签发, 已作废)`。
11. **`TINYINT(1)` 会被 Connector/J 映射成 `Boolean`**（`tinyInt1isBit` 默认 true），与 MP 的 `Integer` 实体冲突 → 统一写 `TINYINT`，布尔语义交给 `CHECK (col IN (0,1))`。
12. **MySQL 8 的 `CHECK` 是强制的**（8.0.16+，实测 `ERROR 3819`），不是"语法接受但忽略"——不要因为老版本印象而放弃用它兜库存/金额非负。
13. **`RETURN`(txn_type=5) 不是 `RELEASE`(3)**：退回只加在手量、**不减预留**。判断"还剩多少预留"一律用台账聚合 `SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END)`（`ADR-0041`）；**给它补 `WHEN 5` 会让聚合与 `qty_reserved` 脱节，导致 `N5` 放行而库存被永久锁死**（`T-P111` 实测裁决，见 `docs/journal/2026-10-28-qi-round8-t-p111.md §4.6`）。
14. **契约里的算术要机器校验**：`35 − 3 = 32` 这种单行算术已被手抄错两次（`C-31`、`N-2`）→ 改 §4 时先跑一遍 `grep -c`/`awk` 再落笔。
15. **同一条 SQL 不能两次引用同一张 `TEMPORARY` 表**（`ERROR 1137`）→ 双向差集拆成两条 `SET` 再相加，别把判据写松。
16. **`@Component` 的 Filter 又被 `addFilterBefore` 进安全链 = 全端点 401**：它会先作为 servlet 过滤器跑一次，`OncePerRequestFilter` 让链内第二次跳过，而 `SecurityContextHolderFilter` 已清空上下文 → 必须 `FilterRegistrationBean.setEnabled(false)`（`T-P104` 实测）。
17. **Boot 4 的 `@WebMvcTest`/`@AutoConfigureMockMvc` 已迁到 `spring-boot-webmvc-test`**，包名 `org.springframework.boot.webmvc.test.autoconfigure`；`starter-test` 不再自带 → 不加依赖直接编译不过。
18. **surefire 默认不收 `*IT.java`**：只配 `groups=it` 会得到 `Tests run: 0` 的假 BUILD SUCCESS → 必须显式 `<includes>`。
19. **同一事务里 Mapper 读、JdbcTemplate 写，MyBatis 一级缓存会骗人**（`localCacheScope=SESSION`）→ 设 `local-cache-scope: statement`，否则“实时查库”的断言必红。
20. **把具体类改成接口前先 `grep` 它的静态成员**：`AttachmentStorage.sha256Hex` 挂在类上，接口化后编译器只会报"找不到符号"，不会提醒"实现丢了" → 静态工具应独立成类（`AttachmentDigest`）。
21. **`cmd | tail; echo $?` 取的是 `tail` 的退出码**：验证脚本"拒绝执行/失败关闭"时必须重定向到文件再取 `$?`，否则会把 `exit 2` 看成 0（`T-P317` 差点写错报告）。
22. **内容寻址会让"按行抽样"失效**：383 行附件只对应 15 个键（一个键被 303 行引用）→ 抽样验证旧附件必须 `GROUP BY storage_key`，否则反复命中同一份文件。
23. **统计产物用 `> raw.json` 覆盖 = 永久丢失"跑了几次"**：每轮必须写唯一命名的副本 + `run-meta.json`（前后计数/增量），否则事后只能靠 `created_at` 反推（`R68` 的 +140 vs +35×2 就是这么来的）。
24. **中文语境下别在 Java 字符串里嵌 ASCII 双引号**：`@DisplayName("…（不降级为"上传全 500"）")` 会提前结束字符串，编译报错位置极具误导性。

25. **`REPEATABLE READ` 下普通 `SELECT` 读的是事务快照**：事务里先查过任何一行，快照就建立了；此时 `COUNT(*)` 返回的是旧值，**加锁也救不回来**。判断"当前还有几个管理员"必须用 `SELECT ... FOR UPDATE`（当前读），否则锁再正确也白搭（P0-1 的第二个根因）。
26. **`REQUIRES_NEW` 写的审计，在同事务里查不到**：审计写入独立提交，而调用方事务的快照早已建立。表现是"刚操作完，审计页 0 行"，在测试里尤其像"功能没做"。审计查询应自己开独立只读事务。
27. **`v-if` 新建的子组件收不到"挂载前的那次 prop 变化"**：父组件同一 tick 里"设 seed + 切 tab"，子组件挂载时 seed 已非空，非 `immediate` 的 `watch` 永远不触发。预填/回填类逻辑一律 `{ immediate: true }` 并配单测。
28. **沙箱会注入 `SERVER__PORT`**：Spring 的 relaxed binding 把它当成 `server.port`，`WXXM_SERVER_PORT` 反而不生效 → 多实例改用命令行 `--server.port=`。同理，`set -u` 之后 source 引用了未定义变量的 env 脚本会直接退出。

## 5. 证据分级（引用任何结论前先看）

| 前缀 | 含义 | 能怎么用 |
|---|---|---|
| `【已核实】` | 本轮命令/真实代码可复现 | 可作事实 |
| `【文档记载-未复验】` | 仅见历史文档 | 只能作线索，**不得**当前提 |
| `【推断】` | 有依据的推理 | 必须写依据 |
| `【待确认】` | 需用户/外部条件 | 不得自行选一个当真相 |

冲突裁决顺序：`实际代码/可复现验证` > `本轮命令输出` > `DECISIONS 现行` > `STATUS` > `HANDOFF` > `journal/knowledge` > 历史总览。
