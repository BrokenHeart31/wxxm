# STATUS.md · 当前可验证状态

> **只写“现在有效”的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-04 · 更新者：主理人 Agent（**P5 一轮：生成式智能维修助手**）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅ / P2 已冻结（`9423db6`）/ P3 ✅ / P3.5 进行中 / P4 四轮 ✅ / **P5 一轮 🔵（生成闭环已通，双模型路由待第二轮）** |
| 本轮交付（第十三轮） | **工单内生成式维修助手**：`LlmProvider` + 本地 `qwen3:4b-instruct`；RAG 上下文组装（预算/去重/同文档限额）；结构化 JSON（schema 约束 + 严格校验）；**标签式引用绑定**（引用卡只由后端构造）；两层拒答；`model_call_log`（V13）；前端「智能助手」分区；`R76` 32 条无答案挑战集。报告 `docs/test/2026-11-04-p5-round1-assistant.md` |
| 任务状态 | `T-P501` ✅ / `T-P502` 🔵（本地超时/降级/无命中确定行为已测；**双模型路由属第二轮**）/ `T-P503` ✅ / `T-P504` 🔵（生成侧完成；**"采纳建议"未做**） |
| 仍未完成 | `R76` 拒答（挑战集已建、检索层拒答仅 12.5%）；`R69` 真实 ClamAV；`R75` 知识可见范围；OCR；`T-P306`/`T-P307`/`T-P309`/`T-P314`/`T-P319` |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；**Ollama 0.40.11 + bge-m3（embedding）+ qwen3:4b-instruct（生成）**；Vue 3.5.44 |
| 后端工程 | `backend/`；端口 8081；**48/49 契约端点已实现**（唯一未实现：`POST /api/mini/auth/login`，属 `T-P701`） |
| 前端工程 | `frontend/`；`/knowledge` 列表+检索+导入、`/knowledge/:id` 详情、工单详情 **「智能助手」（智能分析 + 资料检索）**；`vue-tsc` 0 错 |
| 契约版本【已核实】 | **`v2.8`**：端点 **49**、权限码 **38**（新增 `assistant:use`）、业务码 +`4701/4702`；哈希见 `docs/api/README.md` |
| RBAC 数据基线【已核实】 | `sys_role` 7 / `sys_menu` **41**（5 目录 + 36 权限行）/ `sys_role_menu` **123** / `sys_user` 5 |
| 数据库基线【已核实】 | **28 业务表** + `flyway_schema_history` / 7 触发器 / `flyway` **14 行**（V13 `success=1`，新增 `model_call_log`） |
| 演示数据【已核实】 | `wxxm_test` **893 单 / 383 附件 / 0 知识文档**（本轮只做迁移与只读核对）；E2E 隔离库 `wxxm_e2e_2026110402`（**V13**，已按 `ADR-0068` 显式重建） |
| 分支 / 提交 | `feat/p3-frontend-experience`；远端 `main` 仍 = `1c1194c`（未推送） |

> **P2 冻结声明（仍然有效）**：`9423db6` 之后不得改 P2 业务规则与历史迁移。
> 本轮 `git diff 9423db6..HEAD -- db/migrations/V1..V12` 为空；P4 的 V10~V12 与 P5 的 V13 都是**只新增**。

## 2. 环境矩阵【已核实·2026-11-04】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306；**无 `VECTOR` 类型** | ✅/⚠️ |
| Node / pnpm | v24.21.0 / 11.28.5 | ✅ |
| **Embedding 模型** | `bge-m3:latest`（1024 维，1.2 GB，digest `790764…`）；100% CPU | ✅ `R72` 关闭 |
| **生成模型** | **`qwen3:4b-instruct`**（4.0B / Q4_K_M / 2.5 GB / digest `0edcdef34593…`）；**CPU 7.4~7.6 tok/s**，单次分析 33~63 s | ✅ 可用（延迟已披露） |
| 硬件 | Ryzen 7 8745H（8C/16T）/ 13.8 GB RAM / 780M 集显（Ollama 不用） | ⚠️ 仅 CPU |
| ClamAV | 未安装；无 Docker；WSL 被拦 | ❌ `R69` |
| 浏览器 | Edge + playwright-core 1.64.1 | ✅ |
| 默认 shell `java` | 1.8.0_504 | ⚠️ 必须显式 `JAVA_HOME` |

### 2.1 本地运行基线

| 项 | 值 |
|---|---|
| 应用库 / 测试库 | `wxxm`（0 表）/ `wxxm_test`（`ADR-0050`，已 V13） |
| 迁移 | `bash db/scripts/migrate.sh`（迁移账号锁定态需先解锁，跑完立即锁回） |
| 后端启动 | `java -jar target/*.jar --spring.profiles.active=dev --server.port=8081` |
| 附件存储 / 扫描 | `wxxm.attachment.root`；`scan.provider` 默认 `clamav`（未接即上传 503） |
| 知识库 embedding | 默认 `ollama` + `bge-m3`（1024）；开发/测试 `hashing`（prod 启动失败） |
| **助手生成** | 默认 `ollama` + `qwen3:4b-instruct`（`WXXM_ASSISTANT_MODEL` 可覆盖）；开发/测试 `fake`（prod 启动失败） |
| 换生成模型 | 改 `wxxm.assistant.provider.ollama.model` 重启即可（**不影响索引**；生成与 embedding 配置分离） |
| E2E | `bash tools/e2e/run-e2e.sh`（隔离 schema + `fake` 扫描 + `hashing` 向量 + **`fake` 助手**） |
| 真实模型实测 | `bash tools/eval/assistant-live-test.sh`（隔离 schema + 真实 ollama + 真实生成，约 90 s） |
| 检索评测 | `bash tools/eval/run-kb-eval.sh`（隔离 schema，导入 22 篇 → 两阶段评测） |

## 3. 测试基线（只写真实跑过的）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| **后端单测** | `cd backend && mvn -o -B test` | ✅ **288/288**（+30：上下文预算 8 / 引用绑定 9 / 判定与注入 7 / Provider 6） | `docs/test/2026-11-04-p5-round1-assistant.md §H` |
| **助手集成（隔离 clone）** | `-Pit -Dtest=AssistantIT`（`wxxm_it_p5r1`） | ✅ **10/10** | 同上 |
| **真实模型 Provider** | `WXXM_ASSISTANT_LIVE=true -Pit -Dtest=AssistantLiveIT` | ✅ **3/3**（33352 ms / 225 token / digest 可读） | 同上 |
| **浏览器 E2E** | `bash tools/e2e/run-e2e.sh` | ✅ **80/80**（0 failed / 0 flaky / 0 skip；最终 JAR + 重建 dist，V13 隔离库） | `docs/test/e2e/*.json` |
| **挑战集校验** | `python tools/eval/verify-challenge-set.py` | ✅ 32 条 / 61 词 / **0 失效** | `docs/test/eval/challenge-verify.json` |
| **检索层拒答（bge-m3）** | `python tools/eval/kb_challenge_eval.py` | ⚠️ **拒答 4/32 = 12.5%**（误命中 28，全部有 top1 记录） | `docs/test/eval/kb-challenge-bge-m3-p5r1.json` |
| 迁移（正式库） | `DB_NAME=wxxm_test migrate.sh` | ✅ **V13** success；28 表 / 7 触发器 / 41 菜单 / 123 授权 | `_logs/`、本报告 §H |
| 前端类型 / 构建 | `vue-tsc --noEmit` / `vite build` | ✅ 0 错 | 本轮命令输出 |
| 真实 ClamAV | `tools/clamav/run-live-test.sh` | ❌ 未执行（无引擎） | `R69` |

## 4. 本轮关键修订

| # | 修订 | 结果 |
|---|---|---|
| 1 | **生成模型选型** | `qwen3:4b-instruct`（tag+digest 记录）；CPU 7.4~7.6 tok/s、33~63 s/次；不选 7B/thinking（内存与延迟不可接受） |
| 2 | **引用真实性** | 标签（K1..Kn）→ 本次候选集 → 真实 chunkId → 后端引用卡；伪造标签剔除并计数，全剔除标 `unverified` |
| 3 | **两层拒答** | 第一层无命中不调模型（`model_called=0` 可断言）；第二层 Prompt 硬规则 + 后端 `answerType` 判定 |
| 4 | **上下文预算** | 去重 / 同文档 ≤3 块 / 单块 >1200 字整块丢弃（不半句截断）/ 6000 字总预算 |
| 5 | **错误语义** | 模型不可用 `503+4701`、超时 `503+4702+Retry-After`；坏 JSON → `200+GENERATION_FAILED`（不伪装成功） |
| 6 | **隐私** | Prompt 不含客户姓名/手机号/地址/SN；`model_call_log` 不存 prompt 与 PII（21 列可核对） |
| 7 | **R76 数据基础** | 32 条挑战集（人工核对 61 个 absentTerms 全部 0 次出现）；实测检索层拒答仅 12.5%——证明拒答不能靠检索门控 |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| `T-P502`/`T-P504` 剩余部分 | 主理人 Agent | `backend/**`、`frontend/**` | 本轮结束即释放 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| **R76** | 检索层拒答 **4/32（12.5%）**；域外问题余弦仍 0.55~0.70；60 条集拒答 3/6 | `matched=false` 不能当"无答案"；可靠性依赖第二层 | 本轮**不改阈值**（不在"重设计 P4 检索算法"范围）；挑战集与评测脚本已交付，供后续标定 |
| **R77**（新） | 本地 4B 模型 CPU 33~63 s/次；JSON 偶发不合 schema | 交互等待长；偶发 `GENERATION_FAILED` | 界面明示 30~90 s 与重试；结构化重试 1 次；第二轮云端 Provider 兜底 |
| **R78**（新） | 对话不持久化（无 `assistant_conversation`） | 刷新即失历史；无法审计问答全文 | 本轮显式边界（`ADR-0073 §6`）；保存对话需先过产品设计与权限模型 |
| R74 | ✅ 已闭环（P4 四轮） | — | — |
| R72/R73 | ✅ 已关闭 | — | — |
| R75 | 知识库无网点维度 | 若要求网点专属知识需加字段 | 明确不做 |
| R69 | 真实 ClamAV 未执行 | 真实检出能力未验证 | `tools/clamav/run-live-test.sh` |
| R70/R71/R59/R58/R57/R56/R68/R42/R50/R51/R46/R61~R67 | 与上轮相同，未变 | — | 见 `DECISIONS.md` 与相关报告 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **数据库** | `db/migrations/V13__assistant_model_call_log.sql`、`db/seed/R__seed_reference.sql`（断言 41/123） |
| **后端** | `service/model/**`（Provider/异常/请求响应）、`service/assistant/**`（ContextBuilder/Prompt/Answer/CitationBinder/Service）、`config/{AssistantProperties,AssistantConfig}`、`controller/AssistantController`、`entity/ModelCallLog`、`mapper/ModelCallLogMapper`、`vo/AssistantAnalyzeVO`、`dto/AssistantAnalyzeRequest` |
| **契约** | `docs/api/api-spec.md`（`v2.8`，49 端点 / 38 权限码）、**`docs/api/endpoints-assistant.md`**、`docs/api/README.md` |
| **前端** | `components/domain/RepairAssistantPanel.vue`、`api/assistant.ts`、`views/OrderDetailView.vue`（「智能助手」分区） |
| **评测 / 实测** | `docs/eval/kb-challenge-queries.json`（32 条）、`tools/eval/{verify-challenge-set.py,kb_challenge_eval.py,assistant-live-test.sh}`、`docs/test/eval/{challenge-verify,kb-challenge-bge-m3-p5r1}.json` |
| **设计与决策** | **`docs/design/35-repair-assistant.md`**、`DECISIONS.md`（`ADR-0073`） |
| **测试报告** | **`docs/test/2026-11-04-p5-round1-assistant.md`**（A~I 九节） |
| **治理** | `TODO.md`、`HANDOFF.md`、`docs/journal/2026-11-04-lead-p5-assistant.md` |
