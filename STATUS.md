# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-10-27 10:05 (GMT+8) · 更新者：主理人 齐活林（第二轮评审收尾）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | **P0 完成 + 第二轮架构评审完成 → P1 未启动**（业务代码 0 行） |
| 本轮任务 | `T-P017`~`T-P019`（评审/修订/命名迁移）见 `TODO.md` |
| 下一轮首个任务 | **`T-P109` 技术栈 spike**（Boot 4.1 + MP 3.5.17），通过后才进 `T-P101` |
| 项目命名 | **数码设备售后维修与质保追溯平台**（不再使用"AI 驱动"；`ADR-0019`） |
| 代码复用率 | 分维度区间估计，见 `docs/review/01-architecture-review-r2.md §1.3`；**不给单一百分比** |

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
| 本仓库（wxxm） | — | N/A（无业务代码） | — |
| 本仓库集成测试 | — | ⏸ **未执行**（无 Docker；测试库未建） | — |
| 知识检索质量 | — | ⏸ **未测**（零知识文档、零模型；评测集未建） | — |

## 4. 第二轮评审的核心结论

| # | 结论 | 影响 |
|---|---|---|
| 1 | **Spring Boot 3.3.x 已 EOL（2025-06）**，当前受支持为 4.1.x | 建议升 4.1（`ADR-0020`，待 spike）；回退 3.5.16 |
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
| R2 | Boot 4.1 生态兼容未知 | 可能卡住 P1 | `T-P109` spike 半天；失败切 3.5.16 |
| R3 | 无 Docker | 集成测试无法容器化 | 用本地 `wxxm_test` + `-Pit`（`ADR-0025`） |
| R4 | MySQL 无 `VECTOR` | 向量检索只能应用层 | R0→R1→R2 三档（`ADR-0026`） |
| R5 | Ollama 零模型 | B 档无法演示 | 需 `ollama pull`（用户确认磁盘/带宽） |
| R6 | GitHub 504 | 不能 push | 网络恢复后由用户推送 |
| R7 | Git 身份为临时设定 | 作者不符预期 | 用户确认后覆盖（`ADR-0013`） |
| R8 | 小程序个人主体限制 | 手机号方案不可行 | `ADR-0030`；C 档再实现 |
| R9 | 无 3D 授权资产 | 3D 场景做不了 | SVG 替代（`ADR-0029`） |
| R10 | 报告格式未定（PDF/HTML） | 快照存什么 | `T-P101` Q5 定稿 |
| R11 | 质保口径/免确认额度未定 | 规则引擎边界 | `T-P101` Q1/Q2 定稿 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| 审计 | `docs/audit/00`~`05`、`06-round-1-report.md` |
| **评审** | `docs/review/01-architecture-review-r2.md`（本轮主交付） |
| 设计 | `docs/design/01-reuse-matrix.md`、`02-domain-model.md`（v2）、`03-roadmap.md`（A/B/C）、`04-knowledge-assistant-plan.md`、`05-ui-3d-plan.md`（v2）、`06-miniprogram-plan.md`（v2） |
| 治理 | `AGENTS.md`（§14 命名规范）、`STATUS.md`、`TODO.md`、`HANDOFF.md`、`DECISIONS.md`（ADR-0019~0030）、`.workbuddy-ai/memory/INDEX.md` |
| 经验 | `docs/journal/2026-10-27-qi-round1-archaeology.md`、`docs/journal/2026-10-27-qi-round2-review.md`、`docs/knowledge/*`、`.agents/skills/*` |
