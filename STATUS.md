# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-05 · 更新者：主理人 Agent（**P5 二轮：双模型路由 / 对话 / 流式 / 建议采纳**）
> 规模预算 ≤ 150 行。正式报告 `docs/test/2026-11-05-p5-round2-assistant.md`。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅ / P2 已冻结（`9423db6`）/ P3 ✅ / P3.5 进行中 / P4 四轮 ✅ / **P5 两轮 ✅（主要功能建设收口，待阶段审测）** |
| 本轮交付（第十四轮） | **可配置的本地/云端双模型助手**：云端 OpenAI 兼容 Provider + 三模式路由与六闸降级授权；V14 对话/采纳三表 + `model_call_log` 增 13 列；真 SSE 流式（delta 仅预览）；建议 → 可编辑诊断草稿（幂等 + 完整来源）；调用统计/P95/估算成本/日/月预算；管理页。报告 `docs/test/2026-11-05-p5-round2-assistant.md` |
| 任务状态 | `T-P501` ✅ / `T-P502` ✅ / `T-P503` ✅ / `T-P504` ✅（**云端真实服务调用未验证**，见 §6 风险） |
| 仍未完成 | `R76` 拒答（检索层 12.5%）；`R69` 真实 ClamAV；`R75` 知识可见范围；OCR；`T-P306`/`T-P307`/`T-P309`/`T-P314`/`T-P319`；阶段审测 |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Ollama 0.40.11 + `bge-m3`（embedding）+ `qwen3:4b-instruct`（本地生成）；Vue 3.5.44 |
| 后端工程 | `backend/`；端口 8081；**59/60 契约端点已实现**（唯一未实现：`POST /api/mini/auth/login`，属 `T-P701`） |
| 前端工程 | `frontend/`；工单「智能助手」三子页（智能分析 / **对话** / 资料检索）、**`/assistant-stats` 管理页**；`vue-tsc` 0 错 |
| 契约版本【已核实】 | **`v2.9`**：端点 **60**、权限码 **39**（新增 `assistant:admin`）、业务码 +`4703/4704/4705/4706`；哈希见 `docs/api/README.md` |
| RBAC 数据基线【已核实】 | `sys_role` 7 / `sys_menu` **42** / `sys_role_menu` **124** / `sys_user` 5 |
| 数据库基线【已核实】 | **31 业务表** + `flyway_schema_history` / 7 触发器 / V14 `success=1`（三新表 + `model_call_log` 增 13 列） |
| 演示数据【已核实】 | `wxxm_test` **893 单 / 383 附件**（本轮只做迁移与只读核对，未变）；E2E 隔离库 `wxxm_e2e_2026110402` 已 **V14** |
| 分支 / 提交 | `feat/p3-frontend-experience`；本轮 6 组 `0b0c923`（Provider/路由）· `c0bac9c`（对话）· `c6b0563`（流式）· `031e4fc`（采纳）· `755df62`（统计）· `6882758`（测试治理）；远端 `main` 仍 = `1c1194c`（未推送） |

> **P2 冻结声明（仍然有效）**：`9423db6` 之后不得改 P2 业务规则与历史迁移。
> `git diff 9423db6..HEAD -- db/migrations/V1..V13` 为空；P4 的 V10~V12、P5 的 V13/V14 都是**只新增**。
> **V14 是第一个含 `ALTER` 的迁移**（`model_call_log` 增列），见 `ADR-0076`。

## 2. 环境矩阵【已核实·2026-11-05】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306；另有**全新隔离实例 :3307**（本轮迁移验证后仍在运行） | ✅ |
| Node / pnpm | v24.21.0 / 11.28.5 | ✅ |
| Embedding 模型 | `bge-m3:latest`（1024 维，digest `790764…`） | ✅ |
| 本地生成模型 | `qwen3:4b-instruct`（4.0B / Q4_K_M / digest `0edcdef34593…`）；CPU 7.4~7.6 tok/s，33~63 s/次 | ✅ 本轮 `/api/tags` 复核在册 |
| **云端模型凭据** | `WXXM_ASSISTANT_CLOUD_API_KEY` / `OPENAI_API_KEY` / `DEEPSEEK_API_KEY` / `DASHSCOPE_API_KEY` / `MOONSHOT_API_KEY` / `ZHIPU_API_KEY` / `SILICONFLOW_API_KEY` / `ARK_API_KEY` **8 项全 absent** | ❌ **真实云端调用未验证** |
| 硬件 | Ryzen 7 8745H / 13.8 GB RAM / 仅 CPU | ⚠️ |
| ClamAV | 未安装；无 Docker；WSL 被拦 | ❌ `R69` |
| 默认 shell `java` | 1.8.0_504 | ⚠️ 必须显式 `JAVA_HOME` |

### 2.1 本地运行基线

| 项 | 值 |
|---|---|
| 应用库 / 测试库 | `wxxm`（0 表）/ `wxxm_test`（`ADR-0050`，已 V14） |
| 迁移 | `bash db/scripts/migrate.sh`；迁移账号**平时锁定**，V14 需 `ALTER`（9 项权限）；隔离库需 `WXXM_ALLOW_ISOLATED=1` |
| 白名单 | `wxxm_test` / `wxxm_t113` / **`wxxm_e2e_*`**（本轮扩展，仍拒绝 `wxxm`/`lims`/其它） |
| 后端启动 | `java -jar target/*.jar --spring.profiles.active=dev --server.port=8081` |
| **助手默认** | `chat=ollama` + `qwen3:4b-instruct`；`routing.mode=LOCAL_ONLY`、`allowed-modes=LOCAL_ONLY`、`allow-cloud-fallback=false`；`cloud.chat=none`、`cloud.enabled=false` |
| 云端启用条件 | ① `WXXM_ASSISTANT_CLOUD_API_KEY` 等环境变量 ② 管理员 `enabled=true` ③ 模式加入 `allowed-modes` ④ 价格/预算标定 ⑤ 模型在 `allowed-models` ⑥ 六闸全过 |
| E2E | `bash tools/e2e/run-e2e.sh`（隔离 V14 schema + `fake` 扫描/向量/助手） |
| 真实模型实测 | `bash tools/eval/assistant-live-test.sh`（隔离 schema + 真实 ollama，约 90 s） |

## 3. 测试基线（只写真实跑过的）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| **后端单测** | `cd backend && mvn -o -B test` | ✅ **319/319**（+31：云端 Provider 8 / 路由 10 / 成本 4 / 限流 2 / 历史注入 2 / 流式 3 / 本地输出上限 2） | 报告 §I.1 |
| **后端集成** | `mvn -o -B -Pit test`（V14 `wxxm_test`） | ✅ **314 执行 / 8 skipped / 0 失败**（+22：对话 8 / 路由 9 / 采纳 3 / 统计 2；含 P5 一轮 `AssistantIT` 10/10） | 报告 §I.1 |
| **隔离实例迁移** | `DB_PORT=3307 … migrate.sh` 全新 schema V1~V14 + 二跑 | ✅ 31 表 / 7 触发器 / 42 菜单 / 124 授权；二跑 `up to date` | 报告 §H.1 |
| **前端** | `vue-tsc --noEmit` / `vitest run` / `vite build` | ✅ 0 错 / **42/42** / 成功 | 本轮命令输出 |
| **最终产物** | `backend/target/wxxm-backend-0.1.0-SNAPSHOT.jar`（10:35）、`frontend/dist`（10:36） | ✅ 晚于最后源码修改，来自最终代码；E2E / live 均用该产物 | 文件时间戳 |
| **浏览器 E2E** | `bash tools/e2e/run-e2e.sh` | ✅ **80/80**（V14 隔离库 + 隔离附件；0 failed / 0 flaky / 0 skip；**用最终 JAR+dist 复跑**） | 报告 §I.2（`_logs/e2e-run/raw.json`、`run-meta.json`） |
| **本地真实模型** | `tools/eval/assistant-live-test.sh` | ✅ `ANSWERED`，**85.2 s**，618/414 tokens，digest `0edcdef34593…`，2 条真实章节引用（K1/K2）；隔离 schema `wxxm_asst_live_20261105_104203`（**V14**） | 报告 §I.2.1（`docs/test/eval/assistant-live-20261105_104203.json`） |
| **真实云端 API** | — | ❌ **未执行**（无凭据），不记通过 | 报告 §B.2 |
| 真实 ClamAV | `tools/clamav/run-live-test.sh` | ❌ 未执行（无引擎） | `R69` |

## 4. 本轮关键修订

| # | 修订 | 结果 |
|---|---|---|
| 1 | **双 Provider 单一契约** | 业务层仍只管上下文 / 结构化生成 / 校验 / 引用绑定；云端厂商差异在 Provider + 配置（`json_schema`/`json_object`/`none`、流式 usage 开关） |
| 2 | **云端六闸 + 默认不降级** | 配置完整 / 管理员授权 / 数据脱敏 / 工单权限 / 预算 / 模型白名单；本地超时**绝不**默认云端接管 |
| 3 | **路由审计单行自证** | 13 列区分"请求模式 vs 生效模式"、降级原因、云端授权、尝试次数、成本口径；**被拒也落行** |
| 4 | **对话是审计证据** | 存已校验的结构化回答（含真实 chunkId），不存 Prompt / 候选集 / PII；`uk_am_conv_seq` 防并发重复序号；不提供删除入口 |
| 5 | **流式不削弱校验** | delta 仅预览；服务端收齐 → JSON → schema → `CitationBinder` → `completed`；断连 `4706` 不落助手消息 |
| 6 | **采纳只生成草稿** | 完整来源 + `uk_aa_source` 幂等；零业务写入；正式诊断仍走旧入口（可选 `adoptionId` 同事务回填） |
| 7 | **成本诚实** | 价格配置化、`usage_estimated` 标记、本地不计金额、预算 fail-closed；估算值不是账单 |
| 8 | **迁移权限收口** | `ADR-0076`：`ALTER` 仅本 schema；白名单支持 `wxxm_e2e_*`，E2E 隔离库不再需要 root 旁路 |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| 阶段审测（下一轮） | 未开始 | — | 本轮 6 组提交完成即释放 `backend/**`、`frontend/**` |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| **R79**（新） | **无云端凭据，真实云端服务未验证** | 模型标识 / JSON Schema / 流式 usage / 真实计费 / 限流行为均未知 | 只完成实现 + 本地 mock 协议测试（8/8）+ fake/cloud 路由测试；**报告明确标注未验证**，不得宣称"云端可用" |
| **R80**（新） | 价格表未标定（默认 0 / `version=unset`） | 启用云端会 `BUDGET_ZERO` 拒绝 | 启用前由管理员配置价格与日/月预算；预算查询失败 fail-closed |
| **R81**（新） | 限流为进程内滑动窗口 | 多实例部署时按实例生效 | 明确边界；需要分布式时另立任务（不引入 Redis） |
| **R82**（新） | 对话无删除/归档入口、无 TTL | 数据长期累积 | 对话属审计证据，保留策略需先立 ADR；本轮不擅自加删除端点 |
| **R76** | 检索层拒答 4/32（12.5%） | `matched=false` 不能当"无答案" | 本轮未动 P4 阈值；留待重新标定 |
| **R77** | 本地 4B 模型 CPU 33~63 s/次 | 等待长 | 流式进度 + 阶段提示；结构化重试 1 次；不承诺质量 |
| R78 | ✅ **已闭环**（对话已持久化） | — | V14 三表 |
| R75 / R69 | 知识无网点维度 / 真实 ClamAV 未执行 | — | 明确不做 / 需外部环境 |
| R70/R71/R59/R58/R57/R56/R68/R42/R50/R51/R46/R61~R67 | 与上轮相同，未变 | — | 见 `DECISIONS.md` 与相关报告 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **数据库** | `db/migrations/V14__assistant_conversation_routing.sql`、`db/seed/R__seed_reference.sql`（断言 42/124）、`db/README.md`、`db/scripts/{provision-migrator,verify-migrator-denials,migrate}.sh` |
| **后端（模型/路由）** | `service/model/{OpenAiCompatibleChatProvider,ModelRouter,RoutingMode,RouteDecision,AssistantProviderRegistry,AssistantCostCalculator,CostEstimate,LlmProvider,OllamaChatProvider,ChatResult}`、`config/{AssistantProperties,AssistantConfig}`、`resources/application.yml` |
| **后端（业务）** | `service/assistant/{RepairAssistantService,AssistantConversationService,AssistantStreamService,AssistantAdoptionService,AssistantStatsService,CloudBudgetService,AssistantRateLimiter}`、`controller/{Assistant,AssistantConversation,AssistantAdoption,AssistantAdmin}Controller`、`service/diagnosis/DiagnosisService` |
| **契约** | `docs/api/api-spec.md`（`v2.9`，60 端点 / 39 权限码）、`docs/api/endpoints-assistant.md`（12 端点 + SSE 事件闭集）、`docs/api/README.md` |
| **前端** | `components/domain/{RepairAssistantPanel,AssistantAnswerCard,AssistantConversationTab}.vue`、`views/AssistantStatsView.vue`、`api/{assistant,client}.ts`、`router/routes.ts` |
| **设计与决策** | `docs/design/36-assistant-dual-model.md`、`DECISIONS.md`（`ADR-0074/0075/0076`）、`docs/archive/decisions/implemented-0046-0058.md` |
| **测试报告** | `docs/test/2026-11-05-p5-round2-assistant.md`（A~I） |
| **治理** | `TODO.md`、`HANDOFF.md`、`docs/journal/2026-11-05-lead-p5-round2.md` |
