# 知识库（RAG Foundation）：实施记录（`T-P401`~`T-P405`）

> 日期：2026-11-04 · 状态：**P4 第一轮已实施**（检索可用；生成式回答属 P5） · 决策：`ADR-0070`
> 关联：`docs/design/04-knowledge-assistant-plan.md`（方案稿）、`docs/design/27`（附件存储/扫描）、`ADR-0069`（扫描）、`ADR-0067`（存储）
> **本文只写"改了什么、为什么、边界在哪"**；决策正文在 `DECISIONS.md`，跑出来的数字在 `docs/test/2026-11-04-t401-t405-knowledge.md`。

---

## 一、结论先行

| 问题 | 答案 |
|---|---|
| 能导入什么 | PDF / DOCX / TXT / Markdown，≤10MB，**先过病毒扫描**（复用 `ScanProvider`） |
| 存哪里 | 文件走 `AttachmentStorage`（键 `kb/yyyyMMdd/{sha256}{ext}`）；文本与向量进 `kb_document` / `kb_chunk` |
| 怎么分块 | 结构感知：标题分章、段落合并、表格独立；父子块 + 章节路径 |
| 向量怎么存 | `kb_chunk.embedding` = float32 小端 BLOB + 范数；**不引入向量数据库**（MySQL 8.0.44 无 `VECTOR`） |
| 怎么检索 | 向量余弦 + BM25 双路召回，RRF 融合；品牌/型号/类型硬过滤；低相关度返回 `matched=false` |
| 有 AI 回答吗 | **没有**。本轮只返回片段与来源；生成属 P5，且不得决定保修/报价/质检 |
| 语义能力 | 接口支持 Ollama embedding；**本机无模型，实际用 `hashing` 词法向量**，报告与 UI 都明确标注 |

---

## 二、业务模型

### 2.1 文档类型（`kb_document.doc_type`，闭集）

| 值 | 类型 | 典型内容 | 特殊规则 |
|---:|---|---|---|
| 1 | 维修手册 | 官方手册、拆装步骤 | — |
| 2 | 维修案例 | 历史工单复盘 | **必须 `desensitized=true`**，系统再做一次模式脱敏 |
| 3 | 操作 SOP | 内部流程 | — |
| 4 | 故障代码 | `E3`/`F21` 含义与处置 | 表格块优先 |
| 5 | 质检规范 | 验收标准 | — |
| 6 | 售后政策 | 质保/退款口径 | 检索结果仍标"仅供参考" |

### 2.2 为什么要"品牌 / 型号"两个维度

维修知识最危险的错误是**跨型号串答案**（A2337 的排线位置套到 B 型号上）。
因此 `brand` / `device_model` 是**硬过滤**而不是提示词约束：检索时
`(d.brand IS NULL OR d.brand = :brand)`——通用文档（NULL）始终可见，专属文档只在匹配时出现。

### 2.3 版本与停用

- 唯一键 `(file_hash, doc_version, active_flag)`：同内容同版本只能有一条活跃记录；
- 同 `(title, brand, model)` 下新版本索引成功后，旧版本 `enabled=0 / status=4`；
- 停用或旧版本的 chunk **不进入检索候选**（SQL 层过滤，不靠应用层"过滤一下"）。

---

## 三、导入链路

```text
multipart
  → 大小 ≤10MB → 魔数嗅探（PDF/DOCX/TXT/MD）→ 声明 MIME 反查
  → 案例文档：必须显式声明已脱敏
  → ScanGate（复用 T-P316）：CLEAN 才继续；非 CLEAN → 422/503
  → AttachmentStorage.store（kb/…，provider 复算哈希）
  → INSERT kb_document（status=0）
  → 解析 → 分块 → embedding → 单事务写入 chunks + status=2
        └─ 任一步失败 → status=3 + parse_error（文档保留，可重建）
```

**复用而非重造**：扫描与存储在 `ScanGate` / `AttachmentStorage`，知识库没有自己的上传通道、
没有自己的磁盘布局。`ScanGate` 是本轮从 `AttachmentService` 抽出的公共闸门（附件与知识共用），
避免两份"先扫后存"的实现漂移。

**失败语义**：

| 情形 | 结果 |
|---|---|
| 类型不支持 / 超限 / 未声明脱敏 | `400`，不落盘不建行 |
| 检出恶意 / 扫描不可用 / 超时 / 协议异常 | `422`/`503`（与附件同一套码），不落盘不建行 |
| 解析为空（扫描件 PDF、空文本） | `200` + `status=3` + `parseError`（管理端可见、可重建） |
| embedding 不可用 | `200` + `status=3` + 原因（**不写半篇索引**） |

---

## 四、分块（`T-P402`）

| 规则 | 实现 | 为什么 |
|---|---|---|
| 按章节分组 | 标题变化开新组；跨章节不合并 | 防止"型号 A 步骤 + 型号 B 注意"被拼成一块 |
| 父块 | 每章一个 `block_type=3`，只有标题+路径，不参与检索 | 检索命中子块时能带回"这是哪一章" |
| 表格 | 独立成块；超长按行切、**重复表头** | 拆成散句会丢列语义（故障码表尤其） |
| 长段落 | 按句末切，`overlap=120` | 避免一句话被腰斩；重叠只为跨块指代 |
| 噪声标题 | 纯数字/单字/句末带标点的行**不算标题** | PDF 页码、列表项曾被误判为标题 |
| 参数 | `maxChars=900` / `overlap=120` / `tableMax=1600` | 约 600~800 token，兼容主流 embedding 上限 |

`token_estimate` 是字符启发式（中文按字、英文按词），只用于判断块大小与展示，**不用于计费**。

---

## 五、Embedding（`T-P403`）

```java
interface EmbeddingProvider { String modelId(); int dimension(); boolean semantic(); float[] embed(String); }
```

| 实现 | 语义 | 用途 | 生产 |
|---|---|---|---|
| `OllamaEmbeddingProvider` | 是 | `POST /api/embeddings`，模型/维度由配置决定（默认 `bge-m3` / 1024） | ✅ 默认 |
| `HashingEmbeddingProvider` | **否**（词法向量） | 无模型环境下的确定性基线；384 维特征哈希 | ❌ `prod` 下启动失败 |

**维度纪律**：向量入库时写 `embedding_model + embedding_dim`；检索只比较与当前 provider 同模型同维度的向量。
换模型 = 改配置 + 逐篇 `reindex`，**不允许**把两个模型空间的向量混在一个索引里。
维度不符直接失败（`DimensionMismatch`），不截断、不补零。

**能力边界（必须照此表述）**：`hashing` 不理解同义词（"花屏"≠"显示异常"），
所以本轮 E2E/演示的检索质量来自"字面 + BM25"，不是语义模型能力；接上 Ollama 后无需改代码。

---

## 六、向量存储与检索

### 6.1 为什么是 BLOB + 应用层余弦（R1 档）

| 方案 | 结论 |
|---|---|
| MySQL `VECTOR` | **不可用**：8.0.44 实测无此类型（`ERROR 1064`），升级不在本轮 |
| 独立向量库（Qdrant 等） | 不选：多一个服务、备份、监控；当前规模（千级块）用不上 |
| **BLOB + Java 余弦** | **选它**：零新组件、可离线、可解释；候选先按元数据过滤再打分 |

**规模边界**：候选上限 `candidate-limit=2000`（配置）。超过 2 万块或 P95 > 800ms 时按设计 04 §3 升 R2，
本轮不预造那层抽象。

### 6.2 双路召回 + RRF

```text
候选（SQL：status=2 / enabled=1 / 未删除 / block_type∈{1,2} / 品牌型号类型过滤）
   ├─ BM25（本次候选集内算 df/idf，k1=1.2 b=0.75）
   └─ 余弦（同模型同维度才参与）
        ↓
   RRF：score = Σ 1/(60 + rank_i)      ← 只用排名，不校准量纲
        ↓
   阈值：similarity ≥ 0.25 或 lexical ≥ 0.2（归一化）
        ↓
   Top-K（默认 5，上限 20）
```

**为什么用 RRF 而不是加权求和**：余弦是 [-1,1]、BM25 是无界正数，权重需要按语料调；
RRF 只依赖排名，数据分布变化时更稳，也更容易解释"为什么这条排前面"。

**"没搜到"与"检索失败"**：无命中 → `200 + matched=false + hits=[]`；
embedding 不可用 → `503 + 4603`。两者绝不混用同一状态码。

---

## 七、安全边界

| 风险 | 处理 |
|---|---|
| 未扫描文件入库 | 复用 `ScanGate`，非 CLEAN 直接拒（与附件同码） |
| 未脱敏案例 | `doc_type=2` 必须 `desensitized=true`；入库前再做手机号/姓名/地址/SN 模式替换 |
| 提示词注入 | 检索结果标 `trustLevel=UNTRUSTED_DOCUMENT`；命中注入句式标 `instructionRisk=true`；**不删原文**（保可追溯） |
| 越权检索 | `kb:read`（ADMIN/MGR/CS/TECH/QC）；FIN/WH 无权限 → 真实 `403` |
| 停用文档仍被引用 | 检索 SQL 强制 `enabled=1 AND status=2`，chunk 不进入候选 |
| 无来源知识 | `source` 必填，缺失 `400` |
| 模型越权裁决 | 本轮**没有** LLM 调用；检索结果带后端 `disclaimer`（`T-P405`），前端漏渲染也成立 |

---

## 八、数据库与迁移（`V10__knowledge_base.sql`）

- 新增 `kb_document` / `kb_chunk` 两表；**不改 V1~V9、不改 `attachment`、不加外键**；
- 逻辑删除沿用 `ADR-0038`：`deleted_at` + `active_flag` 生成列参与唯一键；
- RBAC：新增目录 105 + `kb:read`(34) + `kb:manage`(35)，授权 7 对（菜单 37→40、授权 111→118）；
- 迁移权限：V10 只做 `CREATE TABLE` + DML，落在既有 8 项内，**未触发** `ALTER/DROP` 扩权（`R66` 未发生）；
- 流程：解锁 `wxxm_migrator` → 临时 8 项授权 → 隔离库 `wxxm_t113` 全链迁移 → `wxxm_test` → 校验 7 触发器 DEFINER → 缩权 → 锁定。

**种子可重放性修复**：`R__seed_reference.sql` 原先断言"业务表必须为空"，改一次校验和就会在
已有数据的库上失败。本轮改为"**全新库严格、已有数据跳过业务空表断言**"，参考数据与 RBAC 计数仍严格。
这是 V10 必须改种子时暴露的既有缺陷，不是为通过而放宽。

---

## 九、本轮明确没做

| 没做 | 归属 |
|---|---|
| LLM 生成式回答、引用卡渲染、SSE | P5（`T-P501`~`T-P504`） |
| 云端 embedding / 双模型切换 | P5 |
| OCR（扫描件 PDF） | 未排期；当前给出"需 OCR"的明确失败原因 |
| BM25 与向量的**压测选型报告** | `T-P403` 完整验收项，本轮只验证功能 |
| ≥50 条评测集与 recall@5 / nDCG@10 | `T-P404`（本轮只有人工冒烟查询） |
| 独立向量库 | 规模不到，`ADR-0070` 明确暂不引入 |
| 文档删除（物理/逻辑） | 本轮只有停用；删除涉及审计口径，另立任务 |
