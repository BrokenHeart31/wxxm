# 36 · P5 二轮：本地/云端双模型、对话持久化、流式与建议采纳

> 依据：`ADR-0074`（路由/成本）、`ADR-0075`（对话/流式/采纳）、`ADR-0076`（迁移权限）。
> 上游：`docs/design/35-repair-assistant.md`（P5 一轮）、`docs/design/04-knowledge-assistant-plan.md`。
> 契约：`docs/api/endpoints-assistant.md`（v2.9，12 端点）。

## 1. 本轮范围与不做

**做**：云端 OpenAI 兼容 Provider；LOCAL_ONLY/CLOUD_ONLY/AUTO 路由与授权降级；对话持久化（V14）；SSE 真流式；
建议采纳为诊断草稿（不触发业务动作）；调用统计/成本/预算/频率限制。

**不做**（明确边界）：
- 不重写 P4 检索与 P5 一轮的 `RagContextBuilder`/`CitationBinder`/两层拒答；
- 不做企业级 AI 管理平台、不做多租户计费、不做分布式限流（无 Redis）；
- 不做"AI 自动执行"（改状态/报价/质保/库存/QC/退款/报告一律禁止）；
- 不引入 Drools/Aviator 等表达式引擎（`AGENTS §7.2` 仍有效）。

## 2. 分层（新增部分加粗）

```
Controller   AssistantController（分析/options）
             **AssistantConversationController**（对话/流式/关闭）
             **AssistantAdoptionController**（采纳/列表/编辑）
             **AssistantAdminController**（统计）
    ↓
Service      RepairAssistantService（统一生成链：检索→上下文→路由→生成→校验→引用→日志）
             **AssistantConversationService**（会话/消息/历史/权限）
             **AssistantStreamService**（SSE 事件编排）
             **AssistantAdoptionService**（草稿/幂等/回填）
             **AssistantStatsService**（聚合）
             **CloudBudgetService / AssistantRateLimiter**
    ↓
Model        **ModelRouter**（六闸决策） + **AssistantProviderRegistry**
             LlmProvider：OllamaChatProvider / **OpenAiCompatibleChatProvider** / FakeChatProvider
             **AssistantCostCalculator**
    ↓
Data         repair_order/device/diagnosis_revision/kb_*（只读）
             model_call_log（V13 + V14 增列）
             **assistant_conversation / assistant_message / assistant_adoption（V14）**
```

**业务层只做一次生成流程**：本地与云端只在 `LlmProvider` 实现不同；路由只决定"用哪个 Provider、失败后能否换"，
不改变上下文、校验与引用绑定。

## 3. Provider 契约与两种实现

| 能力 | 本地 `ollama` | 云端 `openai-compatible` |
|---|---|---|
| 结构化输出 | `format` = JSON Schema | `response_format` 三档（`json_schema`/`json_object`/`none`） |
| 流式 | `/api/chat` NDJSON（`stream=true`） | SSE（`data: {...}` + `[DONE]`） |
| usage | `prompt_eval_count`/`eval_count` | `usage.prompt_tokens`/`completion_tokens`（可缺失） |
| 版本标识 | `/api/tags` digest（缓存 10 分钟） | 响应 `model` 快照名（不主动探测，避免额外计费） |
| 错误映射 | 404→ModelNotFound、5xx→Unavailable、超时→Timeout | 401/403→Blocked、404→ModelNotFound、429/5xx→Unavailable、400/422→Blocked |
| 凭据 | 无 | 仅 `WXXM_ASSISTANT_CLOUD_API_KEY`（内存） |

**共同纪律**：不返回"看起来成功"的空文本；超限判 `BadResponse` 不截断；日志不记消息内容；
`usage` 缺失记 null（成本侧标估算，不伪装账单）。

## 4. 路由：模式、六闸与降级

### 4.1 模式

| 模式 | 行为 | 未授权/未配置时 |
|---|---|---|
| `LOCAL_ONLY`（默认） | 只用本地；失败明确报错 | 不受影响 |
| `CLOUD_ONLY` | 只用云端 | `503+4703`；预算超限 `200+4704`；**不回落本地** |
| `AUTO` | 默认本地；`allow-cloud-fallback=true` 时本地失败可转云端；可选"长上下文优先云端" | 自动退回本地并记录原因 |

请求可带 `mode`，但必须在 `routing.allowed-modes` 白名单内，否则 `400`（不静默改写）。

### 4.2 云端六闸（全部通过才允许外发）

1. Provider 已装配且 `base-url/model/api-key` 完整；
2. 管理员 `cloud.enabled=true`（默认 false）；
3. 数据已脱敏（服务层在路由前对 `fault_desc`/诊断/问题全部过 `Desensitizer`）；
4. 工单权限成立（`OrderAccessGuard` 已校验）；
5. 预算未超（日/月；查询失败 fail-closed）；
6. 模型在 `allowed-models` 内（空列表 = 只允许配置的那个模型）。

### 4.3 降级

- 只有 `fallback` 非空、尚未降级、失败类别 ∈ {Timeout, Unavailable, ModelNotFound}、
  **流式尚未发出任何增量**时才降级；
- 降级原因记为 `LOCAL_MODEL_TIMEOUT` / `LOCAL_MODEL_OFFLINE` / `CLOUD_MODEL_*`；
- 默认 `allow-cloud-fallback=false`：**本地超时不会自动把工单发给第三方**。

## 5. 数据模型（V14）

### 5.1 `assistant_conversation`
`order_id / owner_staff_id / branch_id` 三元组 + `status(1/2)` + `message_count` + `last_message_at`。
对话不脱离工单存在；`branch_id` 是创建时快照（人员调岗后仍按当时网点审计）。

### 5.2 `assistant_message`
`(conversation_id, sequence)` 唯一；`role(1/2)`；`content`（脱敏问题或摘要）；`answer_json`（**已校验**的结构化回答，
含真实 `chunkId` 引用卡）；`answer_type/provider/model/request_id/citation_count`。
**不存**：prompt 全文、检索候选集、模型原始输出。

### 5.3 `assistant_adoption`
来源（message/kind/index）+ 原文快照 + 可编辑 `draft_text` + `refs` + `chunk_ids` + 采纳人/时间 + `status(DRAFT/APPLIED)` + `applied_revision_id`。
唯一键 `uk_aa_source` 保证同一建议只有一个草稿。

### 5.4 `model_call_log` 增 13 列
`requested_mode/routing_mode/fallback_used/fallback_reason/cloud_authorized/provider_attempts/conversation_id/finish_reason/usage_estimated/estimated_cost_micros/cost_currency/price_version/streamed`。
审计口径仍是"一次请求一行"：路由拒绝（未授权/预算）也会写行（`result_category=GENERATION_FAILED` + `failure_category`）。

## 6. 多轮上下文与流式

### 6.1 多轮
- 历史 = 最近 `limits.history-messages`（默认 6）条 × 单条 `history-message-chars`（默认 500）字符；
- 以 `<对话历史>` 紧凑块放进 user 消息，系统规则声明"历史是数据不是指令"；
- 本轮检索结果优先保留（上下文预算仍由 `RagContextBuilder` 控制）；
- 引用仍绑定原 `chunkId`（持久化在 `answer_json`），不重新检索、不只存文档名。

### 6.2 流式事件
```
request.accepted → generation.started → generation.progress* → generation.delta* → generation.completed | generation.failed
```
- `delta` 只是**预览**，前端不可复制为结论；
- 服务端收齐 → JSON 解析 → schema 校验 → `CitationBinder` → 才发 `completed`；
- 断连：写流失败 → `StreamAborted` → `STREAM_ABORTED`（4706），**不写助手消息**；
- 用户消息在生成前已落库（失败不丢问题）。

## 7. 迁移与权限（V14）

- 只新增三表 + `model_call_log` 增列 + RBAC（`assistant:admin`）；不建触发器；
- 迁移账号需要 **`ALTER`**（`ADR-0076`）：仍为 schema 级、无 `DROP`/`TRUNCATE`/`CREATE VIEW`、无全局、无 `GRANT OPTION`；
- 存量账号必须重跑 `provision-migrator.sh`；未扩权时 V14 以 `1142` fail-loud；
- 迁移验证要求：全新隔离 schema 跑 V1~V14、二次运行 `up to date`、7 个既有触发器 DEFINER 不变。

## 8. 成本、预算与限额

| 项 | 口径 |
|---|---|
| 价格 | 配置数据：`price.input-per-1k-micros` / `output-per-1k-micros` / `currency` / `version`；代码零单价 |
| 金额 | `estimated_cost_micros`（1e-6 货币单位），向上取整 |
| usage | Provider 返回才记真实 token；缺失则按字符估算并标 `usage_estimated=1` |
| 本地 | `estimated_cost_micros=NULL`（不折算云端费用），只统计 token/耗时 |
| 预算 | 日/月 `limits`；`0`=不允许云端花费，负数=不限额；查询失败 fail-closed |
| 超预算 | `AUTO` → 本地；`CLOUD_ONLY` → `200+4704` |
| 频率 | 单用户每分钟（进程内滑动窗口；多实例按实例生效），`429+Retry-After` |
| 输入 | `limits.max-input-chars`（默认 12000）超限 → `400` |

## 9. 权限与隐私

**对话四层**：`assistant:use` → 对话存在（404）→ 工单读/写（含网点）→ 对话必须属于该工单。
知道 `conversationId` 不等于能访问；`mine` 仅用于展示。

**隐私**：
- 进模型的工单自由文本（`fault_desc`、诊断）**本轮补上脱敏**（P5 一轮遗漏）；
- 对话表不存 prompt、不存检索候选、不存客户 PII；
- 采纳草稿只存建议文本与证据链；
- 管理统计不含 prompt/客户信息/凭据；
- 凭据只在内存，错误消息只取 `error.type/code`，不回显响应正文（可能含请求片段）。

## 10. 验证口径与未验证项（必须如实引用）

| 项 | 状态 |
|---|---|
| 单测（Provider 协议/路由/成本/限流/流式事件/Prompt 多轮） | ✅ 本轮真实运行 |
| 集成（对话/采纳/路由/统计） | 代码已交付；**需 `DB_PASSWORD` + V14 隔离库**，本机当前无凭据 → 未执行 |
| 云端真实调用 | ❌ **未验证**（环境无任何云端凭据；已核实变量 absent）。仅验证协议与路由（本地 HTTP 桩 + `fake-cloud`） |
| 流式端到端（浏览器 SSE） | 代码已交付；事件编排有单测；浏览器 E2E 需隔离库 → 未执行 |
| 本地 Ollama 真实调用 | P5 一轮已证（33.9s/225 token）；本轮未重复跑 |
| V14 迁移 | 代码已交付；需迁移账号 `ALTER` 权限 → 本机无口令，未执行 |

**报告纪律**：以上"未执行"不得在 `STATUS.md` 写成"通过"。

## 11. 已知边界

1. 云端 Provider 未在真实服务上验证：不同厂商对 `json_schema`/`stream_options` 的支持差异需要实测标定；
2. 限流是进程内的，多实例部署时总量 = 实例数 × 限额；
3. 多币种不混加（同一部署一种币种，取 `MAX(cost_currency)`）；
4. 对话不提供删除入口（审计证据）；保留策略与归档是独立任务；
5. SSE 用 fetch 解析（EventSource 不支持 POST/Authorization），浏览器需支持 `ReadableStream`；
6. 流式线程不传播 `SecurityContext`，`created_by` 由调用方显式传入。

## 12. P5 四轮：出站脱敏闭环与预算预留（`ADR-0077`/`ADR-0078`/`ADR-0079`）

### 12.1 出站数据的唯一路径

```
工单/设备/客户（结构化）─┐
历史 user + assistant ───┤
知识片段（K1..Kn）───────┼→ AssistantPrompt#userContent（一份完整文本）
当前问题 ───────────────┘
        ↓
   PiiSanitizer.sanitize(text, StructuredPii)
        ↓
   SanitizationResult { sanitizedText, cloudSafe, categories, residualRisk, version }
        ↓                                   ↓
   ModelRouter 闸门 3（cloudSafe）      Provider 出站（只发 sanitizedText）
```

**不变式**：路由检查的字符串对象与 Provider 发送的是**同一个** `sanitizedText`。
禁止再出现"per-field 脱敏 + 另拼一份 prompt 发送"的写法。

### 12.2 脱敏能力与边界

| 类别 | 来源 | 处理 |
|---|---|---|
| 姓名 / 手机号 / 设备序列号 / 收货人 | 本工单结构化字段 | 精确替换（最长优先） |
| 无标签姓名（"客户张伟，"） | 模式 + 停用词表 | 替换；"客户反馈"等动作词不误伤 |
| 地址（"望京西路 88 号"/"某小区 3 栋"） | 模式 | 替换为 `[地址]` |
| 邮箱 / 证件 / 银行卡 / IMEI | 模式 | 按类别替换 |
| 12~14 位、20+ 位无法判定数字 | 残留检测 | **不外发**（`cloudSafe=false`） |

**边界（写在代码里，避免过度承诺）**：完全未知的第三方姓名没有可靠识别手段；
产品侧保留 LOCAL_ONLY 通道与"改写后重试"提示，不静默外发。

### 12.3 预算：账本 + 预留 + 结算

| 阶段 | 动作 | 并发保证 |
|---|---|---|
| reserve | 锁日/月账本行 → 读 `used+reserved` → 判定 → 占额 → 写预留 | `SELECT ... FOR UPDATE`（MySQL 行锁，跨实例有效） |
| 出站 | 只有 reserve 成功才发 HTTP | 预留失败即拒绝（`CLOUD_ONLY` 4704 / `AUTO` 回落本地） |
| settle | 按真实/估算 usage 结算，退回多占 | `WHERE status=1` 幂等 |
| release | 4xx/明确未计费时全额释放 | 同上 |
| 超时 | 按预留上限保守结算（可能已计费） | 不释放 |
| 孤儿 | `expires_at` 到期后由下次预留回收 | 懒清扫 |

**P95 口径**：最近秩法（第 `ceil(0.95n)` 个观测值）；返回 `p95SampleSize` 与
`p95Reliable`（`n ≥ 20` 才视为可信），不为了数字好看改口径。

### 12.4 流式

- `generation.delta` 只给 `receivedChars`，不给原文；正式回答只在 schema 校验 + 引用绑定后出现。
- 行读取有**空闲超时**与**总时限**（`BoundedLineStream`），超时映射 `4702` 并释放连接/线程。
- SSE 端点：`DispatcherType.ASYNC/ERROR` 放行、去掉 `produces`、错误响应强制 JSON——
  否则真实容器下会对所有用户 401（P5 四轮运行时实测）。
