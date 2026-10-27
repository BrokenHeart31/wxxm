# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-10-27 10:05 (GMT+8) · 更新者：主理人 齐活林（第二轮评审收尾）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | **P0 + 第二轮评审 + `T-P109` 技术栈 + `T-P110` 命名迁移 全部完成 → P1 未启动**（业务代码 0 行） |
| 技术栈 | **Spring Boot 4.1.2 + Java 17 + MyBatis-Plus 3.5.18**（`ADR-0020` Accepted） |
| 下一轮首个任务 | **`T-P101` 领域模型与状态机设计（v2：四张边表）** |
| 项目命名 | **数码设备售后维修与质保追溯平台**；自有标识无 `ai`（`T-P110` 已收口） |
| 代码复用率 | 分维度区间估计，见 `docs/review/01-architecture-review-r2.md §1.3`；不给单一百分比 |

## 2. 环境矩阵【已核实·2026-10-27】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Node / npm | 2.55.0 / v22.22.2 / 10.9.7 | ✅ |
| Maven | 3.8.8 | ✅ |
| JDK（构建） | **Temurin 21 @ `D:\lims-tools\jdk-21.0.12.1+1`**（不在 PATH） | ✅ |
| JDK（PATH 默认） | jdk-8 | ⚠️ 见 R1 |
| MySQL | **8.0.44**，`0.0.0.0:3306`；库 `wxxm`（utf8mb4_0900_ai_ci）已建 | ✅ |
| **MySQL `VECTOR` 类型** | **不支持**：`CREATE TABLE ... v VECTOR(3)` → `ERROR 1064` | ❌ 向量需应用层/独立库（`ADR-0026`） |
| **Docker** | **未安装**（`which docker` 失败） | ❌ Testcontainers 不可用（`ADR-0025`） |
| Ollama | 在线，**零模型**；`/api/embed` 可用（官方文档已核实） | ⚠️ 需 `ollama pull` |
| 端口 | 8080 被 LIMS 实例占；8081/5174 空闲 | ✅ 按 `ADR-0018`/`ADR-0010` |
| GitHub | `git ls-remote` → HTTP 504 | ❌ 不可 push |

### 2.1 本地运行基线（改则三处同改）

| 项 | 值 |
|---|---|
| 数据库 | `wxxm` @ `127.0.0.1:3306`，utf8mb4 / utf8mb4_0900_ai_ci |
| 后端 | `:8081`，context-path `/api` |
| 前端 | `:5174`，代理 `/api → 127.0.0.1:8081` |
| 测试库 | `wxxm_test`（**待建**，`T-P102`）；集成测试连它，不连 `wxxm` |
| 凭据 | 只在本机初始化脚本与 gitignored 的 `application-dev.yml` |

## 3. 测试基线（三种状态如实记录）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| 参考项目·后端单测 | `JAVA_HOME=jdk-21 mvn -o test` | ✅ **261/261**（0 失败 0 错误，23.5s） | 第一轮 09:28 |
| 参考项目·后端编译 | `mvn -o -DskipTests compile` | ✅ BUILD SUCCESS（303 文件） | 第一轮 09:27 |
| 参考项目·前端 | `vue-tsc --noEmit` / `vite build` / `npm run lint` | ✅ 全通过（主包 gzip 413.13 kB） | 第一轮 09:21~09:41 |
| **T-P109 spike·构建** | `mvn -B -DskipTests compile`（Boot 4.1.2 / `release 17`） | ✅ BUILD SUCCESS（8 源文件，字节码 major 61） | 2026-10-27 10:11 |
| **T-P109 spike·自动化测试** | `mvn -B test`（MySQL 隔离库 `wxxm_spike`） | ✅ **13/13**（0 失败 0 错误） | 2026-10-27 10:19；`docs/test/2026-10-27-t-p109-spike.md` |
| **T-P109 spike·手工启动** | `mvn spring-boot:run` + `curl /probe/health` | ✅ Tomcat 11.0.27 @18082，启动 2.15s，HTTP 200 | 2026-10-27 10:17（`run-manual.log`） |
| **T-P110 文档门禁** | 预算/凭据/任务号/链接 四类检查 | ✅ 全过（无代码可编译，**不伪称测试通过**） | 2026-10-27 10:50；`docs/test/2026-10-27-t-p110-naming-migration.md §9` |
| 本仓库（wxxm） | — | N/A（无业务代码） | — |
| 本仓库集成测试 | — | ⏸ **未执行**（无 Docker；`wxxm_test` 未建） | — |
| 知识检索质量 | — | ⏸ **未测**（零知识文档、零模型；评测集未建） | — |

## 4. 第二轮评审的核心结论

| # | 结论 | 影响 |
|---|---|---|
| 1 | **Spring Boot 3.3.x 已 EOL（2025-06）**，当前受支持为 4.1.x | ✅ 已升 **4.1.2** 并实测通过（`T-P109`，13/13） |
| 2 | 第一轮"直接复用 14 项"**高估**，真实机制资产只有 4 个 | 复用叙事改为"基础设施复用为主" |
| 3 | 上游**没有报告实体**（只有前端打印页） | 必须新建 `report`/`report_version`（`ADR-0027`） |
| 4 | v1 状态机 **NFF 路径无对应边**（自相矛盾） | 新增 `EXCEPTION` 边表（`ADR-0021`） |
| 5 | 报价/配件/诊断修订/售后事件 4 块缺口 | 新增 `T-P209`~`T-P213` |
| 6 | 个人主体小程序**不能用手机号组件** | 改 openid/账号体系（`ADR-0030`） |
| 7 | 无 3D 资产，Three.js 做不出来 | 改 SVG 热点图（`ADR-0029`） |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| — | — | — | 本轮已收尾。下一轮开工前须在此声明 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| R1 | `JAVA_HOME` 默认 jdk-8 | 误判"不可编译" | 显式指定 JDK 21（`docs/knowledge/2026-10-27-build-env.md`） |
| R2 | Boot 4.1 生态：**已实测通过**（13/13），残留 3 项 | P1 需带已知限制开发 | 见 R12~R14；`ADR-0020` 已 Accepted |
| R3 | 无 Docker | 集成测试无法容器化 | 用本地 `wxxm_test` + `-Pit`（`ADR-0025`） |
| R4 | MySQL 无 `VECTOR` | 向量检索只能应用层 | R0→R1→R2 三档（`ADR-0026`） |
| R5 | Ollama 零模型 | B 档无法演示 | 需 `ollama pull`（用户确认磁盘/带宽） |
| R6 | GitHub 504 | 不能 push | 网络恢复后由用户推送 |
| R7 | Git 身份为临时设定 | 作者不符预期 | 用户确认后覆盖（`ADR-0013`） |
| R8 | 小程序个人主体限制 | 手机号方案不可行 | `ADR-0030`；C 档再实现 |
| R9 | 无 3D 授权资产 | 3D 场景做不了 | SVG 替代（`ADR-0029`） |
| R10 | 报告格式未定（PDF/HTML） | 快照存什么 | `T-P101` Q5 定稿 |
| R11 | 质保口径/免确认额度未定 | 规则引擎边界 | `T-P101` Q1/Q2 定稿 |
| R12 | `jjwt-jackson` 带入 Jackson **2.21.7**，Boot 4 用 Jackson **3.1.7** | 误共用 `ObjectMapper` 可能序列化异常 | 业务 JSON 只用 Boot 注入的 Jackson 3；JWT 内部不干预 |
| R13 | MySQL 驱动由 8.3.0 升为 **9.7.0** | 时区/批量/类型行为差异 | P1 用真实 DDL + 分页 + 事务集成测试复验 |
| R14 | **Lombok 未在 spike 验证** | 若沿用可能编译失败 | P1 先做单类验证；不行改 record/手写访问器 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| 审计 | `docs/audit/00`~`05`、`06-round-1-report.md` |
| **评审** | `docs/review/01-architecture-review-r2.md`（本轮主交付） |
| 设计 | `docs/design/01-reuse-matrix.md`、`02-domain-model.md`（v2）、`03-roadmap.md`（A/B/C）、`04-knowledge-assistant-plan.md`、`05-ui-3d-plan.md`（v2）、`06-miniprogram-plan.md`（v2） |
| 治理 | `AGENTS.md`（§14 命名规范）、`STATUS.md`、`TODO.md`、`HANDOFF.md`、`DECISIONS.md`（ADR-0019~0030）、`.workbuddy-ai/memory/INDEX.md` |
| 经验 | `docs/journal/2026-10-27-qi-round1-archaeology.md`、`2026-10-27-qi-round2-review.md`、`2026-10-27-qi-round3-t-p109.md`、`docs/knowledge/*`、`.agents/skills/*` |
| 验证 | `docs/test/2026-10-27-t-p109-spike.md`（spike 工程 `D:\wxxm-spike\p109`，仓库外）、`docs/test/2026-10-27-t-p110-naming-migration.md`（命名迁移清单与例外） |
