# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**第一轮 P0（2026-10-27）**。

---

## 0. 三十秒版

本轮把"上游 LIMS 考古 + 记忆体系重建 + 复刻蓝图"做完了，**没有写一行业务代码**。
下一轮第一件事：**`T-P101` 领域模型与状态机设计**（先做 `T-P016` 环境就绪）。
不要重新读 244MB 参考仓库——读 `docs/design/01-reuse-matrix.md` + `docs/design/02-domain-model.md` 就够开工。

---

## 1. 本轮具体完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | 环境与仓库基线（含 5 个真实陷阱） | `docs/audit/00-environment-baseline.md` |
| 2 | 后端考古（认证链、分层、状态机、判定引擎、报告、表地图） | `docs/audit/01-backend-audit.md` |
| 3 | 前端考古（动态路由、请求封装、令牌、组件、页面映射、7 项技术债） | `docs/audit/02-frontend-audit.md` |
| 4 | 数据库与测试考古（28 表、12 迁移、27 类/261 `@Test`、D-1~D-4 缺陷） | `docs/audit/03-data-and-test-audit.md` |
| 5 | AI/RAG 考古（结论：**词法 ngram 召回，不是向量语义检索**） | `docs/audit/04-ai-rag-audit.md` |
| 6 | 记忆体系审计（10 缺陷 + 根因 + 新体系） | `docs/audit/05-memory-system-audit.md` |
| 7 | 复用与迁移矩阵（29 项资产分级） | `docs/design/01-reuse-matrix.md` |
| 8 | 目标业务模型（角色/8 态状态机/实体/规则边界/异常分支） | `docs/design/02-domain-model.md` |
| 9 | 分阶段路线图（P0~P8，任务编号已入 `TODO.md`） | `docs/design/03-roadmap.md` |
| 10 | AI/RAG/双模型方案 | `docs/design/04-ai-rag-plan.md` |
| 11 | 现代 UI 与 Three.js 方案 | `docs/design/05-ui-3d-plan.md` |
| 12 | 小程序接入规划 | `docs/design/06-miniprogram-plan.md` |
| 13 | 记忆体系落地（本文件 + `STATUS`/`TODO`/`DECISIONS`/`INDEX`） | 根目录 + `.workbuddy-ai/` |
| 14 | 第一轮完成报告（含**文档冲突裁决**） | `docs/audit/06-round-1-report.md` |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | **`docs/p0-archaeology`**（由 `main` 切出，**未 push**） |
| 已提交 | 本轮全部文档（见 `git log --oneline -1`） |
| 未提交 | 无（收尾时 `git status --short` 已核对；如有残留，以该命令输出为准） |
| `_reference/lims` | **未改一字节**：`git status --porcelain` 0 行，HEAD 仍 `f557e0c` |
| 远程 | **不可用**（`git ls-remote` → HTTP 504），因此无远程分支、无 PR |

## 3. 测试真实运行情况（全部实跑，非文档转述）

| 命令 | 时间 | 结果 |
|---|---|---|
| `JAVA_HOME=D:\lims-tools\jdk-21.0.12.1+1 mvn -o -DskipTests compile` | 09:27 | ✅ **BUILD SUCCESS**（303 源文件，12.8s） |
| 同上 `mvn -o test` | 09:28 / 09:34 | ✅ **261/261 通过**（Failures 0 / Errors 0 / Skipped 0，23.5s；离线复跑同样通过） |
| `cd _reference/lims/frontend && npx vue-tsc --noEmit` | 09:21 | ✅ exit 0，0 行输出 |
| `npx vite build` | 09:29 | ✅ exit 0（12.5s）· 主包 gzip **413.13 kB** · `analysis` gzip 183.89 kB |
| `npm run lint` | 09:41 | ✅ exit 0，无输出 |
| `JAVA_HOME=jdk-11 mvn -o -DskipTests compile` | 09:21 | ❌ exit 1（`不支持发行版本 17`）——反证必须 ≥ JDK 17 |
| `bash scripts/preflight.sh` | 09:33 | 见 `docs/audit/06-round-1-report.md §4` 原始输出 |

> **重要修正**：上一版 `00-environment-baseline` 与 `03` 判定"后端不可编译/261 不可复验"，**本轮已推翻**——机器上有 `D:\lims-tools\jdk-21.0.12.1+1`（不在 PATH）。裁决过程见 `docs/audit/06-round-1-report.md §3.1`。

## 4. 未解决问题与风险（按优先级）

1. **`JAVA_HOME` 默认是 jdk-8** → 直接用 `mvn` 会失败并报"语法错误"假象。构建前必须显式指定 JDK 21（`docs/knowledge/2026-10-27-build-env.md`）。
2. **数据库 `wxxm` 已建好**（utf8mb4_0900_ai_ci），但**应用连接配置尚未创建** → P1 起服务前必须补 `backend/src/main/resources/application-dev.yml`（已 gitignore），凭据只写那里。
3. **后端固定 8081、前端固定 5174**（`ADR-0018`/`ADR-0010`）→ 文档、脚本、前端代理三处必须一致；**不得擅自 kill 8080 上的 LIMS 实例**。
4. **GitHub 504** → 本轮无法 push；网络恢复后由用户 `git push -u origin docs/p0-archaeology`。
5. **Git 身份为本轮临时设定**（`BrokenHeart31 / BrokenHeart31@users.noreply.github.com`），需用户确认或覆盖。
6. **Ollama 零模型** → AI 链路无法端到端验证；P4 前必须 `ollama pull`。
7. **5173 被他人项目占用** → 新前端固定 **5174**。
8. **上游文档含明文凭据** → 永不复制进本仓库（`AGENTS.md §12`）。

## 5. 明确没做的事（及原因）

| 没做 | 原因 |
|---|---|
| 任何业务代码、DDL、前端页面 | 本轮边界：审计与规划，禁止写业务代码 |
| 领域改名 / 批量字符串替换 | 禁止；且 GPL/许可与语义风险未知 |
| 安装 JDK 17 / MySQL / 拉模型 | 属改动本机环境，需用户授权（`T-P016`） |
| 端到端跑上游系统 | 环境不具备（无 JDK17/MySQL/模型） |
| 评估"代码复用率 %" | 无法给出诚实数字，只在 `01-reuse-matrix` 给机制级评级 |
| push 到远程 / 合并 main | 分支治理禁止 + 网络 504 |

## 6. 下一轮从哪开始（唯一入口）

| 项 | 值 |
|---|---|
| 任务编号 | **`T-P101` 领域模型与状态机设计**（若环境未就绪，先做 `T-P016`） |
| 必读（≤ 20 分钟） | `STATUS.md` → 本文件 → `DECISIONS.md`（只看 Accepted）→ `docs/design/02-domain-model.md` → `docs/design/01-reuse-matrix.md` |
| 直接改的文件 | 新建 `docs/design/07-domain-arch.md`、`docs/api/api-spec.md`；更新 `TODO.md`/`STATUS.md` |
| 参照的代码 | `_reference/lims/backend/src/main/java/com/lims/common/enums/SampleStatusTransition.java`（结构照搬，状态值域全部重设）、`_reference/lims/backend/src/main/java/com/lims/service/judge/JudgeEngine.java`（纯函数范式）、`_reference/lims/db/init/06_item_tables.sql`（唯一键与软删设计反例） |
| 完成定义 | ① 8 态枚举 + 四张白名单（正向/退回/回退/终态限制）落表；② 每态"可写字段矩阵"；③ 非法边清单 ≥ 10 条；④ 实体关系图与 8 张核心表字段草案；⑤ 与 `AGENTS.md §7` 无冲突；⑥ 文档内路径/编号可解析 |

## 7. 下一轮开工前必须知道的约束

1. **不假设有协作者**：默认单 Agent；文件所有权在 `STATUS.md §5` 声明后再改。
2. **证据分级强制**：任何结论前缀 `【已核实】/【文档记载-未复验】/【推断】/【待确认】`。
3. **状态值域不得照搬 S10~S90**：只继承"枚举 + 白名单 + 统一校验 + 审计留痕 + 终态限制"这套机制。
4. **AI 不得裁决**保修成立/报价/质检结论；规则与 AI 建议分字段存。
5. **单一 DDL 真相**：只保留迁移链，禁止 `init` 与 `migrations` 双轨（上游 D-1 的根因）。
6. **前端不引入 Tailwind + shadcn 与 Element Plus 并存**（结论见 `05-ui-3d-plan.md §2.3`），除非新 ADR 推翻。
7. **规模预算**：`STATUS` 150 / `TODO` 250 / `HANDOFF` 150 / `DECISIONS` 300 / `INDEX` 120 行，超限先归档。
8. **运行基线（唯一口径）**：库 `wxxm` @3306（utf8mb4_0900_ai_ci）· 后端 `:8081` + context-path `/api` · 前端 `:5174` 代理 `/api → 127.0.0.1:8081`。改任何一项必须三处同改并补 ADR。
