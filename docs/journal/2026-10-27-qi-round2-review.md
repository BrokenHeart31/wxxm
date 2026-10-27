# 2026-10-27 第二轮：独立架构评审与方案修订（齐活林）

## 0. 开工记忆核对

- **分支 / commit**：`docs/p0-archaeology` @ `bfb70ed`；工作区干净
- **测试基线（抄自 STATUS）**：参考项目 261/261（第一轮实跑）；本项目 0 行代码
- **三句话理解现状**：
  1. 第一轮的考古证据是可靠的（有 `文件:行号`、有实跑数字），但**方案层没被质疑过**。
  2. 评审要把"看起来合理的方案"逐条按证据打回，而不是润色措辞。
  3. 用户新要求：命名去 `ai`，这会影响产品名、表名、文档名与目录。

## 1. 本轮目标

- 任务：`T-P017` 独立评审 / `T-P018` 方案修订 / `T-P019` 命名迁移
- 完成定义：能列出"被推翻的结论 + 证据 + 替代方案 + 回退条件"，并让下一轮能直接开工
- 明确不做：业务代码、DDL、新依赖、装 Docker、拉模型

## 2. 检索留痕（三件套第 3 件）

| 检索层 | 查了什么 | 结论 | 是否采用 |
|---|---|---|---|
| `.agents/skills/` | 有无评审类技能 | 只有考古与文档门禁 | 复用 `reference-archaeology` 的证据纪律 |
| `docs/knowledge/` | 环境与口径 | JDK/MySQL/端口三坑已知 | 采纳；本轮新增"端口输出不可靠"教训 |
| `docs/journal/` | 第一轮踩坑 | 知道 JDK 假语法错误等 | 采纳 |
| 官方文档 | Spring Boot 支持矩阵；MP 安装；Ollama `/api/embed`；shadcn-vue + Tailwind v4；微信手机号组件 | 见下 | **全部采纳为决策依据** |

**官方核实结果**：

| 事实 | 来源 | 对方案的影响 |
|---|---|---|
| 3.3.x OSS 支持 2025-06 结束；4.1.x 支持到 2027-07 | `spring.io/projects/spring-boot` | 推翻"沿用 3.3.2" |
| MP 自 3.5.13 提供 `spring-boot4-starter`，3.5.15+ 稳定；3.5.9 起分页拆出 | `baomidou.com/getting-started/install/` | 给出可行升级路径 |
| Ollama `POST /api/embed` 支持批量/`dimensions`/`truncate` | `docs.ollama.com/api/embed` | 向量化可做，且可控维度 |
| shadcn-vue 支持 Tailwind v4（`@theme`/OKLCH/`@tailwindcss/vite`，无 config 文件） | shadcn-vue 官方文档 | 修正"不能并存"的过度保守结论 |
| 手机号快速验证**仅非个人主体+认证**，0.03 元/次，1000 次体验额度 | 微信官方文档 | 推翻小程序手机号方案 |

## 3. 实际做法

- 新建 `docs/review/01-architecture-review-r2.md`（13 条判决 + 6 个维度复用率 + A/B/C 分层）。
- 重写 `docs/design/02-domain-model.md` 为 v2（四张边表、售后事件、报价版本、配件台账、诊断修订、高危权限）。
- 修订 `03-roadmap`（A/B/C）、`04`（改名 + R0/R1/R2 + 适配归一化 + 5 个缺失环节）、`05`（A 档不引 Tailwind；3D→SVG）、`06`（openid/账号体系）。
- `git mv docs/design/04-ai-rag-plan.md → 04-knowledge-assistant-plan.md`，并更新 9 处引用。
- `DECISIONS.md` 新增 ADR-0019~0030，标记 ADR-0001/0009/0014 为 Superseded。
- `AGENTS.md` 新增 §14 命名规范与 `docs/review/` 目录说明。
- `TODO.md` 新增 `T-P109`/`T-P110`/`T-P209`~`T-P213`。

## 4. 💡 判断与取舍

- **推翻自己**：第一轮说"报告链路可保留机制、加个快照就行"——实际上游**没有报告实体**，只有前端打印页。这是"看类名推断"的典型错误，必须改成"新建 `report`/`report_version`"。
- **推翻自己**：第一轮说"不并存 Tailwind 与 EP"——过度保守，真实冲突只是 preflight；但仍决定 **A 档不引入**，理由是"核心期不引入第二套样式体系"，这是**工程节奏**判断，不是技术不可能。
- **不再给单值复用率**：改成分维度区间 + 依据（类是否含领域名词），避免"90% 复用"式吹牛。
- **坚持不做 3D**：不是保守，而是**没有资产**。用 SVG 热点图拿 80% 价值、20% 成本。
- **决定先 spike 再定栈**：Boot 4 有 EOL 优势但生态未验，不能凭"官方支持"就写代码。

## 5. ⚠️ 踩坑记录

| # | 现象 | 根因 | 处理 | 如何避免 |
|---|---|---|---|---|
| 1 | `ReportGenerateServiceImpl` 里搜不到任何导出库 | 误以为"报告"=后端生成文件 | 顺藤摸到前端 `components/report/*` + `report-print.css` | **判断"有无某能力"要看输出端，不只看服务类** |
| 2 | 一度以为 MySQL 8.0.44 支持 `VECTOR`（搜索到 8.4 文档） | 把 Cloud SQL/8.4 的特性当成 8.0 | 直接在本机执行 `CREATE TABLE ... VECTOR(3)` → `ERROR 1064` | 版本相关结论**必须在本机实测**，不能靠搜索结果 |
| 3 | 改名后 9 处引用会断 | 文档名也是契约 | `grep -rln` 全量定位后逐个改；`doc-gate-check` 兜底 | 改名先 grep 引用，再 `git mv` |
| 4 | 编辑 STATUS 表格时曾把两行粘成一行 | 替换串带/不带换行不一致 | 回读文件修正 | **批量改表格后必须回读** |

## 6. 验证（如实）

| 项 | 命令 | 结果 | 证据 |
|---|---|---|---|
| MySQL VECTOR 支持 | `CREATE TABLE _probe_vec (... VECTOR(3))` | ❌ 预期失败 | `ERROR 1064`；探针表已 `DROP` |
| Docker 可用性 | `which docker` | ❌ | not found |
| 参考仓库洁净 | `git -C _reference/lims status --porcelain` | ✅ | 0 行，HEAD `f557e0c` |
| 命名残留 | `grep -rn "04-ai-rag-plan"` | ✅ 已清零 | 改名后复查 |
| 本项目业务测试 | — | ⏸ | 无代码 |

## 7. 可复用结论（已沉淀）

- **判定"有无某能力"要看输出端**（报告=前端打印页），已写入评审 §1.4。
- **版本相关技术结论必须本机实测**，已写入 `docs/knowledge/2026-10-27-verification-playbook.md` 的思路（待补一条）。
- **改名即契约变更**，先 grep 再 mv。

## 8. 遗留与下一步

- 遗留：Boot 4 spike、`wxxm_test` 库、Docker（可选）、模型下载、GitHub 网络、Git 身份确认。
- 下一轮第一件事：`T-P109` spike，通过后 `T-P110` → `T-P101`。
