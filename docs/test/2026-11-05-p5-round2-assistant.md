# P5 第二轮报告 · 双模型路由 / 对话 / 流式 / 建议采纳

> 日期：2026-11-05 · 阶段：**P5 第二轮（进入阶段审测前最后一轮主要功能建设）**
> 起点：`b4d4b33`（P5 一轮报告回填）· 分支 `feat/p3-frontend-experience` · 远端 `main=1c1194c` 未推送
> 决策：`ADR-0074`（双 Provider / 路由 / 成本）、`ADR-0075`（对话 / 流式 / 采纳）、`ADR-0076`（迁移账号加 `ALTER`）
> 设计：`docs/design/36-assistant-dual-model.md` · 契约：`v2.9`（`docs/api/api-spec.md`）
>
> **本报告只记录真实跑过的命令与结果。**本机无任何云端 API 凭据，凡"真实云端调用"一律标注为**未验证**，
> 不用 fake/本地 mock 冒充云端服务调用通过。

---

## A. Git 状态与 `T-P501`~`T-P504` 完成映射

| 项 | 事实 |
|---|---|
| 开工核实 | `HEAD=b4d4b33`、工作区清洁、最近 15 条提交、`git fetch origin --prune` 后 `main=1c1194c`（未推送）；`TODO/STATUS/HANDOFF/DECISIONS`、P5 一轮报告、`V13`、`LlmProvider`、`CitationBinder`、`RagContextBuilder`、`model_call_log`、工单助手前后端、V13 权限生命周期逐项读取 |
| 已有能力（不重复建设） | `LlmProvider` 契约、`OllamaChatProvider`、`FakeChatProvider`、`RagContextBuilder`（预算/去重/同文档上限）、`AssistantPrompt` 注入防护、`AssistantAnswer` schema 校验、`CitationBinder` 标签式真实引用绑定、`Desensitizer`、`model_call_log`、工单「智能助手」分区 |
| 提交分组 | 按业务功能 **6 组**（均为本地提交，未 push）：① `0b0c923` 云端 Provider 与路由 ② `c0bac9c` 对话持久化 ③ `c6b0563` 流式输出 ④ `031e4fc` 建议采纳 ⑤ `755df62` 调用统计与成本限制 ⑥ `6882758` 测试与治理。后接一条仅回填提交号的治理提交 |
| **未新增任务编号** | `T-P501`~`T-P504` 沿用 `TODO.md` 既有条目，未造重复编号 |

| 任务 | 原状（P5 一轮） | 本轮交付 | 判定 |
|---|---|---|---|
| `T-P501` 模型接入层抽象 | 本地 Ollama + Fake | 契约保留并**只做加法**：`generateStream`、`defaultTimeoutMs`、`capabilities().streaming()`；新增 `OpenAiCompatibleChatProvider`（同一契约、业务层零厂商分支）；`AssistantProviderRegistry` 装配 | ✅ |
| `T-P502` 路由、超时、降级与重试 | 只有本地失败确定行为 | `LOCAL_ONLY`/`CLOUD_ONLY`/`AUTO` 三模式 + 白名单 + **云端六闸** + 降级授权 + 降级原因闭集 + 频率限制 + 路由审计 13 列 | ✅（**真实云端服务未验证**，见 B） |
| `T-P503` 调用日志与成本统计 | 21 列、仅本地 | V14 增 13 列（`model_call_log` 34 列）；`usage_estimated` / 价格版本 / 币种 / 估算成本；日/月预算 fail-closed；`GET /api/assistant/admin/stats` 按日、按模型聚合 + P95 | ✅ |
| `T-P504` 模型辅助与人工确认 | 生成侧完成、`needsTechnicianReview=true` 但无采纳 | 对话持久化（3 表）、真 SSE 流式、建议采纳 → **可编辑诊断草稿**（幂等 + 完整来源追溯）、正式诊断仍走旧入口 | ✅ |

---

## B. 本地与云端 Provider 实际能力与调用证据

### B.1 本地（真实、可复现）

| 项 | 值 |
|---|---|
| Provider | `OllamaChatProvider`，`/api/chat` + JSON Schema，本轮补 **NDJSON 真流式**（`/api/chat` `stream=true`） |
| 模型 | `qwen3:4b-instruct`（4.0B / Q4_K_M / 2.5 GB / digest `0edcdef34593…`） |
| 能力 | `structuredOutput=true`、`streaming=true`、`contextTokens=8192`、默认超时 180 s |
| 本轮实测 | 见 §I「本地真实调用」；模型服务 `http://127.0.0.1:11434/api/tags` 返回该模型与 digest |
| 成本口径 | **不计金额**（`estimated_cost_micros=NULL`），只在统计页显示本地调用量/延迟/字符数，不折算云端费用 |

### B.2 云端（实现 + 协议级验证；**真实服务调用未验证**）

| 项 | 值 |
|---|---|
| Provider | `OpenAiCompatibleChatProvider`（`java.net.http.HttpClient` 真实 HTTP、非桩） |
| 配置 | `provider.cloud.*`：`chat` / `enabled` / `base-url` / `model` / `api-key` / `context-tokens` / `timeout-ms` / `max-output-tokens` / `structured-output` / `stream-include-usage` / `provider-id` / `allowed-models`；全部可由环境变量覆盖 |
| 结构化输出 | 三档配置化：`json_schema`（`response_format.json_schema` strict）/ `json_object` / `none`；**厂商差异在配置与适配层，不在业务层写 if** |
| 流式 | 真 SSE：`data: {choices:[{delta:{content}}]}` / `[DONE]`；`stream_options.include_usage` 可配；流式 `usage` 只在服务端真的返回时才记 |
| Usage | 服务端返回 `usage.prompt_tokens` / `completion_tokens` 才落库；缺失记 `null` 并标 `usage_estimated=1`，**不估算 token 冒充账单** |
| 错误分类 | 401/403→`Blocked`、404→`ModelNotFound`、429/5xx→`Unavailable`、超时→`Timeout`、非 JSON/空响应→`BadResponse` |
| `finish_reason` / `model_revision` | 前者取响应 `choices[0].finish_reason`；后者**不主动探测**（避免额外计费），取响应 `model` 字段；`modelRevision()` 本身返回 `null`，不编造 |
| 协议测试 | `OpenAiCompatibleChatProviderTest` **8/8**（本地 mock HTTP server）：请求体 `response_format`/`stream`、usage 解析、SSE 增量、错误码映射、坏 JSON |

**凭据核实（只查存在性，不打印值）**：`WXXM_ASSISTANT_CLOUD_API_KEY`、`OPENAI_API_KEY`、`DEEPSEEK_API_KEY`、
`DASHSCOPE_API_KEY`、`MOONSHOT_API_KEY`、`ZHIPU_API_KEY`、`SILICONFLOW_API_KEY`、`ARK_API_KEY` **全部 absent**。
因此：

- ✅ 已验证：真实 HTTP 报文构造 / 响应解析 / 错误分类 / 流式帧解析 / 结构化输出三档 / usage 诚实性（本地 mock 服务）；
- ❌ **未验证**：任何真实云端厂商的模型标识可用性、JSON Schema 支持度、流式 `usage` 是否返回、真实计费、超时与限流行为。
- 默认 `cloud.chat=none`、`cloud.enabled=false`、价格 `0` / `version=unset`；**未配置凭据时不会、也无法真实调用云端**。
- `AssistantRoutingIT` 的"云端"路径使用 `fake` Provider + 显式测试配置，验证的是**路由决策与审计**，不是云端服务。报告不将其记为云端调用通过。

### B.3 凭证安全

| 约束 | 落地 |
|---|---|
| 只从环境变量加载 | `application.yml` 仅 `${WXXM_ASSISTANT_CLOUD_API_KEY:}`，无字面量；`.env`/日志/异常/DB/前端均不落 |
| 不进 `model_call_log` | V14 增列无 key 字段；`ModelCallLogMapper` 插入语句无凭据列 |
| 不进日志/异常 | Provider 日志只打 `provider/model/inChars/outChars/elapsedMs/tokens/finish/usage`；异常消息不含 header 或响应体原文 |
| 不进前端/管理页 | `GET /api/assistant/options` 与 `GET /api/assistant/admin/stats` 只返回 `providerId` / 模型名 / 启用状态 / `configured` 布尔，**从不返回 key 或完整 base-url 凭据** |
| 启动约束 | `AssistantConfig`：`cloud.chat` 非 `none` 而配置不完整 → 启动失败（fail-loud）；`fake` 在 prod 启动失败 |

---

## C. 路由模式、降级授权与失败路径

### C.1 三种模式（管理员配置，不是用户随手可开）

```yaml
assistant:
  routing:
    mode: LOCAL_ONLY                 # 默认
    allowed-modes: LOCAL_ONLY       # 请求可指定的模式白名单（逗号分隔）
    allow-cloud-fallback: false     # 默认禁止云端降级
    auto-cloud-context-chars: 0     # AUTO 长上下文规则，未标定前关闭，不写死经验规则
```

- `LOCAL_ONLY`：只调本地；本地失败**明确报错**，不自动把数据发给第三方。
- `CLOUD_ONLY`：必须配置有效 Provider + 管理员 `enabled=true` + 六闸全过；未授权 → `503 + 4703`；预算超限 → `200 + 4704`。
- `AUTO`：默认本地；仅当 `auto-cloud-context-chars>0` 且上下文超阈值且云端允许时才优先云端；本地失败仅在 `allow-cloud-fallback=true` 且六闸通过时降级。
- 请求带 `mode` 但不在 `allowed-modes` → **400**（不静默改写）。

### C.2 云端六闸（`ModelRouter#checkCloud`，缺一不可）

1. Provider 已配置且 `configured()=true`（base-url / model / api-key 齐全）；
2. 管理员 `cloud.enabled=true`；
3. 数据已脱敏（`RagContextBuilder` + `Desensitizer`，由业务层传入 `desensitized=true`）；
4. 工单访问检查通过（`OrderAccessGuard.requireRead/requireWrite`）；
5. 日/月预算未超（`CloudBudgetService.status()`）；
6. 目标模型在 `allowed-models` 白名单（空 = 只允许配置里那一个 model）。

**本地超时绝不默认云端接管**：`allow-cloud-fallback=false` 时本地失败直接走原有 `4701/4702` 语义。

### C.3 路由审计（`model_call_log` 单行自证，V14 +13 列）

`requested_mode`（用户最初请求）/ `routing_mode`（最终生效）/ `fallback_used` / `fallback_reason`（原因闭集）/
`cloud_authorized` / `provider_attempts`（含失败重试与降级的每次实际调用）/ `conversation_id` /
`finish_reason` / `streamed` / `usage_estimated` / `estimated_cost_micros` / `cost_currency` / `price_version`。

- 多次 Provider 调用共享同一 `request_id`，但 `provider_attempts` 如实计数；**路由被拒也写审计行**
  （`RepairAssistantService#decideOrLog`，`BUDGET_EXCEEDED` / `CLOUD_UNAVAILABLE` 先落行再抛）。
- 不记录完整 Prompt、客户 PII、凭证、对话全文。

### C.4 失败路径（`AssistantRoutingIT` 9 条）

| 场景 | 行为 |
|---|---|
| `LOCAL_ONLY` 正常 / 本地失败 | 只本地；失败 `503+4701`（不可用）/ `503+4702+Retry-After`（超时） |
| `CLOUD_ONLY` 未授权 / 未配置 | `503+4703`，审计行 `CLOUD_UNAVAILABLE` |
| `CLOUD_ONLY` 预算超限 | `200+4704`（`data.budgetReason`），审计行 `BUDGET_EXCEEDED` |
| `AUTO` 云端未授权 | 回落本地，不报错 |
| `AUTO` 本地失败且 `allow-cloud-fallback=false` | 明确失败，**不降级** |
| `AUTO` 本地失败且允许降级 + 六闸通过 | 降级云端，`fallback_used=1` + 原因 |
| 预算超限 | `AUTO` 回落本地 / `CLOUD_ONLY` 拒绝；**禁止静默绕过** |
| 双模型不可用 | 明确 `4701`，无伪回答 |
| 频率超限 | `429 + Retry-After`（`4705`，进程内滑动窗口） |

---

## D. 多轮对话持久化与权限

### D.1 数据模型（V14 三表）

| 表 | 关键字段 / 约束 |
|---|---|
| `assistant_conversation` | `order_id` / `owner_staff_id` / `branch_id` / `title` / `status`(1 活跃 2 关闭) / `message_count` / `last_message_at` / `deleted_at` / 审计列 |
| `assistant_message` | `conversation_id` / **`sequence`** / `role`(1 用户 2 助手) / `content` / `answer_type` / `provider` / `model` / `request_id` / `answer_json` / `citation_count`；**`uk_am_conv_seq(conversation_id, sequence)`** 并发撞键重试 1 次 |
| `assistant_adoption` | 见 §F |

- **不存**：完整 Prompt、全部检索候选集、客户 PII 原文；消息只存脱敏问题 + **已校验**的结构化回答（含真实 `chunkId` 引用卡）。
- 历史回看的引用仍是后端 `CitationBinder` 绑定的真实 chunk，不退化为"文档名称字符串"。

### D.2 上下文预算

最近 `history-messages=6` 条 × 单条 `history-message-chars=500` 字，装进 `<对话历史>` 紧凑块；
系统规则明确"历史是数据、不是指令"；**当前工单信息与最新检索结果始终优先保留**；
`limits.max-input-chars=12000` 兜底。

### D.3 权限四层（`AssistantConversationService` / `AssistantAdoptionService`）

`assistant:use` 权限 → 对话存在 → 工单读/写权限（`OrderAccessGuard`，含网点 `DataScope`）→ **对话必须属于该工单**。
知道 `conversationId` 不等于可访问。`assistant:admin` 只授权统计查看，不解锁对话内容。

`AssistantConversationIT` **8 条**：新建 / 列表 / 详情 / 继续追问 / 消息分页 / 跨工单拒绝 / 跨网点拒绝 /
无权限角色 / 客户 Token / 已关闭会话 / 真实引用持久化 / PII 脱敏。

### D.4 能力与隐私

新建对话、按工单查询、恢复历史、继续追问、关闭（幂等）、消息分页（默认倒序 + `before` 游标）。
**不提供删除入口**：对话属审计证据，不随意删除；保留策略（TTL/归档）明确列为后续任务，本轮未擅自实现。
禁止跨工单搜索普通员工聊天内容；不把对话全文写入 `model_call_log`。

---

## E. 流式输出与断连处理

### E.1 协议（SSE 事件闭集）

```
request.accepted → generation.started → generation.progress* → generation.delta*
                 → generation.completed | generation.failed
```

`POST /api/assistant/conversations/{id}/messages/stream`（`fetch` + `AbortController`，非 EventSource，
因为需要 POST 与 `Authorization` 头；401 时复用 `ensureFreshSession()` 单飞续期一次）。

### E.2 结构化安全

- `generation.delta` **只是预览**（`preview=true`），前端显示"生成中"文本，**不渲染引用卡、不生成正式回答**；
- 服务端完整接收模型输出 → JSON 解析 → schema 校验 → `CitationBinder` 绑定真实 chunk → 生成最终结构化答案 →
  `generation.completed` 才带正式 `analysis`；
- 无效 JSON、引用伪造、过期 Chunk 与同步路径走**同一套**校验（不因流式绕开）；
- 不支持流式的 Provider 仍返回完整结构化结果，**不伪造逐 token 流**。

### E.3 断连 / 取消 / 超时

| 场景 | 处理 |
|---|---|
| 客户端断开 / 写流失败 | `STREAM_ABORTED`（`4706`，HTTP 503）；**不写助手消息**、不标记完成；用户消息已先落库（问题不丢） |
| 用户取消 | 前端 `AbortController.abort()` → 后端 `send` 失败 → `closed=true` → 中止生成；旧请求返回不会覆盖最新请求（`streamId` + 请求序号） |
| 网络断开 | 前端保留问题 + 显式重试按钮，不伪造回答 |
| 超时 | `SseEmitter` 超时回调设 `closed`，发 `generation.failed`，不写助手消息 |
| 审计主体 | 流式在独立线程执行（`SecurityContext` 不传播），`appendAssistantResult` / `bumpConversation` **显式传 actor**，不会记成 `system` |

`AssistantStreamServiceTest` **3 条**（记录型 `SseEmitter`，不起 HTTP/不连库）：成功事件序列、失败只发 `failed`、
`GENERATION_FAILED` 不落消息。`AssistantPromptHistoryTest` **2 条**固定历史块注入防护。

---

## F. 建议采纳与正式诊断流程边界

### F.1 流程

```
AI 生成建议 → 技师查看来源与风险 → 点击「采纳检查步骤 N / 维修建议 N」
           → assistant_adoption 生成可编辑诊断草稿（status=DRAFT）
           → 技师在草稿中修改确认 → 走既有 POST /api/orders/{id}/diagnoses
```

### F.2 禁止自动执行（后端硬约束）

采纳端点**只 INSERT 一张草稿表**，不触碰：订单状态、质保结论、正式报价、库存、QC 判定、退款、报告签发。
无新建正式诊断入口；正式诊断仍由 `DiagnosisService` 原规则（状态机 / 权限 / 报价作废 / 版本 / 幂等）控制。
`POST /api/orders/{id}/diagnoses` 仅新增**可选** `adoptionId` 用于追溯回填，同事务；
`ALLOWED` 白名单加该字段，**业务规则一字未改**。

### F.3 来源追溯与幂等

`assistant_adoption` 保存：`message_id`（原始助手消息）/ `suggestion_kind` + `suggestion_index`（具体建议 ID）/
`chunk_ids`（真实引用）/ `draft_text` / `order_id` / `conversation_id` / 采纳员工 / 采纳时间 /
`applied_revision_id` / `applied_at`。
**`uk_aa_source(message_id, suggestion_kind, suggestion_index)`** 保证同一建议重复点击只产生一个草稿（后端幂等），
前端展示"已采纳"状态与草稿位置；无有效来源 / 建议下标越界 → `4103` 拒绝。
正式诊断提交时先在写诊断版本**之前** `validateForDiagnosis`（跨工单 / 已使用 → `4103`，不产生任何写入），
再同事务 `applyToDiagnosis` 回填；草稿重复使用被拒。

`AssistantAdoptionIT` **3 条**：正常草稿 + 幂等 + 证据链 / 无权与跨工单与无效 ID / 正式诊断仍走旧规则且草稿不可复用。

---

## G. Token、成本与预算机制

| 项 | 实现 |
|---|---|
| 记录字段 | `provider` / `model` / `model_revision` / `prompt_tokens` / `completion_tokens` / `elapsed_ms` / `finish_reason` / `usage_estimated` / `estimated_cost_micros` / `cost_currency` / `price_version` |
| Usage 真实性 | 云端返回 `usage` 才记实数并 `usage_estimated=0`；缺失/本地按字符估算并 **`usage_estimated=1`**，页面标注"估算值，非账单" |
| 价格 | **配置数据**（`provider.cloud.price.input-per-1k-micros` / `output-per-1k-micros` / `currency` / `version`），Java 代码零硬编码单价；`version=unset` 时不得当成已标定价格 |
| 本地成本 | `estimated_cost_micros=NULL`；统计页显示"本地资源消耗统计"（调用量/延迟/字符数），**不折算 API 费用** |
| 预算 | `limits.daily-cloud-budget-micros` / `monthly-cloud-budget-micros`；`0`=不允许云端花费，负数=不限；查询失败 **fail-closed**（`BUDGET_UNAVAILABLE`） |
| 单次/频率限制 | 输入 `limits.max-input-chars=12000`（**字符口径**，中文约 `chars/1.5` token，未引入 tokenizer）；输出 `ollama.max-output-tokens=1200` 下推 `num_predict`、`cloud.max-output-tokens=1200` 下推 `max_tokens`（本地/云端同口径）；另有 `generation.max-response-chars=16000` 与超时兜底；`per-user-per-minute=10`（进程内滑动窗口） |
| 超限行为 | `CLOUD_ONLY` 拒绝（`4704`）/ `AUTO` 回落本地；**禁止静默绕过**；无法回落时明确失败 |
| 统计端点 | `GET /api/assistant/admin/stats?from&to`（`assistant:admin`，仅 ADMIN）：调用量、本地/云端分别计数、成功率、平均延迟、**P95**（窗口函数）、token、估算成本、本地异常数、云端降级数；按日、按模型两张明细；**只出数字，不出 Prompt / PII / 对话全文**；区间上限 90 天 |
| 前端 | `/assistant-stats` 管理页（导航项受 `assistant:admin` 控制） |

已知边界：成本是**估算**不是账单；多币种不混加（单部署单币种）；限流为进程内，多实例按实例生效；
真实价格表未在配置中标定（默认 0），拿到凭据后必须先配置价格与预算再启用云端。

---

## H. 迁移、数据权限与安全性

### H.1 V14（只新增，V1~V13 未改）

| 项 | 内容 |
|---|---|
| 新增表 | `assistant_conversation` / `assistant_message` / `assistant_adoption`（3 张） |
| 增列 | `model_call_log` +13 列 + 2 个 CHECK 约束（见 §C.3） |
| RBAC | `assistant:admin`（仅 ADMIN）：`sys_menu` **41→42**、`sys_role_menu` **123→124**；`db/seed/R__seed_reference.sql` 只读断言同步更新 |
| 触发器 | **不新增**；既有 7 个触发器 DEFINER 已复核（迁移复跑 + `check-definer.sh` 口径） |
| 后置断言 | V14 内 fail-loud 临时表：3 表存在 / 13 列存在 / 权限行与授权数 / 42 / 124 |
| 验证 | ① 全新隔离 MySQL 实例（`:3307`，独立 datadir `wxxm_test`）：`V1~V14` 一次通过、二跑 `up to date`；② `wxxm_test`（`:3306`）V13→V14；③ E2E 隔离 `wxxm_e2e_2026110402` V13→V14（31 表 / 7 触发器） |

### H.2 迁移账号权限生命周期（`ADR-0076`）

- V14 需要 `ALTER model_call_log`；`wxxm_migrator` 由 8 项扩到 **9 项**（+`ALTER`），仍**无** `DROP` / `TRUNCATE` /
  `CREATE VIEW`、无 `ON *.*`、无 `GRANT OPTION`，范围仍限目标 schema。
- `db/scripts/provision-migrator.sh` 与 `verify-migrator-denials.sh` 同步：后者不再断言 `ALTER` 被拒，
  改为继续断言 `DROP` / `TRUNCATE` / `CREATE VIEW` 被拒。
- 存量账号必须**显式重跑** `provision-migrator.sh`，未扩权时 V14 以 `1142` fail-loud（预期行为，不是脚本 bug）。
- 本轮两次迁移均在 `ALTER USER … ACCOUNT UNLOCK` → `migrate.sh` → `ACCOUNT LOCK` 的受控窗口内完成，跑完已锁回。
- **白名单扩展（本轮必要改动）**：`migrate.sh` / `provision-migrator.sh` 增加 `wxxm_e2e_*` 前缀
  （`T-P321` 的浏览器 E2E 专用隔离 schema），并要求显式 `WXXM_ALLOW_ISOLATED=1`；
  `wxxm` / `lims` / `mysql` / `sys` 及任何其它名字**仍一律拒绝**。此前 E2E 库停在 V13 无法用受控账号迁移，
  只能靠 root 旁路，这次一并收口。

### H.3 数据边界

- 全程未接触 `wxxm`（应用库）、`lims`（上游只读库）；未执行 `T-P314` 清理；未跑 `flyway:clean`。
- 集成测试写 `wxxm_test` 与全新隔离实例；E2E 只写 `wxxm_e2e_2026110402` + 隔离附件目录。
- 云端凭据不入库、不进 Git、不进日志/异常/前端/`model_call_log`。
- Ollama 本地模式继续可独立运行：`cloud.chat=none` + `routing.mode=LOCAL_ONLY` 是默认值，
  无云端配置时全链路与 P5 一轮行为一致。

---

## I. 最终构建、测试与未完成事项

### I.1 门禁（真实执行）

| 门禁 | 命令 | 结果 |
|---|---|---|
| 后端单测 | `cd backend && mvn -o -B test` | ✅ **319/319**（新增 31：云端 Provider 8 / 路由 10 / 成本 4 / 限流 2 / 历史注入 2 / 流式 3 / 本地输出上限 2） |
| 后端集成 | `mvn -o -B -Pit test`（`wxxm_test`，V14） | ✅ **314 执行 / 8 skipped / 0 失败**（新增 22：对话 8 / 路由 9 / 采纳 3 / 统计 2）；含 P5 一轮 `AssistantIT` 10/10 回归 |
| 隔离实例迁移 | `DB_PORT=3307 … migrate.sh`（全新 schema V1~V14）+ 二跑 | ✅ `31 表 / 7 触发器 / 42 菜单 / 124 授权`，二跑 `up to date` |
| 前端类型 / 单测 / 构建 | `vue-tsc --noEmit` / `vitest run` / `vite build` | ✅ 0 错 / **42/42（8 个测试文件）** / 成功 |
| 最终产物 | `backend/target/wxxm-backend-0.1.0-SNAPSHOT.jar`（10:35）、`frontend/dist`（10:36） | ✅ 均晚于最后一份源码修改，来自最终代码；E2E 用的就是这两个产物 |
| 本地真实模型 | `tools/eval/assistant-live-test.sh`（`qwen3:4b-instruct`） | ✅ `ANSWERED` / 85.2 s / 618+414 tokens / 2 条真实引用 | 报告 §I.2.1 |
| 浏览器 E2E | `bash tools/e2e/run-e2e.sh`（V14 隔离库 + 隔离附件 + `fake` 助手） | 见下方「E2E 与本地真实调用」 |

### I.2 E2E 与本地真实调用

E2E 使用 V14 隔离库 `wxxm_e2e_2026110402` + 隔离附件目录，后端 `fake` 助手/扫描/向量，
前端 `vite preview` 代理到 `:8082`；每轮写 `run-meta.json` 记录前后计数（`ADR-0068`）。

| 轮次 | 结果 | 说明 |
|---|---|---|
| 第 1 次 | 78/80（2 unexpected） | ① `attachment-scan` 干净 PDF **命中历史暂存去重**不再落盘，用例却按"当天"目录找文件（跨天夹具缺陷）；② `a11y 运营总览` 90 s 超时 |
| 第 2 次 | 79/80（1 unexpected） | 修复 ① 后通过；`write-aftersales` 等「售后」tab 15 s 超时（偶发页面加载 flaky，上一轮通过） |
| 第 3 次 | ✅ **80/80**（0 failed / 0 flaky / 0 skipped） | 全绿；共享库 `wxxm_test` 只读核对仍 893 单 / 383 附件 |
| **第 4 次（最终产物）** | ✅ **80/80** | 用 **10:35 JAR + 10:36 dist** 复跑，确认 E2E 证据对应最终构建产物 |

前两次失败均为**既有用例**的跨天夹具与偶发加载问题，与本轮功能无关；修复只涉及
`frontend/e2e/attachment-scan.spec.ts`（样本内容注入 `uniqueSuffix()`，使"本次落盘键=内容哈希"真正可验证），
**未改任何生产代码、未调任何生产阈值**。为让隔离库能用受控账号迁移，另扩展了迁移脚本的
`wxxm_e2e_*` 白名单前缀（§H.2）。

### I.2.1 本地真实模型调用

用最终 JAR 执行 `bash tools/eval/assistant-live-test.sh`：隔离 schema
`wxxm_asst_live_20261105_104203`（克隆已 V14 的 `wxxm_test`），真实 `bge-m3` 索引 + 真实
`qwen3:4b-instruct` 生成，全程真 HTTP。

| 项 | 实测 |
|---|---|
| 回答类型 | `ANSWERED` |
| 耗时 | **85.2 s**（CPU 推理，与一轮 33~63 s 同量级；界面已披露 30~90 s） |
| 模型 / digest | `qwen3:4b-instruct` / `0edcdef34593…` |
| Token | 618 输入 / 414 输出 |
| 引用 | **2 条真实章节**（`K1` 显示异常、`K2` 拆装要点），有效 2 / 剔除 0 |
| 证据 | `docs/test/eval/assistant-live-20261105_104203.json`、`_logs/asst-live-20261105_104203.log` |

本轮新增的 `options.num_predict=1200` 已随该请求真实下推 Ollama，未改变生成结果口径。
**这条只证明本地 Ollama 链路，不证明任何云端能力。**

### I.3 未完成 / 明确边界（不伪装为完成）

| # | 事项 | 事实 |
|---|---|---|
| 1 | **真实云端 API 调用** | ❌ 本机 8 个常见凭据变量全部 absent，未调用任何真实云端服务；只完成 Provider 实现 + 本地 mock 协议测试 + fake/cloud 路由测试。拿到凭据后须补：真实模型标识、JSON Schema 支持、流式 usage、真实计费与限流行为 |
| 2 | 真实价格 / 预算标定 | 价格默认 `0`、`version=unset`；启用云端前必须由管理员配置价格表与日/月预算，否则 `BUDGET_ZERO` 会直接拒绝 |
| 3 | 对话保留策略 | 无删除/归档入口（审计证据不可随意删除）；TTL、归档与删除的审计影响另立任务 |
| 4 | 限流分布式 | 进程内滑动窗口，多实例按实例生效；未引入 Redis |
| 5 | 流式"真取消" | 前端 abort + 服务端停止写流与不落消息已实现；底层模型推理进程是否可中止取决于 Provider（Ollama 无 cancel API），未做推理级中断 |
| 6 | 成本性质 | `estimated_cost_micros` 是估算值，不是账单；单部署单币种 |
| 7 | 阶段审测 | 本轮是**建设轮**，未做完整独立审测；`R76` 拒答、`R69` 真实 ClamAV、`R75` 知识可见范围等历史欠账保持原状 |
| 8 | E2E 白名单扩展 | 属本轮为"隔离库也能用受控账号迁移"所做的治理改动；`ADR-0076` 补记、`docs/design/13` §6.1 追加落地记录（历史 8 项矩阵与 2026-10-29 实测数字保持原样不改写）、`db/README.md` 已同步 |
| 9 | 输入上限是字符口径 | `max-input-chars=12000` 按字符计（中文约 `chars/1.5` token），未引入精确 tokenizer；输出上限已下推本地 `num_predict` / 云端 `max_tokens`。若需严格 token 预算，后续须接入 tokenizer 并重标上下文预算 |
