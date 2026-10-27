# 01 · LIMS → 数码设备售后平台 复用与迁移矩阵

- **版本**：2026-10-27 · 第一轮 P0（`T-P007`）
- **证据基础**：`docs/audit/01-backend-audit.md`、`02-frontend-audit.md`、`03-data-and-test-audit.md`、`04-knowledge-module-audit.md`
- **路径前缀**：所有"原路径"均相对 `_reference/lims/`（只读，HEAD `f557e0c`）
- **评级口径**：
  - **直接复用**＝业务无关的基础设施，核心机制不改（允许改包名/常量）
  - **保留机制·重写领域**＝结构、控制点、约束保留，模型/字段/规则重设
  - **扩展增强**＝现有实现可用，但必须补关键缺口才能用于售后场景
  - **重新设计**＝现有实现与新场景不匹配，照抄会带进缺陷
  - **移除/停用**＝新业务不需要

> **关于"复用率"**：本轮**不给出百分比**。原因是：① 尚未写一行业务代码，任何百分比都是凭空的；② 机制级复用（如"沿用三张白名单结构"）无法折算成行数比例；③ 答辩时被追问口径会自相矛盾。可辩护的表述是"**基础设施层以复用为主，领域层以重写为主**"，以及本表的逐项评级。

---

## 1. 后端基础设施（12 项）

| # | 模块 | 原路径 / 关键符号 | 评级 | 理由与预期改动 | 风险 | 验证方式 |
|---|---|---|---|---|---|---|
| B1 | 统一响应体 | `backend/.../common/R.java`（`{code,msg,data}`，`code=0` 成功） | **直接复用** | 前端拦截器只需判 `code`；字段名是 `msg` 不是 `message`，改则前端全改 | 与新产品约定不一致时会产生"两套响应" | 契约测试：任一接口返回结构断言 |
| B2 | 全局异常处理 | `common/handler/GlobalExceptionHandler.java`（10 分支） | **直接复用** | 覆盖校验/权限/业务/404/兜底，且**业务失败 HTTP200 + body.code**、**安全失败真 401/403** 的双形态已被前端适配 | 新人容易把 403 写成 HTTP200 | MockMvc：401/403 断言真实状态码 |
| B3 | JWT 认证链 | `security/JwtAuthenticationFilter.java`、`JwtTokenProvider.java`、`UserDetailsServiceImpl.java` | **保留机制·重写领域** | "token 只带身份、权限每请求回库"是关键设计（权限变更即时生效）；续期换发新 access+refresh | 每请求一次权限查询 → 需缓存或接受开销 | 并发 401 只触发一次 refresh；权限变更后旧 token 立即失效 |
| B4 | RBAC 模型 | `db/init/02_rbac_tables.sql`（`sys_user/role/menu/user_role/role_menu` + `permission=resource:action`） | **保留机制·重写领域** | 表结构与 `@PreAuthorize` 用法可直接沿用；**角色与权限码全部重设**（售后：客服/技师/质检/仓管/网点主管） | 上游两张关联表缺审计字段与 `deleted`（`03` §1.1）→ 新表补齐 | 角色×接口矩阵测试（`T-P801`） |
| B5 | 数据权限 | 无通用框架；仅 `QueryServiceImpl.resolveTesterScope()` 的 Service 层 scope | **重新设计** | 售后天然按网点/服务商/技师隔离；上游 `dept_id` 只用于展示，**没有可复用层** | 自建 scope 易漏传 → 必须用测试兜 | 越权访问返回 403（不是空列表） |
| B6 | 分层职责 | `controller/service/mapper/entity/dto/vo` + 纯函数策略类下沉 | **直接复用** | Controller 零业务、Service 编排、规则进纯函数，是上游最稳的部分 | 无 | Code Review 清单 + 单测可脱离 Spring |
| B7 | 审计字段自动填充 | `config/AuditMetaObjectHandler.java` | **直接复用** | `created_by/at`、`updated_by/at` 自动填，匿名兜底 `system` | MP 实体式 update 忽略 null，清空字段须显式 `.set(f,"null")` | 更新后查 `updated_by` 是否为当前用户 |
| B8 | 操作日志 | `config/OperationLogInterceptor.java`（MVC 拦截器，非 AOP） | **扩展增强** | 只记 POST/PUT/DELETE、**绝不记请求体**（防密码落库）、失败也记 `result=0`；路径→模块用有序前缀匹配 | 粒度只到接口，记不了"把工单从 A 派给 B"；售后需业务级埋点 | 触发写接口后查 `sys_operation_log` 行数与 `result` |
| B9 | 分页 | `common/PageResult.java` + `PaginationInnerInterceptor(maxLimit=500)` | **直接复用** | `current/size` 新域统一；`maxLimit` 防大分页拖库 | 上游历史遗留 `pageNum/pageSize` 双轨 → 新项目只留一套 | 传 `size=10000` 应被截断/拒绝 |
| B10 | 乐观并发 | 手写 `.eq(id).eq(status,旧值)` + `updated==0` → 400/4108 | **直接复用** | 无需版本号字段，条件即锁，SQL 可读可审 | 靠纪律，漏写即静默覆盖 → 建议加统一 helper + 单测 | 并发两次提交同一状态，第二次必须失败 |
| B11 | 事务边界 | `@Transactional(rollbackFor=Exception.class)`；跨级回退用独立 Bean + `REQUIRES_NEW` | **直接复用** | 自调用事务失效的坑已被解决并写进注释 | 批量逐条提交 = 部分成功（业务是否接受需确认） | 集成测试：异常后状态未变更 |
| B12 | 配置组织 | `application.yml`（`lims.jwt.*`/`lims.report.*`/`lims.ai.*`，`@ConfigurationProperties`） | **重新设计** | 上游**无 profile 分离**，注释要求 `application-dev.yml` 却不存在 → 生产 secret 无覆盖机制 | 照抄会把密钥随仓库分发 | `spring.profiles.active` 切换后数据源/密钥不同 |

---

## 2. 业务机制（10 项）

| # | 模块 | 原路径 / 关键符号 | 评级 | 理由与预期改动 | 风险 | 验证方式 |
|---|---|---|---|---|---|---|
| S1 | 状态机三白名单 | `common/enums/SampleStatusTransition.java`（`VALID`/`RETURN`/`ROLLBACK` 三张 `EnumMap`） | **保留机制·重写领域** | "推进/否定/纠错"动机、权限、留痕不同，**合并即失去语义**；结构照搬，状态名与边集全部重设 | 上游 S10~S90 直搬会与维修流程错位 | `shouldRejectIllegalTransitions` 类测试全部重写并覆盖非法边 |
| S2 | 终态限制 | `VALID.put(S90, EnumSet.noneOf(...))` + 单测 `shouldHaveNoOutgoingEdgeAtTerminalState` | **直接复用（模式）** | 终态无出边是防"已交付又改"的第一道闸 | 交付后仍需售后（返修）→ 用"新工单关联原单"而非重开终态 | 终态调用任何流转接口必须 400 |
| S3 | 状态流水 | `sample_status_log` + `SampleStatusLogService.append()` 唯一写入口 | **直接复用（单表）** | 只追加、`event_type` 区分 7 种语义、`(sample_id,id)` 支撑时间线 | 上游"审核域双写两张表"是历史包袱 → 新项目**单表** | 每次流转后流水行数 +1，且 `event_type` 正确 |
| S4 | 回退边策略 | `common/enums/RollbackEdgePolicy.java`（边分组/敏感/二次确认/跨级链） | **扩展增强** | "用户可选任意目标步，系统内部逐级执行"是解决跨级跳态的干净做法 | 每源状态只能一条出边；若需"退回任意历史节点"要扩成多出边 + 路径选择 | 跨级回退逐级留痕；被拒边返回 4102/4103 |
| S5 | 失效留档 | `sample_data_archive` + `SampleDataDisposer`（行级 pre-image，`deleted=行id`） | **重新设计（保留思想）** | "回退不物理删、可原路恢复"值得保留；但 `deleted=BIGINT` 的隐性约束不可继承（`ADR-0007`） | 复杂度高；售后若不需要"撤销回退"应移除 | 回退后原行可查、可恢复；唯一键不冲突 |
| S6 | 判定引擎 | `service/judge/JudgeEngine.java`（纯函数 + 闭集矩阵 + `BigDecimal`） | **扩展增强** | 形态（纯函数/闭集/fail-loud/三态）可整体沿用；**矩阵内容全部重写**（保修资格：购买渠道×时间×故障类型×人为损坏证据） | `parseStdValue` 单桶字符串解析在售后几乎无用 → 重写解析层 | 纯函数单测覆盖全分支 + 边界值（含 null/空/非数值） |
| S7 | 三态语义 | `service/result/ResultEntryPolicy.java` + `ResultConclusion.PENDING` | **直接复用** | "未录入（操作缺漏，阻断）/ 待判定（数据缺口，不阻断）/ 不合格（结论）"是防静默放行的核心闸门 | 售后"待判定"可能需要子类（待配件/待客户确认）→ 枚举扩展 | 三种状态在列表、审核、报告中不混色不混文案 |
| S8 | 报告链路 | `ReportDataBuilder` + `ReportGenerateServiceImpl`（不落快照、实时聚合） | **重新设计** | 维修报告会多次重开/更正，实时聚合会让历史报告内容漂移 → 必须"版本快照 + 冻结" | 快照带来"两处真相"，须明确"以快照为准" | 报告生成后改原数据，已出具报告内容不变 |
| S9 | 报告编号 | 上游 `reportNo = sampleNo`（无独立编号） | **重新设计** | 一单可能多报告（初检/复检/返修），且需对外可追溯 | 并发下编号重复 → 需 DB 唯一键 + 重试 | 并发 20 次生成，编号无重复 |
| S10 | 作废/召回 | `report_void` + `ReportVoidServiceImpl`（不改 status，只打标记） | **扩展增强** | "治理动作不篡改业务状态"的思路正确；但上游作废后**无重新生成路径**（`01` Q3） | 需补"作废→重开→新版本"完整链 | 作废后可生成 v2，v1 仍可查 |

---

## 3. 模型辅助 / 知识（7 项）

| # | 模块 | 原路径 / 关键符号 | 评级 | 理由与预期改动 | 风险 | 验证方式 |
|---|---|---|---|---|---|---|
| A1 | 模型客户端 | 上游 `service/ai/OllamaClient.java`（JDK `HttpClient`，NDJSON 流式） | **直接复用** | 零依赖、`think=false`、`format=json`、错误码分类清晰；接云端只需同接口新实现 | 300s 超时 + 零重试 | 停掉 Ollama → 返回 4201 而非 500 |
| A2 | SSE 协议 | `refs → token → done/error` 四事件 | **直接复用** | 引用先行、done 是完整性唯一信号，前端已按此实现 | 缺少 heartbeat，长推理可能被代理断开 | 断网/中断后 UI 必须收敛，不能永久"生成中" |
| A3 | 领域护栏 | 上游 `service/ai/DomainGuard.java`（词表 + 判序 + 拒答留痕） | **扩展增强** | 判序（黑名单→业务/标准→模型兜底）可复用；**词表全部重写**（设备型号/故障现象/保修条款） | 漏词即漏判；无注入防护 | 越界提问必须拒答并落 `refused=1` |
| A4 | 知识表结构 | `gb_document` / `gb_clause` / `gb_import_job` | **保留机制·重写领域** | 文档级/块级/任务级三层 + checksum 幂等 + 派生索引可重建，结构直接可用 | 表名与业务语义要改（设备手册/维修案例/SOP） | 同文件重复导入不产生重复文档 |
| A5 | 检索器 | 上游 `service/ai/GbRetriever.java` + `GbClauseMapper.xml`（3 层降级） | **重新设计（保留词法通道）** | ngram 召回在同义词/跨块聚合上不足；目标 = 词法 + 向量双路 + 融合 + rerank（`ADR-0012`） | 无评测集时无法判断改进是否有效 | recall@5 / nDCG@10 有基线并逐版对比 |
| A6 | 切块器 | 上游 `service/ai/ChunkSplitter.java`（200~500 字） | **重新设计** | 固定字数 + 行首条款号正则会切出 65% 纯数字噪声标题（`04` §5.1）；改结构感知 + 父子块 | 手册表格多，表体/表注跨块断裂 | 抽 20 份手册人工看块质量；噪声标题率 < 10% |
| A7 | 对话留痕 | 上游 `ai_conversation` / `ai_message` / `ai_hint_log` → 新项目 `assistant_conversation` / `assistant_message` / `model_call_log` | **直接复用**（换表名） | 引用快照可事后审计"当时引用了哪一版手册" | "仅供参考"改由后端 `disclaimer` 字段下发 | 每条回答可追溯到引用与模型版本 |

---

## 4. 前端（9 项）

| # | 模块 | 原路径 / 关键符号 | 评级 | 理由与预期改动 | 风险 | 验证方式 |
|---|---|---|---|---|---|---|
| F1 | 动态路由三件套 | `router/routeRegistry.ts` + `dynamicRoutes.ts` + `index.ts` | **直接复用** | 显式注册表（禁 `import.meta.glob`）、路由与菜单同源、纯函数可测、catch-all 末尾重排、404→403 改判 | 注册表会随页面增多变长 → 按域拆文件 | 单测 `buildNavigation`：无权菜单不产出路由 |
| F2 | 请求封装 | `utils/request.ts` + `utils/authStorage.ts` | **扩展增强** | 单飞锁 + 裸 axios 防递归 + `_retry` 防死循环 + sessionStorage 标签页隔离，是硬功夫 | 无请求取消/去重、无 request-id、401 整页跳转 | 并发 5 个 401 只发 1 次 refresh |
| F3 | 设计令牌 | `styles/tokens.css`（语义命名 + 5 层实色阶梯 + 动效预算） | **直接复用（需清理）** | 能换肤而非"一堆颜色"；对比度写进注释；`prefers-reduced-motion` 全局生效 | 上游有重复定义与两套圆角并存 | 全仓 `.vue` 零 6 位 hex 硬编码 |
| F4 | 通用组件 | `components/common/*`（`DataTable`/`AppEmpty`/`AppLoading`/`StatCard`/`StatusBadge`） | **扩展增强** | 四态分离、`keepMounted` 出错不清空勾选 | 渗透率仅 6/18 列表页；缺 Form 封装 | 新项目列表页 100% 用同一外壳 |
| F5 | ECharts 封装 | `components/common/LimsChart.vue` + `utils/chartOptions.ts` | **直接复用** | 按需 `use([...])`、容器可见才 init、`setOption(opt,true)`、三态优先、CSS 变量取色 | fallback 色值是旧版 → 需同步 | 主题切换后图表颜色跟随 |
| F6 | 下载/导出 | `utils/download.ts`（File System Access + 三分支降级） | **直接复用** | 约束来自浏览器（transient activation、`.xlsx` 空 Content-Type、RFC 5987），与业务无关 | 无 | 取消/失败/成功三结局文案正确 |
| F7 | 助手组件族 | 上游 `components/ai/*`（引用卡/三态徽标/数值对齐/流程引导） | **保留机制·重写领域** | "助手不代操作、引用是结构性必然、数值不由模型断言"三条红线落在组件 API 上 | 领域内容（标准号/条款）需全部替换 | 断网时输入禁用并给启动指引 |
| F8 | 布局外壳 | `layouts/MainLayout.vue`（1640 行） | **重新设计（保留组织方式）** | 224/68 + 64 三区、面包屑/⌘K/待办聚合值得保留；但单文件过大、折叠态二级菜单不可达、`keydown` 未移除 | 照抄继承 3 个可用性缺陷 | 折叠态可进二级菜单；卸载后无监听残留 |
| F9 | 工程配置 | `vite.config.ts` / `tsconfig.json` / `eslint.config.js` | **重新设计** | 无 `manualChunks`、EP 与图标全量注册（主包 gzip 412KB）、`outDir` 时间戳等沙箱妥协 | 直接继承会带来体积债 | 主包 gzip ≤ 500KB；`vue-tsc` 前置 build |

---

## 5. 明确移除 / 停用（4 项）

| # | 对象 | 原因 |
|---|---|---|
| X1 | 食品检验领域全部实体与枚举（`sample_*`、`gb_*`、`basis`、`product_lib*`、`supervise_task`） | 与新领域无关；只保留其**结构范式**（见 S1/S3/S6） |
| X2 | `overview.md` 类"交付总览" | 与 STATUS/journal 职责重叠（`ADR-0005`） |
| X3 | `prompts/` 三角色提示词 | 与真实单 Agent 现状不符（`05` D6） |
| X4 | `db/enable/` 存量库启用脚本 | 双轨 DDL 的产物，新项目从零建库（`ADR-0006`） |

---

## 6. 复用顺序建议（与路线图对齐）

1. **先搬"不会变"的**：B1/B2/B9/B10/B11 + F1/F2/F3/F5/F6 → P1 骨架期完成。
2. **再搬"结构对、内容错"的**：S1/S3/S6/S7 + A4/A7 → P1~P2，每项配套重写测试。
3. **必须重做的尽早决策**：S8/S9（报告快照与编号）、A5/A6（检索与切块）、B12（配置分离）、F8/F9（外壳与工程配置）→ P1 出方案、P2/P4 落地。
4. **不确定的先不做**：S5（撤销回退）、3D（P6）、小程序（P7）。

> 每搬一项，必须在 `docs/journal/` 记录"原路径 → 新路径 → 改了什么 → 验证命令"，避免出现"文档说复用了但代码里找不到"。
