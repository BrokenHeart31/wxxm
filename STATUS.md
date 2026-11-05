# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-05 · 更新者：主理人 Agent（**P5 四轮：P0/P1 集中修复**）
> 规模预算 ≤ 150 行。正式报告 `docs/test/2026-11-05-p5-round4-remediation.md`。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅ / P2 已冻结（`9423db6`）/ P3 ✅ / P3.5 进行中 / P4 四轮 ✅ / **P5 四轮修复 ✅（可进入最终交付审测）** |
| 本轮交付（第十五轮） | 修掉三审的 **P0-1**（历史 PII 出站）、**P0-2**（脱敏闸门硬编码）、**P1-1**（预算并发超限）；连带修 SSE 预览/读取超时/重试计费/P95；运行时发现并修掉 **SSE 在真实容器 401** |
| 任务状态 | `T-P501`~`T-P504` ✅（四轮补强）；`T-P505` ⬜ 新增（采纳来源时效校验） |
| 仍未完成 | `R76` 拒答（检索层 12.5%）；`R69` 真实 ClamAV；`R75` 知识可见范围；OCR；`T-P306/307/309/314/319`；最终交付审测 |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Ollama 0.40.11 + `bge-m3` + `qwen3:4b-instruct`；Vue 3.5.44 |
| 后端工程 | `backend/`；端口 8081；59/60 契约端点（唯一未实现：`POST /api/mini/auth/login`，属 `T-P701`） |
| 前端工程 | `frontend/`；工单三子页 + `/assistant-stats`；`vue-tsc` 0 错 |
| 契约版本【已核实】 | **v3.0**：`generation.delta` 改 `receivedChars`；统计增 `p95SampleSize`/`p95Reliable`/`dailyReserved`/`monthlyReserved` |
| RBAC 数据基线【已核实】 | `sys_role` 7 / `sys_menu` 42 / `sys_role_menu` 124 / `sys_user` 5 |
| 数据库基线【已核实】 | **33 业务表**（含 V15 两张预算账本）+ `flyway_schema_history` / 7 触发器 / **V15 `success=1`** |
| 演示数据【已核实】 | `wxxm_test` **893 单 / 383 附件**（只读核对未变）；E2E 库 `wxxm_e2e_2026110402` 已 **V15** |
| 分支 / 提交 | `feat/p3-frontend-experience`；本轮 6 组：`805cf9d`（PII/六闸）· `f5c9d97`（预算）· `c5bb31e`（SSE/超时）· `326364d`（记账/P95）· `a7171cf`（SSE 运行时安全）· `3d0eb3c`（落库顺序）；远端 `main=1c1194c`（未推送） |

> **P2 冻结声明（仍然有效）**：`9423db6` 之后不得改 P2 业务规则与历史迁移。
> V1~V14 **无 M/D**；P4 的 V10~V12、P5 的 V13/V14/V15 都是**只新增**。

## 2. 环境矩阵【已核实·2026-11-05】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306 | ✅（本轮曾因资源耗尽掉线，已重启） |
| Node / pnpm | v24.21.0 / 11.28.5 | ✅ |
| 本地生成模型 | `qwen3:4b-instruct`（digest `0edcdef34593…`） | ✅ 本轮真实调用通过 |
| **云端模型凭据** | 8 个常见变量**全 absent** | ❌ 真实云端未验证 |
| ClamAV | 未安装 | ❌ `R69` |
| 默认 shell `java` | 1.8.0_504 | ⚠️ 必须显式 `JAVA_HOME` |

### 2.1 本地运行基线

| 项 | 值 |
|---|---|
| 应用库 / 测试库 | `wxxm`（0 表）/ `wxxm_test`（`ADR-0050`，已 V15） |
| 迁移 | `bash db/scripts/migrate.sh`；迁移账号**平时锁定**；V15 需 `CREATE/ALTER`（9 项权限） |
| 白名单 | `wxxm_test` / `wxxm_t113` / `wxxm_e2e_*`（仍拒绝 `wxxm`/`lims`） |
| **助手默认** | `chat=ollama` + `qwen3:4b-instruct`；`LOCAL_ONLY` / `allow-cloud-fallback=false` / `cloud.enabled=false` |
| 预算 | 日/月限额默认 0（`BUDGET_ZERO` 拒绝云端）；启用前由管理员标定价格与限额 |
| E2E | `bash tools/e2e/run-e2e.sh`（隔离 V15 schema + `fake` 扫描/向量/助手） |

## 3. 测试基线（只写真实跑过的）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| **后端单测** | `cd backend && mvn -o -B test` | ✅ **336/336** | `_logs/p5r4/unit-final.log` |
| **后端集成** | `mvn -o -B -Pit test`（V15 `wxxm_test`） | ✅ **326 执行 / 2 失败 / 8 skipped**（失败为知识库存储态，见报告 G.1） | `_logs/p5r4/it-full2.log` |
| **P5 专项 IT** | `-Dtest='Assistant*IT'` | ✅ PII 6 / 预算 3 / 路由 9 / 成本 3 / 对话 8 / 采纳 3 / 统计 2 / 助手 10 | 同上 |
| **前端** | `vue-tsc` / `vitest` / `vite build` | ✅ 0 错 / **42/42** / 成功 | 本轮命令输出 |
| **最终产物** | JAR（15:24）、`frontend/dist`（15:23） | ✅ 晚于最后一次源码提交 | 文件时间戳 |
| **浏览器 E2E** | `bash tools/e2e/run-e2e.sh` | ✅ **80/80**（0 failed / 0 flaky / 0 skip，V15 隔离库） | `_logs/p5r4/e2e.log`、`_logs/e2e-run/` |
| **多进程预算** | 两实例（18091/18092）+ 受控 stub | ✅ 6 并发 → 1 成功 / 5×4704；stub 1 次；used 8788 ≤ 13367 | `_logs/p5r4/` |
| **出站 PII** | 两实例 + 受控 stub | ✅ 2 个请求体，原始 PII 命中 **0**；历史块显示 `[客户]/[手机号]/[序列号]/[地址]` | `_logs/p5r4/evidence-pii-egress.jsonl` |
| **本地真实模型** | 隔离库 + 真实 ollama | ✅ `ANSWERED` / 147.6 s / 1312+731 tokens / 6 条引用 | `_logs/p5r4/` |
| **真实云端 API** | — | ❌ **未执行**（无凭据），不记通过 | 报告 §G |

## 4. 本轮关键修订

| # | 修订 | 结果 |
|---|---|---|
| 1 | **出站文本一次组装、一次脱敏** | 路由检查与 Provider 发送是同一份 `sanitizedText`；历史消息不再有旁路 |
| 2 | **六闸消费真实值** | `desensitized/orderAuthorized` 不再硬编码；`null`/`cloudSafe=false` 一律拒绝 |
| 3 | **预算账本 + 预留** | `SELECT ... FOR UPDATE` 串行化；5 并发（单进程/多进程）均只放行 1 个 |
| 4 | **每次真实调用单独记账** | `attempt_no`/`parent_request_id`；重试成本不再漏记 |
| 5 | **流式只给进度** | `delta` 无原文；schema + 引用绑定后才出正式回答 |
| 6 | **读取超时** | 空闲/总时限，超时释放线程与连接 |
| 7 | **SSE 真可用** | 放行 ASYNC/ERROR 分派；403/404 与同步一致 |
| 8 | **P95 口径修正** | 最近秩法 + 样本量与可信标记 |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| 最终交付审测（下一轮） | 未开始 | — | 本轮 6 组提交完成即释放 `backend/**`、`frontend/**` |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| **R83**（新） | 真实云端仍未联调 | 模型标识/Schema 支持/流式 usage/计费未知 | 凭据到位后用 `AssistantPiiEgressIT` 同口径复核 |
| **R84**（新） | 脱敏为启发式，未知第三方姓名无法保证识别 | 极小概率漏遮 | 产品保留 LOCAL_ONLY 与改写提示；`cloudSafe=false` 主动拒绝 |
| **R85**（新） | 限流仍是进程内 | 多实例总量 = 实例数 × 限额 | 预算已跨实例安全；限流需时另立任务（不引入 Redis） |
| **R86**（新） | 采纳来源 chunk 未校验时效（P2-4） | 文档停用后仍可采纳历史建议 | `T-P505` |
| **R76** | 检索层拒答 4/32（12.5%） | `matched=false` 不能当"无答案" | 未动 P4 阈值 |
| **R77** | 本地 4B 模型 CPU 40~150 s/次 | 等待长 | 流式进度 + 阶段提示；不承诺质量 |
| R79/R80/R81/R82 | 与上轮相同（云端未验证/价格未标定/限流进程内/对话无 TTL） | — | 见 `DECISIONS.md` |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **数据库** | `db/migrations/V15__assistant_pii_and_budget.sql`、`db/README.md`、`db/scripts/{provision-migrator,verify-migrator-denials,migrate}.sh` |
| **后端（脱敏）** | `service/assistant/pii/{StructuredPii,SanitizationResult,PiiSanitizer,PiiCategory}.java` |
| **后端（预算）** | `service/assistant/CloudBudgetService`、`mapper/AssistantBudget{Account,Reservation}Mapper`、`common/stream/BoundedLineStream` |
| **后端（编排）** | `service/assistant/{RepairAssistantService,AssistantStreamService,AssistantStatsService,AssistantPrompt}`、`service/model/{ModelRouter,OpenAiCompatibleChatProvider,OllamaChatProvider}`、`security/SecurityConfig` |
| **契约** | `docs/api/api-spec.md`（v3.0）、`docs/api/endpoints-assistant.md`、`docs/api/README.md` |
| **设计与决策** | `docs/design/36-assistant-dual-model.md`（§12）、`DECISIONS.md`（`ADR-0077/0078/0079`） |
| **测试报告** | `docs/test/2026-11-05-p5-round4-remediation.md`（A~I） |
| **治理** | `TODO.md`、`HANDOFF.md`、`docs/journal/2026-11-05-lead-p5-round4.md` |
