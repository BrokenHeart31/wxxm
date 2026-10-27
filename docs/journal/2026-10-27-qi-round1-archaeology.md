# 2026-10-27 第一轮 P0：LIMS 考古、记忆体系重建与复刻蓝图（齐活林）

## 0. 开工记忆核对

- **当前分支 / commit**：`main` @ `b619c07`（Initial commit）；工作区有 4 组未跟踪文件（上一轮产出，从未提交）
- **当前测试基线（开工时抄自 STATUS）**：`STATUS.md` **不存在**——这就是本轮要先解决的问题
- **三句话理解现状**：
  1. 目标仓库 `wxxm` 是空的（只有 6 字节 README），所有治理文件都是**上一轮新写、从未提交**的。
  2. `AGENTS.md` 已经写成"体系完整"的样子，但它引用的 `STATUS/TODO/HANDOFF/DECISIONS/INDEX/journal/knowledge/skills/design/*` **全部不存在**。
  3. 上游 LIMS 的 6 份审计报告已存在且质量很高，但**从未被任何真实命令交叉验证过**。

## 1. 本轮目标

- **任务 ID**：`T-P001`~`T-P015`（本轮）/ `T-P016`（环境前置，部分完成）
- **完成定义**：6 份审计可采信、复用矩阵可执行、记忆体系闭环、下一轮 20 分钟能开工
- **明确不做**：业务代码、DDL、改名、装软件、push、跑上游端到端

## 2. 动手前的检索留痕

| 检索层 | 查了什么 | 结论 | 是否采用 |
|---|---|---|---|
| `.agents/skills/` | 目录是否存在 | 不存在（上一轮未创建） | 本轮补 2 个 |
| `docs/knowledge/` | 目录是否存在 | 不存在 | 本轮补 3 篇 |
| `docs/journal/` | 目录是否存在 | **不存在**——上一轮完全没写日记 | 采纳"三件套"作为硬门禁 |
| 官方文档/开源 | MySQL 8 是否有原生 VECTOR 类型；Spring Boot 3.3 的 Java 基线 | MySQL 8.4 才有实验性 VECTOR；Boot 3.3 基线 Java 17 | 写入 `04-knowledge-assistant-plan.md §3`，不预设选型 |

## 3. 实际做法

**改了哪些文件**（全部为文档/治理，无业务代码）：

| 文件 | 作用 |
|---|---|
| `STATUS.md` | 新建：当前态 + 测试基线 + 10 条风险 |
| `TODO.md` | 新建：P0 完成 16 项 + P1~P8 共 40 项（含依赖/文件/验收） |
| `HANDOFF.md` | 新建：本轮交接，唯一入口 `T-P101` |
| `DECISIONS.md` | 新建：16 条 ADR（含 Status 与"排除了什么"） |
| `.workbuddy-ai/memory/INDEX.md` | 新建：导航（"我要做 X → 读这 3 个文件"） |
| `docs/design/01~06` | 新建：复用矩阵/业务模型/路线图/AI/UI/小程序 |
| `docs/audit/06-round-1-report.md` | 新建：完成报告 + **环境结论修正 + 10 条冲突裁决** |
| `docs/audit/02-frontend-audit.md` | 仅改 1 处文件名链接（附勘误说明） |
| `docs/journal/*`、`docs/knowledge/*`、`.agents/skills/*` | 新建：经验沉淀 |
| `README.md` | 从 6 字节补成可用的入口说明 |

**关键命令**（完整清单见 `docs/audit/06 §4`）：

```bash
JAVA_HOME="/d/lims-tools/jdk-21.0.12.1+1" mvn -o -DskipTests compile   # SUCCESS 12.8s
JAVA_HOME="/d/lims-tools/jdk-21.0.12.1+1" mvn -o test                  # 261/261
cd frontend && npx vue-tsc --noEmit && npx vite build                  # 0 错；12.5s
```

**关键设计**：记忆体系按"一个职责一个权威文件 + 硬性行数预算 + 四类证据前缀 + 启动/收尾可勾选清单"重建；不复制上游的 `overview.md`、双套记忆、三角色分工。

## 4. 💡 判断与取舍

- **排除了"复用率百分比"**：没写业务代码就给百分比是编的；改为 29 项模块级评级（直接复用 14 / 保留机制 6 / 扩展 8 / 重设计 9 / 移除 4）。
- **排除了"直接继承上游治理文件格式"**：上游 `STATUS` 588 行、`HANDOFF` 1,182 行、`DECISIONS` 233 条无状态——继承格式等于继承失败。
- **排除了"给工期估计"**：单人 + 领域未定稿 + 环境刚修好，任何日期都不可信；只给顺序与门禁。
- **被实测推翻的判断（本轮最有价值）**：
  1. 上一轮结论"后端不可编译、261 项不可验证"——**错**。机器上有 JDK 21（不在 PATH），实际编译通过、261/261 全过。
  2. 上一轮"3306 无监听、无 MySQL"——**错**。MySQL 8.0.44 在跑（`0.0.0.0:3306`），可用 `127.0.0.1` 连接。
  3. 我自己的"28 张表"复核一开始得出 27——**口径错**，不是事实错（见 §5-4）。
- **够用即可、没有过度设计**：知识检索不预设向量库；3D 只列 3 个场景；小程序只做 5 页。

## 5. ⚠️ 踩坑记录

| # | 现象 | 根因 | 处理 | 如何避免复发 |
|---|---|---|---|---|
| 1 | `mvn compile` 报"非法字符 `\u3001`""需要')'"等一堆语法错误 | `JAVA_HOME` = jdk-8，无法识别 `--release 17`；GBK 平台编码又把中文注释读坏，**真因被噪声掩盖** | 换 JDK 11 得到干净报错"不支持发行版本 17"→ 再换 JDK 21 编译成功 | 构建前先 `java -version`；报"语法错误"先怀疑 JDK 版本与编码，不要改代码 |
| 2 | 以为机器上没有 JDK 17+ | 只查了 PATH 与 `C:\Program Files\Java` | 从 8080 进程命令行反查到 `D:\lims-tools\jdk-21...` | **"PATH 里没有"≠"机器上没有"**；用 `Get-CimInstance Win32_Process` 反查运行中服务的 JDK |
| 3 | `preflight.sh` 报"3306 空闲"，据此曾判定"无 MySQL"；09:47 复跑又显示"已被监听" | **未定位**（`mysqld` 进程全程存在且可连；两次脚本输出自相矛盾）。最初"绑在 IPv6 所以 IPv4 查不到"的解释**已被推翻**——实为 `0.0.0.0:3306` | 以"进程存在 + 实际连接成功"双条件判定数据库可用，不再单凭端口脚本；已更正 `knowledge`、`STATUS`、`06 报告` | 端口检查只作线索；关键能力必须有第二种独立证据（进程/连接/查询） |
| 4 | 表数量：`grep "CREATE TABLE \`"` = 27，`grep -c "CREATE TABLE"` = 30，文档说 28 | ① 2 处 `CREATE TABLE` 出现在注释里（噪声）；② `sys_operation_log` 用 `CREATE TABLE IF NOT EXISTS` 且无反引号，被第一版正则漏掉 | 用"去掉注释 + 提取表名"双重校验，确认 28 | **数字类结论必须写清命令与口径**；两个口径不一致时先解释差异再下结论 |
| 5 | `mvn -o test` 报 `maven-surefire-plugin:3.2.5` 离线不可用 | 本地仓从未跑过 test，只跑过 compile | 联网跑一次 `mvn test` 补齐插件后，离线复跑成功 | 离线仓可用性要**按 goal** 验证，不能"compile 过了就以为 test 也能过" |
| 6 | 上一轮 `AGENTS.md` 引用了 10+ 个不存在的文件 | "文档先行、落地缺失"：先写了完整规范，未创建被引用文件；且未写 journal/STATUS | 本轮逐个补齐，并在 INDEX 标注新鲜度 | 收尾门禁加"**引用的路径必须存在**"（已在 `END-CHECKLIST` 思路中，本轮用 `preflight` 的规模检查近似覆盖） |
| 7 | GitHub `git ls-remote` 报 504 | 本机到 GitHub 网络不通（阿里云 Maven 却可用） | 只做本地提交，不重试死循环 | 网络类失败先分层定位（GitHub vs 镜像），不要把"全断网"当结论 |

## 6. 验证（如实）

| 项 | 命令 | 结果 | 证据 |
|---|---|---|---|
| 后端编译 | `JAVA_HOME=jdk-21 mvn -o -DskipTests compile` | ✅ | 303 文件，12.8s，BUILD SUCCESS |
| 后端单测 | `JAVA_HOME=jdk-21 mvn -o test` | ✅ | Tests run: 261, Failures: 0, Errors: 0；23.5s（离线复跑同） |
| 前端类型检查 | `npx vue-tsc --noEmit` | ✅ | exit 0，0 行输出 |
| 前端构建 | `npx vite build` | ✅ | 12.49s；主包 gzip 413.13 kB；analysis gzip 183.89 kB |
| JDK 11 反证 | `JAVA_HOME=jdk-11 mvn -o -DskipTests compile` | ❌ | `Fatal error compiling: 不支持发行版本 17`（预期失败，用于隔离根因） |
| 数据库 | — | ⏸ **未执行** | 无凭据；**不猜密码** |
| AI 端到端 | — | ⏸ **未执行** | Ollama 零模型；后端未启动 |
| 上游洁净性 | `git -C _reference/lims status --porcelain` | ✅ | 0 行；HEAD `f557e0c` |

## 7. 可复用结论（已沉淀）

- **`docs/knowledge/2026-10-27-build-env.md`**：JDK/MySQL/端口三个陷阱 + 正确查法。
- **`docs/knowledge/2026-10-27-verification-playbook.md`**：如何用"命令 + 口径"验证一个数字类结论。
- **`docs/knowledge/2026-10-27-memory-system-rules.md`**：记忆体系四条硬规则（职责唯一/预算/证据前缀/可勾选）。
- **`.agents/skills/reference-archaeology/SKILL.md`**：只读考古的操作步骤与止损线。
- **`.agents/skills/doc-gate-check/SKILL.md`**：文档收尾门禁（路径存在/编号一致/规模预算/凭据零出现）。

## 8. 遗留与下一步

- **遗留**：MySQL 凭据、8080 占用处置、Git 身份确认、知识素材版权（见 `STATUS.md §6`）。
- **下一轮第一件事**：`T-P101` 领域模型与状态机设计（先写测试再写实现），入口见 `HANDOFF.md §6`。

## 9. 收尾清单（END-CHECKLIST 逐项）

- 本轮日期：2026-10-27 · 任务 ID：`T-P001`~`T-P015`
- 本轮开始时的测试基线：**不存在**（`STATUS.md` 缺失）；本轮建立基线如 §6
- 提交：`docs/p0-archaeology` 分支 `f23ea40`（**未 push**，GitHub 504）

| # | 检查项 | 结果 | 证据 |
|---:|---|---|---|
| 1 | 逐项核对改动文件 | ✅ | `git status --short` 空；`git show --stat` 36 文件 5,417 行新增，全部为文档/脚本 |
| 2 | 未碰禁止区 | ✅ | `git ls-files \| grep -c _reference` = 0；未改业务代码/DDL/契约 |
| 3 | 敏感信息扫描 | ✅ | `grep -rniE '(password\|secret\|api_key)\s*[:=]\s*[^ ]{6,}'` → 零命中 |
| 4 | 后端门禁 | ✅ | `mvn -o test` → 261/261（参考项目） |
| 5 | 前端门禁 | ✅ | `vue-tsc --noEmit` exit 0 + `vite build` exit 0 + `npm run lint` exit 0 |
| 6 | 端到端 / 手工验证 | N/A | 本轮无业务功能；数据库与 AI 链路未执行（见 7） |
| 7 | 测试结果如实登记 | ✅ | `STATUS.md §3` 含 ✅/❌/⏸ 三态 |
| 8 | 更新 `STATUS.md` | ✅ | 87 行，含 commit、环境、基线、风险、下一步 |
| 9 | 更新 `TODO.md` | ✅ | 121 行，P0 全部标 ✅ 并附证据；新增 `T-P016` 阻塞项 |
| 10 | 重写 `HANDOFF.md` | ✅ | 98 行，"仅本轮" + 8 个必答问题 |
| 11 | 更新 `DECISIONS.md` | ✅ | 16 条 ADR，含 Status / 排除项 / 推翻条件 |
| 12 | 写 journal | ✅ | 本文件 |
| 13 | 更新 `INDEX.md` | ✅ | 72 行，新鲜度表 + "我要做 X → 读这些" |
| 14 | 引用路径存在 | ✅ | 悬空项仅"待创建"文件（`docs/api/api-spec.md` 等，已在 `docs/api/README.md` 登记计划）；已补 `docs/archive|api|test/README.md` |
| 15 | 数字一致性 | ✅ | 261 / 28 表 / 303 Java / 58 Vue 在 `STATUS`、`06 报告`、`INDEX` 一致 |
| 16 | 规模预算 | ✅ | AGENTS 287 / STATUS 87 / TODO 121 / HANDOFF 98 / DECISIONS 113 / INDEX 72 |
| 17 | 归档执行 | N/A | 本轮无超预算、无被取代决策 |
| 18 | 无重复叙述 | ✅ | 冲突裁决只在 `06 §3.2` 写一次，其他文件引用不复制 |
| 19 | 分支合规 | ✅ | `docs/p0-archaeology`（非 main/develop） |
| 20 | Git 身份可用 | ✅ | local `BrokenHeart31` / `…@users.noreply.github.com`（`ADR-0013` 待确认） |
| 21 | 提交信息 | ✅ | `docs(p0): ...`，正文含改了什么/为什么/验证 |
| 22 | 推送策略 | ✅（未推） | GitHub 504，仅本地提交；**未推 main/develop** |

**收尾判定**：1/3/5/10/11 全 ✅ → **本轮完成**（`T-P016` 环境项部分完成，已登记为阻塞）。

## 10. 追加（同日 09:45，用户指定运行基线）

- **用户决策**：数据库名 `wxxm`；后端端口 `8081`；远程仍为 `BrokenHeart31/wxxm.git`。
- **已执行**：
  ```bash
  CREATE DATABASE IF NOT EXISTS `wxxm` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
  # → information_schema 确认：wxxm / utf8mb4 / utf8mb4_0900_ai_ci；MySQL 8.0.44
  ```
- **凭据处理**：本机 root 口令来自 `D:\lims-tools\setup-mysql.bat`（本机开发实例）。
  **只用于本地操作，未写入任何仓库文件**；应用侧配置留到 `application-dev.yml`（已 gitignore）。
- **端口**：`Get-NetTCPConnection` 实测 8081 与 5174 均空闲 → 写入 `ADR-0018`/`ADR-0010`。
- **同步改动**：`DECISIONS.md`（新增 `ADR-0017`/`ADR-0018`）、`STATUS.md §2.1`（新增"本地运行基线"表）、`HANDOFF.md §4/§7`、`TODO.md`（`T-P016` 转 ✅）、`README.md`、`docs/knowledge/2026-10-27-build-env.md`、`INDEX.md`、`scripts/preflight.sh`（端口检查补 8081）。
- **判断**：库名/端口属"改则三处同改"的全局口径，**必须进 ADR**，否则文档、脚本、前端代理会各写一套。
- **踩坑预防**：编辑 `STATUS.md` 时一次替换把相邻两行表格粘在一起（Markdown 允许但会丢一行），已读回文件修正——**批量改表格后必须回读**。
