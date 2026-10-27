# DECISIONS.md · 现行有效决策（ADR）

> **只放现行有效的决策**。被取代的移入 `docs/archive/decisions/`，正文留一行 `ADR-xxxx → superseded by ADR-yyyy`。
> 每条必须含：`Status / Date / Context / Decision / Consequences / 排除了什么`。规模预算 ≤ 300 行。
> **Status 语义**：`Accepted`＝现行约束，违反须先改本文件；`Proposed`＝建议，未获用户确认；`Superseded`＝已被取代；`Rejected`＝明确不采用（防反复提出）。

---

## ADR-0001 · 后端技术栈：Spring Boot 3.3.2 + Java 17 + MyBatis-Plus 3.5.7
- **Status**: Proposed（待用户确认）· **Date**: 2026-10-27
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
- **Status**: Accepted · **Date**: 2026-10-27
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

## ADR-0012 · AI 定位：现状是"词法 RAG 雏形"，目标是双路召回
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游 AI 用 MySQL `FULLTEXT ... WITH PARSER ngram`，全仓无 embedding/向量/相似度（`docs/audit/04 §5.4`）。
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
- **Status**: Accepted · **Date**: 2026-10-27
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
