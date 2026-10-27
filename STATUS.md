# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-10-27 15:2x (GMT+8) · 更新者：主理人 齐活林（T-P102 收尾）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | **P1 进行中：`T-P102` 数据库迁移链完成 → `T-P103` 契约细化待启动** |
| 技术栈 | Spring Boot 4.1.2 + Java 17 + MyBatis-Plus 3.5.18（`ADR-0020`）；**Flyway 12.4.0**（`ADR-0043`） |
| 下一轮首个任务 | **`T-P103` API 契约首批（认证/报修/工单）** |
| 数据库基线 | **24 表 / 7 触发器 / 6 生成列 / 65 `CHECK` / 24 唯一键 / 61 二级索引**，由唯一迁移链 `db/migrations/V1..V8 + R__` 创建 |
| 领域模型 | 8 态 + `VALID/RETURN/ROLLBACK/EXCEPTION` 四张边表（**合法业务边 11 条**，`B6` 已删）；**24 表 = 核心 10 / 支持 7 / 基础设施 7** |
| 本轮设计修订 | `ADR-0037`~`ADR-0043`；审查记录 `docs/design/08-db-consistency-review.md` |

## 2. 环境矩阵【已核实·2026-10-27】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21 @ `D:\lims-tools\jdk-21.0.12.1+1` | ✅ |
| MySQL | **8.0.44** @ `127.0.0.1:3306`；`CHECK` 强制生效（`ERROR 3819`） | ✅ |
| **Flyway** | **12.4.0**（= Boot 4.1.2 托管版本，Apache-2.0），`flyway-core`+`flyway-mysql`+`mysql-connector-j 9.7.0` | ✅ |
| **GitHub** | **可达**（T-P101 时曾 504），`origin=github.com/BrokenHeart31/wxxm.git` | ✅ 已推送 |
| Docker / MySQL `VECTOR` | 未安装 / 不支持 | ❌（`ADR-0025`/`0026`） |

### 2.1 本地运行基线（改则三处同改）

| 项 | 值 |
|---|---|
| 应用库 | `wxxm` @ `127.0.0.1:3306`（**0 表**，T-P104 后端骨架初始化时才迁移） |
| **测试库** | **`wxxm_test`**（**0 表 0 触发器**，本轮已复位；由 `db/scripts/bootstrap-test-db.sh` 创建） |
| 迁移命令 | `cd db && bash scripts/migrate.sh`（需 `export DB_PASSWORD=...`、JDK 21） |
| 后端 / 前端 | `:8081` / `:5174`（`ADR-0018`/`0010`） |
| 凭据 | 只在环境变量 `DB_PASSWORD`；仓库内 `grep` 零命中 |

## 3. 测试基线（三种状态如实记录）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| **T-P102·首次迁移** | `bash db/scripts/migrate.sh`（空库） | ✅ `Successfully applied 9 migrations`（8 个 Vn + 1 个 R__），2.1s | `docs/test/2026-10-27-t-p102-mysql-verification.md §4` |
| **T-P102·二次迁移** | 同上再跑 | ✅ `Schema … is up to date. No migration necessary.`，**前后结构指纹 diff 为空** | 同上 §4 |
| **T-P102·61 条验收矩阵** | QA 独立执行 | ✅ **55 ✅ / 3 ❌ / 3 `❌ 仅服务层`**（61 条全填实，`⏸=0`） | 同上 `§1`/`§2` |
| **T-P102·`migrate.sh` 退出码** | 篡改迁移文件 → `migrate.sh; echo $?` | ✅ 正常 `0` / 失败 `1`（真 fail-loud） | 主理人实测，2026-10-27 15:1x |
| **T-P102·主理人独立抽验** | `_logs/lead-acceptance.sh`（独立实现，非复用 `db/verify/*`） | ⚠️ A 组 5 项全对（24/7/6/65/零字符集例外），两路径交叉一致；脚本自身 B~E 组有缺陷，结果不采信 | 本轮 §10 |
| 本仓库（wxxm） | — | N/A（仍无业务代码） | — |
| 集成测试 `-Pit` | — | ⏸ 未执行（属 `T-P108`） | — |

**三条 ❌ 的裁决**：① `migrate.sh` 退出码吞错——**已修复并实证**（正常 0 / 失败 1）；② ③ `lims` 指纹口径与主理人不同——**非缺陷**（QA `before≡after` 即隔离性证明，主理人精确口径已给 QA，可复算）。

## 4. 本轮对 T-P101 的关键修订（均已落 `07`/`09`/`api-spec`）

| # | 修订 | 结果 |
|---|---|---|
| 1 | 删 `B6` 与 `order:rollback:delivered`，`S70` 绝对终态 | 合法业务边 12→**11** |
| 2 | 不建 `quote` 父表（收窄 `ADR-0022`） | 报价两态合看，`ADR-0039` |
| 3 | 新增 `idempotency_record` | 表数 23→**24**（`ADR-0040`） |
| 4 | `repair_order` 补 9 列、`report_version` 补 4 列 | 与 `api-spec` 契约字段对齐 |
| 5 | 配件流水七值闭集（`ADR-0041`） | `RELEASE` 有了专有枚举 |
| 6 | 金额两级 `12,2`/`14,2`、折扣先于计税 | 防止 100 行汇总溢出 |
| 7 | 不可变触发器判据改"**非草稿即冻结** `OLD.status <> 1`" | 堵住 `SENT` 原地改价与 `2→1` 回退两个后门 |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| — | — | — | 本轮已收尾。下一轮开工前须在此声明 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| R1 | `JAVA_HOME` 默认 jdk-8 | 误判"不可编译" | 显式指 JDK 21（`docs/knowledge/2026-10-27-build-env.md`） |
| R2 | **`wxxm_test` 无归属约定** | 两个 Agent 并发操作互相作废证据（本轮发生 2 次） | 已立规：**同一时刻只有一个 Agent 持有该库**，操作前广播、复位必回查对象数 |
| R3 | **`R__` 种子只在纯净库可重跑** | 有业务数据后重跑即 `3819` | 生产不加载 `db/seed`（`09 §6.4`）；已记 `db/README.md` |
| R4 | **`migrate.sh` 退出码缺陷已修**，但 `bootstrap/reset` 未做同等失败注入测试 | CI 依赖退出码 | 下一轮补 |
| R5 | 无外键：**DB 不拒绝非法关联** | "非法外键被拒绝"只能在服务层验证 | 已在 `09 §1.8` 正面声明 + 迁移 orphan 自检兜底（用户裁决 `08 §13 N1`） |
| R6 | `09` 已 1397/1400 行 | 再加内容会破预算 | 闸门：超 1400 按 核心/支持/基础设施 三册拆分 |
| R7 | Boot 4.1 生态三项（Jackson 并存 / 驱动 9.7.0 / Lombok 未验） | P1 需带已知限制开发 | `T-P104` 处理 |
| R8 | Ollama 零模型 / 知识检索未测 | B 档演示 | `T-P404` 建评测集 |
| R9 | 本轮 4 次"自述状态与实测不符" | 文档可信度 | 已立规：**引用任何条数必须 `grep -c` 自数并贴输出**（QA `§2.3 E6`） |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **DDL/迁移** | `db/migrations/V1..V8`、`db/seed/R__seed_reference.sql`、`db/pom.xml`、`db/scripts/{bootstrap-test-db,migrate,reset-test-db}.sh`、`db/verify/*`、`db/README.md` |
| 设计 | `docs/design/07`（修订）、**`08-db-consistency-review.md`（新）**、**`09-db-schema.md`（新，列级唯一权威）**、`02`（加取代横幅） |
| 契约 | `docs/api/api-spec.md`（378→410 行） |
| 测试 | **`docs/test/2026-10-27-t-p102-test-plan.md`（359 行，61 用例）**、**`…-mysql-verification.md`（369 行，全填实）** |
| 治理 | `AGENTS.md`（§4/§6.3/§9 修订）、`DECISIONS.md`（ADR-0037~0043 + 0007/0022/0023/0024/0033/0035/0036 修订）、`docs/archive/decisions/` |
| 经验 | `docs/journal/2026-10-27-qi-round6-t-p102.md`、**`docs/knowledge/2026-10-27-db-invariant-guards.md`（新）** |
