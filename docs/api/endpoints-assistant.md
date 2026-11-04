# 智能助手端点册（`T-P504` 生成侧，契约 `v2.8` / `ADR-0073`）

> 每个端点 14 项，与 `docs/api/api-spec.md §8 ⑬` 同一结构。前缀统一 `/api`。
> 权限：`assistant:use` **且** 能读该工单（服务层 `OrderAccessGuard#requireRead`）。
> 业务边界：模型只产出**参考建议**，不判在保、不报价、不改状态、不扣库存、不做质检、不批退款。

---

## 1. `POST /api/assistant/orders/{orderId}/analyze` 生成结构化维修分析

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/assistant/orders/{orderId}/analyze`（JSON） |
| ② | 职责 | 读工单上下文 → 检索知识库 → 组装带标签上下文 → 本地模型结构化生成 → 引用绑定 → 返回分析 + 真实引用卡 |
| ③ | 认证与权限 | `assistant:use` **且** 工单可读（ADMIN/MGR/CS/TECH/QC 有该码；WH/FIN 无 → 真实 403） |
| ④ | 请求字段 | 路径 `orderId`；`question?`（≤500 字；空则按工单故障背景自动生成）、`docTypes?[]`（1~6）、`topK?`（默认 6，上限 10） |
| ⑤ | 服务端业务校验 | `docTypes∈1..6`；`question ≤500`；工单不存在 → `404`；问题与工单自由文本先过 `Desensitizer` |
| ⑥ | 状态与动作前置 | 工单可读；知识文档 `status=2 AND enabled=1`（检索层保证）；**无工单状态限制**（分析是只读辅助） |
| ⑦ | 涉及表与预期变更 | 只读 `repair_order`/`device`/`diagnosis_revision`/`kb_*`；**唯一写入**：`model_call_log` 一行（含未调模型的拒答行） |
| ⑧ | 事务边界 | 无业务事务；检索与生成都在只读路径上；`model_call_log` 独立插入（失败不阻断回答） |
| ⑨ | 幂等 / 并发 | **非幂等**（同一问题两次生成的引用与措辞可能不同）；不使用幂等键；不缓存 |
| ⑩ | 返回结构 | `{orderId,question,answerType,answerTypeLabel,summary,possibleCauses[],inspectionSteps[],repairSuggestions[],warnings[],missingInformation[],notes,confidence,needsTechnicianReview,disclaimer,genericOnly,context{...},citations[],generation{...},failureCategory,errorBrief}`；`items[]={text,refs[],unverified}`；`citations[]={label,chunkId,documentId,title,docVersion,docTypeLabel,sectionPath,pageNo,content,similarity,scopeMatch,source}`；`generation={requestId,provider,model,modelRevision,modelCalled,elapsedMs,promptTokens,completionTokens,contextChunks,contextChars,candidates,citationCount,rejectedCitationCount,answerType,failureCategory}` |
| ⑪ | HTTP + 业务码 | `200/0`（含 `ANSWERED`/`PARTIALLY_ANSWERED`/`INSUFFICIENT_EVIDENCE`/`NO_RELEVANT_KNOWLEDGE`/`GENERATION_FAILED` 五种业务结果）；`400`（docTypes/问题超长）；`403`；`404`；**`503+4701`**（生成模型不可用）；**`503+4702`+`Retry-After: 1`**（生成超时）；`503+4603`（embedding 不可用，检索未执行） |
| ⑫ | 审计与日志 | `model_call_log`：requestId/orderId/userId/provider/model/digest/候选数/上下文块数与字符/引用数/剔除数/耗时/token/结果类别/失败类别；**不记 prompt、不记客户姓名/手机号/地址/序列号、不记知识原文** |
| ⑬ | 自动化测试 | `AssistantIT#shouldAnalyzeWithRealCitations` / `shouldRefuseWithoutRelevantKnowledge` / `shouldRejectRoleWithoutAssistantPermission` / `shouldReportGenerationFailedForBadJson` / `shouldReturn503WhenModelUnavailable` / `shouldReturn503WithRetryAfterWhenModelTimeout` / `shouldIsolatePromptInjectionFromDocument`；E2E `assistant.spec.ts`；真实模型 `AssistantLiveIT`（`WXXM_ASSISTANT_LIVE=true`） |
| ⑭ | 字段映射 | `answerType` 由后端确定性判定（证据充分性 + 有效引用覆盖节数，**不信模型自评**）；`needsTechnicianReview` **后端常量 true**；`unverified=true` = 该条无有效来源支撑；`citations[]` 全部由检索命中构造，模型只能给 `refs` 标签 |

### 1.1 `answerType` 闭集与判定（后端规则）

| 取值 | 触发条件 | 界面语义 |
|---|---|---|
| `NO_RELEVANT_KNOWLEDGE` | 检索 `matched=false` 或无命中 → **不调用模型** | 知识库无相关资料；给人工检查建议 |
| `INSUFFICIENT_EVIDENCE` | 模型 `evidenceSufficiency=insufficient`，或三个内容节全空 | 现有资料不足以判断；列缺失信息 |
| `ANSWERED` | 有效引用（通过候选集校验）覆盖 ≥2 个内容节 | 完整分析 |
| `PARTIALLY_ANSWERED` | 有内容但有效引用覆盖 ≤1 个节（含引用全被剔除） | 部分回答；未验证条目有标记 |
| `GENERATION_FAILED` | 坏 JSON / 缺必填字段 / 响应超限 / 空输出 | 生成失败；可重试，不伪装成功 |

### 1.2 引用真实性（`ADR-0073 §3`）

```
模型 refs 标签（K1..Kn） → 本次上下文标签集（= 本次检索候选） → 真实 chunkId → 引用卡
                              ↑ 不在集合内 → 剔除并计数（rejectedCitationCount）
```

- 引用卡字段（标题/版本/章节/页码/原文/相关度）**只来自检索命中**；模型无权提供文档名与链接。
- 停用/停用后重建中的文档不在候选集（P4 检索层保证 `status=2 AND enabled=1`）。
- 越权：候选集来自本次检索，而检索已过 `kb:read` 与工单读权限，因此引用不引入新的可见面。
