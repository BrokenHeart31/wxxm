# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**T-P109 技术栈 Spike（2026-10-27）**。

---

## 0. 三十秒版

技术栈**已定且已实测**：Spring Boot **4.1.2** + Java 17（编译目标）+ MyBatis-Plus **3.5.18**（Boot 4 starter + jsqlparser）。四项强制验证与 5 类关键依赖全部通过（13/13）。
下一轮第一件事：**`T-P110` 命名迁移（去 `ai`）**，完成后再进 `T-P101` 领域建模。**不要**再纠结框架选型。

---

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | Spike 工程（8 主类 + 6 测试类，Boot 4.1.2） | `D:\wxxm-spike\p109`（**仓库外，不入库**） |
| 2 | 技术验证报告（版本矩阵/四项验证/失败分类/未决项） | `docs/test/2026-10-27-t-p109-spike.md` |
| 3 | `ADR-0020` 由 Proposed → **Accepted**（含已知限制） | `DECISIONS.md` |
| 4 | `ADR-0001` 正式标记 Superseded | `DECISIONS.md` |
| 5 | `AGENTS.md §1` 技术栈表更新为已定 | `AGENTS.md` |
| 6 | 隔离测试库 `wxxm_spike` + `probe_record` 表 | 本机 MySQL（未触碰 `wxxm`/`lims`） |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | `docs/p0-archaeology`（**未 push**，GitHub 504） |
| 已提交 | 见 `git log --oneline -1`；本轮为文档 + ADR 变更 |
| 未提交 | 收尾时应为 0；以 `git status --short` 为准 |
| `_reference/lims` | **未改一字节**：0 改动，HEAD `f557e0c` |

## 3. 测试真实运行情况（全部实跑）

| 命令 | 时间 | 结果 |
|---|---|---|
| `mvn -B -DskipTests compile`（spike） | 10:11 | ✅ BUILD SUCCESS（8 源文件，`release 17`，字节码 major 61） |
| `mvn -B test`（spike，MySQL `wxxm_spike`） | 10:12 / 10:19 | ✅ **13/13**，0 失败 0 错误 |
| `mvn spring-boot:run` + `curl /probe/health` | 10:17 | ✅ Tomcat 11.0.27 @18082，启动 2.153s，HTTP **200** |
| 参考项目 `mvn -o test`（第一轮） | 09:28 | ✅ 261/261（仅作上游基线，非本项目成绩） |
| 本项目业务测试 | — | ⏸ 无业务代码 |

## 4. 未解决问题与风险（按优先级）

1. **Jackson 2 / 3 并存**：`jjwt-jackson` 带 Jackson 2.21.7，Boot 4 用 Jackson 3.1.7。业务 JSON 只用 Boot 注入的 Jackson 3，**禁止共用同一个 `ObjectMapper`**。
2. **MySQL 驱动 9.7.0**（原 8.3.0）：需用真实 DDL 复验时区/批量/类型行为。
3. **Lombok 未验证**：P1 先做单类验证，不行改 record/手写访问器。
4. **`SERVER__PORT` 环境变量**：本机会把 `server.port` 覆盖成 58517（Agent 端口）。启动前 `unset SERVER__PORT`，或命令行 `--server.port=xxxx`。
5. **Ollama 零模型** → B 档演示前必须 `ollama pull`。
6. **GitHub 504** → 仍无法 push。
7. **Git 身份为临时设定**（`BrokenHeart31`）→ 需用户确认。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| 业务代码 / DDL / 页面 | 本轮只做技术栈验证 |
| Boot 4.0.9 / 3.5.16 对照 | 4.1.2 无版本特异性问题，避免无效工作（标 `NOT TESTED`） |
| Lombok / AOP 验证 | spike 刻意不引入，留作 P1 小验证 |
| 把 spike 搬进仓库 | 明确隔离；保留在 `D:\wxxm-spike\p109` 供复现 |
| 改原项目依赖 / 改 `wxxm` 库 | 禁止项 |

## 6. 下一轮从哪开始（唯一入口）

| 项 | 值 |
|---|---|
| 任务编号 | **`T-P110`** 命名迁移（去 `ai`） |
| 必读（≤10 分钟） | `docs/test/2026-10-27-t-p109-spike.md §9` → `AGENTS.md §14` → `DECISIONS.md ADR-0019/0020` |
| 做什么 | 按 `AGENTS.md §14` 扫描并替换**项目自有**的 `ai` 标识；保留 `.workbuddy-ai/` 与上游 `ai/`、`AiController`、`ai_*` 证据路径 |
| 完成定义 | 全仓 `grep` 无自有 `ai_*`/`Ai*`/`ai.` 标识；文档引用无断链；`STATUS/TODO/HANDOFF` 同步 |
| 之后 | `T-P101` 领域模型 v2（四张边表）→ `T-P102` 迁移链（含 `wxxm_test`） |

## 7. 下一轮开工前必须知道的约束

1. **构建必须显式指定 JDK 21**（`JAVA_HOME=D:\lims-tools\jdk-21.0.12.1+1`），编译目标是 17。
2. **分页必须带 `mybatis-plus-jsqlparser`**，缺失只在运行期报错。
3. **`@EnableMethodSecurity` 必须显式声明**，否则 `@PreAuthorize` 静默失效。
4. **状态机四张边表**：`VALID/RETURN/ROLLBACK/EXCEPTION`，不得合并。
5. **终态不复活**：已交付/已取消的后续问题走 `after_sales_case`。
6. **模型不裁决**：保修/报价/质检/库存只落 `assistant_suggestion`。
7. **命名**：自有标识用 `assistant/model/knowledge`，禁 `ai`。
8. **运行基线**：库 `wxxm` · 后端 8081 · 前端 5174（三处同改）；测试库 `wxxm_test`（待建）。
9. **spike 工程只读参考**：`D:\wxxm-spike\p109` 不并入业务仓库。
