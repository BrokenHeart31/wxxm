# 00 · 环境与基线核实报告（第一轮 P0）

- **审计时间**：2026-10-26 16:30 ~ 17:10 (GMT+8)
- **执行者**：主理人 齐活林（交付总监）
- **审计对象**：目标仓库 `wxxm`（数码设备售后维修与质保追溯平台）+ 参考仓库 `lims`（食品检验 LIMS）
- **本轮性质**：只读审计 + 文档治理。**未修改任何参考项目代码，未修改任何业务代码。**

> 证据等级标记：`【已核实】`= 本轮实际命令/代码可复现；`【文档记载】`= 仅见于历史文档，本轮未复验；`【推断】`= 基于证据的合理推断；`【待确认】`= 需外部条件才能定论。

---

## 1. 执行环境

| 项目 | 实测值 | 证据 |
|---|---|---|
| 操作系统 | Windows（win32），Shell 为 Git Bash | 工作区元信息 |
| 工作目录 | `D:/wxxm` | `pwd` |
| 磁盘可用 | D: 311 GB 可用 / 327 GB | `df -h /d` |
| 当前时间 | 2026-10-26 16:33 (GMT+8) | 会话上下文 |

## 2. 仓库矩阵

### 2.1 目标仓库 `wxxm`

| 项 | 实测值 |
|---|---|
| 远程 | `https://github.com/BrokenHeart31/wxxm.git`（origin，fetch/push 均配置） |
| 当前分支 | `main` |
| 提交数 | **1**（`b619c07 Initial commit`，2026-10-26 16:28） |
| 工作区内容 | 仅 `README.md`，内容为 `# wxxm`（6 字节） |
| 其他分支 | 无（仅 `origin/main`） |
| 未提交改动 | 无（克隆后） |

**结论【已核实】**：目标仓库是**完全空仓**。不存在 `AGENTS.md` / `STATUS.md` / `TODO.md` / `HANDOFF.md` / `DECISIONS.md` / `.workbuddy-ai/` / `.agents/skills/` / `docs/` / `prompts/`。

> ⚠️ **这是本轮最重要的认知修正**：任务书假设"仓库中已有一套 Agent 记忆体系需要审计"。实际该体系**只存在于原 LIMS 仓库**。因此本轮的记忆体系审计对象是 **LIMS 的治理体系**，产出物则是**为 wxxm 新建一套继承并修正后的体系**。

### 2.2 参考仓库 `lims`（只读）

| 项 | 实测值 |
|---|---|
| 克隆位置 | `D:/wxxm/_reference/lims`（已在 `.gitignore` 排除，不入 wxxm 提交） |
| 远程 | `https://github.com/BrokenHeart31/lims.git` |
| HEAD | `f557e0c` 2026-10-11 15:45 `docs(test,knowledge): 会话隔离回归脚本入库 + 选型与验收口径沉淀` |
| 提交总数 | 79 |
| 工作区 | **干净**（`git status --porcelain` 无输出） |
| 分支状态 | `main` = `develop` = `agent/glm` = `f557e0c`；`agent/copilot` = `d1910dc`（2026-09-12）、`agent/doubao` = `378bdd5`（2026-09-12） |

**关键发现【已核实】**：
1. LIMS 的三分支治理**事实上已收敛为单线**——`agent/copilot` 与 `agent/doubao` 自 2026-09-12 后再无推进，全部后续工作只发生在 `agent/glm`，并已合并至 `develop`/`main`。
2. `AGENTS.md` 仍以"三个 Agent 协作"为前提描述分工、文件所有权与开工流程，**与仓库真实历史不符**，会误导新 Agent 去找不存在的协作者或等待不存在的裁决。

### 2.3 其他 Agent 活动与冲突检查

| 检查项 | 结果 |
|---|---|
| 其他未合并变更 | 无（两个仓库工作区均干净） |
| 冲突文件 | 无 |
| 遗留进程 | 见 §4 |

## 3. 工具链矩阵（决定"能不能真的跑起来"）

| 工具 | 要求 | 实测 | 结论 |
|---|---|---|---|
| Git | 任意 | `2.55.0.windows.3` | ✅ 可用 |
| Node.js | ≥ 18 | `v22.22.2`（受管路径） | ✅ 可用 |
| npm | 任意 | `10.9.7` | ✅ 可用 |
| **JDK** | **17+**（Spring Boot 3.3.2） | **未安装**（`java` / `javac` 不在 PATH，`JAVA_HOME` 为空，`C:\Program Files\Java`、`~/.jdks`、Eclipse Adoptium 均不存在） | ❌ **阻塞** |
| **Maven** | **3.8+** | **未安装**（`mvn` 不存在） | ❌ **阻塞** |
| **MySQL** | **8.x** | **未安装**（`mysql` 不存在，3306 无监听） | ❌ **阻塞** |
| Docker | 可选 | 未安装 | ❌ 不可用（无容器兜底） |
| Python | 3.10+（AI 预处理脚本） | `3.13.14` | ✅ 可用 |
| Ollama | 可选/规划中 | **服务在跑**（`127.0.0.1:11434`），但 `GET /api/tags` 返回 `{"models":[]}` → **零模型** | ⚠️ 半可用 |
| Git 身份 | `user.name` / `user.email` | **未配置**（全局与本地均为空，全局仅有 `http.sslverify=false`） | ❌ **提交会失败**，需显式指定或本地配置 |

### 3.1 由此产生的硬结论【已核实】

1. **后端既不能编译、也不能跑测试**。因此本轮**不可能**复跑 LIMS 文档声称的 `mvn -o test 261/261`。
   → 任何"测试通过"的结论在本轮只能是 `【文档记载-未复验】`，**禁止**写成已通过。
2. **数据库无法初始化**，`db/init/*.sql`、`db/migrations/*.sql` 的正确性本轮只能做**静态审查**（语法、约束、索引、幂等性），不能做**执行验证**。
3. **前端可以验证**（Node 可用），但需先 `npm install`；且参考仓库不应被当作工作区写入目标。
4. **Git 提交前必须先解决身份问题**，否则 `git commit` 直接失败。

## 4. 服务与端口

| 端口 | 状态 | 占用者 | 影响 |
|---|---|---|---|
| 5173 | **被占用** | `node.exe` PID 42644，Vite dev server，页面标题 `长夜（项目代号）` —— **与本项目无关的另一个工程** | ⚠️ 新项目**不能**默认使用 5173；需改用 5174+ 或显式配置 |
| 11434 | 监听 | `ollama.exe` PID 44404，零模型 | AI 能力需先 `ollama pull` 才有模型 |
| 8080 | 未监听 | — | 后端未启动（也无法启动） |
| 3306 | 未监听 | — | MySQL 未安装 |

**风险【已核实】**：`5173` 上运行的是**他人项目**。本轮及后续轮次**严禁**擅自 `kill` 该进程；如需该端口必须由用户确认。

## 5. 本轮实际执行的命令与结果（可复现清单）

| # | 命令 | 结果 |
|---|---|---|
| 1 | `pwd && ls -la D:/wxxm` | 初始为空目录 |
| 2 | `git status && git remote -v` | 非 git 仓库 → 需克隆 |
| 3 | `git clone https://github.com/BrokenHeart31/wxxm.git .` | 成功，仅 `README.md` |
| 4 | `git clone https://github.com/BrokenHeart31/lims.git ._reference_lims` | 成功，601 文件 |
| 5 | `mv ._reference_lims _reference/lims` | 成功（避免污染提交） |
| 6 | `git log --oneline -25`（lims） | 79 提交，HEAD `f557e0c` |
| 7 | `git for-each-ref ...` | 三分支已收敛，copilot/doubao 停在 09-12 |
| 8 | `git status --porcelain`（lims） | 空 → 干净 |
| 9 | `git --version` / `node --version` / `npm --version` / `python --version` | 2.55.0 / 22.22.2 / 10.9.7 / 3.13.14 |
| 10 | `java -version` / `mvn -v` / `which mysql docker` | 全部 not found |
| 11 | `netstat -ano \| grep -E ":(8080\|3306\|5173\|11434)"` | 见 §4 |
| 12 | `curl -s http://127.0.0.1:11434/api/tags` | `{"models":[]}` |
| 13 | `curl -s http://127.0.0.1:5173/` | 返回他人项目 HTML（标题"长夜"） |
| 14 | `grep -h -i "CREATE TABLE" db/init/*.sql \| wc -l` | 28 张实体表（另 2 行注释命中） |
| 15 | `find backend/src/main/java -name "*.java" \| wc -l` | 303 |
| 16 | `find backend/src/test -name "*.java" \| wc -l` | 27 |
| 17 | `find src -name "*.vue" \| wc -l`（frontend） | 58 |
| 18 | `wc -c -l AGENTS.md STATUS.md TODO.md HANDOFF.md DECISIONS.md overview.md README.md` | 合计 376,786 字节 / 3,302 行 |

## 6. 基线不可复现项（必须如实登记）

| 项 | 文档声称 | 本轮可否验证 | 原因 |
|---|---|---|---|
| 后端 261 项单测通过 | `STATUS.md:29/45/49` | ❌ 不可验证 | 无 JDK/Maven |
| 前端 `vue-tsc` / `eslint` / `vite build` 全绿 | `STATUS.md:30` | ✅ **已核实通过**（见 §6.1） | 依赖 225 包安装成功 |
| AI 检索链路可用 | `STATUS.md:33` | ❌ 不可验证 | 后端不可启动；Ollama 零模型；GB 知识库无数据 |
| 数据库迁移已执行 | `STATUS.md:37` | ❌ 不可验证 | 无 MySQL |
| 真机 22/22 会话隔离 PASS | `STATUS.md:14` | ❌ 不可验证 | 需后端+前端+浏览器 |

### 6.1 前端门禁真实复跑结果【已核实】

在 `_reference/lims/frontend` 执行（依赖安装 225 包，耗时 3m33s）：

| 门禁 | 命令 | 退出码 | 输出 | 结论 |
|---|---|---:|---|---|
| 类型检查 | `npx vue-tsc --noEmit` | **0** | **0 行输出（0 错误）** | ✅ 通过 |
| Lint | `npm run lint`（eslint 9 扁平配置） | **0** | 无 error、无 warning | ✅ 通过 |
| 构建 | `npx vite build` | **0** | `✓ built in 25.08s` | ✅ 通过 |

构建产物关键数字（可与 `STATUS.md:30` 文档记载交叉核对）：

| 产物 | 实测 | 文档记载 | 差异 |
|---|---|---|---|
| 主包 `index-*.js` | **1,277.93 kB / gzip 413.13 kB** | 1,272.40 kB / gzip 413.03 kB | +5.5 kB（依赖补丁版本差异，可接受） |
| 分析页分包 `analysis-*.js` | **544.38 kB / gzip 183.89 kB** | 542.83 kB / gzip 183.12 kB | +1.55 kB（同上） |

> 结论：**文档声称的前端质量门禁与分包结构可复现**，这是 LIMS 体系中少数"文档=事实"的部分，可作为新项目前端基线的可信参考。
> ⚠️ 构建产生了 `dist-*/` 目录，属 `.gitignore` 排除项；复核后参考仓库 `git status` 仍为空、HEAD 仍为 `f557e0c`——**未污染上游**。【已核实】
> ⚠️ `vite build` 报告主包 > 500KB 警告（chunk size warning）——这是**已知现状**，新项目须按 `AGENTS.md §8.9` 的性能预算重新规划分包。

**纪律声明**：以上各项在本轮所有产出文档中一律标注为 `【文档记载-未复验】`，不得升格为事实。

## 7. 对下一轮的环境前置要求（建议列入 P0）

| 优先级 | 事项 | 说明 |
|---|---|---|
| P0-1 | 安装 **JDK 17 LTS**（Temurin/Microsoft OpenJDK）并设置 `JAVA_HOME` | 否则后端永远只能"读代码"，无法进入 P1 领域建模后的实现验证 |
| P0-2 | 安装 **Maven 3.9+** 并配置镜像（国内建议阿里云） | 首次构建需联网拉依赖，LIMS 曾因离线仓缺 AOP 而改设计 |
| P0-3 | 安装 **MySQL 8.0+**（或 Docker Desktop） | 建库/迁移/种子/集成测试的前提 |
| P0-4 | 配置 Git `user.name` / `user.email`（**建议仅本仓库 local**，不动用户全局） | 否则无法提交 |
| P0-5 | 确认新项目前端端口（**默认 5174**，避开他人占用的 5173） | 已实测 5173 被无关项目占用 |
| P0-6 | 如需本地 AI：`ollama pull` 一个 4B 级模型（约 2.5 GB） | 需用户确认磁盘与带宽；本轮不执行 |

## 8. 结论

1. 目标仓库为空，因此本轮**没有"破坏现有成果"的风险**，但也**没有任何可继承的本地记忆**——必须从 LIMS 迁移治理经验并修正其缺陷。
2. 参考项目代码完整、工作区干净、历史可追溯，**适合作为考古对象**。
3. 本机**只有前端与 Python 具备执行能力**，后端与数据库处于"可读不可跑"状态。这是本轮所有"未验证"结论的唯一根因，必须原样交接，**不得用文档记载冒充验证结果**。
4. 三个真实环境陷阱已锁定：**5173 被他人占用**、**Ollama 零模型**、**Git 身份未配置**。
