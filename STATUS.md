# STATUS.md · 当前可验证状态

> **只写“现在有效”的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-04 · 更新者：主理人 Agent（P4 **四轮修复**：7 项 P1 + P2 索引管理与文档质量）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅ / **P2 已冻结**（代码冻结点 `9423db6`；`db/` 仅新增 V10~V12 迁移，**未改 V1~V9**）/ P3 ✅ / P3.5 进行中 / **P4 二轮 ✅ / 三轮审测 ✅ / 四轮修复 ✅** |
| 本轮交付（第十二轮） | **审测问题集中修复**：7 项 P1 全修（候选全量扫描 / 主键驱动扫描 / 型号规范化 / keyset 全量重建 / 原子认领 / 租约恢复 / 评测脚本）+ P2（索引状态面板、纯标题文档、页码、PDF-DOCX 测试）。50k：**扫描 50001 块、P95 1.69 s**；E2E **78/78**。见 `docs/test/2026-11-04-p4-round4-fix.md` |
| 任务状态 | `T-P401` ✅ / `T-P402` ✅ / `T-P403` ✅（候选/重建/性能已修，见 `ADR-0072`）/ `T-P404` ✅（脚本可复跑、口径已显式）/ `T-P405` 🔵（生成侧属 P5） |
| 仍未完成 | `R76` 拒答（需独立无答案集）；`R69` 真实 ClamAV；`R75` 知识可见范围；OCR；`T-P319`/`T-P306`/`T-P309`/`T-P314`/`T-P307` |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；PDFBox 2.0.31 / POI 4.1.2；**Ollama 0.40.11 + bge-m3**；Vue 3.5.44 |
| 后端工程 | `backend/`；端口 8081；**47/48 契约端点已实现**（唯一未实现：`POST /api/mini/auth/login`，属 `T-P701`） |
| 前端工程 | `frontend/`；`/knowledge` 列表+检索+导入、`/knowledge/:id` 详情、**工单详情「维修资料」分区**；`vue-tsc` 0 错 |
| 契约版本【已核实】 | **`v2.6`**：端点 **48**、权限码 **37**；`api-spec` / `endpoints-knowledge.md` 哈希见 `docs/api/README.md` |
| RBAC 数据基线【已核实】 | `sys_role` 7 / `sys_menu` **40**（5 目录 + 35 权限行）/ `sys_role_menu` **118** / `sys_user` 5 |
| 数据库基线【已核实】 | **27 业务表** + `flyway_schema_history` / 7 触发器 / `flyway` **13 行**（V12 `success=1`，新增规范化列与重建租约/游标列） |
| 演示数据【已核实】 | `wxxm_test` **893 单 / 383 附件 / 0 知识文档**（本轮零写入）；E2E 隔离库 `wxxm_e2e_2026110402`（V12） |
| 分支 / 提交 | `feat/p3-frontend-experience`；远端 `main` 仍 = `1c1194c`（未推送） |

> **P2 冻结声明（仍然有效）**：`9423db6` 之后不得改 P2 业务规则与历史迁移。P4 只**新增** `V10__knowledge_base.sql`、
> `V11__kb_index_run.sql` 与种子断言修正；`git diff 9423db6..HEAD -- db/migrations/V1..V9` 为空。

## 2. 环境矩阵【已核实·2026-11-04】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306；**无 `VECTOR` 类型**；`CHECK` 强制 | ✅/⚠️ |
| Node / pnpm | v24.21.0 / 11.28.5 | ✅ |
| **Embedding 模型** | **`bge-m3:latest`**（1024 维，F16，1.2 GB，digest `790764642607…`）；**100% CPU**（780M 集显未用） | ✅ `R72` 关闭 |
| 模型性能 | 冷启动 3.0s；单条 300~450ms；批量 16 条 6.4s；22 篇重建 8.3s | ✅ 可用 |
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
| **知识库 embedding** | 默认 `ollama` + `bge-m3`（1024）；开发/测试显式 `hashing`（**非语义**，prod 下启动失败） |
| 换模型 | 改配置 → `POST /knowledge/reindex {"scope":"STALE"}` → 轮询 → `index-status` 确认 `consistent=true` |
| E2E | `bash tools/e2e/run-e2e.sh`（隔离 schema + `fake` 扫描 + `hashing` 向量） |
| 检索评测 | `bash tools/eval/run-kb-eval.sh`（隔离 schema，导入 22 篇 → 两阶段评测） |

## 3. 测试基线（只写真实跑过的）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| **后端单测** | `cd backend && mvn -o -B test` | ✅ **258/258**（四轮 +15：候选覆盖/规范化/解析/越界回归） | `docs/test/2026-11-04-p4-round4-fix.md` §I |
| **后端集成（真库）** | `mvn -o -B -Pit test -Dtest=Knowledge*,...` | ✅ **知识域 24/24**（隔离 clone `wxxm_it_p4r4`；全量套件本轮未在共享库复跑，原因见报告 §I.2） | 同上 |
| **浏览器 E2E** | `bash tools/e2e/run-e2e.sh` | ✅ **78/78**（0 failed / 0 flaky / 0 skip；最终 JAR + 重建后的前端 dist，V12 隔离库） | `docs/test/e2e/p4r4-e2e*.json` |
| **检索评测** | `python tools/eval/kb_eval.py --mode eval` | ✅ bge-m3 **Recall@5 0.8148 / nDCG@10 0.7136**（分母 54；拒答 3/6） | `docs/test/eval/kb-eval-p4r4.json` |
| 迁移（隔离库） | `DB_NAME=wxxm_t113 WXXM_ALLOW_ISOLATED=1 migrate.sh` | ✅ V1→V11；7 触发器 DEFINER 0 不匹配 | `_logs/v11-t113.log` |
| 迁移（正式库） | `DB_NAME=wxxm_test migrate.sh` | ✅ **V12** success；27 表 / 7 触发器 / 0 DEFINER 不符；893/383 不变 | `_logs/` |
| 前端类型 / 构建 | `vue-tsc --noEmit` / `vite build` | ✅ 0 错 | 本轮命令输出 |
| 真实 ClamAV | `tools/clamav/run-live-test.sh` | ❌ 未执行（无引擎） | `R69` |

## 4. 本轮关键修订

| # | 修订 | 结果 |
|---|---|---|
| 1 | **真实 embedding** | `/api/embed` 批量 + 五类失败分类 + 维度/数值校验；模型 digest 入库 |
| 2 | **模型一致性** | `model_id + dimension` 下推到检索 SQL；`staleDocs`/`warning` 明示覆盖空窗 |
| 3 | **重建可恢复** | `kb_index_run`（V11，只建表）+ 异步逐篇事务 + `STALE` 续做 + 幽灵任务标记 |
| 4 | **门控重做** | 归一化 BM25 不再当门限；改 `cos≥0.55 或 IDF 覆盖率≥0.18`（评测标定） |
| 5 | **工单维修资料** | 上下文来自工单、服务端脱敏、`OrderAccessGuard` 校验、只检索不生成 |
| 6 | **修复真实缺陷** | 512 字节截断误判 UTF-8（22 篇里 16 篇被拒）；文本解析静默替换坏字节 |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| `R74` 压测 / `T-P319` / `T-P314` | 主理人 Agent | `docs/test/`（压测报告待建）、`backend/**` | `backend/**` 本轮由同一 Agent 占用，已释放 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| **R74** | ✅ **已闭环**：候选改全量流式扫描（50k 扫 50001 块）；1k/10k/50k = 0.10/0.38/1.49 s（2 GB 缓冲池），P95 1.69 s；容量公式与核对脚本已交付 | 每次检索读全部向量（≈205 MB）是精确检索固有成本 | >10 万块时评估 ANN（`ADR-0072` 已写触发条件） |
| **R76** | 拒答仍 3/6；门控阈值**未改**（6 条样本不足以定阈值）；已确认不引入 Cross-Encoder | `matched=false` 只能读作"未达下限" | 建独立无答案集（≥30 条）后再定阈值 |
| **R72** | ~~本机无 embedding 模型~~ | — | ✅ 已关闭：bge-m3 已安装并全量重建 |
| **R73** | ~~评测集未做~~ | — | ✅ 已关闭：60 条标注 + 两套指标 |
| **R75** | 知识库为全局资源，无网点维度 | 若要求"某网点专属知识"需加字段与过滤 | 新迁移 + `visibility`；本轮明确不做 |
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
| **数据库** | `db/migrations/V10__knowledge_base.sql`、**`V11__kb_index_run.sql`**、`db/seed/R__seed_reference.sql` |
| **后端** | `service/knowledge/{parse,chunk,embed,retrieval}/**`、`Knowledge{Document,Search,IndexStatus,Rebuild,OrderSuggestion}Service`、`KnowledgeIndexStore`、`controller/KnowledgeController`、`config/{KnowledgeConfig,KnowledgeProperties}` |
| **契约** | `docs/api/api-spec.md`（`v2.6`，48 端点）、`endpoints-knowledge.md`（10 端点）、`docs/api/README.md` |
| **前端** | `views/{KnowledgeView,KnowledgeDetailView,OrderDetailView}.vue`、`components/domain/KnowledgeAssistantPanel.vue`、`api/knowledge.ts` |
| **评测** | `docs/eval/kb-corpus/`（22 篇 + `manifest.json`）、`docs/eval/kb-queries.json`（60 条）、`tools/eval/{kb_eval.py,run-kb-eval.sh}`、`docs/test/eval/*.json` |
| **测试报告** | **`docs/test/2026-11-04-t403-2-real-embedding.md`**、**`docs/test/2026-11-04-t404-retrieval-eval.md`** |
| **三轮审测** | **`docs/review/10-p4-round3-independent-audit.md`**（A~I 九节 + P0/P1/P2/P3 清单）、`docs/test/perf/r74/*.json`、`docs/test/eval/{recompute-bge-m3,r76-ab}.json`、`docs/test/p4r3/flow.json`、`docs/test/screenshots/p4r3/*.png` |
| **四轮修复** | **`docs/test/2026-11-04-p4-round4-fix.md`**（A~J）、`docs/test/perf/p4r4/summary.json`、`docs/test/eval/kb-eval-p4r4.json`、`docs/test/e2e/p4r4-e2e*.json`、`docs/test/screenshots/p4r4/kb-index-status.png`、`db/mysql/my.ini.example`、`db/scripts/check-db-capacity.sh`、`docs/design/34-mysql-capacity-baseline.md` |
| **设计决策** | `docs/design/33-embedding-migration.md`、`DECISIONS.md`（`ADR-0071`） |
| **治理** | `TODO.md`、`HANDOFF.md`、`docs/journal/2026-11-04-lead-p4-embedding-eval.md` |
