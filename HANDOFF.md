# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**第二轮（架构评审，2026-10-27）**。

---

## 0. 三十秒版

第二轮**没有写代码**，做的是"反方评审 + 方案修订"。结论：第一轮考古可靠，但**三个关键假设站不住**——技术栈已 EOL、报告引擎被误判、NFF 分支没有边。
下一轮**第一件事是 `T-P109` 技术栈 spike**（Boot 4.1 + MP 3.5.17），通过后才进 `T-P101` 领域建模。**不要**跳过 spike 直接写代码。

---

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | 独立架构评审（13 条判决、含推翻项） | `docs/review/01-architecture-review-r2.md` |
| 2 | 业务模型 v2（四张边表 + 售后事件 + 报价版本 + 配件台账 + 诊断修订 + 高危权限） | `docs/design/02-domain-model.md` |
| 3 | 路线图重组为 A/B/C 三档交付（技术顺序 ≠ 交付优先级） | `docs/design/03-roadmap.md §0` |
| 4 | 知识助手方案 v2（命名、R0/R1/R2 三档、模型适配归一化、5 个缺失环节） | `docs/design/04-knowledge-assistant-plan.md` |
| 5 | UI/3D 方案 v2（A 档不引 Tailwind；3D→SVG 热点图） | `docs/design/05-ui-3d-plan.md` |
| 6 | 小程序方案 v2（个人主体不能取手机号 → openid/账号体系） | `docs/design/06-miniprogram-plan.md` |
| 7 | 决策 12 条（ADR-0019~0030；取代 ADR-0001/0009/0014） | `DECISIONS.md` |
| 8 | 命名规范入宪（§14）+ 文件重命名 + 全量引用更新 | `AGENTS.md`、`04-knowledge-assistant-plan.md` |
| 9 | 任务台账修订（新增 `T-P109`/`T-P110`/`T-P209`~`T-P213`） | `TODO.md` |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | `docs/p0-archaeology`（**未 push**，GitHub 504） |
| 已提交 | 第一轮 + 运行基线（`f23ea40`、`3f1bb15`、`bfb70ed`）；本轮见 `git log --oneline -1` |
| 未提交 | 收尾时应为 0；以 `git status --short` 为准 |
| `_reference/lims` | **未改一字节**：`git status --porcelain` 0 行，HEAD `f557e0c` |

## 3. 测试真实运行情况

| 命令 | 时间 | 结果 |
|---|---|---|
| 参考项目 `mvn -o test` | 09:28 / 09:34 | ✅ 261/261（0 失败 0 错误） |
| 参考项目 `vue-tsc` / `vite build` / `npm run lint` | 09:21~09:41 | ✅ 全通过 |
| **MySQL `VECTOR` 探针** | 10:00 | ❌ `ERROR 1064`——本机 8.0.44 不支持（探针表已删） |
| `which docker` | 10:00 | ❌ 未安装 → Testcontainers 不可用 |
| 本仓库业务测试 | — | ⏸ 无代码可测 |

> 本轮**没有新增可执行代码**，因此没有新的业务测试数字。**不得**把第一轮的 261 当作本项目的成绩。

## 4. 未解决问题与风险（按优先级）

1. **Boot 4.1 兼容性未验证** → 必须先做 `T-P109` spike；失败则回退 3.5.16（改 starter 坐标即可）。
2. **无 Docker** → 集成测试只能用本地 `wxxm_test` + `-Pit`；无 DB 时标 `⏸`，不得写"通过"。
3. **MySQL 8.0.44 无 `VECTOR`** → 向量只能应用层（R1）或独立库（R2）。
4. **Ollama 零模型** → B 档演示前必须 `ollama pull`。
5. **GitHub 504** → 本轮仍无法 push。
6. **Git 身份为临时设定**（`BrokenHeart31`）→ 需用户确认。
7. **小程序个人主体限制** → 手机号组件不可用，方案已改。
8. **无 3D 授权资产** → 3D 不做，改 SVG。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| 业务代码 / DDL / 页面 | 本轮是评审轮，明令不实现 |
| 引入任何新依赖 | 同上；Boot 4 的验证放在仓库外 spike |
| 建 `wxxm_test` 库 | 属 P1 的 `T-P102`，本轮不做 |
| 装 Docker / 拉模型 | 改动本机环境需用户授权 |
| 给"工期 / 复用率单值 / 性能数字" | 无法诚实测量，改为区间估计与门禁 |

## 6. 下一轮从哪开始（唯一入口）

| 项 | 值 |
|---|---|
| 任务编号 | **`T-P109`** 技术栈 spike（Boot 4.1.2 + JDK 21 + MP 3.5.17 + `mybatis-plus-jsqlparser`） |
| 必读（≤15 分钟） | `STATUS.md §4` → `docs/review/01-architecture-review-r2.md §7/§9` → `DECISIONS.md ADR-0020` |
| 做什么 | 仓库外临时工程：① 启动；② MP 分页（需 jsqlparser）；③ `@PreAuthorize` 生效；④ `@Transactional` 回滚 |
| 完成定义 | 四项全过 → 把 `ADR-0020` 改 Accepted，进 `T-P101`；任一不过 → 切 Boot 3.5.16，回写 Rejected 并说明 |
| 之后 | `T-P110` 命名迁移 → `T-P101` 领域模型 v2 → `T-P102` 迁移链（含 `wxxm_test`） |

## 7. 下一轮开工前必须知道的约束

1. **不假设有协作者**：默认单 Agent；文件所有权在 `STATUS.md §5` 声明后再改。
2. **证据分级强制**：`【已核实】/【文档记载-未复验】/【推断】/【待确认】`。
3. **状态机四张边表**：`VALID/RETURN/ROLLBACK/EXCEPTION`，**不得合并**；NFF 只能走 EXCEPTION 且需前置校验。
4. **终态不复活**：已交付/已取消的后续问题走 `after_sales_case`。
5. **模型不裁决**：保修/报价/质检/库存，只落 `assistant_suggestion`。
6. **命名去 `ai`**：自有标识用 `assistant/model/knowledge`；`.workbuddy-ai/` 与上游 `ai/` 路径例外。
7. **单一 DDL 真相**：只保留迁移链，禁止 init/migrations 双轨。
8. **运行基线**：库 `wxxm` · 后端 8081 · 前端 5174（三处同改）。
9. **规模预算**：STATUS 150 / TODO 250 / HANDOFF 150 / DECISIONS 300 / INDEX 120 行。
10. **报告必须快照**：改原数据后，已出具报告内容不得变。
