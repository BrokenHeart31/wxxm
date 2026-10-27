# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`；这里不写故事。
> 最后更新：2026-10-27 09:55 (GMT+8) · 更新者：主理人 齐活林（第一轮 P0 收尾）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | **P0 完成 → P1 未启动**（业务代码 0 行；`backend/` `frontend/` `db/` 尚未创建） |
| 本轮任务 | `T-P001`~`T-P015` 完成；`T-P016` 部分完成（见 §2） |
| 下一轮首个任务 | **`T-P101` 领域模型与状态机设计** |
| 代码复用率 | **不评估**（P0 只做机制级判断，不给虚假百分比） |

## 2. 环境矩阵【已核实·2026-10-27 本轮实测】

| 工具 | 要求 | 实测 | 判定 |
|---|---|---|---|
| Git | 任意 | 2.55.0.windows.3 | ✅ |
| Node / npm | ≥ 18 | v22.22.2 / 10.9.7 | ✅ |
| Maven | 3.8+ | 3.8.8 | ✅ |
| **JDK（构建用）** | 17+ | **Temurin 21.0.12.1 @ `D:\lims-tools\jdk-21.0.12.1+1`**（**不在 PATH**） | ✅ **可用**（`release 17` 编译成功） |
| JDK（PATH 默认） | — | jdk-8 @ `D:\Program Files\Java` | ⚠️ 会误判为"不可编译"，见 R1 |
| **MySQL** | 8.x | **8.0.44 在跑**（`D:\lims-tools\mysql-8.0.44-winx64`，`0.0.0.0:3306`，PID 3060）；**库 `wxxm` 已建**（utf8mb4 / utf8mb4_0900_ai_ci）；`127.0.0.1` 与 `localhost` 均实连成功 | ✅ 可用 |
| 端口 8080 | — | 被已运行的 LIMS 实例占用（`com.lims.LimsApplication`，PID 25996） | ⚠️ 新后端用 **8081**（`ADR-0018`） |
| 端口 8081 | 新后端 | 实测空闲 | ✅ 使用 |
| 端口 5174 | 新前端 | 实测空闲 | ✅ 使用 |
| Python | 3.10+ | 3.13.x | ✅ |
| Ollama | 可选 | 11434 在线，`/api/tags` = `{"models":[]}` | ⚠️ **零模型** |
| GitHub | 推送 | `git ls-remote` → HTTP 504 | ❌ 不可推送 |
| Maven 中央/阿里云 | 拉依赖 | 本次成功拉取 `maven-surefire-plugin:3.2.5` | ✅ 可用 |
| 端口 5173 | — | 被他人 Vite 项目占用 | ⚠️ 新前端固定 **5174** |
| Git 身份 | commit 前提 | 已设 local：`BrokenHeart31` / `BrokenHeart31@users.noreply.github.com` | ⚠️ 待用户确认 |

### 2.1 本地运行基线（唯一口径，改则三处同改）

| 项 | 值 | 依据 |
|---|---|---|
| 数据库 | **`wxxm`** @ `127.0.0.1:3306`，utf8mb4 / utf8mb4_0900_ai_ci | `ADR-0017`（用户指定库名） |
| 后端 | **`:8081`**，`server.servlet.context-path=/api` | `ADR-0018`（用户指定端口） |
| 前端 | **`:5174`**，dev 代理 `/api → http://127.0.0.1:8081` | `ADR-0010` |
| 凭据 | 仅存于本机初始化脚本与 `backend/src/main/resources/application-dev.yml`（gitignored）；**治理文档零凭据** | `AGENTS.md §12` |

## 3. 测试基线（三种状态如实记录）

> 全部在**只读参考仓库** `_reference/lims` 上执行，执行后已 `rm -rf backend/target` / `dist-*`，上游 `git status` 仍为 0 行。

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| 后端编译 | `JAVA_HOME=D:\lims-tools\jdk-21... mvn -o -DskipTests compile` | ✅ **BUILD SUCCESS**（303 源文件，12.8s） | 本轮 09:27 |
| 后端单测 | `mvn -o test` | ✅ **261/261 通过**（Failures 0 / Errors 0 / Skipped 0，23.5s） | 本轮 09:28；09:34 离线复跑同样通过 |
| 前端类型检查 | `npx vue-tsc --noEmit` | ✅ exit 0，0 行输出 | 本轮 09:21 |
| 前端构建 | `npx vite build` | ✅ exit 0（12.5s）· 主包 `1,277.93 kB / gzip 413.13 kB` · `analysis` 分包 `544.38 kB / gzip 183.89 kB` | 本轮 09:29 |
| 前端 lint | `npm run lint`（eslint 9 flat） | ✅ exit 0，无输出 | 本轮 09:41 |
| 后端编译（JDK 11） | `JAVA_HOME=jdk-11 mvn -o -DskipTests compile` | ❌ exit 1，`不支持发行版本 17` | 本轮 09:21（反证：必须 ≥17） |
| 本仓库（wxxm） | — | N/A（无业务代码） | — |

> **口径说明**：`261` 既是 `@Test` 静态条数（`grep -c`），也是本次实际执行条数——两者一致，故"261 项通过"**已从【文档记载】升级为【已核实】**。这是本轮对上游审计的重要修正（见 `docs/audit/06-round-1-report.md §3`）。

## 4. 参考仓库（只读考古对象）

| 项 | 值 |
|---|---|
| 路径 | `D:/wxxm/_reference/lims`（`.gitignore` 排除） |
| HEAD | `f557e0c`（2026-10-11）· 79 提交 · **工作区干净（0 改动）** |
| 规模 | 后端 303 Java；前端 58 Vue；**28 张表**；27 测试类 / 261 `@Test`；AI 包 2,867 行 |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| — | — | — | 本轮已收尾。下一轮开工前须在此声明 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| R1 | `JAVA_HOME` 默认指向 jdk-8，`mvn` 会失败 | 新人误判"项目跑不起来" | 构建前显式 `JAVA_HOME=D:\lims-tools\jdk-21.0.12.1+1`；已写入 `docs/knowledge/` |
| R2 | MySQL 应用连接配置尚未创建 | 后端 P1 起服务前必须补 `application-dev.yml`（gitignored） | 按 `ADR-0017` 建配置；**凭据不写文档** |
| R3 | GitHub 504 | 本轮只能本地提交 | 网络恢复后用户执行 push，勿死循环重试 |
| R4 | Git 身份为临时设定 | 提交作者可能不符预期 | 用户确认后 `git config --local` 覆盖 |
| R5 | 8080 被运行中的 LIMS 占用 | 已通过 `ADR-0018`（后端 8081）规避 | **保持 8081**；**不得擅自 kill 他人进程** |
| R6 | 5173 被他人项目占用 | 前端撞车 | 固定 5174 |
| R7 | Ollama 零模型 | AI 链路无法端到端 | 需 `ollama pull`，用户确认磁盘/带宽 |
| R8 | 上游 D-1（`void_status` 双轨 DDL） | 仅影响参考项目 | 新项目单一迁移链（`ADR-0006`） |
| R9 | 上游治理文档含明文凭据 | 不可复制 | `AGENTS.md §12`；本轮零抄录 |
| R10 | 上游主包 gzip 413KB | 体积债 | `docs/design/05-ui-3d-plan.md` 已定预算与分包 |

## 7. 本轮交付物索引

| 类别 | 文件 |
|---|---|
| 审计 | `docs/audit/00`~`05`（上游考古）、`docs/audit/06-round-1-report.md`（**本轮完成报告 + 环境结论修正**） |
| 设计 | `docs/design/01-reuse-matrix.md`、`02-domain-model.md`、`03-roadmap.md`、`04-ai-rag-plan.md`、`05-ui-3d-plan.md`、`06-miniprogram-plan.md` |
| 治理 | `AGENTS.md`、`STATUS.md`、`TODO.md`、`HANDOFF.md`、`DECISIONS.md`、`.workbuddy-ai/memory/INDEX.md`、`docs/governance/*` |
| 经验 | `docs/journal/2026-10-27-qi-round1-archaeology.md`、`docs/knowledge/*`、`.agents/skills/*` |
