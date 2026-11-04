# 知识库端点册（`T-P401`~`T-P405`，契约 `v2.6`）

> 每个端点 14 项，与 `docs/api/api-spec.md §8 ⑬` 同一结构。前缀统一 `/api`。
> 权限只有两个码：`kb:read`（列表/详情/检索/索引状态/工单上下文检索）、`kb:manage`（导入/重建/启停）。
> **知识是全局资源**（手册不按网点分），不做数据范围过滤；受限内容用 `enabled=0` 停用。

---

## 1. `POST /api/knowledge/documents` 导入知识文档

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/knowledge/documents`（`multipart/form-data`） |
| ② | 职责 | 接收文件 → 病毒扫描 → 存储 → 解析 → 分块 → 向量 → 建索引；同步完成 |
| ③ | 认证与权限 | `kb:manage`（ADMIN/MGR） |
| ④ | 请求字段 | `file`（PDF/DOCX/TXT/MD，≤10MB）、`title`、`docType∈1..6`、`source`；可选 `brand`/`deviceModel`/`docVersion`(默认 v1)/`desensitized` |
| ⑤ | 服务端业务校验 | 魔数白名单 + 声明 MIME 反查；`docType=2` 必须 `desensitized=true`；`source` 必填；标题/来源/版本长度上限；同 `file_hash+docVersion` 去重 |
| ⑥ | 状态与动作前置 | 无（新文档） |
| ⑦ | 涉及表与预期变更 | `kb_document` INSERT（status=0→2/3）；`kb_chunk` 批量 INSERT；同 `(title,brand,model)` 旧版本 `enabled=0` |
| ⑧ | 事务边界 | 解析/向量在事务外；`kb_chunk` 删除+写入+`kb_document` 状态更新在**单事务**（`KnowledgeIndexStore`） |
| ⑨ | 幂等 / 并发 | 无幂等键；同内容同版本 → `409 + 4601 + existingDocumentId`；并发由唯一键兜底 |
| ⑩ | 返回结构 | `knowledgeDocument`（`documentId,title,docType,docTypeLabel,brand,deviceModel,docVersion,source,fileName,mimeType,sizeBytes,fileHash,status,statusLabel,parseError,chunkCount,embeddingModel,embeddingDim,parsedAt,indexedAt,enabled,...`） |
| ⑪ | HTTP + 业务码 | `200/0`（含 `status=3` 的业务失败）；`400`（类型/超限/缺字段/未脱敏）；`403`；`409+4601`；`422/503`（扫描拒绝，与附件同码）；`500`（落盘失败） |
| ⑫ | 审计与日志 | 日志记 `documentId/docType/size/sha256/scan=CLEAN/stored=true` 与索引块数；**不记正文、文件名、storage_key** |
| ⑬ | 自动化测试 | `KnowledgeIT#shouldImportIndexAndSearch` / `shouldRejectDuplicate` / `shouldRejectUndesensitizedCase` / `shouldMarkBlankDocumentFailed` |
| ⑭ | 字段映射 | `file→storage_key(kb/yyyyMMdd/{sha}{ext})`、`file.sha256→file_hash`、`docType→doc_type`、`brand→brand`、`deviceModel→device_model`、`docVersion→doc_version` |

## 2. `GET /api/knowledge/documents` 文档列表

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/knowledge/documents?current=1&size=20&keyword=&status=&docType=&brand=&enabled=` |
| ② | 职责 | 管理端分页列表（索引状态、片段数、失败原因） |
| ③ | 认证与权限 | `kb:read`（ADMIN/MGR/CS/TECH/QC） |
| ④ | 请求字段 | 分页 `current/size`（≤100）；过滤 `keyword`（标题/来源）、`status`、`docType`、`brand`、`enabled` |
| ⑤ | 服务端业务校验 | `size∈1..100`、`current≥1`（`PageQuery`） |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表 | `kb_document`（只读，`deleted_at IS NULL`） |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 | 天然幂等 |
| ⑩ | 返回结构 | `{records[],total,current,size,pages}` |
| ⑪ | HTTP + 业务码 | `200/0`；`400`；`403` |
| ⑫ | 审计与日志 | 无写操作 |
| ⑬ | 自动化测试 | `KnowledgeIT#shouldForbidRoleWithoutReadPermission` |
| ⑭ | 字段映射 | 见 §1 ⑩ |

## 3. `GET /api/knowledge/documents/{id}` 文档详情

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/knowledge/documents/{id}?chunks=true` |
| ② | 职责 | 元数据 + 片段预览（父子块、章节路径、页码、字符区间） |
| ③ | 认证与权限 | `kb:read` |
| ④ | 请求字段 | `id`（路径）、`chunks`（默认 false） |
| ⑤ | 服务端业务校验 | 文档存在且未删除，否则 `404` |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表 | `kb_document` / `kb_chunk`（只读） |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 | 天然幂等 |
| ⑩ | 返回结构 | `{document, chunks[]}`；`chunks[].blockType` 1 正文/2 表格/3 章节父块 |
| ⑪ | HTTP + 业务码 | `200/0`；`403`；`404` |
| ⑫ | 审计与日志 | 无 |
| ⑬ | 自动化测试 | `KnowledgeIT#shouldImportIndexAndSearch`（片段字段） |
| ⑭ | 字段映射 | `kb_chunk.id→chunkId` 等 |

## 4. `POST /api/knowledge/documents/{id}/reindex` 重建索引

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/knowledge/documents/{id}/reindex` |
| ② | 职责 | 从已存对象重新解析/分块/向量化（换模型或解析器升级后使用） |
| ③ | 认证与权限 | `kb:manage` |
| ④ | 请求字段 | `id` |
| ⑤ | 服务端业务校验 | 文档存在；`enabled=0` → `409+4604` |
| ⑥ | 状态与动作前置 | 已停用文档不能重建（先启用） |
| ⑦ | 涉及表 | `kb_chunk` 全量替换；`kb_document` 状态/模型/维度更新 |
| ⑧ | 事务边界 | 同 §1 ⑧ |
| ⑨ | 幂等 / 并发 | 结果幂等（同输入同分块），非严格幂等（会重算向量） |
| ⑩ | 返回结构 | `knowledgeDocument` |
| ⑪ | HTTP + 业务码 | `200/0`（含 `status=3`）；`403`；`404`；`409+4604` |
| ⑫ | 审计与日志 | 记 `documentId/chunks/model/dim` |
| ⑬ | 自动化测试 | `KnowledgeIT#shouldReindex` |
| ⑭ | 字段映射 | 无新字段 |

## 5. `PATCH /api/knowledge/documents/{id}` 启用/停用

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `PATCH /api/knowledge/documents/{id}`，body `{enabled:boolean}` |
| ② | 职责 | 停用后检索立即不可见（chunk 保留供审计） |
| ③ | 认证与权限 | `kb:manage` |
| ④ | 请求字段 | `enabled`（必填） |
| ⑤ | 服务端业务校验 | 启用时要求 `chunk_count>0`，否则 `409+4604` |
| ⑥ | 状态与动作前置 | 文档存在且未删除 |
| ⑦ | 涉及表 | `kb_document.enabled/status` |
| ⑧ | 事务边界 | 单条 UPDATE |
| ⑨ | 幂等 / 并发 | 幂等（重复设置同值无副作用） |
| ⑩ | 返回结构 | `knowledgeDocument` |
| ⑪ | HTTP + 业务码 | `200/0`；`400`（缺 enabled）；`403`；`404`；`409+4604` |
| ⑫ | 审计与日志 | 记 `documentId` 与启停动作 |
| ⑬ | 自动化测试 | `KnowledgeIT#shouldHideDisabledDocument`；E2E `停用后检索不再返回该文档` |
| ⑭ | 字段映射 | `enabled→enabled`、`status→status` |

## 6. `POST /api/knowledge/search` 语义检索

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/knowledge/search`（JSON） |
| ② | 职责 | 问题 → 向量 + BM25 双路召回 → RRF 融合 → Top-K 片段与来源 |
| ③ | 认证与权限 | `kb:read` |
| ④ | 请求字段 | `query`（必填 ≤500）、`brand?`、`deviceModel?`、`docTypes?[]`、`topK?`（默认 5，上限 20） |
| ⑤ | 服务端业务校验 | `docTypes∈1..6`；`topK` 限幅 |
| ⑥ | 状态与动作前置 | 只检索 `status=2 AND enabled=1 AND deleted_at IS NULL` 的文档 |
| ⑦ | 涉及表 | `kb_chunk ⋈ kb_document`（只读） |
| ⑧ | 事务边界 | 只读（embedding 调用在事务外） |
| ⑨ | 幂等 / 并发 | 只读；结果受索引版本影响 |
| ⑩ | 返回结构 | `{query,matched,disclaimer,semantic,embeddingModel,embeddingRevision,candidates,truncated,scopeMatch,index,hits[]}`；`index={modelId,dimension,semantic,indexedDocs,staleDocs,warning}`；`hits[]` 含 `title/docVersion/sectionPath/pageNo/content/score/similarity/lexicalScore,lexicalCoverage,scopeMatch,trustLevel/instructionRisk/source`。<br>**v2.7（`ADR-0072`）新增三个字段**：① `candidates` 语义改为"本次**实际扫描并打分**的可见片段数"（旧值是被截断后的候选数）；② `truncated` = 触发 `maxScanChunks` 安全阀时为 `true`，结果可能不完整；③ `scopeMatch` = `MODEL`（命中具体型号资料）/`GENERIC`（只命中通用资料，该型号没有专属手册）/`NONE`（无命中）/`UNSCOPED`（未按型号过滤），每条 `hit` 也带 `MODEL`/`GENERIC` |
| ⑪ | HTTP + 业务码 | `200/0`（`matched=false` 也是 200）；`400`；`403`；**`503+4603`**（embedding 不可用，检索未执行） |
| ⑫ | 审计与日志 | 不记录问题原文与命中的正文；只记耗时/候选数/模型 |
| ⑬ | 自动化测试 | `KnowledgeIT#shouldImportIndexAndSearch` / `shouldReturnEmptyForIrrelevantQuery` / `shouldFilterByBrand` / `shouldSupersedeOldVersion` |
| ⑭ | 字段映射 | 见 ⑩；`similarity`=余弦，`lexicalScore`=BM25 归一化（**仅排序**，不可跨查询比较），`lexicalCoverage`=IDF 加权查询覆盖率（门控依据），`score`=RRF |

---

## 7. `GET /api/knowledge/index-status` 索引状态

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/knowledge/index-status` |
| ② | 职责 | 回答"当前检索用哪个模型、库里有多少知识还没进这个索引" |
| ③ | 认证与权限 | `kb:read` |
| ④ | 请求字段 | 无 |
| ⑤ | 服务端业务校验 | 无 |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表 | `kb_document`（聚合）、`kb_chunk`（计数）、`kb_index_run`（最近一次任务） |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 | 只读 |
| ⑩ | 返回结构 | `{modelId,modelRevision,dimension,semantic,totalDocs,indexedDocs,staleDocs,failedDocs,pendingDocs,searchableChunks,consistent,warning,retrieval,lastRun}`；**v2.7 新增 `retrieval={minSimilarity,minCoverage,rrfK,topK,batchSize,maxScanChunks}`**（服务端实际生效的检索参数，评测报告据此自证口径；此前只能靠 CLI 字符串猜） |
| ⑪ | HTTP + 业务码 | `200/0`；`403` |
| ⑫ | 审计与日志 | 不记文档内容 |
| ⑬ | 自动化测试 | `KnowledgeIndexIT#shouldReportIndexStatus` / `KnowledgeIT#...` |
| ⑭ | 字段映射 | `staleDocs`=`status=2` 但模型/维度与当前不一致（**重建前检索不到**）；`warning` 为可读提示；`lastRun` 见 §9 |

---

## 8. `POST /api/knowledge/reindex` 批量重建索引（异步）

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/knowledge/reindex` |
| ② | 职责 | 按范围重建索引；换模型后必须执行（`ADR-0071`） |
| ③ | 认证与权限 | `kb:manage` |
| ④ | 请求字段 | `scope?`（`STALE` 默认 / `ALL` / `BRAND` / `DOC_TYPE`）、`scopeValue?`（品牌或类型码）、`maxDocs?`（默认 100，上限 500） |
| ⑤ | 服务端业务校验 | `scope` 白名单；`BRAND` 必带 `brand`；`DOC_TYPE` 必须 1~6 |
| ⑥ | 状态与动作前置 | 同一时刻只允许一个任务（否则 `409+4604`）；只处理 `enabled=1` 的文档 |
| ⑦ | 涉及表 | `kb_index_run`（INSERT/UPDATE）、`kb_document`、`kb_chunk`（逐篇替换） |
| ⑧ | 事务边界 | 每篇一个事务（先删该篇旧块 → 插新块 → 标记 `status=2`）；任务表逐篇更新进度 |
| ⑨ | 幂等 / 并发 | `scope=STALE` 可重复执行（已是最新模型的文档不再处理）；单飞限制；中断后原样重跑即续做 |
| ⑩ | 返回结构 | `{runId,totalDocs,status,statusLabel,...}`（立即返回，不阻塞） |
| ⑪ | HTTP + 业务码 | `200/0`；`400`；`403`；`409+4604`（已有任务在跑） |
| ⑫ | 审计与日志 | 记录 `runId/model/dimension/篇数/失败原因`；不记正文 |
| ⑬ | 自动化测试 | `KnowledgeIndexIT#shouldRebuildStaleDocuments`（含二次执行幂等） |
| ⑭ | 字段映射 | `status`：0 进行中 / 1 全成功 / 2 部分失败 / 3 失败或中断 |

---

## 9. `GET /api/knowledge/reindex/{runId}` 重建进度

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/knowledge/reindex/{runId}` |
| ② | 职责 | 轮询任务进度与失败原因 |
| ③ | 认证与权限 | `kb:manage` |
| ④ | 请求字段 | 路径参数 `runId` |
| ⑤ | 服务端业务校验 | 不存在 → `404` |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表 | `kb_index_run`（只读） |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 | 只读 |
| ⑩ | 返回结构 | `{runId,modelId,modelRevision,dimension,scope,totalDocs,succeededDocs,failedDocs,skippedDocs,remainingDocs,chunksIndexed,status,statusLabel,error,lastDocumentId,leaseOwner,heartbeatAt,startedAt,finishedAt,createdBy}`；**v2.7 新增 `remainingDocs`（剩余篇数）、`lastDocumentId`（keyset 游标）、`leaseOwner`、`heartbeatAt`**——只有心跳能区分"还在跑"与"进程已死但记录没结清" |
| ⑪ | HTTP + 业务码 | `200/0`；`403`；`404` |
| ⑫ | 审计与日志 | — |
| ⑬ | 自动化测试 | `KnowledgeIndexIT#shouldRebuildStaleDocuments` |
| ⑭ | 字段映射 | `finishedAt=null` 表示仍在进行；`error` 保留首个失败原因（≤500 字） |

---

## 10. `GET /api/knowledge/orders/{orderId}/suggest` 工单上下文检索

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/knowledge/orders/{orderId}/suggest` |
| ② | 职责 | 在工单详情里围绕当前设备与故障检索资料（**只检索，不生成结论**） |
| ③ | 认证与权限 | `kb:read` **且** 能读该工单（服务层调 `OrderAccessGuard#requireRead`） |
| ④ | 请求字段 | 路径 `orderId`；`q?`（改写后的查询）、`docTypes?[]`、`topK?`、`applyScope?`（默认 true） |
| ⑤ | 服务端业务校验 | `q ≤500`；`docTypes∈1..6`；工单不存在 → `404` |
| ⑥ | 状态与动作前置 | 工单可读；知识文档 `status=2 AND enabled=1` |
| ⑦ | 涉及表 | `repair_order`、`device`、`diagnosis_revision`（读）；`kb_*`（读） |
| ⑧ | 事务边界 | 只读 |
| ⑨ | 幂等 / 并发 | 只读 |
| ⑩ | 返回结构 | `{orderId,context{brand,deviceModel,deviceLabel,faultType,faultDescription,diagnosis},suggestedQuery,query,scopeApplied,search{...}}` |
| ⑪ | HTTP + 业务码 | `200/0`；`400`；`403`；`404`；**`503+4603`**（embedding 不可用） |
| ⑫ | 审计与日志 | 记 `orderId/brand/model/queryLen/hits`；**不记**客户姓名、手机号、地址、序列号；自由文本先脱敏 |
| ⑬ | 自动化测试 | `KnowledgeOrderAssistIT`（上下文/脱敏/越权 403/客户 404） |
| ⑭ | 字段映射 | `query` 是**实际**检索用的文本（已脱敏），`suggestedQuery` 是系统按工单生成的初始词；用户改写后两者不同 |
