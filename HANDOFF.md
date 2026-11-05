# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。本轮：**P5 二轮 · 双模型路由 / 对话 / 流式 / 建议采纳（2026-11-05）**。
> 正式报告：`docs/test/2026-11-05-p5-round2-assistant.md`（A~I）· 设计：`docs/design/36-assistant-dual-model.md`

---

## 0. 三十秒版

技师不再只对本地模型发一次请求：现在可以在工单里**新建/恢复对话并持续追问**（刷新后仍在）、
按管理员配置的 `LOCAL_ONLY`/`CLOUD_ONLY`/`AUTO` 模式路由、用 **SSE 流式**看到生成进度、
采纳某条检查步骤或维修建议生成**可编辑诊断草稿**，再由技师走既有正式诊断入口确认。

**最需要知道的三件事**：
1. **本机没有任何云端 API 凭据**（8 个常见变量全 absent）。云端 Provider 代码与协议测试已完成，
   但**真实云端服务调用、真实 usage、真实计费全部未验证**——不要对外说"云端已接通可用"。
2. **默认仍是纯本地**：`routing.mode=LOCAL_ONLY`、`allowed-modes=LOCAL_ONLY`、
   `allow-cloud-fallback=false`、`cloud.enabled=false`。本地失败不会偷偷把数据发给第三方。
3. V14 给 `model_call_log` 增列，**迁移账号需要 `ALTER`**（`ADR-0076`）。存量账号必须由管理员显式重跑
   `provision-migrator.sh`，否则 V14 以 `1142` fail-loud（这是预期，不是脚本 bug）。

| 项 | 值 |
|---|---|
| P2 冻结点 | **`9423db6`** —— `db/migrations/V1~V13` 一字未改，V14 只新增 |
| 分支 / 远端 | `feat/p3-frontend-experience`；`main=1c1194c`（未推送） |
| 门禁 | 单测 **319/319**；集成 **314 执行 / 8 skipped / 0 失败**；E2E 见 §3 |
| 数据库 | `wxxm_test` 与 E2E 隔离库均已 **V14**（31 表 / 7 触发器 / 42 菜单 / 124 授权） |
| 契约 | **v2.9**：60 端点、39 权限码、`4703~4706`；`assistant:admin` 仅 ADMIN |

**下一轮入口**：阶段审测。先补真实云端凭据与价格标定，再做完整独立审测（本轮是建设轮，未做）。

## 1. 本轮改了什么（按问题）

| # | 问题 | 修法 | 关键文件 |
|---|---|---|---|
| 1 | 只有本地单模型 | `OpenAiCompatibleChatProvider`（同一 `LlmProvider` 契约、真实 HTTP、结构化三档、真 SSE、错误闭集、usage 诚实）+ Registry | `service/model/**` |
| 2 | 无路由/无降级授权 | `ModelRouter` 三模式 + 白名单 + **云端六闸** + `allow-cloud-fallback` 默认 false；`CloudBudgetService` fail-closed | `service/model/ModelRouter`、`service/assistant/CloudBudgetService` |
| 3 | 路由无法审计 | V14 `model_call_log` +13 列；路由被拒也写审计行；多次调用共享 `request_id`、`provider_attempts` 计数 | `V14*.sql`、`RepairAssistantService#decideOrLog` |
| 4 | 刷新即丢历史 | 三表 + `uk_am_conv_seq` 并发序号 + 四层权限 + 分页 + 历史上下文预算（最近 6 条 × 500 字） | `AssistantConversationService`、`AssistantConversationController` |
| 5 | 等 33~90 s 无反馈 | 真 SSE 六事件闭集；delta **仅预览**，服务端完整校验后才 `completed`；断连 `4706` 不落助手消息 | `AssistantStreamService`、`api/assistant.ts` |
| 6 | 采纳建议是空话 | 建议 → 可编辑诊断草稿（完整来源 + `uk_aa_source` 幂等）；正式诊断仍走旧入口，可选 `adoptionId` 同事务回填 | `AssistantAdoptionService`、`DiagnosisService` |
| 7 | 无成本/统计 | 价格配置化、估算标记、日/月预算、按日/按模型聚合 + P95、管理页 | `AssistantCostCalculator`、`AssistantStatsService`、`views/AssistantStatsView.vue` |
| 8 | 迁移账号只有 8 项权限 | `ADR-0076`：+`ALTER`（仍无 `DROP`）；白名单支持 `wxxm_e2e_*`（隔离 E2E 库可受控迁移） | `provision-migrator.sh`、`verify-migrator-denials.sh`、`migrate.sh` |

## 2. Git 状态

| 项 | 值 |
|---|---|
| 起点 | `b4d4b33`（清洁） |
| 冻结面 | `git diff 9423db6..HEAD -- db/migrations/V1..V13` **空**；V14 只新增 |
| 提交 | 6 组：`0b0c923`（Provider/路由）→ `c0bac9c`（对话）→ `c6b0563`（流式）→ `031e4fc`（采纳）→ `755df62`（统计）→ `6882758`（测试治理）；提交号亦见 `STATUS.md §1` |
| 新增 ADR | `ADR-0074` / `ADR-0075` / `ADR-0076`；`ADR-0046~0058` 正文归档到 `docs/archive/decisions/implemented-0046-0058.md` |

## 3. 数字（都是实测）

| 门禁 | 结果 |
|---|---|
| 后端单测 | **319/319**（新增 31：Provider 8 / 路由 10 / 成本 4 / 限流 2 / 历史注入 2 / 流式 3 / 本地输出上限 2） |
| 后端集成（V14 `wxxm_test`） | **314 执行 / 8 skipped / 0 失败**（新增 22：对话 8 / 路由 9 / 采纳 3 / 统计 2） |
| 隔离实例迁移（`:3307` 全新 schema） | V1~V14 一次通过、二跑 `up to date`；31 表 / 7 触发器 / 42 / 124 |
| 前端 | `vue-tsc` 0 错；`vitest` 全绿；`vite build` 成功 |
| 最终产物 | `backend/target/wxxm-backend-0.1.0-SNAPSHOT.jar`、`frontend/dist`（均晚于最后源码修改） |
| 浏览器 E2E | **80/80**（V14 隔离库 + 隔离附件，最终 JAR/dist 复跑；0 failed / 0 flaky / 0 skip） |
| 本地真实模型 | ✅ **ANSWERED / 85.2 s / 618+414 tokens / 2 条真实引用**（V14 隔离 schema，最终 JAR） |
| 真实云端调用 | ❌ **未执行**（无凭据，非"通过"） |

## 4. 环境（换机必读）

1. **云端默认关闭**：`WXXM_ASSISTANT_CLOUD_PROVIDER=none` / `WXXM_ASSISTANT_CLOUD_ENABLED=false`；
   只配 `api-key` 不够，还需管理员显式开 `enabled`、把模式加进 `allowed-models`、配置价格与预算。
2. 凭据**只从环境变量** `WXXM_ASSISTANT_CLOUD_API_KEY` 读；不入库、不进日志/异常/前端/`model_call_log`。
   管理页只显示 provider / 模型名 / 启用状态 / 配置完整性。
3. **价格是配置数据**：`WXXM_ASSISTANT_CLOUD_PRICE_INPUT/OUTPUT/CURRENCY/VERSION`；
   `version=unset` 且价格 0 时 `BUDGET_ZERO` 会拒绝云端花费（fail-closed，符合预期）。
4. 迁移账号平时锁定；V14 需 `ALTER`。顺序：`ACCOUNT UNLOCK` → `provision-migrator.sh <schema>` →
   `WXXM_ALLOW_ISOLATED=1 DB_NAME=<隔离库> bash db/scripts/migrate.sh`（E2E 库用 `wxxm_e2e_*`）→ `ACCOUNT LOCK`。
5. E2E 隔离库 `wxxm_e2e_2026110402` 已迁到 **V14**；若新建 E2E schema，记得走同样的受控迁移流程。
6. E2E 助手仍走 `fake`；真实本地模型用 `bash tools/eval/assistant-live-test.sh`（约 90 s，CPU）。
7. 流式端点用 `fetch` + `AbortController`（EventSource 不支持 POST/Header）；401 时前端单飞续期一次。

## 5. 已知边界（不要越界承诺）

| 边界 | 事实 |
|---|---|
| 云端 | **真实服务调用未验证**；只完成实现 + 本地 mock 协议测试 + fake/cloud 路由测试 |
| 成本 | `estimated_cost_micros` 是**估算值不是账单**；本地不计金额；单部署单币种 |
| 对话 | 不提供删除/归档入口（属审计证据）；保留策略（TTL）未做 |
| 采纳 | 只生成草稿；**不改状态/质保/报价/库存/QC/退款/报告**；正式诊断仍走旧规则 |
| 流式 | delta 不是正式回答；断连不落助手消息；底层 Ollama 推理无 cancel API（未做推理级中断） |
| 限流 | 进程内滑动窗口，多实例按实例生效 |
| 拒答 | `R76` 检索层拒答仍 12.5%，本轮未动 P4 阈值 |
| 历史欠账 | `R69` 真实 ClamAV、`R75` 知识可见范围、OCR、`T-P306/307/309/314/319` 未变 |

## 6. 下一轮建议顺序

1. **阶段审测**：独立复核本轮 6 组提交；重点查权限四层、采纳幂等、流式断连、路由审计、成本口径。
2. **云端验收**（需管理员先备凭据）：真实模型标识 / JSON Schema 支持 / 流式 usage / 真实计费 / 限流；
   先标定价格表与日/月预算，再逐项开 `allowed-modes`。
3. `R76`：用 32+60 条集重新标定拒答门控（需接受"重设计检索门控"的范围变更）。
4. 对话保留策略（TTL / 归档 / 删除对审计的影响）需先立 ADR，不要直接加删除端点。
5. 分布式限流（若上多实例）与流式推理级中断。

## 7. 交接检查清单

- [x] `mvn -o -B test` 319/319
- [x] `mvn -o -B -Pit test` 314 / 0 失败（V14 `wxxm_test`）
- [x] 全新隔离实例 V1~V14 + 二跑 `up to date`；31 表 / 7 触发器 / 42 / 124
- [x] `vue-tsc --noEmit` 0 错；`vite build` 成功；JAR 与 dist 来自最终代码
- [x] 契约 `v2.9`、设计 36、三条 ADR、测试报告 A~I、`STATUS/TODO/HANDOFF/journal` 已更新
- [x] 浏览器 E2E 全量回归 **80/80**（V14 隔离库 + 最终 JAR/dist，0 flaky）
- [ ] 真实云端 API 调用（**无凭据，未执行**，不记通过）
- [ ] 真实 ClamAV（`R69`，需外部环境）
