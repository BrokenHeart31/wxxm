# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**T-P110 命名迁移（2026-10-27）**。

---

## 0. 三十秒版

`T-P110` 完成：自有 `ai` 标识 **0 遗留**，15 项迁移，审计文档改名，引用全部更新；剩余命中都是上游证据/工具目录/引用旧名的元讨论，逐条有理由。
**下一轮唯一任务：`T-P101` 领域模型与状态机设计（v2 四张边表）。** 不要再纠结命名或技术栈。

---

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | 命名迁移清单与前后统计、例外理由 | `docs/test/2026-10-27-t-p110-naming-migration.md` |
| 2 | 审计文档改名：`04-ai-rag-audit.md` → `04-knowledge-module-audit.md`（标题同步 + 命名说明 + 勘误） | `docs/audit/` |
| 3 | 8 处文件引用更新（`02`/`03`×3/`06`×2/`design/01`/`TODO`） | 见报告 §7 |
| 4 | 计划路径迁移：`views/ai`→`views/assistant`、`service/ai/*`→`service/{knowledge,model,assistant}/*` | `TODO.md` |
| 5 | **补齐第二轮遗漏**：`AiAnswerVO` → `AssistantAnswerVO` | `TODO.md` T-P405 |
| 6 | `AGENTS.md §14` 增补接口路径约定（`/api/assistant|knowledge|model/**`） | `AGENTS.md` |
| 7 | `ADR-0019` 增补执行结果 | `DECISIONS.md` |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | `docs/p0-archaeology`（**未 push**，GitHub 504） |
| 已提交 | 见 `git log --oneline -1` |
| 未提交 | 收尾时应为 0；以 `git status --short` 为准 |
| `_reference/lims` | **0 改动**，HEAD `f557e0c` |

## 3. 测试真实运行情况

| 命令/检查 | 结果 |
|---|---|
| 编译 / 单元测试 | **N/A**——本轮无源代码变更，项目仍无 `backend/`/`frontend/`；**未伪称通过** |
| 文档门禁（预算/凭据/编号/链接） | ✅ 全过（报告 §9） |
| 自有标识清零复核（4 条 grep） | ✅ 全部为空（报告 §6） |
| T-P109 spike 回归 | 未重跑（未改依赖/未改 spike）；如需：`cd D:\wxxm-spike\p109 && mvn -B test` |

## 4. 未解决问题与风险

1. **API 路径契约尚未产生**：`/api/assistant|knowledge|model/**` 只是约定；一旦对外发布，改名须先立 ADR。
2. **上游证据与新表名的对应**只记在 `design/01` A7 一行；P1 建表以 `design/02` 为准。
3. `docs/audit/04` 正文"后端不可编译"是被推翻的旧结论，已在文首加勘误（正文不改）。
4. `java`/`JAVA_HOME` 默认仍是 jdk-8；构建前必须显式指 JDK 21。
5. 本机 `SERVER__PORT` 会覆盖 `server.port`；启动前 `unset`。
6. GitHub 504；Git 身份仍是临时设定。
7. Ollama 零模型（B 档前需 `ollama pull`）。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| 领域建模 / DDL / 业务代码 | 本轮只做命名迁移 |
| 修改依赖版本 | 禁止项；`T-P109` 已定栈 |
| 改 `_reference/lims` | 上游只读证据 |
| 重写审计历史结论 | 只加命名说明与勘误，不改结论 |
| 删除"AI 辅助诊断"类业务描述 | 属自然语言概念（C 类），不要求删 |

## 6. 下一轮从哪开始（唯一入口）

| 项 | 值 |
|---|---|
| 任务编号 | **`T-P101`** 领域模型与状态机设计（v2） |
| 必读（≤20 分钟） | `docs/design/02-domain-model.md`（v2 全文）→ `docs/review/01-architecture-review-r2.md §2` → `DECISIONS.md ADR-0021/0022/0023/0024` |
| 参照代码（只读） | `_reference/lims/backend/.../common/enums/SampleStatusTransition.java`（结构）、`.../service/judge/JudgeEngine.java`（纯函数形态） |
| 产出 | `docs/design/07-domain-arch.md`、`docs/api/api-spec.md` |
| 完成定义 | ① 8 态 + `VALID/RETURN/ROLLBACK/EXCEPTION` 四张白名单落表；② 每态"可写字段矩阵"；③ 非法边 ≥12 条（含 NFF 前置不满足）；④ 8 张核心表字段草案（含报价版本/配件台账/售后事件/报告快照）；⑤ 与 `AGENTS.md §7` 无冲突；⑥ 文档内路径/编号可解析 |
| 之后 | `T-P102` 单一迁移链（含 `wxxm_test`）→ `T-P103` 契约 → `T-P104/105` 骨架 |

## 7. 下一轮开工前必须知道的约束

1. **命名**：自有标识用 `assistant`/`model`/`knowledge`，禁 `ai`；例外只有 `.workbuddy-ai/` 与上游 `ai/`、`AiController`、`ai_*`。
2. **状态机四张边表不得合并**；取消/NFF 走 `EXCEPTION`，不是 `VALID`。
3. **终态不复活**：已交付/已取消的后续问题走 `after_sales_case`。
4. **模型不裁决**：保修/报价/质检/库存只落 `assistant_suggestion`。
5. **单一 DDL 真相**：只保留迁移链；逻辑删除用 `deleted_at`。
6. **构建**：`JAVA_HOME=D:\lims-tools\jdk-21.0.12.1+1`；分页必须带 `mybatis-plus-jsqlparser`；`@EnableMethodSecurity` 必须显式。
7. **运行基线**：库 `wxxm` · 后端 8081 · 前端 5174 · 测试库 `wxxm_test`（待建）。
8. **规模预算**：STATUS 150 / TODO 250 / HANDOFF 150 / DECISIONS 300 / INDEX 120 行。
