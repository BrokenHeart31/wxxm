# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。本轮：**P4 四轮 · 审测问题集中修复（2026-11-04）**。

---

## 0. 三十秒版

三轮审测确认的 **7 项 P1 全部修完**：知识不再因为候选截断而搜不到（50k 扫 50001 块，针文档命中），
型号写法差异不再让机型手册消失（`小米13` ≡ `小米 13`，但 `≠ 小米 13 Pro`），
全量重建能走完任意篇数（游标 + 原子认领 + 心跳租约），崩溃不再把文档永久卡在"索引中"，
管理员能看到真实索引状态，评测脚本重新可跑。

**性能结论要带配置说**：50k 片段在 2 GB 缓冲池下 P95 **1.69 s**（128 MB 下 3.07 s）。
容量公式与核对脚本已交付（`db/mysql/my.ini.example`、`db/scripts/check-db-capacity.sh`）。

| 项 | 值 |
|---|---|
| P2 冻结点 | **`9423db6`** —— `db/migrations/V1~V9` **一字未改**；V10~V12 只新增 |
| 分支 / 远端 | `feat/p3-frontend-experience`；`main=1c1194c`（未推送） |
| 本轮提交 | `e48b824` 检索+重建 / `39305e2` 性能+配置+评测脚本 / `3e0344d` 界面 / `f117891` 测试 |
| 门禁 | 单测 **258/258**；知识 IT **24/24**（隔离 clone）；E2E **78/78**（最终 JAR + 重建 dist） |
| 数据库 | V12 已上 `wxxm_test`（27 表 / 7 触发器 / 0 DEFINER 不符 / 893 单 383 附件未变） |

**下一轮入口**：`R76` 拒答（需要独立无答案集，≥30 条，人工确认不在库中）→ 再谈阈值；
P5 生成式回答必须先以本轮检索为证据来源。**>10 万片段**再评估 ANN（`ADR-0072` 已写触发条件）。

## 1. 本轮改了什么（按问题）

| # | 问题 | 修法 | 关键文件 |
|---|---|---|---|
| 1 | 候选按 `document_id` 截断 2000 | 主键游标**流式全量扫描**，Top-K 回表；`truncated` 可见 | `KnowledgeRetriever`、`KbChunkMapper` |
| 2 | 50k 慢（6.4 s）、ORDER BY 全表 filesort | `STRAIGHT_JOIN` + 只取 4 列 + 批量 2000 + 索引状态缓存 | 同上、`KnowledgeIndexStatusService` |
| 3 | 型号精确匹配 | `V12` 规范化列 + `DeviceModelNormalizer` + `scopeMatch` | `V12__…sql`、`DeviceModelNormalizer` |
| 4 | ALL 重建到不了 501 篇 | keyset 游标 + `remainingDocs` | `KnowledgeRebuildService`、`KbDocumentMapper` |
| 5 | 并发重建互标中断 | `uk_kb_run_single` 原子认领 | `V12`、`KbIndexRunMapper` |
| 6 | 崩溃残留 `status=1` | 心跳租约 + 超期回收成 `status=3` | 同上、`KbDocumentMapper#resetStaleIndexing` |
| 7 | 评测脚本跑不起来 | CLI 契约重写 + `--help` + 分母/指纹入报告 | `tools/eval/kb_eval.py`、`run-kb-eval.sh` |
| 8 | 管理页看不到索引状态（P2） | `KnowledgeIndexStatusPanel` + 一键重建 + 真实进度 | 前端组件 |
| 9 | 纯标题文档"已索引 0 片段"（P2） | 判 `status=3` + 具体原因 | `KnowledgeDocumentService` |
| 10 | 合并块页码恒 NULL（P2） | 首段页码填充 + 切片独立偏移 | `ChunkSplitter` |

## 2. Git 状态

| 项 | 值 |
|---|---|
| 起点 → 终点 | `7ea7a04` → 本轮 4 个提交 |
| 冻结面 | `git diff 9423db6..HEAD -- db/migrations/V1..V9` **空**；`scripts/` 未动 |
| 工作区 | 清洁（提交后） |

## 3. 数字（都是实测）

| 门禁 | 结果 |
|---|---|
| 后端单测 | **258/258** |
| 知识域集成 | **24/24**（隔离 clone `wxxm_it_p4r4`） |
| 隔离 E2E | **78/78**（0 failed / 0 flaky / 0 skip） |
| 50k 检索 | 2 GB 缓冲池 **P50 1.49 s / P95 1.69 s**（扫 50001 块）；128 MB 下 2.04/3.07 s |
| 60 条评测 | Recall@5 **0.8148**（分母 54）、nDCG@10 0.7136、拒答 3/6 |
| 共享库 | 全程 **893 单 / 383 附件 / 0 知识文档**（零写入） |

## 4. 环境（换机必读）

1. **MySQL 缓冲池必须 ≥ 1.5 × 知识库表体积**，否则 5 万块的检索会掉到 3 s 级。
   先跑 `bash db/scripts/check-db-capacity.sh <schema>`，再按 `db/mysql/my.ini.example` 配。
2. **克隆 schema 后要给 `wxxm_migrator` 补该 schema 的 8 项权限**，否则触发器（DEFINER=wxxm_migrator）
   会在业务写入时报 `TRIGGER command denied`——表现为业务 500，极易误判成代码 bug。本轮踩过。
3. 迁移账号平时锁定；V12 含 `ALTER TABLE`，执行前需临时 `GRANT ALTER`，跑完立即回收并锁回。
4. **升级到 V12 后必须跑一次全量重建**，历史文档的 `*_norm` 才会拿到精确值
   （`V12` 的 SQL 回填只处理大小写/空白/常见连字符）。

## 5. 已知边界（不要越界承诺）

| 边界 | 事实 |
|---|---|
| 拒答 | 6 条域外问题只拒 3 条；阈值**未改**；`matched=false` ≠ "知识库没有答案" |
| 规模 | 50k 可用（1.5 s）；**每次检索都读全部向量**（≈205 MB），>10 万块需要 ANN |
| 冷缓存 | 2 GB 缓冲池下首查约 1.9 s，之后稳定 1.5 s |
| PDF/DOCX | 有解析单测；**尚未进入检索质量评测集**（评测语料仍以 Markdown 为主） |
| OCR | 无文本层 PDF 判失败并提示"可能是扫描件" |
| 生成 | 没有 AI 回答；P5 才做，且必须以本轮检索为证据来源 |
| E2E 环境 | 用 `hashing`（非语义），UI 会显示"离线词法向量"——如实标注，不是缺陷 |

## 6. 下一轮建议顺序

1. `R76`：建独立无答案挑战集（≥30 条），再决定门控阈值；仍不建议本机跑 Cross-Encoder。
2. P5：生成式回答 + 引用卡，证据只能来自 `/knowledge/search` 与 `/knowledge/orders/{id}/suggest`。
3. 把知识文档纳入 PDF/DOCX 语料，重跑 60 条评测（当前只有 Markdown）。
4. `R75`：若需要按网点/品牌限制知识可见范围，加 `visibility` + 过滤（新迁移）。
5. `R69`：真实 ClamAV 仍缺引擎。

## 7. 交接检查清单

- [x] `mvn -o -B test` 258/258
- [x] 知识域 IT 24/24（隔离 clone）
- [x] `bash tools/e2e/run-e2e.sh` 78/78，隔离库无外溢
- [x] `kb_eval.py` 跑通并归档 `docs/test/eval/kb-eval-p4r4.json`
- [x] `vue-tsc --noEmit` 0 错；`vite build` 成功
- [x] V12 迁移：27 表 / 7 触发器 / 0 DEFINER 不符
- [ ] 真实 ClamAV（`R69`，需外部环境）
