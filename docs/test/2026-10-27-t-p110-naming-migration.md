# T-P110 命名迁移与引用一致性验证报告

- **日期**：2026-10-27 10:30 ~ 10:50 (GMT+8)
- **任务**：`T-P110`（依据 `ADR-0019`、`AGENTS.md §14`、`ADR-0020`）
- **性质**：文档与计划标识迁移。**未改业务代码、未改依赖、未改数据库、未动 `_reference/lims`**
- **结论**：自有旧标识 **0 遗留**；剩余命中全部为「上游证据 / 工具目录 / 引用旧名的元讨论」三类，逐条有理由

---

## 1. 方法与口径

**先盘点、后迁移**：不做全局替换。按五类模式扫描，再逐条判归属。

```bash
# 1) 表/字段名
grep -rnE '\bai_[a-z]' --include='*.md' .
# 2) 类名
grep -rnE '\bAi[A-Z][A-Za-z]*' --include='*.md' .
# 3) 包名
grep -rnE '\.ai\.' --include='*.md' .
# 4) 目录/路径
grep -rnE '(views|service|components)/ai/' --include='*.md' .
# 5) 独立词
grep -rnE '\bAI\b' --include='*.md' .
# 基线对比（修改前）
git grep -hE '<pattern>' 12bb25a -- '*.md' | wc -l
```

**计数口径**：下列数字是**命中行数**，不是"唯一标识数"（一行可能含多个标识）。比较前后时以同一命令为准。

## 2. 修改前扫描（基线 `12bb25a`）

| 模式 | 命中行 | 主要分布 |
|---|---:|---|
| `ai_*` | 13 | 审计 `04`(6)、`03`(3)、`design/01`(1)、`design/02`(1)、`design/04`(1)、`DECISIONS`(1) |
| `AiXxx` | 52 | 审计 `04`(28)、`02`(13)、`03`(4)、`01`(2)、`review`(1)、`TODO`(1)、`HANDOFF`(1)、`DECISIONS`(1)、`AGENTS`(1) |
| `.ai.` | 16 | 审计 `04`(12)、`01`(2)、`06`(1)、`design/01`(1) |
| `*/ai/` 路径 | 22 | `TODO`(6)、`design/01`(5)、`audit/04`(6)、`audit/02`(2)、`audit/01`(1)、`INDEX`(1)、`review`(1) |
| 独立词 `AI` | 54 | 审计 `00~06`(41)、`journal`(3)、`review`(1)、`TODO`(1)、`DECISIONS`(1)、`AGENTS`(1)、`INDEX`(1) |

> **重要口径修正**：`ai_*` 的原始命中里有 **9 处是 MySQL 排序规则 `utf8mb4_0900_ai_ci`**，属第三方正式名称，**不在迁移范围**。若不过滤，会误判为"命名不合格"。

## 3. 四类归属

| 类别 | 定义 | 本次数量 | 处置 |
|---|---|---:|---|
| **A 自有标识** | 本项目设计/维护的模块、路径、类、表、文档名 | **15** | **全部迁移** |
| **B 工具与上游** | `.workbuddy-ai/`、`_reference/lims`、审计中记录的上游 `ai/`、`AiController`、`ai_*`、`lims.ai.*` | 见 §5 | 保留，标注理由 |
| **C 自然语言/元讨论** | "AI 辅助诊断"式业务描述；说明"不再使用 AI 驱动"的引用 | 见 §5 | 保留 |
| **D 外部契约** | 已发布 API / 持久化表 / 公开配置 | **0** | 无（项目尚无代码与已发布接口） |

**D 类为 0 是本轮可以安全迁移的前提**：所有 `service/ai/*`、`views/ai/*` 都只是**计划路径**，没有任何调用方或已部署对象。

## 4. 迁移映射（15 项）

| # | 旧 | 新 | 位置 | 理由 |
|---:|---|---|---|---|
| 1 | `docs/audit/04-ai-rag-audit.md` | `docs/audit/04-knowledge-module-audit.md` | 文件名（`git mv`） | 文档名不得含 `ai`；新名描述"知识模块" |
| 2 | 标题「AI / RAG 链路考古」 | 「知识模块（RAG）链路考古」 | 该文档首行 | 同上；正文结论未改 |
| 3 | `AI / RAG 链路考古`（任务名） | `知识模块 / RAG 链路考古` | `TODO.md` T-P005 | 台账标签 |
| 4 | `views/ai/*` + 「AI 面板」 | `views/assistant/*` + 「助手面板」 | `TODO.md` T-P302 | 助手 = assistant |
| 5 | `service/ai/ChunkSplitter` | `service/knowledge/ChunkSplitter` | `TODO.md` T-P402 | 切块属知识库 |
| 6 | `service/ai/retrieval/` | `service/knowledge/retrieval/` | `TODO.md` T-P403 | 检索属知识库 |
| 7 | `service/ai/client/` | `service/model/client/` | `TODO.md` T-P501 | 模型接入属 model |
| 8 | `service/ai/router/` | `service/model/router/` | `TODO.md` T-P502 | 模型路由属 model |
| 9 | 「AI 业务辅助」+ `service/ai/assist/` | 「模型辅助与人工确认」+ `service/assistant/` | `TODO.md` T-P504 | 产出是"建议"，归 assistant |
| 10 | `AiAnswerVO` | `AssistantAnswerVO` | `TODO.md` T-P405 | **第二轮遗漏的自有类名**，本轮补迁 |
| 11 | 「…路线图/AI/UI/小程序」 | 「…路线图/知识助手/UI/小程序」 | `.workbuddy-ai/memory/INDEX.md` 新鲜度表 | 文档描述 |
| 12 | `.../service/ai/*`（歧义） | 上游 `_reference/lims/backend/.../service/ai/*` | 同上，导航表 | 原写法可能被误读为自有路径 |
| 13 | 「AI 组件族」 | 「助手组件族」 | `docs/review/01-architecture-review-r2.md §1.2` | 标签；路径仍保留上游 `components/ai/*` |
| 14 | 「叠加 AI 与现代化前端」 | 「叠加知识助手与现代化前端」 | `AGENTS.md §0` | 产品描述 |
| 15 | 技能中 2 处「AI」 | 「知识检索」 | `.agents/skills/reference-archaeology/SKILL.md` | 领域描述，避免与标识混淆 |

此外为可检索性做了 5 处**标注性修改**（非改名）：`docs/design/01-reuse-matrix.md` 的 A1/A3/A5/A6/F7 行首加「上游」，使"这是上游路径"在单行内自证，不再依赖表头声明。

## 5. 保留例外（逐条有理由）

### B 类：工具目录与上游证据

| 位置 | 保留内容 | 理由 |
|---|---|---|
| `.workbuddy-ai/memory/INDEX.md` | 目录名 | 工具约定路径，改名会导致记忆入口失效（`ADR-0019` 例外①） |
| `_reference/lims/**` | `ai/`、`AiController`、`ai_*`、`lims.ai.*` | 上游只读副本，**改了就失真**（`ADR-0019` 例外②） |
| `docs/audit/00,01,02,03,04,06` | 上述上游标识（多行，见 §6 统计） | 审计证据必须与真实代码一致；本文档已加命名说明，明确其非自有标识 |
| `docs/design/01-reuse-matrix.md` A1/A3/A5/A6/A7/F7 | 上游「原路径」列 | 复用矩阵的价值就在"原始路径可追溯"；现已在行首标「上游」 |
| `docs/review/01-architecture-review-r2.md` | `AiController`、`components/ai/*` | 评审引用上游证据 |

### C 类：自然语言与元讨论

| 位置 | 内容 | 理由 |
|---|---|---|
| `AGENTS.md §14`、`DECISIONS.md ADR-0019` | 「不再使用"AI 驱动"」 | 禁令本身必须引用被禁名称，否则无法执行 |
| `docs/review/…§10` | 「产品名去 `AI`」 | 决策表描述变更 |
| `TODO.md` T-P019 | 「产品名去"AI 驱动"」 | 已完成任务的证据摘要 |
| `docs/design/02-domain-model.md` v2 修订表 | `ai_suggestion` → `assistant_suggestion` | 变更记录，删除会丢失"改了什么" |
| `docs/design/04-knowledge-assistant-plan.md` v2 说明 | 同上 | 同上 |
| `docs/audit/06-round-1-report.md` C7 | 旧文件名 `04-ai-rag-audit.md` | 历史勘误记录，改掉会让勘误自相矛盾 |
| `docs/journal/2026-10-27-qi-round4-t-p110.md`、`HANDOFF.md §1`、`DECISIONS.md ADR-0019` | 变更记录中的旧名 | changelog 必须写"改了什么"；删掉就无法审计 |
| 审计正文中的「AI 会话」「AI 消息」等 | 业务描述 | 属自然语言概念（C），非标识 |

### D 类：外部契约

**无。** 项目尚无 `backend/` `frontend/` `db/` 代码，无已发布 API、无持久化表、无公开配置项。因此本轮不存在"改名破坏兼容性"的风险面。

## 6. 修改后复核

| 模式 | 修改前（行） | 修改后（行） | 变化说明 |
|---|---:|---:|---|
| `ai_*` | 13 | 13 | 全部为上游证据或变更记录；**自有 0** |
| `AiXxx` | 52 | 55 | 任务中的 `AiAnswerVO` 已迁移（-1）；但本轮新增的 journal 变更记录引用旧类名（+4），故总数上升 |
| `.ai.` | 16 | 16 | 全部为上游包路径 |
| `*/ai/` 路径 | 22 | 17 | `TODO` 6 行迁移（-6）；审计文档加命名说明（+1） |
| 独立词 `AI` | 54 | 52 | 自有标签迁移 6 处；命名说明与变更日志新增引用 4 处 |

> **口径**：以上"修改后"数字**排除本报告自身**（报告含新旧对照表，计入会自我污染）。统计命令统一为：
> `grep -rhE '<pattern>' --include='*.md' --exclude-dir=_reference --exclude-dir=.git --exclude-dir=.workbuddy --exclude='2026-10-27-t-p110-naming-migration.md' . | wc -l`
>
> **重要观察**：迁移后**总数不一定下降**——因为 changelog（journal/HANDOFF/DECISIONS）必须写出旧名才能说明"改了什么"。所以验收标准是**"自有活跃标识为 0"**，不是"grep 总数为 0"。任何声称"全仓零命中"的报告，要么删了历史，要么屏蔽了目录。

**自有标识清零的可复现证据**：

```bash
# 自有路径：排除审计文档、"上游/原路径"标注、本地记忆与本报告自身后应为空
grep -rnE '(views|service|components)/ai/' --include='*.md' . \
  --exclude-dir=_reference --exclude-dir=.git --exclude-dir=.workbuddy \
  --exclude='2026-10-27-t-p110-naming-migration.md' \
  | grep -v 'docs/audit' | grep -vE '上游|原路径|_reference'
# → 空

# 自有类名：排除 docs/（上游证据）、AiController（上游）与例外说明后应为空
grep -rnE '\bAi[A-Z][A-Za-z]*' --include='*.md' . \
  --exclude-dir=_reference --exclude-dir=.git --exclude-dir=.workbuddy \
  --exclude='2026-10-27-t-p110-naming-migration.md' \
  | grep -v '^./docs/' | grep -vE 'AiController|例外|不改'
# → 空

# 文件名：除工具目录外无 ai 命名文件
git ls-files | grep -E '(^|[-_/])ai([-_.]|$)' | grep -v '^\.workbuddy-ai/'
# → 空
```

## 7. 引用完整性

| 检查 | 结果 |
|---|---|
| 文件重命名的引用 | 8 处全部更新（`02`×1、`03`×3、`06`×2、`design/01`×1、`TODO`×1） |
| 旧文件名残留 | 仅 `06` C7 一处，**故意保留**（历史勘误）并在括号内注明新名 |
| 文档内路径 | 本轮改动文档无新增悬空链接；剩余"悬空"均为占位（`docs/<主题>`）或待建文件（`docs/api/api-spec.md` 等） |
| 任务编号 | `TODO.md` 与全仓文档使用集合一致，无孤儿编号 |
| 前端/后端/API/SQL/配置 | **不适用**：无代码、无接口、无表、无配置 |
| 权限配置 | 不适用 |
| 上游仓库 | `git -C _reference/lims status --porcelain` = 0 行，HEAD 仍 `f557e0c` |

## 8. 测试与构建

| 项 | 结果 | 说明 |
|---|---|---|
| 编译 / 单测 | **不适用（N/A）** | 本轮无源代码变更；项目仍无 `backend/`/`frontend/`。**不伪称为 PASS** |
| T-P109 spike 回归 | 未重跑 | 与本轮无交集（未改依赖、未改 spike 工程）；如需复跑：`D:\wxxm-spike\p109 && mvn -B test` |
| 文档门禁 | 见 §9 | 执行了预算、凭据、编号检查 |

## 9. 文档门禁结果

| 检查 | 结果 |
|---|---|
| 治理文件预算 | `AGENTS` 303/400、`STATUS` ~110/150、`TODO` 131/250、`HANDOFF` ~85/150、`DECISIONS` 216/300、`INDEX` 77/120 —— 全部合规 |
| 明文凭据 | 全仓 `grep` 无命中（本机 MySQL 口令字面值零出现）。**2026-10-27 T-P102 更正**：本行原文曾把该口令字面值写在此处，虽为"证明未出现"，实则构成二次泄露，已删除；今后此类检查只写"已扫描、零命中"，不复述被禁内容 |
| 任务编号一致性 | 文档与 `TODO.md` 双向差集为空 |
| 规模预算 | 本报告 ~150 行（≤400） |

## 10. 未决与后续约束

| # | 事项 | 处置 |
|---|---|---|
| U1 | 后续若引入第 3 方 OpenAPI 文档，API 路径命名需统一 | 约定：`/api/assistant/**`（助手）、`/api/knowledge/**`（知识库）、`/api/model/**`（模型管理）；**一旦对外发布即为外部契约，改名须先立 ADR** |
| U2 | `docs/audit/04` 正文中"后端不可编译（无 JDK17）"为**已被推翻的旧结论** | 已在文首加勘误指向 `06 §3.2 C3`；正文不改（审计只增不改） |
| U3 | 上游证据中的 `ai_*` 与新表名 `assistant_*` 的对应关系只记在 `design/01` A7 一行 | P1 建表时以 `design/02` 实体表为准，A7 仅作来源说明 |
