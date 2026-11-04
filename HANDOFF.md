# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。本轮：**P4 二轮 · 真实语义检索 + 评测基线 + 工单维修资料（2026-11-04）**。

---

## 0. 三十秒版

**语义检索是真的了**：bge-m3（1024 维）跑在本机 Ollama 上，22 篇语料 60 条标注测出
**Recall@5 0.815 / nDCG@10 0.727**（词法基线 0.491 / 0.427）。**技师在工单详情里点「维修资料」就能查**，
结果带文档/版本/章节/页码/来源，并明确写着"不是诊断结论"。

**但两件事必须知道**：① 换模型会有覆盖空窗（未重建的文档检索不到，`staleDocs` 会明示）；
② **无关问题只拒掉 3/6** —— 排序与拒答都需要 reranker，属 P5。

| 项 | 值 |
|---|---|
| P2 冻结点 | **`9423db6`** —— `db/migrations/V1~V9` **一字未改**；只新增 V10 / V11 |
| 分支 / 远端 | `feat/p3-frontend-experience`；`main=1c1194c`（未推送） |
| 本轮交付 | `T-P404` ✅ / `T-P403` 🔵（功能完成，缺压测）/ `T-P405` 🔵（工单侧完成） |
| 数据库 | V11：**只新增 `kb_index_run`**（无 ALTER）；`kb_document`/`kb_chunk` 结构未动 |
| 契约 | `v2.6`：端点 44→**48**、权限码不变（37）、业务码不变 |
| 检索 | bge-m3 余弦 + IDF 覆盖率门控 + BM25 + RRF；模型一致性在 SQL 层 |

**下一轮入口：`R74` 规模压测（1k/1万/5万块）与 `R76` reranker**——在拿到这两项数据前，
不要对外承诺"万级知识库可用"或"能判断有没有答案"。

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | Ollama 批量 embedding（`/api/embed`）、五类失败分类、维度/数值校验、digest 入库 | `embed/OllamaEmbeddingProvider` |
| 2 | 模型一致性下推到检索 SQL；`index-status` 暴露 `staleDocs/warning` | `KbChunkMapper`、`KnowledgeIndexStatusService` |
| 3 | 异步批量重建 + `kb_index_run` 审计 + `STALE` 续做 + 幽灵任务标记 | `KnowledgeRebuildService`、`V11__kb_index_run.sql` |
| 4 | 门控重做：`cos≥0.55 或 IDF 覆盖率≥0.18`；归一化 BM25 仅用于排序 | `KnowledgeRetriever`、`KnowledgeProperties` |
| 5 | 评测集 22 篇 + 60 条标注 + 指标脚本 + 一键两阶段评测 | `docs/eval/**`、`tools/eval/**` |
| 6 | 工单上下文检索端点（服务端上下文 + 权限 + 脱敏） | `KnowledgeOrderSuggestionService` |
| 7 | 工单详情「维修资料」分区（上下文/改写/过滤/展开/跳转） | `KnowledgeAssistantPanel.vue`、`OrderDetailView.vue` |
| 8 | 修复 512 字节截断误判 UTF-8（22 篇里 16 篇被 400 拒） | `KnowledgeFileType`、`PlainTextDocumentParser` |

## 2. Git 状态

| 项 | 值 |
|---|---|
| 起点 → 终点 | `0af9bcd` → 本轮 4 个提交（见 `git log --oneline`） |
| 冻结面 | `git diff 9423db6..HEAD -- db/migrations/V1..V9` **空**；`scripts/` 未动 |
| 工作区 | 清洁（`git status --short` 为空） |

## 3. 数字（都是实测，不是估算）

| 门禁 | 结果 |
|---|---|
| 后端单测 | **243/243** |
| 后端集成 | **274 执行：269 通过 + 5 skipped**（skip 全是真实 ClamAV） |
| 隔离 E2E | **78/78**（0 failed / 0 flaky / 0 skip） |
| 检索评测 | hashing 0.491/0.427 → **bge-m3 0.815/0.727**（Recall@5 / nDCG@10） |
| 模型性能 | 冷启动 3.0s；批量 16 条 6.4s；22 篇重建 8.3s；检索中位 84ms |
| 共享库 | E2E 前后 `wxxm_test` 均 **893 单 / 383 附件**（零写入） |

## 4. 环境（换机必读）

1. **Ollama 必须装并 `ollama pull bge-m3`**。缺模型时应用能启动，但导入/检索会
   `503 + 4603` / 文档 `status=3`——这是**有意**的失败关闭，不要改成本地兜底。
2. 本机 **100% CPU**（780M 集显未被使用）。换更强机器只需改 `WXXM_KB_EMBEDDING_*`。
3. 口令只在 `_logs/{env.sh,env-local.sh,demo.env,e2e.env}`（gitignored），**不要写进代码/文档**。
4. 迁移账号平时**锁定**；跑迁移前解锁+扩权，跑完立刻锁回（本轮 V11 未触发 ALTER 扩权）。

## 5. 已知边界（不要越界承诺）

| 边界 | 事实 |
|---|---|
| 拒答 | 6 条域外问题只拒 3 条；`matched=false` ≠ "知识库没有答案" |
| 排序 | 通用 SOP 常输给具体机型手册；失败主要在排序而非召回 |
| 覆盖空窗 | 换模型后未重建的文档检索不到（`staleDocs` 可见） |
| 规模 | 136 块的 84ms **不能**外推到 2 万块（`R74`） |
| 生成 | 没有 AI 回答；P5 才做，且必须以本轮检索为证据来源 |
| E2E 环境 | 用 `hashing`（非语义），UI 会显示"离线词法向量"——这是如实标注，不是缺陷 |

## 6. 下一轮建议顺序

1. `R76` reranker：先解决"域外问题被判有结果"与"通用 SOP 排序靠后"，再谈阈值。
2. `R74` 压测：1k/1万/5万块，量出候选加载与 P95，决定是否升 R2（独立向量库）。
3. 管理页接上"索引状态"（接口已有，页面只用了 `needsReindex` 标记）。
4. 工单详情把「维修资料」结果一键带进报价备注/诊断描述（需产品确认，属写操作）。
5. 若需按网点/品牌受限知识：`visibility` + 过滤（`R75`，新迁移）。

## 7. 交接检查清单

- [x] `mvn -o -B test` 243/243
- [x] `mvn -o -B -Pit test` 274（269+5 skip）
- [x] `bash tools/e2e/run-e2e.sh` 78/78，隔离库无外溢
- [x] `bash tools/eval/run-kb-eval.sh` 两份 JSON 报告已归档
- [x] `vue-tsc --noEmit` 0 错
- [x] 契约哈希已重算（`docs/api/README.md`）
- [ ] 真实 ClamAV（`R69`，需外部环境）
