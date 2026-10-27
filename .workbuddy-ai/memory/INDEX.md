# INDEX.md · 记忆入口（唯一）

> **新 Agent 的第一个动作是读这一页，不是读 244MB 参考仓库。**
> 本页只做导航，不复制正文。规模预算 ≤ 120 行。

---

## 1. 五分钟上手（按顺序，读完即止）

| # | 读什么 | 为什么 |
|---|---|---|
| 1 | `STATUS.md` §1~§3 | 现在什么状态？测试基线？有哪些阻塞？ |
| 2 | `HANDOFF.md` §6 | 上一轮停在哪？下一轮第一件事？（当前是 `T-P109` spike） |
| 3 | `docs/review/01-architecture-review-r2.md` 的 §0 判决表 | 哪些方案被推翻了？为什么？ |
| 3 | `DECISIONS.md`（只看 `Status: Accepted`） | 有哪些不能违反的约束？ |
| 4 | `TODO.md`（只找本轮任务 ID） | 依赖满足吗？改哪些文件？验收标准？ |
| 5 | `AGENTS.md` §7 / §10 / §14 | 状态机、模型边界、测试门禁、命名规范 |

**读不出来就说明没读懂，不要开工。**

## 2. 文件地图与新鲜度

| 文件 | 职责（唯一权威） | 最后更新 | 预算 |
|---|---|---|---|
| `AGENTS.md` | 长期规则、纪律、权限边界、流程 | 2026-10-26 | 400 行 |
| `STATUS.md` | 当前可验证状态、测试基线、风险 | **2026-10-27** | 150 行 |
| `TODO.md` | 活跃任务台账（ID/依赖/文件/验收） | **2026-10-27** | 250 行 |
| `HANDOFF.md` | 最近一次交接 | **2026-10-27** | 150 行 |
| `DECISIONS.md` | 现行有效决策（ADR，含 Status） | **2026-10-27** | 300 行 |
| `.workbuddy-ai/memory/INDEX.md` | 本页：导航与新鲜度 | **2026-10-27** | 120 行 |
| `docs/audit/00~05` | 上游 LIMS 考古（只增不改） | 2026-10-26/27 | 单篇 ≤ 600 行 |
| `docs/audit/06-round-1-report.md` | 第一轮完成报告 + 冲突裁决 | 2026-10-27 | ≤ 600 行 |
| `docs/review/01-architecture-review-r2.md` | **第二轮独立评审（含推翻项）** | **2026-10-27** | ≤ 600 行 |
| `docs/design/01~07` | 复用矩阵/业务模型/路线图/知识助手/UI/小程序/**领域架构（状态机/表/不变量）** | **2026-10-27** | 单篇 ≤ 600 行 |
| `docs/api/api-spec.md` | 接口契约（唯一权威，27 端点 + 错误码） | **2026-10-27** | 单篇 ≤ 600 行 |
| `docs/governance/*` | 启动/收尾清单、日记与交接模板 | 2026-10-26 | — |
| `docs/journal/` | 每轮过程、踩坑、可复用结论 | **2026-10-27** | 单篇 ≤ 200 行 |
| `docs/test/` | 测试与验证证据（含 T-P109 spike 报告） | **2026-10-27** | 单篇 ≤ 400 行 |
| `docs/knowledge/` | 已验证的选型/口径/模板 | **2026-10-27** | 单篇 ≤ 300 行 |
| `.agents/skills/` | 可复用操作技能 | **2026-10-27** | 单篇 ≤ 300 行 |
| `docs/archive/` | 冻结历史（归档后才存在） | — | — |
| `_reference/lims/` | 上游只读副本（**gitignore，禁止提交**） | 固定 `f557e0c` | — |

## 3. 我要做 X → 读这些

| 我要做的事 | 先读（按序） | 再读代码 | 注意 |
|---|---|---|---|
| 设计/修改状态机 | **`design/07-domain-arch.md §3`（定稿：动作码 + 四张边表）** → `AGENTS.md §7.1` | `_reference/lims/.../SampleStatusTransition.java` | 四张表**不得合并**；入口是 `action` 不是 `targetStatus`（`ADR-0031`） |
| 写规则判定（保修/质检） | `design/02-domain-model.md` §5 → `AGENTS.md §7.2` | `.../service/judge/JudgeEngine.java` | 纯函数、`BigDecimal.compareTo`、闭集外 fail-loud |
| 建表 / 改表 | **`design/07-domain-arch.md §5`（23 表字典）** → `AGENTS.md §9` → `ADR-0006/0007/0017/0033/0035` | `db/migrations/V*.sql` | 单一迁移链；`deleted_at`；幂等 + 自检；**库 `wxxm`@3306 utf8mb4_0900_ai_ci** |
| 起后端 / 连数据库 | `AGENTS.md §6` → `ADR-0020`（技术栈）→ `docs/knowledge/2026-10-27-build-env.md §6/§7` | `D:\wxxm-spike\p109`（仓库外参考） | 端口 **8081**；库 **`wxxm`**；`JAVA_HOME` 指 JDK21；**先 `unset SERVER__PORT`** |
| 做认证 / 权限 | `AGENTS.md §6.2` → `ADR-0011` | `.../config/SecurityConfig.java`、`.../security/` | 401/403 必须真状态码；数据权限要自建 |
| 做前端路由/菜单 | `design/05-ui-3d-plan.md` §3 → `ADR-0009` | `frontend/src/router/*` | 显式注册表；catch-all 最后；404→403 |
| 接知识助手 / 做 RAG | `design/04-knowledge-assistant-plan.md` → `ADR-0012`/`ADR-0026` | 上游 `_reference/lims/backend/.../service/ai/*`、`.../mapper/GbClauseMapper.xml` | 现状是词法召回；先建评测集；原生 VECTOR 不可用 |
| 做小程序 | `design/06-miniprogram-plan.md` → `ADR-0015` | — | P7 前不动手 |
| 评估要不要 3D | `design/05-ui-3d-plan.md` §5 → `ADR-0014` | — | 三场景之外一律不做 |
| 接手/交接 | `HANDOFF.md` → `docs/governance/START-CHECKLIST.md` | — | 先跑 `scripts/preflight.sh` |
| 判断"某方案要不要改" | `docs/review/01-architecture-review-r2.md` §0 判决表 | — | 先看是否已被推翻，别重复讨论 |

## 4. 已知的坑（一条一行，别再踩）

1. 上游 `db/init` 缺 `void_status`（V8 才有）→ 双轨 DDL 必然腐化 → 只用迁移链。
2. 上游 `deleted=BIGINT` 存行自身 id，实体却是 `Integer`，且**禁止** `baseMapper.delete()`（无强制）→ 改 `deleted_at`。
3. `from_status/to_status` 无法区分"退回"与"回退"，必须靠 `event_type`。
4. `mvn compile` 在 JDK 8 下报的是**乱码语法错误**，真因是版本（JDK 11 会明确说 `不支持发行版本 17`）→ 别被编码假象误导。
5. 前端 `MainLayout` 的 `keydown` 监听未移除（上游潜伏 bug）→ 新代码用 `useEventListener`。
6. 上游"261 项单测通过"是**文档记载**，本轮无法复跑（无 JDK17）→ 引用必须带前缀。

## 5. 证据分级（引用任何结论前先看）

| 前缀 | 含义 | 能怎么用 |
|---|---|---|
| `【已核实】` | 本轮命令/真实代码可复现 | 可作事实 |
| `【文档记载-未复验】` | 仅见历史文档 | 只能作线索，**不得**当前提 |
| `【推断】` | 有依据的推理 | 必须写依据 |
| `【待确认】` | 需用户/外部条件 | 不得自行选一个当真相 |

冲突裁决顺序：`实际代码/可复现验证` > `本轮命令输出` > `DECISIONS 现行` > `STATUS` > `HANDOFF` > `journal/knowledge` > 历史总览。
