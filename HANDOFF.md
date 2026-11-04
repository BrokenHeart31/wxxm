# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。本轮：**P4 首轮 · 知识库基础能力（2026-11-04）**。

---

## 0. 三十秒版

**知识库能用了：管理员导入 PDF/DOCX/TXT/MD，系统解析、分块、建向量索引，技师能检索到片段和来源。**
**但"语义"这件事本机没有验证：没有 embedding 模型，用的是 `hashing` 词法向量（`semantic=false`）。**

| 项 | 值 |
|---|---|
| P2 冻结点 | **`9423db6`** —— `db/migrations/V1~V9` **一字未改**；只新增 V10 |
| 分支 / 远端 | `feat/p3-frontend-experience`；`main=1c1194c`（未推送） |
| 本轮交付 | `T-P401` ✅ / `T-P402` ✅ / `T-P403` 🔵（功能可用，缺压测）/ `T-P405` 🔵（检索侧）/ `T-P404` ⬜ |
| 数据库 | V10：`kb_document`（15 列）/ `kb_chunk`（18 列）；菜单 40 / 授权 118 |
| 契约 | `v2.5`：端点 38→**44**、权限码 35→**37**、业务码 +4601/4603/4604 |
| 检索 | 向量（BLOB float32 + 余弦）+ BM25 + RRF；品牌/型号/类型硬过滤 |

**下一轮唯一入口：真实 embedding 接入 + 评测集（`T-P404`），否则"语义检索"永远只是接口承诺。**

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | `V10__knowledge_base.sql`：两表 + `kb:read`/`kb:manage` + 断言 | `db/migrations/` |
| 2 | 解析器：PDFBox / POI / TXT / Markdown（按页、标题、表格） | `service/knowledge/parse/**` |
| 3 | 结构分块：章节分组、父块+子块、表格独立、噪声标题过滤 | `service/knowledge/chunk/ChunkSplitter` |
| 4 | Embedding 抽象：Ollama（默认）/ hashing（非 prod） | `service/knowledge/embed/**` |
| 5 | 向量索引与检索：BLOB + 余弦 + BM25 + RRF | `service/knowledge/retrieval/**`、`KnowledgeIndexStore` |
| 6 | 上传复用安全链：抽出 `ScanGate`（附件/知识共用） | `service/attachment/ScanGate` |
| 7 | 6 个端点 + 权限 + 前端两页（列表/检索/导入/详情） | `KnowledgeController`、`KnowledgeView.vue`、`KnowledgeDetailView.vue` |
| 8 | 案例脱敏、提示词注入标注、后端 disclaimer | `Desensitizer`、`PromptInjectionDetector`、`KnowledgeSearchResponse` |

## 2. Git 状态

| 项 | 值 |
|---|---|
| `wxxm` / `lims` | **未被写入**（`wxxm` 无业务表；`lims` 是上游） |
| `wxxm_test` | 893 单 / 383 附件（不变）；`kb_document` **0 行**（未导入演示知识） |
| 隔离库 | `wxxm_e2e_20261104`（由 `wxxm_test` 克隆，含 V10）：1033 单 / 458 附件 |
| 触发器 | `wxxm_test` 7/7 DEFINER=`wxxm_migrator`，0 不匹配 |

## 3. 验证结果（本轮真跑）

| 项 | 结果 | 说明 |
|---|---|---|
| 后端单测 | ✅ **232/232** | 217 → 232（+15） |
| 后端集成 | ✅ **266 执行 / 261 通过 / 5 skipped** | 255 → 266（+`KnowledgeIT` 11） |
| 浏览器 E2E | ✅ **77/77**（0 skip，rc=0） | 75 → 77；共享库零写入 |
| 迁移 | ✅ 隔离库 V1→V10 + 正式库 V10 + 二跑 `up to date` | 见 STATUS §3 |
| 前端 | ✅ `vue-tsc` 0 错、`vite build` 通过 | — |
| 真实 embedding | ❌ **未执行**（无模型） | `R72` |
| 真实 ClamAV | ❌ **未执行** | `R69` |

## 4. 未解决问题与风险（按优先级）

1. **`R72` 无真实 embedding**：本机只有词法向量，同义词/跨表述检索弱；不能宣称"语义检索已验证"。
2. **`R73` 无评测集**：`T-P404` 未做，检索质量没有 recall@5/nDCG@10 基线。
3. **`R74` 无压测选型**：2 万块以上是否需要升 R2 没有数据。
4. **`R75` 全局知识**：无网点/品牌级访问隔离（当前 `kb:read` 即可读全部）。
5. `R69` 真实 ClamAV、`R70` 回滚清理窗口、`R71` 病毒库过期策略（同上一轮）。
6. `T-P314` 清理未授权；`R56/R58/R59/R57` 未修；`R68` 产物 >1GB 未清理。
7. `T-P307` HTTP 层异常分类断言未做（知识库新增异常只到 handler 单测）。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| `git push` | 未获授权 |
| LLM 生成式回答 / 引用卡 / SSE | P5（`T-P501`~`T-P504`） |
| 真实 embedding 模型接入 | 本机无模型、镜像不可达 |
| 向量数据库 | 千级块用不上（`ADR-0070`） |
| OCR | 扫描件 PDF 明确失败，需另立任务 |
| 文档删除 | 只有停用；删除涉及审计口径 |
| 异步索引队列 | 无产品需求，会引入"待索引"持久状态 |
| 知识库演示数据 | 未往 `wxxm_test` 导入演示知识（避免污染基线） |

## 6. 下一轮从哪开始（唯一入口）

```
真实 embedding：ollama pull bge-m3 → WXXM_KB_EMBEDDING_PROVIDER=ollama → 逐篇 reindex
   |  通过标准：同一问题在 hashing 与 bge-m3 下各跑一遍，语义同义查询（"花屏"≈"显示异常"）能召回
   v
T-P404 评测集（≥50 条）+ recall@5 / nDCG@10 基线
   v
T-P403 压测（1k/1万/5万块）→ 决定是否升 R2
```

**E2E**：`bash tools/e2e/run-e2e.sh`（隔离 schema `wxxm_e2e_20261104`；自动 `fake` 扫描 + `hashing` 向量）
**本地起服务**：开发环境需显式 `WXXM_KB_EMBEDDING_PROVIDER=hashing`（否则默认 ollama 连不上 → 导入/检索 503）

### 6.1 启动前必读（≤15 分钟）

1. `STATUS.md §1` + `§6`（**`R72`~`R75` 是本轮新增**）。
2. `docs/design/32-knowledge-base.md`（链路、分块、向量、检索、安全边界）。
3. `ADR-0070`（为什么 BLOB、为什么双路、为什么不生成）。
4. `ADR-0069`/`ADR-0067`（扫描与存储被复用，不得绕过）。

### 6.2 启动门禁

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 工作区清洁 | `git status --short` 为空 |
| 2 | 冻结面 | `git diff 9423db6..HEAD -- db/migrations/V1__*.sql ... V9__*.sql` 为空 |
| 3 | 后端基线 | `mvn -o -B test` = **232**；`-Pit` = **266（261 + 5 skipped）** |
| 4 | E2E 前置 | `MYSQL_BIN`、`_logs/e2e.env`；schema 必须 `wxxm_e2e_*` |
| 5 | embedding | 生产：ollama + `bge-m3`；本地：显式 `hashing` |
| 6 | 扫描 | 生产：clamd 可达且签名 <7 天；本地无引擎属预期（上传 503） |
| 7 | 迁移 | migrator 处于 **LOCKED**；新迁移需按设计 32 §8 解锁/扩权/缩权/锁定 |
| 8 | 端口 | 后端 8081、前端 5174、E2E 8082/5175 |

## 7. 开工前必须知道的约束

1. **P2 冻结**：不得改 V1~V9、不得改 P2 业务规则；新结构只加版本。
2. **单一写入者**：同一时间只允许一个 Agent 改 `backend/**` / `frontend/**` / `db/**`。
3. **附件安全四条 + 扫描一条**：知识导入同样必须过 `ScanGate`，禁止"知识库不走扫描"的例外。
4. **`storage_key` 不出网**：知识文档的 `kb/...` 键同样只进服务端。
5. **维度纪律**：换 embedding = 改维度 + 全量重建；不同模型向量不得混检。
6. **"没搜到"是 200**：不要把它改成 404/500，否则前端会把"没有内容"显示成"系统坏了"。
7. **不得把 `hashing` 说成语义模型**：API/UI/报告三处都必须保留 `semantic=false` 的事实。
8. **契约变更五件套**：DTO/VO → 前端 `api/*.ts` → 契约文档（含哈希）→ 测试 → 台账。
9. **`_logs` 已 >1GB**：新增产物前先想清楚放哪；不要批量删除。
