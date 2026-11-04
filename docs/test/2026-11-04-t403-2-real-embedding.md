# T-P403 二轮 + T-P404：真实 Embedding 实施报告

> 日期：2026-11-04 · 起点 `0af9bcd` · 关联 `ADR-0071`、`docs/design/33-embedding-migration.md`、`docs/test/2026-11-04-t404-retrieval-eval.md`
> 一句话：把"hashing 词法向量 + 未经验证的语义承诺"换成"真实 bge-m3 + 可量化基线 + 换模型不混用"。

---

## 1. 环境与模型（实测）

| 项 | 值 |
| --- | --- |
| Ollama | 0.40.11，`127.0.0.1:11434` |
| 模型 | `bge-m3:latest`，566.7M 参数，F16，上下文 8192，**1024 维** |
| digest | `790764642607…`（写入 `kb_index_run.model_revision`） |
| 计算设备 | **100% CPU**（Ryzen 7 8745H / 13.8 GB；780M 集显未被使用） |
| 冷启动 / 单条 / 批量 16 | 3044 ms / 300~450 ms / 6387 ms |
| 批量一致性 | `cos(batch[i], single[i]) = 1.000000`（无截断、无串扰） |
| 数值 | 1024 维全部有限，L2 范数 = 1.000000 |

详细采集方式与命令见 `docs/design/33-embedding-migration.md §1~§2`。

---

## 2. 索引切换：hashing → bge-m3

| 阶段 | 结果 |
| --- | --- |
| 切换前（hashing） | 22 篇 / 269 块（136 可检索）/ 384 维 / `model=hashing-ngram-384-v1` |
| 切换后（未重建） | `index-status`：`totalDocs=22, indexedDocs=0, staleDocs=22, warning="22 篇文档仍用旧模型索引，重建前不会出现在检索结果中"` |
| 重建 | `POST /knowledge/reindex {"scope":"ALL","maxDocs":200}` → `runId=1` |
| 重建结果 | `status=1（全部成功）`，`22/22`，`failed=0`，`chunks=136`，**耗时 8.3 s** |
| 重建后 | `indexedDocs=22, staleDocs=0, consistent=true`，`kb_chunk` 中 136 条全部为 `ollama:bge-m3` / 1024 |
| 二次执行 `STALE` | `totalDocs=0` 立即成功（幂等，不重复插块） |

**没有出现"半篇索引"**：单篇替换是"删旧块 + 插新块 + 改状态"的同一事务；
中途失败只会留下该篇 `status=3`（检索不可见），不会留下半篇。

---

## 3. 测试结果

| 门禁 | 结果 | 说明 |
| --- | --- | --- |
| 后端单测 | **243/243** | 新增 `KnowledgeRetrieverTest` 6（门控/模型条件下推/失败分类）、`KnowledgeFileTypeTest` 5（UTF-8 截断边界） |
| 后端集成 | **274 执行：269 通过 + 5 skipped** | 新增 `KnowledgeOrderAssistIT` 4、`KnowledgeIndexIT` 4；5 skip 全是真实 ClamAV（`R69`） |
| 隔离 E2E | **78/78**（0 failed / 0 flaky / 0 skip） | 新增「工单维修资料」：建单 → 打开工单 → 检索到资料 → 来源/免责/展开原文 |
| 检索评测 | hashing **0.491/0.427** → bge-m3 **0.815/0.727**（Recall@5 / nDCG@10） | 60 条标注，tune/heldout 各 30 |
| 前端 | `vue-tsc --noEmit` 0 错；`vite build` 通过 | 工单详情分包 gzip 30.85 kB |
| 迁移 | 隔离库 V1→V11；`wxxm_test` V11 后 893/383 不变；7 触发器 DEFINER 0 不匹配 | 只 `CREATE TABLE`，未触发 ALTER 扩权 |

### 3.1 新增集成用例覆盖点

`KnowledgeOrderAssistIT`（4）：
1. 上下文来自工单（`brand/model/faultType`）+ 命中带来源 + **手机号被脱敏**（`query` 里是 `1**********`）；
2. 无 `kb:read` 的角色 → `403`；
3. 客户令牌 → `403/404`（不泄露存在性）；
4. `applyScope=false` 只关闭过滤开关，不绕过权限。

`KnowledgeIndexIT`（4，**非事务**，跑完自清理）：
1. `index-status` 的模型/维度/覆盖度与导入结果一致；
2. 旧模型文档的片段**不进入检索**（`matched=false`，`staleDocs≥1`，`warning` 含"旧模型"）；
3. `STALE` 重建把文档拉回当前模型（`status=1`、`failed=0`、`embedding_model` 复原）+ 二次执行 `totalDocs=0`；
4. 旧模型索引的文档重新启用 → `409 + 4604`（不允许"启用但检索不到"）。

---

## 4. 安全与边界证明

| 主张 | 证据 |
| --- | --- |
| 不会把两种模型的向量混算 | 模型/维度是 SQL 条件（`findSearchCandidates`），`KnowledgeRetrieverTest#shouldPassModelAndDimensionAsQueryCondition` + `KnowledgeIndexIT#shouldExcludeChunksOfOtherModel` |
| 不会把"没搜到"说成"服务故障"或反之 | `KnowledgeRetrieverTest#shouldDistinguishUnavailableFromNoMatch`（异常 → 503 语义；空结果 → `matched=false`） |
| 工单助手不能越权 | `KnowledgeOrderAssistIT#shouldRejectRoleWithoutKbRead` / `#shouldNotLeakToCustomer` |
| 客户隐私不进 embedding | `KnowledgeOrderAssistIT#shouldSuggestWithOrderContext`（故障描述里的手机号被替换为 `1**********`） |
| 索引失败不冒充成功 | `kb_index_run` 逐篇计数；进程中断的 `status=0` 在下次发起时标记为"中断"；`markFailed` 与块写入同事务 |
| 数据库结构未被改动 | `git diff 9423db6..HEAD -- db/migrations/V1..V9` 为空；V11 只 `CREATE TABLE kb_index_run` |

---

## 5. 本轮修掉的缺陷

| 缺陷 | 影响面 | 修复与回归 |
| --- | --- | --- |
| 512 字节头部截断误判 UTF-8 | **22 篇中文文档 16 篇被 400 拒绝**（约 1/3 概率必然发生） | `KnowledgeFileType.isUtf8Prefix`；`KnowledgeFileTypeTest` 5 条 |
| `minLexical` 恒不生效 | 无关问题 6/6 有结果 | IDF 覆盖率门控；`KnowledgeRetrieverTest` 6 条 |
| 文本解析静默替换坏字节 | 乱码以 U+FFFD 入库 | 严格解码 → `status=3` |

---

## 6. 未完成（已登记）

| ID | 事项 | 为什么本轮不做 |
| --- | --- | --- |
| `R74` | 1k/1万/5万块压测与选型 | 任务明确把规模性能留给 P4 审测轮 |
| `R76` | reranker / 拒答判定 | 属 P5 模型层；继续调余弦只会两头受损 |
| — | 生成式回答与引用卡 | P5 |
| — | 扫描件 OCR | 本轮解析只覆盖文本层 PDF |
| `R69` | 真实 ClamAV | 本机无引擎、无 Docker |
