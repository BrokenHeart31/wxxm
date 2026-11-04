# STATUS.md · 当前可验证状态

> **只写“现在有效”的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-04 · 更新者：主理人 Agent（P4 首轮：知识库基础能力）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅ / **P2 已冻结**（代码冻结点 `9423db6`；`db/` 仅新增 V10 迁移，**未改 V1~V9**）/ P3 ✅ / P3.5 进行中 / **P4 首轮 ✅**（`T-P401`/`T-P402` 完成，`T-P403`/`T-P405` 部分） |
| 本轮交付（第九轮） | **知识库**：导入（PDF/DOCX/TXT/MD）→ 解析 → 结构分块 → 向量 → 检索（向量 + BM25 + RRF）→ 来源；V10 迁移 + `kb:read`/`kb:manage`；知识管理界面 |
| 仍未完成 | `T-P404` 评测集与指标；`T-P403` 压测选型；真实 embedding 模型接入；`T-P319`/`T-P306`/`T-P309`/`T-P314`/`T-P307` 遗留 |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；**PDFBox 2.0.31 / POI 4.1.2**（新增，`ADR-0070`）；Vue 3.5.44 |
| 后端工程 | `backend/`；端口 8081；**43/44 契约端点已实现**（唯一未实现：`POST /api/mini/auth/login`，属 `T-P701`） |
| 前端工程 | `frontend/`；`/knowledge` 列表+检索+导入、`/knowledge/:id` 详情；`vue-tsc` 0 错 |
| 契约版本【已核实】 | **`v2.5`**：端点 **44**、权限码 **37**；`api-spec` / `endpoints-knowledge.md` 哈希见 `docs/api/README.md` |
| RBAC 数据基线【已核实】 | `sys_role` 7 / `sys_menu` **40**（5 目录 + 35 权限行）/ `sys_role_menu` **118** / `sys_user` 5 |
| 数据库基线【已核实】 | **26 业务表**（24 + `kb_document`/`kb_chunk`）+ `flyway_schema_history` = 27 / 7 触发器 / 65 `CHECK` / `flyway` **11 行**（V10 `success=1`） |
| 演示数据【已核实】 | `wxxm_test` **893 单 / 383 附件 / 0 知识文档**（未导入演示知识）；隔离库 `wxxm_e2e_20261104` 1033 单 / 458 附件 |
| 分支 / 提交 | `feat/p3-frontend-experience`；远端 `main` 仍 = `1c1194c`（未推送） |

> **P2 冻结声明（仍然有效）**：`9423db6` 之后不得改 P2 业务规则与历史迁移。P4 只**新增** `V10__knowledge_base.sql`
> 与种子断言修正；`git diff 9423db6..HEAD -- db/migrations/V1..V9` 为空。

## 2. 环境矩阵【已核实·2026-11-04】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306；**无 `VECTOR` 类型**；`CHECK` 强制 | ✅/⚠️ |
| Node / pnpm | v24.21.0 / 11.28.5 | ✅ |
| **Embedding 模型** | **无**（Ollama 零模型；`ollama.com` 不可达） | ❌ `R72`：本机只能跑 `hashing` |
| **ClamAV** | 未安装；无 Docker；WSL 被拦 | ❌ `R69` |
| 浏览器 | Edge + playwright-core 1.64.1 | ✅ |
| 默认 shell `java` | 1.8.0_504 | ⚠️ 必须显式 `JAVA_HOME` |
| 读屏 | NVDA 未安装 | ❌ `T-P313`（`ADR-0063` 豁免） |

### 2.1 本地运行基线

| 项 | 值 |
|---|---|
| 应用库 / 测试库 | `wxxm`（0 表，未触碰）/ `wxxm_test`（`ADR-0050`） |
| 迁移 | `bash db/scripts/migrate.sh`（migrator 锁定态需先解锁扩权，见设计 32 §8） |
| 后端启动 | `java -jar target/*.jar --spring.profiles.active=dev --server.port=8081` |
| 附件存储 / 扫描 | `wxxm.attachment.root`；`scan.provider` 默认 `clamav`（未接即上传 503） |
| **知识库 embedding** | 默认 `ollama`（`bge-m3`/1024）；开发/测试显式 `hashing`（**非语义**，prod 下启动失败） |
| E2E | `bash tools/e2e/run-e2e.sh`（隔离 schema + `fake` 扫描 + `hashing` 向量） |

## 3. 测试基线（只写真实跑过的）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| **后端单测** | `cd backend && mvn -o -B test` | ✅ **232/232**（P4 +15：分块 6 / 向量与脱敏 6 / 解析 3） | `docs/test/2026-11-04-t401-t405-knowledge.md §G` |
| **后端集成（真库）** | `mvn -o -B -Pit test` | ✅ **266 执行：261 通过 + 5 skipped**（`KnowledgeIT` 11 全过；5 skip = 真实 ClamAV） | 同上 |
| **浏览器 E2E** | `bash tools/e2e/run-e2e.sh` | ✅ **77/77**（0 failed / 0 flaky / **0 skip** / rc=0；P4 +2） | `docs/test/e2e/p4-knowledge-e2e*.json` |
| 迁移（隔离库） | `DB_NAME=wxxm_t113 WXXM_ALLOW_ISOLATED=1 migrate.sh` | ✅ V1→V10；7 触发器 DEFINER 0 不匹配 | 本轮 `_logs/v10-migrate3.log` |
| 迁移（正式库） | `DB_NAME=wxxm_test migrate.sh` | ✅ V10 后 893/383 不变；二跑 `up to date` | 本轮 `_logs/v10-test-migrate.log` |
| 前端类型 / 构建 | `vue-tsc --noEmit` / `vite build` | ✅ 0 错；`KnowledgeView` gzip ≈5KB | 本轮命令输出 |
| 附件对账 | `tools/verify-attachments.sh` | ✅ 3 缺失（`R59`）/ 0 孤儿 / 0 不符 | 本轮命令输出 |
| 真实 ClamAV | `tools/clamav/run-live-test.sh` | ❌ 未执行（无引擎） | `R69` |

## 4. 本轮关键修订

| # | 修订 | 结果 |
|---|---|---|
| 1 | **知识库两表 + RBAC** | V10 新增 `kb_document`/`kb_chunk`；菜单 37→40、授权 111→118 |
| 2 | **解析/分块** | PDFBox/POI 真解析；章节父块 + 子块；表格独立；噪声标题过滤 |
| 3 | **向量与检索** | BLOB float32 + 余弦；BM25 + RRF；品牌/型号/类型硬过滤；阈值与 `matched` |
| 4 | **复用安全链** | 抽出 `ScanGate`（附件与知识共用），非 CLEAN 一律拒收 |
| 5 | **迁移可重放** | 种子断言改为"全新库严格、已有数据跳过业务空表断言" |
| 6 | **启动日志口径** | `schemaVersion` 改按 `installed_rank` 取（原 `MAX(version)` 字符串比较把 10 显示成 9） |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| `T-P404` / `T-P403` 压测 / `T-P319` / `T-P314` | 主理人 Agent | `docs/test/rag-eval.md`（未创建）、`backend/**`、`tools/cleanup-e2e-data.sh` | `backend/**` 本轮由同一 Agent 占用，已释放 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| **R72** | **本机无 embedding 模型**，实际用 `hashing` 词法向量 | "语义检索"在本机**未经验证**；同义词检索弱 | 有模型机器上 `WXXM_KB_EMBEDDING_PROVIDER=ollama` + 逐篇 `reindex`；`semantic=false` 已在 API/UI 标注 |
| **R73** | `T-P404` 评测集与指标未做 | 检索质量无量化基线，**不得**宣称"效果达标" | 下一轮 ≥50 条标注 + recall@5/nDCG@10 |
| **R74** | `T-P403` 缺压测选型 | 2 万块以上是否仍用 R1 无数据 | 1k/1万/5万块候选加载与 P95 实测 |
| **R75** | 知识库为全局资源，无网点维度 | 若将来要求"某网点专属知识"需加字段与过滤 | 新迁移 + `visibility`；本轮明确不做 |
| **R69** | 真实 ClamAV 未执行 | 真实检出能力未验证 | `tools/clamav/run-live-test.sh` |
| **R70** | 附件回滚清理并发窗口 | 极端下下载 404 | 已登记；不改数据模型 |
| **R71** | 病毒库过期默认判未就绪 | 离线环境上传 503 | 部署接 `freshclam` |
| **R59** | 3 个种子附件缺文件 | 演示下载 404 | `T-P309` |
| **R58** | 清理脚本漏删 `quote_item` | 清理后库不干净 | `T-P314` |
| **R57** | `attachment.biz_id` 多态 | 未来 id 重叠误判 | `T-P319` |
| **R56** | E2E 残留占演示库 | 演示看到 E2E 单 | `T-P314` 待授权 |
| **R68** | `_logs` 多轮产物 >1GB | 磁盘增长 | `ADR-0068` 策略；本轮未清理 |
| **R42/R50/R51/R46/R61~R67** | 与上轮相同，未变 | — | 见 `DECISIONS.md` 与相关报告 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **数据库** | `db/migrations/V10__knowledge_base.sql`、`db/seed/R__seed_reference.sql`（断言修正） |
| **后端** | `service/knowledge/{parse,chunk,embed,retrieval}/**`、`KnowledgeDocumentService`/`KnowledgeSearchService`/`KnowledgeIndexStore`/`Desensitizer`/`PromptInjectionDetector`、`controller/KnowledgeController`、`service/attachment/ScanGate`、`config/{KnowledgeConfig,KnowledgeProperties}` |
| **契约** | `docs/api/api-spec.md`（`v2.5`，44 端点）、**`endpoints-knowledge.md`**、`docs/api/README.md`（新哈希） |
| **前端** | `views/{KnowledgeView,KnowledgeDetailView}.vue`、`api/knowledge.ts`、`api/client.ts#postForm`、`router/routes.ts` |
| **测试** | **`docs/test/2026-11-04-t401-t405-knowledge.md`**、`docs/test/e2e/p4-knowledge-e2e*.json` |
| **设计决策** | `docs/design/32-knowledge-base.md`、`DECISIONS.md`（`ADR-0070`） |
| **治理** | `TODO.md`、`HANDOFF.md`、`docs/journal/2026-11-04-lead-p4-knowledge.md` |
