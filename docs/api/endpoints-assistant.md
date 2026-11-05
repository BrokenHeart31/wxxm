# 智能助手端点册（`T-P504` / `T-P502`，契约 `v2.9` / `ADR-0073`、`ADR-0074`、`ADR-0075`）

> 每个端点 14 项，与 `docs/api/api-spec.md §8 ⑬` 同一结构。前缀统一 `/api`。
> 权限双层：方法级权限码 **且** 服务层工单权限（`OrderAccessGuard`，含网点数据范围）；对话还要求"对话属于该工单"。
> 业务边界：模型只产出**参考建议**；采纳只生成**草稿**；不判在保、不报价、不改状态、不扣库存、不做质检、不批退款、不签发报告。

---

## 1. `POST /api/assistant/orders/{orderId}/analyze` 生成结构化维修分析（一次性）

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/assistant/orders/{orderId}/analyze`（JSON） |
| ② | 职责 | 读工单上下文 → 检索知识库 → 组装带标签上下文 → 路由选择 Provider → 结构化生成 → 引用绑定 → 返回分析 + 真实引用卡；**不进入对话、不可采纳** |
| ③ | 认证与权限 | `assistant:use` **且** 工单可读（ADMIN/MGR/CS/TECH/QC 有该码；WH/FIN 无 → 真实 403） |
| ④ | 请求字段 | 路径 `orderId`；`question?`（≤500 字；空则按工单故障背景）、`docTypes?[]`（1~6）、`topK?`（默认 6，上限 10）、`mode?`（`LOCAL_ONLY`/`CLOUD_ONLY`/`AUTO`，必须在部署 `allowed-modes` 内） |
| ⑤ | 服务端业务校验 | `docTypes∈1..6`；`question ≤500`；`mode` 非法或未开放 → `400`；工单不存在 → `404`；工单自由文本与问题先过 `Desensitizer`；上下文 > `limits.max-input-chars` → `400` |
| ⑥ | 状态与动作前置 | 工单可读；知识文档 `status=2 AND enabled=1`（检索层保证）；**无工单状态限制** |
| ⑦ | 涉及表与预期变更 | 只读 `repair_order`/`device`/`diagnosis_revision`/`kb_*`；**唯一写入**：`model_call_log` 一行（含拒答行与路由拒绝行） |
| ⑧ | 事务边界 | 无业务事务；`model_call_log` 独立插入（失败不阻断回答） |
| ⑨ | 幂等 / 并发 | **非幂等**（同一问题两次生成的引用与措辞可能不同）；不使用幂等键；不缓存 |
| ⑩ | 返回结构 | `{orderId,question,answerType,answerTypeLabel,summary,possibleCauses[],inspectionSteps[],repairSuggestions[],warnings[],missingInformation[],notes,confidence,needsTechnicianReview,disclaimer,genericOnly,context{...},citations[],generation{...},failureCategory,errorBrief}`；`generation` 见 §1.3 |
| ⑪ | HTTP + 业务码 | `200/0`（五种业务结果）；`400`（参数/模式未开放/上下文超限）；`403`；`404`；**`503+4701`**（生成不可用）；**`503+4702`+`Retry-After: 1`**（超时）；**`503+4703`**（云端未授权/不可用）；**`200+4704`**（预算超限且 CLOUD_ONLY）；`429+4705`（频率超限）；`503+4603`（embedding 不可用） |
| ⑫ | 审计与日志 | `model_call_log`：requestId/orderId/userId/provider/model/digest/候选数/上下文/引用数/剔除数/耗时/token/结果类别/失败类别 + V14 路由与成本列；**不记 prompt、PII、知识原文、凭据** |
| ⑬ | 自动化测试 | `AssistantIT`（P5 一轮 10 条）；`AssistantRoutingIT`（LOCAL_ONLY/CLOUD_ONLY/AUTO/降级/预算/双离线）；E2E `assistant.spec.ts`；真实模型 `AssistantLiveIT`（`WXXM_ASSISTANT_LIVE=true`） |
| ⑭ | 字段映射 | `answerType` 后端确定性判定；`needsTechnicianReview` 恒 true；`unverified=true` = 无有效来源；`generation.requestedMode/routingMode/fallbackUsed/fallbackReason/cloudAuthorized/providerAttempts/estimatedCostMicros/usageEstimated/streamed` 与 `model_call_log` 一一对应 |

### 1.1 `answerType` 闭集与判定

| 取值 | 触发条件 | 界面语义 |
|---|---|---|
| `NO_RELEVANT_KNOWLEDGE` | 检索 `matched=false` 或无命中 → **不调用模型** | 知识库无相关资料；给人工检查建议 |
| `INSUFFICIENT_EVIDENCE` | 模型 `evidenceSufficiency=insufficient`，或三个内容节全空 | 现有资料不足以判断；列缺失信息 |
| `ANSWERED` | 有效引用覆盖 ≥2 个内容节 | 完整分析 |
| `PARTIALLY_ANSWERED` | 有内容但有效引用覆盖 ≤1 个节（含引用全被剔除） | 部分回答；未验证条目有标记 |
| `GENERATION_FAILED` | 坏 JSON / 缺字段 / 响应超限 / 空输出 / 流中断 | 生成失败；可重试，不伪装成功 |

### 1.2 引用真实性

```
模型 refs 标签（K1..Kn） → 本次上下文标签集（= 本次检索候选） → 真实 chunkId → 引用卡
                              ↑ 不在集合内 → 剔除并计数（rejectedCitationCount）
```

### 1.3 `generation` 字段（与 `model_call_log` 同口径）

`{requestId, provider, model, modelRevision, modelCalled, elapsedMs, promptTokens, completionTokens,
contextChunks, contextChars, candidates, citationCount, rejectedCitationCount, answerType, failureCategory,
requestedMode, routingMode, fallbackUsed, fallbackReason, cloudAuthorized, providerAttempts, finishReason,
estimatedCostMicros, costCurrency, priceVersion, usageEstimated, streamed}`

- `estimatedCostMicros` 为**估算成本**（价格为配置数据）；`usageEstimated=true` 表示 Provider 未返回 usage，token 也是估算；
- 本地模型 `estimatedCostMicros=null`（不折算云端费用），只统计 token/耗时。

---

## 2. `GET /api/assistant/options` 读取部署开放的路由模式

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/assistant/options` |
| ② | 职责 | 回显 `allowedModes` / `defaultMode` / `cloudFallbackEnabled`，供前端渲染模式选择器 |
| ③ | 认证与权限 | `assistant:use` |
| ④ | 请求字段 | 无 |
| ⑤ | 服务端业务校验 | 无 |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与预期变更 | 无（只读配置） |
| ⑧ | 事务边界 | 无 |
| ⑨ | 幂等 / 并发 | 天然幂等（只读） |
| ⑩ | 返回结构 | `{allowedModes[],defaultMode,cloudFallbackEnabled}`；**不含凭据、base-url、key** |
| ⑪ | HTTP + 业务码 | `200/0`；`403` |
| ⑫ | 审计与日志 | 无（只读且无敏感信息） |
| ⑬ | 自动化测试 | `AssistantRoutingIT#localOnlyUsesLocalProvider` 间接覆盖 |
| ⑭ | 字段映射 | 与 `ModelRouter.allowedModes()/defaultMode()` 同源 |

---

## 3. `POST /api/assistant/orders/{orderId}/conversations` 新建对话

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/assistant/orders/{orderId}/conversations`（JSON，可空体） |
| ② | 职责 | 在工单下创建可持久化对话（owner/branch 快照） |
| ③ | 认证与权限 | `assistant:use` **且** 工单可写（客户/WH/FIN → 403） |
| ④ | 请求字段 | `title?`（≤120 字；空则按工单号生成） |
| ⑤ | 服务端业务校验 | 工单存在（404）；标题超长（400） |
| ⑥ | 状态与动作前置 | 工单可写；无工单状态限制 |
| ⑦ | 涉及表与预期变更 | `assistant_conversation` +1（`message_count=0`） |
| ⑧ | 事务边界 | 单条 INSERT |
| ⑨ | 幂等 / 并发 | 非幂等（每次点击创建新对话）；不做幂等键 |
| ⑩ | 返回结构 | `AssistantConversationVO{id,orderId,ownerStaffId,ownerName,branchId,title,status,statusLabel,messageCount,lastMessageAt,createdAt,mine}` |
| ⑪ | HTTP + 业务码 | `200/0`；`400`；`403`；`404` |
| ⑫ | 审计与日志 | `created_by/at`；应用日志记 conversationId/orderId/owner |
| ⑬ | 自动化测试 | `AssistantConversationIT#shouldCreateListAndReadConversation` |
| ⑭ | 字段映射 | `status=OPEN/CLOSED`；`mine` 仅表示"当前用户创建"，**不是**访问控制 |

---

## 4. `GET /api/assistant/orders/{orderId}/conversations` 对话列表

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/assistant/orders/{orderId}/conversations?current&size` |
| ② | 职责 | 工单下对话列表（最新在前） |
| ③ | 认证与权限 | `assistant:use` **且** 工单可读 |
| ④ | 请求字段 | `current`（≥1）/`size`（1~100） |
| ⑤ | 服务端业务校验 | 分页参数由 `PageQuery` 统一校验（400）；工单不存在 404 |
| ⑥ | 状态与动作前置 | 工单可读 |
| ⑦ | 涉及表与预期变更 | 只读 `assistant_conversation` + `sys_user`（ownerName） |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 | 天然幂等 |
| ⑩ | 返回结构 | `PageResult<AssistantConversationVO>`（`{records,total,current,size,pages}`） |
| ⑪ | HTTP + 业务码 | `200/0`；`400`；`403`；`404` |
| ⑫ | 审计与日志 | 无 |
| ⑬ | 自动化测试 | `AssistantConversationIT#shouldNotLeakConversationsAcrossOrders` / `#shouldRejectCrossBranch` |
| ⑭ | 字段映射 | 排序 `COALESCE(last_message_at, created_at) DESC, id DESC` |

---

## 5. `GET /api/assistant/conversations/{conversationId}` 对话详情（消息分页）

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/assistant/conversations/{conversationId}?current&size` |
| ② | 职责 | 返回对话 + 一页消息（`current=1` 为**最新**一页，按 sequence 升序返回） |
| ③ | 认证与权限 | `assistant:use` **且** 能读该对话所属工单（跨网点/无权限 → 403/404） |
| ④ | 请求字段 | 路径 `conversationId`；`current`/`size` |
| ⑤ | 服务端业务校验 | 对话不存在 404；分页 400 |
| ⑥ | 状态与动作前置 | 已关闭对话**可读** |
| ⑦ | 涉及表与预期变更 | 只读 `assistant_conversation`/`assistant_message` |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 | 天然幂等 |
| ⑩ | 返回结构 | `{conversation,messages[],total,current,size}`；`messages[]={id,conversationId,sequence,role,content,answerType,provider,model,requestId,citationCount,createdAt,analysis?}`；`analysis` 为持久化的结构化回答（含真实 chunkId 引用卡） |
| ⑪ | HTTP + 业务码 | `200/0`；`400`；`403`；`404` |
| ⑫ | 审计与日志 | 无（读） |
| ⑬ | 自动化测试 | `AssistantConversationIT#shouldPersistMessagesWithRealCitations` / `#shouldPageLatestMessagesAscending` |
| ⑭ | 字段映射 | `role=USER/ASSISTANT`；`answerJson` 损坏时 `analysis=null`，保留 `content` 并打 WARN（不伪造结构化回答） |

---

## 6. `POST /api/assistant/conversations/{conversationId}/messages` 继续追问（同步）

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/assistant/conversations/{conversationId}/messages`（JSON） |
| ② | 职责 | 落用户消息 → 组装多轮历史 → 走统一生成链（路由/检索/校验/引用） → 落助手消息 |
| ③ | 认证与权限 | `assistant:use` **且** 工单可写；对话必须属于该工单 |
| ④ | 请求字段 | `question?`（≤500；空=按工单背景）、`docTypes?[]`、`topK?`、`mode?` |
| ⑤ | 服务端业务校验 | 对话存在/未关闭；参数同 §1 |
| ⑥ | 状态与动作前置 | 会话 `status=OPEN`；关闭后 → `200+4103` |
| ⑦ | 涉及表与预期变更 | `assistant_message` +2（用户+助手；生成失败只 +1）；`assistant_conversation.message_count/last_message_at`；`model_call_log` +1 |
| ⑧ | 事务边界 | 用户消息先落库（独立）；生成失败不回滚用户问题；助手消息仅在可持久化时插入 |
| ⑨ | 幂等 / 并发 | 非幂等；`uk_am_conv_seq` 冲突重试 1 次，仍冲突 → 409+4202 |
| ⑩ | 返回结构 | `{conversation,userMessage,assistantMessage,analysis}`；失败时 `assistantMessage=null` |
| ⑪ | HTTP + 业务码 | `200/0`；`200+4103`（已关闭/无来源）；`400`；`403`；`404`；`503+4701/4702/4703`；`429+4705` |
| ⑫ | 审计与日志 | 消息 `created_by`；`model_call_log.conversation_id` |
| ⑬ | 自动化测试 | `AssistantConversationIT#shouldCarryHistoryIntoPrompt` / `#shouldRejectAskOnClosedConversation` |
| ⑭ | 字段映射 | 历史块 = 最近 `limits.history-messages` 条 × `history-message-chars` 字符，装入 `<对话历史>` |

---

## 7. `POST /api/assistant/conversations/{conversationId}/messages/stream` 流式追问（SSE）

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST .../messages/stream`，`Accept: text/event-stream`，响应 `text/event-stream` |
| ② | 职责 | 增量返回生成预览；服务端仍完整校验后发 `generation.completed` |
| ③ | 认证与权限 | 同 §6（权限在建立 SSE 前**同步**校验，失败返回真实 4xx） |
| ④ | 请求字段 | 同 §6（JSON body） |
| ⑤ | 服务端业务校验 | 同 §6；`mode` 非法在建立 SSE 前 400 |
| ⑥ | 状态与动作前置 | 会话 OPEN；SSE 超时 300s |
| ⑦ | 涉及表与预期变更 | 同 §6（助手消息只在 completed 前落库；断连不落） |
| ⑧ | 事务边界 | 用户消息先落库；助手消息在 worker 线程独立插入；**无跨线程事务** |
| ⑨ | 幂等 / 并发 | 非幂等；同一会话并发由前端禁用 + 频率限制约束；序号唯一键兜底 |
| ⑩ | 返回结构 | 事件 `request.accepted{streamId,conversationId,userMessageId}` / `generation.started{streamId,orderId,mode}` / `generation.progress{stage,message?}` / `generation.delta{receivedChars,preview:true}`（**只给进度，不给原文**：ADR-0079） / `generation.completed{conversation,userMessage,assistantMessage,analysis}` / `generation.failed{answerType,failureCategory,errorBrief,message}` |
| ⑪ | HTTP + 业务码 | 建立连接前：`400/403/404`；流内失败：`generation.failed`（不改变 HTTP 头） |
| ⑫ | 审计与日志 | `model_call_log.streamed=1`；`failure_category=STREAM_ABORTED`（4706） |
| ⑬ | 自动化测试 | `AssistantStreamServiceTest`（事件顺序/失败不落消息/不可持久化不落消息）；Provider 流式：`OpenAiCompatibleChatProviderTest#shouldStreamDeltas`、`FakeChatProvider` 流式与 `stream-abort` |
| ⑭ | 字段映射 | **delta 只是预览**；`analysis` 只在 completed 中出现，引用卡由 `CitationBinder` 生成 |

---

## 8. `POST /api/assistant/conversations/{conversationId}/close` 关闭对话

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST .../close` |
| ② | 职责 | 会话置 `CLOSED`（只读） |
| ③ | 认证与权限 | `assistant:use` **且** 工单可写 |
| ④ | 请求字段 | 无 |
| ⑤ | 服务端业务校验 | 对话存在 404 |
| ⑥ | 状态与动作前置 | 无（幂等：已关闭返回当前状态） |
| ⑦ | 涉及表与预期变更 | `assistant_conversation.status=2`（条件 UPDATE，0 行不报错） |
| ⑧ | 事务边界 | 单条 UPDATE |
| ⑨ | 幂等 / 并发 | 幂等 |
| ⑩ | 返回结构 | `AssistantConversationVO` |
| ⑪ | HTTP + 业务码 | `200/0`；`403`；`404` |
| ⑫ | 审计与日志 | `updated_by` |
| ⑬ | 自动化测试 | `AssistantConversationIT#shouldRejectAskOnClosedConversation` |
| ⑭ | 字段映射 | `status=CLOSED` / `statusLabel=已关闭` |

---

## 9. `POST /api/assistant/messages/{messageId}/adoptions` 采纳为诊断草稿

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/assistant/messages/{messageId}/adoptions`（JSON） |
| ② | 职责 | 把某条**已校验且有来源**的建议复制为可编辑草稿并留痕 |
| ③ | 认证与权限 | `assistant:use` **且** 工单可写；消息必须属于该工单 |
| ④ | 请求字段 | `kind`（`INSPECTION_STEP`/`REPAIR_SUGGESTION`）、`index`（≥0） |
| ⑤ | 服务端业务校验 | 消息存在 404；非助手消息/index 越界 400；`unverified` 或无有效 chunk → `200+4103` |
| ⑥ | 状态与动作前置 | 消息所属对话存在；工单可写 |
| ⑦ | 涉及表与预期变更 | `assistant_adoption` +1（`status=DRAFT`）；**不改工单/报价/库存/质保/QC** |
| ⑧ | 事务边界 | 单条 INSERT（唯一键兜底并发） |
| ⑨ | 幂等 / 并发 | **幂等**：`uk_aa_source(message_id,kind,index)`；重复请求返回既有草稿 |
| ⑩ | 返回结构 | `AssistantAdoptionVO{id,orderId,conversationId,messageId,kind,index,suggestionText,draftText,refs[],chunkIds[],provider,model,requestId,status,statusLabel,adoptedBy,adoptedAt,appliedRevisionId,appliedAt}` |
| ⑪ | HTTP + 业务码 | `200/0`；`200+4103`（无来源/已使用）；`400`；`403`；`404` |
| ⑫ | 审计与日志 | `adopted_by/at`、`created_by`；日志记 adoptionId/orderId/messageId/kind/index |
| ⑬ | 自动化测试 | `AssistantAdoptionIT#shouldAdoptIdempotentlyWithEvidence` / `#shouldRejectInvalidOrUnauthorizedAdoption` |
| ⑭ | 字段映射 | `chunkIds` 来自该回答的引用卡（真实 chunkId），不是重新检索；`refs` 仅展示 |

---

## 10. `GET /api/assistant/orders/{orderId}/adoptions` 采纳草稿列表

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/assistant/orders/{orderId}/adoptions?current&size` |
| ② | 职责 | 工单下草稿（按 id 倒序），供界面显示"已采纳/已用于诊断" |
| ③ | 认证与权限 | `assistant:use` **且** 工单可读 |
| ④ | 请求字段 | `current`/`size` |
| ⑤ | 服务端业务校验 | 分页 400；工单 404 |
| ⑥ | 状态与动作前置 | 工单可读 |
| ⑦ | 涉及表与预期变更 | 只读 `assistant_adoption` |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 | 天然幂等 |
| ⑩ | 返回结构 | `PageResult<AssistantAdoptionVO>` |
| ⑪ | HTTP + 业务码 | `200/0`；`400`；`403`；`404` |
| ⑫ | 审计与日志 | 无 |
| ⑬ | 自动化测试 | `AssistantAdoptionIT` 间接覆盖 |
| ⑭ | 字段映射 | `status=DRAFT/APPLIED` |

---

## 11. `PATCH /api/assistant/adoptions/{adoptionId}` 编辑草稿

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `PATCH /api/assistant/adoptions/{adoptionId}`（JSON） |
| ② | 职责 | 修改草稿文本（技师确认前可改） |
| ③ | 认证与权限 | `assistant:use` **且** 工单可写；编辑者 = 采纳人本人或 ADMIN/MGR |
| ④ | 请求字段 | `draftText`（1~1000 字） |
| ⑤ | 服务端业务校验 | 空/超长 400；非编辑者 403；非草稿态 → `200+4103` |
| ⑥ | 状态与动作前置 | `status=DRAFT` |
| ⑦ | 涉及表与预期变更 | `assistant_adoption.draft_text/updated_by`（条件 UPDATE） |
| ⑧ | 事务边界 | 单条 UPDATE |
| ⑨ | 幂等 / 并发 | 幂等（同文本重复写结果一致）；0 行 → 4103 |
| ⑩ | 返回结构 | `AssistantAdoptionVO` |
| ⑪ | HTTP + 业务码 | `200/0`；`200+4103`；`400`；`403`；`404` |
| ⑫ | 审计与日志 | `updated_by` |
| ⑬ | 自动化测试 | `AssistantAdoptionIT#shouldApplyDraftToDiagnosisOnce`（编辑段） |
| ⑭ | 字段映射 | 已 APPLIED 的草稿不可改（避免"证据漂移"） |

---

## 12. `GET /api/assistant/admin/stats` 调用统计（仅 ADMIN）

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/assistant/admin/stats?from&to` |
| ② | 职责 | 聚合 `model_call_log`：调用量/成功率/平均与 P95/token/估算成本/降级/按日/按模型 |
| ③ | 认证与权限 | `assistant:admin`（仅 ADMIN；MGR/TECH 等 → 403） |
| ④ | 请求字段 | `from?`/`to?`（ISO 日期；默认最近 7 天；区间 ≤90 天） |
| ⑤ | 服务端业务校验 | `from>to` 或区间 >90 天 → 400 |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与预期变更 | 只读 `model_call_log`（聚合） |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 | 天然幂等 |
| ⑩ | 返回结构 | `{from,to,totalCalls,modelCalls,cloudCalls,successCalls,successRate,avgElapsedMs,p95ElapsedMs,p95SampleSize,p95Reliable,promptTokens,completionTokens,estimatedCostMicros,currency,localFailures,fallbackCalls,streamedCalls,byDay[],byModel[],budget{dailyUsed,dailyLimit,dailyReserved,monthlyUsed,monthlyLimit,monthlyReserved,reason,allowed,description},config{...}}` |
| ⑪ | HTTP + 业务码 | `200/0`；`400`；`403` |
| ⑫ | 审计与日志 | 无（只读聚合）；**不含 prompt/客户信息/凭据** |
| ⑬ | 自动化测试 | `AssistantStatsIT#shouldAggregateStatsForAdmin` / `#shouldValidateRange` |
| ⑭ | 字段映射 | 云端调用判定 = `estimated_cost_micros IS NOT NULL`（本地写 NULL）；`success` = `failure_category IS NULL AND result_category <> 'GENERATION_FAILED'`；P95 用窗口函数 |

---

## 13. 采纳与正式诊断的边界（`ADR-0075 §4`）

```
AI 生成建议 → 技师查看来源/风险 → 点击采纳 → 生成 assistant_adoption(DRAFT)
   → 技师编辑 draftText → 在既有诊断表单中使用 → POST /orders/{id}/diagnoses(adoptionId?)
   → 诊断成功 → 同事务回填 status=APPLIED + applied_revision_id
```

- **采纳不产生任何业务动作**：不改工单状态、质保结论、报价、库存、QC、退款、报告；
- 正式诊断入口**只有一个**（既有 `POST /orders/{id}/diagnoses`），不另造第二套；
- `adoptionId` 是**可选追溯字段**：传了才校验（属于该工单、草稿态），校验失败 → `200+4103` 且整体回滚。
