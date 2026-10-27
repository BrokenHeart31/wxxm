# DECISIONS.md · 现行有效决策（ADR）

> **只放现行有效的决策**。被取代的移入 `docs/archive/decisions/`，正文留一行 `ADR-xxxx → superseded by ADR-yyyy`。
> 每条必须含：`Status / Date / Context / Decision / Consequences / 排除了什么`。规模预算 ≤ 300 行。
> **Status 语义**：`Accepted`＝现行约束，违反须先改本文件；`Proposed`＝建议，未获用户确认；`Superseded`＝已被取代；`Rejected`＝明确不采用（防反复提出）。

---

## ADR-0001 · 后端技术栈：Spring Boot 3.3.2 + Java 17 + MyBatis-Plus 3.5.7
- **Status**: **Superseded by ADR-0020**（2026-10-27 `T-P109` 验证通过，ADR-0020 已 Accepted）· **Date**: 2026-10-27
- **Context**: 上游 LIMS 已在 303 个 Java 文件、261 项单测上验证该组合；本机只有 JDK 8/11。
- **Decision**: 沿用 Spring Boot 3.x + Java 17 + Maven + MyBatis-Plus；JWT 用 jjwt 0.12.x；Excel 用 EasyExcel；不引入 AOP（操作日志用 `HandlerInterceptor`）。
- **Consequences**: 依赖成熟、可直接对照上游代码；**代价是必须先装 JDK 17**（`T-P016`），且上游 `spring-boot-starter-aop` 离线仓缺口的设计规避需保留或重新评估。
- **排除**: Spring Boot 4.x（MP 兼容未验证）、Quarkus/Micronaut（团队与资产生态不符）、JPA（上游全 MyBatis-Plus，迁移成本高）。
- **推翻条件**: JDK 17 长期不可得，或用户要求换栈。

## ADR-0002 · 前端技术栈：Vue 3 + TS + Vite + Pinia + Element Plus
- **Status**: Proposed · **Date**: 2026-10-27
- **Decision**: 沿用 Vue 3 `<script setup>` + TS strict + Vite + Pinia + Vue Router 4 + Element Plus；**组件层逐步替换为自有设计系统**，不整体换框架。
- **Consequences**: 动态路由/请求封装/下载工具可直接复用上游；EP 深度覆盖（568 行）的升级风险由"新页面用自有组件"逐步稀释。
- **排除**: React 重写（资产作废）、Nuxt（无 SSR 需求）、整体迁 shadcn-vue（见 ADR-0009）。

## ADR-0003 · 状态机：继承机制，重设值域（禁止照搬 S10~S90）
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游 `SampleStatusTransition` 用三张 `EnumMap` 白名单 + 三个独立断言，被 14 项单测固化；但食品检验的 9 个阶段与售后维修不对应。
- **Decision**: 保留"枚举 + `@EnumValue` 落 TINYINT + 正向/退回/回退三张独立白名单 + 终态无出边 + 统一 `append()` 流水 + 乐观条件 UPDATE"整套机制；**状态名、数量、边集全部重设**（草案见 `docs/design/02-domain-model.md`）。
- **Consequences**: 非法迁移可被后端拒绝且可测；`event_type` 必须与 `from/to` 并存（`from/to` 无法区分"退回"与"回退"）。
- **排除**: 单张流转表（会让 S60→S50 全局合法且单测无法区分意图）、状态存字符串（无法枚举校验）。

## ADR-0004 · 规则判定：闭集白名单矩阵 + BigDecimal，禁止规则引擎
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游 `JudgeEngine` 零依赖、纯函数、`compareTo` 比较、闭集外一律 `pending + WARN`，34 项单测覆盖边界。
- **Decision**: 保修资格/报价/质检一律用"代码里的有限矩阵 + 精确数值比较"实现；**禁止** Drools / Aviator / 表达式求值；判定逻辑必须是可脱离 Spring 单测的纯函数；严格区分"未录入 / 待判定 / 不合格"三态。
- **Consequences**: 结论可回归、可解释、可审计；**代价**是新增规则要改代码发版（接受，因为规则变更属重大业务变更）。
- **排除**: 规则配置化热更新（结论不可回归、责任不可追溯）、大模型裁决（违反 `AGENTS.md §7.3`）。

## ADR-0005 · 不新建 `overview.md`，"交付总览"由 STATUS + journal 承担
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游 `overview.md` 与 `STATUS.md`、journal 三者职责重叠，是 376KB 治理文件的成因之一。
- **Consequences**: 文件更少、入口更唯一；历史交付叙事靠 journal 按日期检索。
- **排除**: 保留 overview 作为"答辩材料"（改由 `docs/thesis/` 承担，见 `T-P803`）。

## ADR-0006 · 单一 DDL 真相：只保留迁移链
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游 `db/init` 与 `db/migrations` 双轨，导致 `sample_info.void_status` 只存在于 V8 而未回落 init（`docs/audit/03` D-1），走 init 建库会 `Unknown column`。
- **Decision**: 新项目只用 `db/migrations/V*.sql` 一条链，禁止并行"全量建表脚本"；每个迁移幂等 + 末尾 `SELECT ... should_be_N` 自检；关键前提用 `SIGNAL SQLSTATE '45000'` fail-loud。
- **Consequences**: 不会再出现"两条建库路径不一致"；迁移文件会变多（用编号纪律管理）。
- **排除**: init + migrations 双轨（已被证明必然腐化）。

## ADR-0007 · 逻辑删除用 `deleted_at DATETIME NULL`，唯一键不含删除位
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游为避免"二次失效撞唯一键"，把 `deleted` 扩成 `BIGINT=行自身id`，代价是实体 `Integer` 与 DDL `BIGINT` 类型不一致、且**禁止使用 `baseMapper.delete()`** 这条隐性约束无法强制。
- **Decision**: 统一 `deleted_at DATETIME NULL`；唯一键只含业务键（或在需要的表上含 `deleted_at`）；查询条件显式 `deleted_at IS NULL`。
- **Consequences**: 类型一致、可用 MP 原生能力；"删除时刻"本身成为审计信息。
- **排除**: `deleted TINYINT`（两态不够用）、物理删除（审计不允许）。

## ADR-0008 · 记忆职责唯一 + 四类证据分级
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游 376KB 治理文件、24 份交接堆叠、233 条无状态决策（`docs/audit/05` D1~D3）。
- **Decision**: 每个关注点只有一个权威文件（见 `AGENTS.md §3.1`）；所有结论强制前缀 `【已核实】/【文档记载-未复验】/【推断】/【待确认】`；启动与收尾清单化并可命令验证；每文件有行数预算。
- **Consequences**: 新 Agent 5 分钟可定位"上一轮停在哪"；写文档时更慢一点（必须标证据）。
- **排除**: 单一巨型 STATUS（已被证明会自相矛盾）、纯向量检索做记忆（概率性，不可审计）。

## ADR-0009 · 前端不并存 Tailwind/shadcn-vue 与 Element Plus
- **Status**: **Superseded by ADR-0028**（2026-10-27 第二轮评审：改为分阶段混合）· **Date**: 2026-10-27
- **Context**: 上游 EP 覆盖 568 行 + `types: ["element-plus/global"]` + 全量注册；shadcn-vue 依赖 Tailwind 与自有 CSS 变量，二者 reset 会打架。
- **Decision**: **抄设计系统，不抄组件实现**：复用语义令牌、5 层实色阶梯、动效预算、三态表面规范；组件层新建自有 `components/ui/`，逐步替换；不引入 Tailwind 与 EP 并存的双轨。
- **Consequences**: 视觉一致性可控、包体可控；迁移期存在两套按钮/表格。
- **排除**: 直接引入 Tailwind + shadcn（视觉先崩、收益为零）、永久锁死 EP（无法达成现代审美目标）。

## ADR-0010 · 前端开发端口固定 5174
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 实测 5173 被另一无关项目占用（Vite，页面标题"长夜"）。
- **Consequences**: 不与他人工程冲突；**严禁** kill 该进程。
- **排除**: 沿用 5173（会撞车）。

## ADR-0011 · 数据权限自建，不假设上游有通用框架
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游唯一行级范围是"检验员维度"，写在 Service 层；`dept_id` 只用于展示，**没有任何按部门/创建人的通用过滤**。
- **Decision**: 新项目自建"网点/服务商/技师"三级数据范围，采用 Service 层 scope 对象（不可被前端伪造）+ 越权即 403 的回归测试；不引入复杂 SQL 改写拦截器作为首选。
- **Consequences**: 每个查询需显式传 scope（易漏，靠测试兜）；无框架黑盒。
- **排除**: 照搬上游"只有 R100 与非 R100"两级（售后场景必然多网点）。

## ADR-0012 · 知识助手定位：现状是"词法 RAG 雏形"，目标是双路召回
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游知识模块用 MySQL `FULLTEXT ... WITH PARSER ngram`，全仓无 embedding/向量/相似度（`docs/audit/04 §5.4`）。
- **Decision**: 对外表述禁止写"语义检索/向量检索/RAG 已实现"；架构上 P4 采用 **BM25/ngram 词法 + 向量语义双路召回 + 融合 + rerank**，并**先建评测集**（≥50 条标注）再改检索。
- **Consequences**: 表述诚实、改进可量化；建设周期变长。
- **排除**: 直接上向量库不做评测（无法判断变好还是变坏）、只保留 ngram（同义词/跨块聚合能力缺失）。

## ADR-0013 · 本轮 Git 身份为临时本地设定
- **Status**: Accepted（待用户覆盖）· **Date**: 2026-10-27
- **Context**: 仓库无 `user.name/user.email`，不配置则无法提交；本轮不得修改用户全局配置。
- **Decision**: 仅在本仓库 `git config --local` 设为 `BrokenHeart31` / `BrokenHeart31@users.noreply.github.com`。
- **Consequences**: 提交作者可能不符用户预期；用户确认后一条命令即可覆盖。
- **推翻条件**: 用户提供真实姓名/邮箱。

## ADR-0014 · 3D 只在"有明确业务收益"的场景引入
- **Status**: **Superseded by ADR-0029**（2026-10-27 第二轮评审：资产不存在，默认不做）· **Date**: 2026-10-27
- **Decision**: 仅"设备外观展示 / 部件定位 / 拆解示意"三类场景评估 3D；必须路由级分包、有静态图降级、有性能预算（首屏不受影响）。
- **Consequences**: 避免炫技拖垮首屏；答辩有真实亮点而非装饰。
- **排除**: 列表页/表单页嵌 3D、全站 Three.js 背景。

## ADR-0015 · 小程序只做规划，本轮不实现
- **Status**: Accepted · **Date**: 2026-10-27
- **Decision**: P7 前不创建 `miniprogram/` 目录；先保证 Web 核心闭环可测。
- **排除**: 提前复制后台页面到小程序（违反"核心未稳不铺端"）。

## ADR-0016 · 上游凭据与敏感配置一律不复制
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游 `AGENTS.md`/`STATUS.md`/种子脚本含明文口令规则与 BCrypt 密文（`docs/audit/05` D7）。
- **Decision**: 本仓库治理文档、种子、示例配置**零凭据**；只写"去哪里取"；JWT secret 走环境变量。
- **Consequences**: 首次启动需用户自行设置；换来可公开的仓库。

## ADR-0017 · 本地数据库：库名 `wxxm`，utf8mb4 / utf8mb4_0900_ai_ci
- **Status**: Accepted（用户 2026-10-27 指定库名）· **Date**: 2026-10-27
- **Context**: 本机 MySQL 8.0.44 已在跑（`0.0.0.0:3306`，PID 3060），已有 `lims` 库（utf8mb4_unicode_ci）。新项目需独立库，不得复用 `lims`。
- **Decision**: 新建 `wxxm` 库，`DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci`（MySQL 8 默认排序规则）；不建物理外键；表用 InnoDB。
- **Consequences**: 与 `lims` 完全隔离，可随时 `DROP DATABASE wxxm` 重建而不影响参考项目；`0900_ai_ci` 与 `unicode_ci` 在极少数重音排序上有差异，跨库比对时需注意。
- **排除**: 复用 `lims` 库（污染参考基线、迁移脚本混跑）、`utf8mb4_general_ci`（排序不精确）、`utf8mb3`（emoji/生僻字丢失）。
- **凭据**：root 口令只存在于本机初始化脚本（`D:\lims-tools\setup-mysql.bat`）与后续 gitignored 的 `application-dev.yml`，**不写入任何治理文档**。
- **后续建议**：P1 建库后创建专用账号（最小权限，仅 `wxxm.*`），不长期用 root；该动作需用户授权。

## ADR-0018 · 后端端口 8081
- **Status**: Accepted（用户 2026-10-27 指定）· **Date**: 2026-10-27
- **Context**: 8080 被一个正在运行的 LIMS 实例占用（`com.lims.LimsApplication`，PID 25996），且不得 kill 他人进程。
- **Decision**: 新后端固定 `server.port: 8081`，`server.servlet.context-path: /api`（与前端代理约定一致）；前端 dev server 代理 `/api → http://127.0.0.1:8081`。
- **Consequences**: 与在跑的 LIMS 并存，互不干扰；文档/脚本/前端代理三处必须同为 8081，改端口时三处同改。
- **排除**: 停掉 8080 的 LIMS（会破坏用户正在使用的环境）、8082+（无必要，且越远越容易与临时服务撞）。
- **验证**：`Get-NetTCPConnection -LocalPort 8081 -State Listen` 应为空（2026-10-27 实测空闲）。

---

# 第二轮评审新增（2026-10-27）

## ADR-0019 · 命名规范：项目自有标识禁用 `ai`
- **Status**: Accepted（用户 2026-10-27 指示）· **Date**: 2026-10-27
- **Decision**: 产品名去掉"AI 驱动"，统一为"数码设备售后维修与质保追溯平台（wxxm）"；**表名/字段/类名/接口路径/文档名/模块名一律不用 `ai` 作为标识**，统一改用 `assistant`（会话与建议）、`model`（调用与配置）、`knowledge`（知识库）。
- **Consequences**: 命名更长但语义更准（"assistant"描述的是产品角色，"model"描述的是基础设施）；`assistant_suggestion` 比 `ai_suggestion` 更明确"这是建议不是结论"。
- **例外（不改）**: ① 工具保留目录 `.workbuddy-ai/`（产品约定，改了会失效）；② 上游证据路径 `_reference/lims/ai/`、`AiController`、`ai_*` 表（记录了第三方事实，改名即失真）。
- **执行**: `T-P110`，验收为"全仓 grep 无自有 `ai` 标识"。
- **执行结果（2026-10-27）**: 15 项自有标识迁移完成（含第二轮遗漏的答案 VO 类名）；知识模块审计文档改用规范名；自有命中 **0**，保留项均为上游证据/工具目录/引用旧名的元讨论。证据：`docs/test/2026-10-27-t-p110-naming-migration.md`。

## ADR-0020 · 后端基线升级到 Spring Boot 4.1.2（取代 ADR-0001）
- **Status**: **Accepted**（2026-10-27 `T-P109` 实测通过，证据见 `docs/test/2026-10-27-t-p109-spike.md`）· **Date**: 2026-10-27
- **Context**: 官方支持矩阵显示 3.3.x 的 OSS 支持于 **2025-06 结束**，3.5.x 于 **2026-06 结束**；当前受支持分支为 4.1.x（至 2027-07）。新项目从零开始不应选 EOL 分支。
- **Decision**: 采用 Spring Boot **4.1.x** + JDK 21 + MyBatis-Plus **3.5.17**（`mybatis-plus-spring-boot4-starter`，自 3.5.13 提供、3.5.15+ 稳定）+ `mybatis-plus-jsqlparser`（分页自 3.5.9 拆出）。
- **Consequences**: 安全支持覆盖答辩期；代价是第三方库（EasyExcel 等）兼容性需逐个验证。
- **排除**: 3.3.2（EOL 16 个月）、3.5.16（亦已 EOL，仅作 fallback）。
- **回退条件**: spike 半天内任一项不过（启动/分页/`@PreAuthorize`/事务）→ 切 3.5.16 + `spring-boot3-starter`，并回写本条为 Rejected。
- **验证结果（2026-10-27）**: 13/13 测试通过——启动（Tomcat 11.0.27 真实监听 + HTTP 200）、MP 分页（7 条/每页 3 条，总页 3）、`@PreAuthorize`（无权限抛 `AccessDeniedException`）、`@Transactional`（插入后抛异常，复查 0 行）；另验证 jjwt 0.12.6、EasyExcel 3.3.4、Jsoup 1.18.3、MySQL 驱动 9.7.0、springdoc 3.2.0。**回退条件未触发。**
- **已知限制（必须带入 P1）**: ① `jjwt-jackson` 带入 Jackson **2.21.7**，与 Boot 4 的 Jackson **3.1.7** 并存——业务 JSON 只用 Boot 注入的 Jackson 3，禁止共用同一个 `ObjectMapper`；② MySQL 驱动由 8.3.0 升为 **9.7.0**，需用真实 DDL 复验；③ Lombok 未在 spike 中验证。
- **参考**: `spring.io/projects/spring-boot`、`baomidou.com/getting-started/install/`。

## ADR-0021 · 状态机四张边表 + 售后事件外置（细化 ADR-0003）
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: v1 把"取消"塞进 `VALID`，且 NFF 快通道 `S30→S60` 在白名单里没有边——方案自相矛盾（评审 §2.2）。
- **Decision**: 边表拆为 **VALID / RETURN / ROLLBACK / EXCEPTION** 四张；`EXCEPTION` 只含"异常结案"（NFF 直交、拒修取消、撤单）；`S70/S80` 无正向出边，`S80` 无回退出边；已交付后的问题走 `after_sales_case`，**不复活工单**。
- **Consequences**: 异常路径有独立权限与审计；代价是多一张表与一组测试。
- **排除**: 取消并入 VALID（任何新代码都能跳步）、为 NFF 增设状态（状态数膨胀）。

## ADR-0022 · 报价版本化 + 快照 + 授权阈值
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 单一 `total` 无法支撑"客户确认后被改价"的追溯（评审 §2.4）。
- **Decision**: `quote` + `quote_version`（DRAFT/SENT/CONFIRMED/VOID）+ `quote_item`；`CONFIRMED` 不可改，只能新版本；单价/名称冗余快照；折扣超阈值必须 `approval_by`；金额 `DECIMAL(12,2)` / `BigDecimal`。
- **Consequences**: 纠纷可追溯；代价是确认后改价需要新版本 + 重新确认。
- **排除**: 直接改行 + 只留 `updated_by`（无法回答"客户当时同意的是哪个价"）。

## ADR-0023 · 配件台账：预留-消耗-退回三态流水
- **Status**: Accepted · **Date**: 2026-10-27
- **Decision**: `part` / `part_stock`（余额）/ `part_stock_txn`（只追加：IN/RESERVE/CONSUME/RETURN/SCRAP）/ `part_usage`（工单绑定，含批次或序列号）；预留发生在报价确认，消耗在维修完成，退回在换件失败/错件。
- **Consequences**: 库存可信、可审计；代价是并发控制（乐观锁 + 余额非负约束）。
- **排除**: 只记"消耗数量"（无法对账、无法退料）、由模型决定扣减（红线）。

## ADR-0024 · 诊断修订而非覆盖
- **Status**: Accepted · **Date**: 2026-10-27
- **Decision**: `diagnosis` 保留当前有效版本；任何修改生成 `diagnosis_revision`（原因 + 操作人 + 差异），并**自动退回 S30 重新确认**（走 `RETURN`，不进 `ROLLBACK`），原报价版本自动失效。
- **Consequences**: 报价依据可追溯；代价是修订会打断流程（业务上合理）。

## ADR-0025 · 测试策略：单测离线 + 集成连本地 `wxxm_test`
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 本机无 Docker（`which docker` 失败），Testcontainers 不可执行；上游 261 项全是纯单测，零集成。
- **Decision**: 默认 `mvn -o test` 只跑纯单测（不碰 DB，保持离线）；集成测试走 `-Pit` profile，连本地 MySQL 的独立库 `wxxm_test`，`@Transactional` 回滚；无 DB 时**跳过并打印原因**，标 `⏸ 未执行`。
- **Consequences**: 本地开发不被 DB 阻塞；代价是"默认门禁不覆盖 SQL/事务"，必须显式跑 `-Pit`。

## ADR-0026 · 向量检索三档递进（补充 ADR-0012）
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 本机 MySQL 8.0.44 **实测不支持 `VECTOR`**（`ERROR 1064`）；直接上独立向量库属过度建设。
- **Decision**: R0 纯词法 → R1 应用层向量（`BLOB` + 暴力余弦，2~10 万块）→ R2 独立向量库（>10 万块或 P95>800ms）。**Embedding 与生成模型解耦**，换 embedding = 全量重建索引。
- **Consequences**: 起步零新增组件；代价是 R1 的检索是 O(n)，需缓存与限流。

## ADR-0027 · 报告必须落版本快照
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游**没有报告实体**：后端只装配 `ReportVO`，输出是前端打印页（`ReportPage1/2.vue` + `report-print.css`），改数据即改历史报告（评审 §1.4）。
- **Decision**: 新建 `report` + `report_version`（快照 JSON 或渲染后 HTML）；生成即冻结，重打以快照为准；作废/更正产生新版本并关联。
- **Consequences**: "已出具报告内容不变"可被测试证明；代价是存储增长（可按年归档）。

## ADR-0028 · UI 分阶段：A 档只用 Element Plus + 令牌（取代 ADR-0009）
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: shadcn-vue 已完整支持 Tailwind v4（`@theme`/OKLCH/`@tailwindcss/vite`，无需 `tailwind.config.js`）；与 EP 的真实冲突点是 Tailwind **preflight 全局 reset**。
- **Decision**: A 档（核心毕设）**不引入 Tailwind/shadcn-vue**，只用 EP + 自有令牌；C 档新外壳用 Tailwind v4（只引 theme+utilities，不引 preflight）+ shadcn-vue 基础组件，EP 仅保留大表格/日期/树；**同一页面不得同时出现两套 Dialog**。
- **Consequences**: 核心期零样式风险；代价是 C 档要做逐页迁移与视觉回归。
- **排除**: 一开始就双轨（核心期引入不必要风险）、永久锁死 EP（放弃视觉目标）。

## ADR-0029 · 3D 默认不做，改 SVG 热点图（取代 ADR-0014）
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 无任何授权 3D 模型/部件坐标/拆解数据；厂商模型有版权（评审 §5）。
- **Decision**: 默认用**交互式 SVG 热点图**（部件关联故障/知识条目，可键盘、可打印、<20KB）；仅当同时满足"授权模型 + A 档验收 + 首屏预算有余"才评估 Three.js。
- **Consequences**: 业务目的达成、零资产风险；代价是没有"炫技"效果（答辩时用"为什么不做"来体现判断力）。
- **回退**: SVG 图不准确 → 退化为纯文字部件列表。

## ADR-0030 · 小程序身份方案：openid 或账号体系，不依赖手机号组件（补充 ADR-0015）
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 微信手机号快速验证组件**仅对非个人主体且已认证**的小程序开放，0.03 元/次、1000 次体验额度（官方文档）。学生通常只有个人主体 → 该方案不可行。
- **Decision**: 小程序登录只用 `wx.login` 取 `openid` 作身份；手机号由用户**手动填写**（可后续加短信验证），或直接用账号密码（与 Web 同源）；`/api/mini/**` 独立命名空间 + 独立限流 + 客户可见字段白名单。
- **Consequences**: 个人主体可开发；代价是身份校验弱于手机号直取，需在交付环节补充核验。
- **排除**: 依赖 `getPhoneNumber`（主体不符）、让前端传 `customerId`（越权）。

---

# 第三轮：领域建模新增（2026-10-27 `T-P101`）

## ADR-0031 · 状态机以"动作码"为唯一入口
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `(S50→S40)` 同时是「质检退回」与「回退」、`(S30→S20)` 同时是「补充诊断」与「回退」；只按起终点无法区分意图，按 `targetStatus` 路由会产生歧义。
- **Decision**: 客户端提交 `action`（如 `QC_RETURN`/`ROLLBACK_STEP`），每个 action **唯一映射** `(edgeSet, from, to)`；禁止传 `targetStatus`；终态判定先于权限判定；请求带 `expectedVersion`。
- **Consequences**: 歧义从"数据里"消失，可用枚举唯一性测试固化；新增动作必须同时登记 action、边表、权限、错误码。
- **排除**: 按目标状态路由（歧义不可测）、四表合并（语义丢失）。

## ADR-0032 · 诊断/报价/报告采用"版本表 + 订单当前指针"
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 三者都要求历史可追溯；若再建 `diagnosis`/`quote`/`report` 父表，只是 1:1 冗余。
- **Decision**: 只保留版本表（`diagnosis_revision`/`quote_version`/`report_version`），订单持有 `current_*_id`；历史版本只插入不更新。
- **Consequences**: 少 3 张表、单一"当前"来源；代价是查当前需二次查询或 join。
- **排除**: 父表 + 版本表（冗余）、单行覆盖（丢历史）。

## ADR-0033 · 表计数口径：核心 10 / 支持 7 / 基础设施 6
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 路线图写"8 张核心表"，但版本化（3 组）与售后事件使其不可行；强行合并会破坏不变量。
- **Decision**: 按职责分三类计数，总计 23；核心 10 张为最小合理集；新增表必须归类并说明必要性。
- **Consequences**: `T-P102` 迁移脚本与评审按此口径；不为凑数字删版本表。
- **排除**: 压回 8 张（牺牲追溯）、无限扩表（无必要性论证）。

## ADR-0034 · NFF 属异常结案：六条前置 + 主管审批
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: v1 写了 `S30→S60` 快通道，但白名单没有该边（文档自相矛盾）。
- **Decision**: 在 `EXCEPTION` 表定义 `E1 NFF_CLOSE`；前置：状态 30 / `result=NFF` / 证据≥1 / `qc_required=false` / 无已耗件 / 报价未确认；需 `order:exception_close` 审批；否则 4104/4105/4107。
- **Consequences**: 正反例可测；NFF 不收费、不质检、不生成维修记录；重复报修以 `related_order_id` 关联并展示 NFF 历史。
- **排除**: 并入 VALID（任何代码可跳）、无证据 NFF（滥用）。

## ADR-0035 · 金额、并发与幂等基线
- **Status**: Accepted · **Date**: 2026-10-27
- **Decision**: 金额 `DECIMAL(12,2)` + `BigDecimal`，行级 `HALF_UP` 后汇总；订单用 `expectedVersion` 乐观锁；库存用单条条件 UPDATE + CHECK 非负；`requestId` 作幂等键（`order_status_log(order_id,request_id)` 唯一）；**不引入**分布式锁、Redis、消息队列。
- **Consequences**: 单库内强一致、可解释；跨库/多实例扩展需另立 ADR。
- **排除**: float/double（精度）、`SELECT FOR UPDATE` 全表锁（无必要）、Redis 锁（新增组件）。

## ADR-0036 · 报告快照不可变（JSON + SHA-256）
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游没有报告实体（前端打印页），改数据即改历史报告。
- **Decision**: `report_version` 只插入；存 `snapshot_json` + `content_hash`（SHA-256 规范化 JSON）；`ISSUED` 后不可改；更正出新版本；渲染引擎 PDF/HTML 待定（U4）。
- **Consequences**: "报告不随数据变"可被测试证明；存储按年归档。
- **排除**: 实时聚合打印（历史漂移）、只存 HTML 不留结构（无法审计）。
