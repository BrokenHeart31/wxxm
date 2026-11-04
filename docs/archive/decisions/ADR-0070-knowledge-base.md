# ADR-0070（归档正文）

> 2026-11-04 从 `DECISIONS.md` 移出：部分内容已被 ADR-0071（门控）与 ADR-0072（候选/重建/型号）取代。
> 保留全文仅为追溯设计理由，**不再作为现行依据**。

## ADR-0070 · 知识库采用"结构感知分块 + BLOB 向量 + 双路召回"，不引入向量数据库、不做生成式回答
- **Status**: Accepted · **Date**: 2026-11-04 · 实施见 `docs/design/32-knowledge-base.md`
- **Context**: P4 首轮要求"真能导入、建索引、检索并给来源"。三个硬事实：MySQL **8.0.44 无 `VECTOR`**（实测 1064）；本机**无 embedding 模型**；P5 才做模型接入，本轮不得实现生成。
- **Decision**:
  1. **复用而不重造**：文件走 `AttachmentStorage`（键 `kb/…`）、内容走 `ScanGate`（T-P316 抽出的公共闸门），知识库不自建上传/存储；新增 `kb_document`/`kb_chunk` 两表，**不改** `attachment` 与 V1~V9。
  2. **分块**：按标题分章、段落合并、表格独立、父块（章节）+子块；`maxChars=900 / overlap=120`；纯数字与句末带标点的行**不算标题**。
  3. **向量与模型**：`float32 小端` BLOB + 范数，应用层余弦（R1 档）；`EmbeddingProvider` 抽象，默认 `ollama`，`hashing` 仅非 `prod` 且 `semantic=false` 必须透出；换模型 = 改维度 + 逐篇 `reindex`，维度不符直接失败；**不引入**向量数据库。
  4. **召回**：BM25 + 余弦双路 **RRF**（k=60）；无命中 `200 + matched=false`，依赖不可用 `503 + 4603`。门控阈值见 `ADR-0071`。
  6. **安全**：案例必须先声明脱敏并二次模式替换；检索结果标 `UNTRUSTED_DOCUMENT` 与 `instructionRisk`；`kb:read`/`kb:manage` 两个权限码；停用/旧版本的 chunk 在 SQL 层被排除；`disclaimer` 由后端下发（`T-P405`）。
- **Consequences**: 千级块零新组件、可离线、可解释；2 万块或 P95>800ms 按设计 04 §3 升 R2。代价：无模型时只有字面检索；换 embedding 需全量重建；同步索引使导入变长（≤10MB 可接受）。
- **排除**: MySQL `VECTOR` 列（版本不支持）；Qdrant/pgvector（规模不到、运维成本）；把 `hashing` 说成"语义检索"（会在 UI 上误导）；把知识文档塞进 `attachment.biz_type` 闭集（要改 P2 冻结表）；本轮做异步索引队列/隔离区（无产品需求，且会引入"待索引"持久状态）。

