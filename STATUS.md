# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-10-29 10:40 (GMT+8) · 更新者：主理人 Agent（P2 稳定化收口）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | **P1 已通过退出门禁**；**P2 核心闭环已交付并完成稳定化**；**`T-P113` 迁移账号最小权限化已完成**（`docs/design/13-db-migrator-least-privilege.md`）；**`T-P215` 全链路验收尚未执行**，故 **P2 未冻结** |
| 已交付 | `T-P106`/`T-P201`/`T-P202`/`T-P203`/`T-P205`/`T-P206`/`T-P212`/`T-P214` **✅**；`T-P209`/`T-P213` **🔵 实现已落地、缺独立验收** |
| 未开工 | `T-P204`（配件消耗）/`T-P210`（配件台账）/`T-P211`（售后事件）/`T-P207`（演示数据）/`T-P215`（验收门禁） |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK 21 编译）+ MyBatis-Plus 3.5.18（`ADR-0020`）；Flyway 12.4.0（`ADR-0043`）；Spring Security 7.1.2；jjwt 0.12.6 |
| 后端工程 | `backend/`（`com.wxxm`）；端口 8081，context-path `/api`；已实现 **28 个契约端点** + `/health` + dev/test 探针各 1 |
| 契约版本【已核实】 | **`v2.2`**（`docs/api/api-spec.md`；**LF 归一化 `sha1=e5a4fd91…`**，口径见 `docs/api/README.md`；`ADR-0052` 收窄非法状态迁移为 HTTP 400） |
| RBAC 数据基线【已核实】 | `sys_role` 7 / `sys_menu` **37**（5 目录 + 32 权限行）/ `sys_role_menu` **111** |
| 数据库基线【已核实】 | 24 业务表 + `flyway_schema_history` = **25 表** / 7 触发器 / 65 `CHECK` / `flyway` 10 行（`success=1`） |
| 领域模型【已核实】 | 8 态 + `VALID/RETURN/ROLLBACK/EXCEPTION` 四张边表（17 边 / 13 动作码） |
| 分支 / 提交 | `feat/p1-exit-p2-core`（**无 upstream，未推送**）；代码最终 `375b53d`（QA 复核对象 `b353380`，其上为二轮 QA 处置） |

## 2. 环境矩阵【已核实·2026-10-28】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | **8.0.44** @ `127.0.0.1:3306`；`CHECK` 强制生效（`ERROR 3819`） | ✅ |
| 默认 shell `java` | **1.8.0_504**（PATH 上还是 JDK 8） | ⚠️ 必须显式 `source _logs/env.sh` 切到 JDK 21 |
| Git Bash | 无 `/bin/sh`；`mvn` 直调可用，**不可**放进 `#!/bin/sh` 脚本 | ⚠️ 见 R22 |
| MySQL 客户端 | 不在 PATH，需 `"$MYSQL_BIN"`（`_logs/env.sh` 导出） | ⚠️ |

### 2.1 本地运行基线（改则三处同改）

| 项 | 值 |
|---|---|
| 应用库（将来） | `wxxm` @ `127.0.0.1:3306`（**0 表**，三轮均未触碰） |
| **后端默认连接库** | **`wxxm_test`**（`ADR-0050`）；`wxxm`/`lims` 不得出现在默认值或注释示例 |
| 迁移命令 | `bash db/scripts/migrate.sh`（需 **`WXXM_MIGRATOR_PASSWORD`**、JDK 21；账号固定 `wxxm_migrator`，**脚本硬拒绝 root**；禁止绕过） |
| 后端启动 | `cd backend && java -jar target/wxxm-backend-0.1.0-SNAPSHOT.jar`（需 `DB_PASSWORD` + `WXXM_JWT_SECRET`） |
| 后端 / 前端端口 | `:8081` / `:5174`（`ADR-0018`/`0010`） |
| 凭据 | 只在环境变量 `DB_PASSWORD`（管理员）/ `WXXM_MIGRATOR_PASSWORD`（迁移）/ `WXXM_JWT_SECRET` / `WXXM_DEV_PASSWORD`；仓库内 grep 零命中 |
| 本地环境装载 | `source _logs/env.sh`（gitignored；解析口令**不回显**） |

## 3. 测试基线（只写真实跑过的）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| **后端单测/切片** | `cd backend && mvn -o -B clean test` | ✅ **106/106**，exit 0（P1 出口 48 → P2 首段 96 → 本轮 106） | 本轮主理人独立复跑 |
| **后端集成（真库）** | `cd backend && mvn -o -B -Pit test` | ✅ **132/132**，exit 0（P1 出口 44 → P2 首段 103 → 本轮 132） | 同上 |
| **真 socket HTTP** | 集成内 `AuthLiveHttpIT`（`RANDOM_PORT` + 真 Tomcat） | ✅ 6/6 | 同上 |
| **Flyway 双入口** | 启动前后 `flyway_schema_history` 快照对比 | ✅ `diff=0` | `T-P104` + QA R1 第 9 项 |
| **G-05 篡改态** | 隔离副本 + 一次性库 | ✅ 正常 exit=0 / 篡改 exit=1 | QA R1 第 13 项 |
| **NFF 六前置** | `NffCloseIT` 15 条 | ✅ 全绿（1 正例 + 六前置 + 审批 3 + 权限 2 + 状态 1 + 参数 1） | `docs/test/2026-10-29-p2-stabilization.md §3` |
| **拒绝报价** | `QuoteRejectIT` 11 条 | ✅ 全绿（含 savepoint 回滚证明） | 同上 `§4` |
| **业务唯一键冲突** | `ReservationReleaserTest` 8 + `PartBizKeyConflictIT` 3 | ✅ 全绿（含**真实 1062** 与死锁映射） | 同上 `§5` |
| `shouldAllowTechSubmitDiagnosis` | 三层口径 | 层 1 ✅ / 层 2 ✅ / **层 3 仍挂 `T-P215`**（`WarrantyFlowIT` 已跑通含 TECH 提交诊断的链路，**台账待复核**） | `T-P108b` |
| 独立 QA | 本轮两轮 | R1 在 `4bba53b` 查出 1 条 P1；修复后 R2 在 `b353380` 判定"有条件通过" | `docs/test/2026-10-29-p2-stabilization.md §8` |
| `db/verify/run-verify.sh` | 未与 `-Pit` 同跑 | ⏸ 本轮未执行 | 与 `-Pit` 同库互斥 |

## 4. 本轮关键修订

| # | 修订 | 结果 |
|---|---|---|
| 1 | 审计对象 173 项建 2 个本地检查点（`2f32059` 文档 / `bea1fa1` 后端） | 成果不再只存在于工作区 |
| 2 | `A-01` 补 `NffCloseIT` 15 条 | NFF 六前置从"零覆盖"到逐条可证 |
| 3 | `A-02` 补 `QuoteRejectIT` 11 条 | 拒报价从"零测试"到历史/权限/状态/幂等全覆盖 |
| 4 | `A-07` 三分业务键冲突（同参跳过 / 异参 422 / 并发 409）+ 死锁也映射 409 | 不再出现未处理的 500 |
| 5 | QA `P1-1`：并发回读改**当前读**（`FOR UPDATE`） | 409 分支从死代码变为可达 |
| 6 | `TODO.md` P2 台账按证据重写；`T-P209`/`T-P213` 记 🔵 而非 ✅ | 台账与代码一致 |
| 7 | 契约哈希订正为 `sha1=e5a4fd91…`；`docs/api/README` 删除"全部端点未实现" | 两处失真陈述已改 |
| 8 | 机器绝对路径 2 处改占位 | 他机可复现 |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| — | 无 | — | 本轮已收口；下一轮开工前先声明 `db/**` 或 `backend/**` 所有权 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| R11 | 无状态 JWT 无法即时吊销 access token | 停用账号 ≤30 分钟窗口 | 首版接受；`/me` 实时 |
| ~~R16~~ | ~~迁移以 root `ON *.*` 执行~~ | — | ✅ **迁移侧已关闭**（`T-P113`/`ADR-0056`：`wxxm_migrator` 仅 8 项 schema 级权限、0 条全局授权）。**应用侧未关**：`application.yml` 的 `WXXM_DB_USER` 仍默认 `root`（design 13 `R8`）；`wxxm_test` 既有触发器 `DEFINER` 仍是 root（`R6`） |
| R18 | `V9` 用 `VALUES()`（8.0.44 弃用告警） | 未来版本可能移除 | 不改 `V9`；`V10+` 用行别名 |
| R19 | `04-transaction-and-concurrency.sh` 直接改种子行 | 基线不可复现 | `T-P114`（风险接受） |
| R20 | 后端默认连 `wxxm_test`（不是应用库 `wxxm`） | 与长期口径不同 | `ADR-0050`；等 `T-P113` 后再切 |
| R24 | `/api/probe/diagnosis-write` 是非契约探针（仅 dev/test） | 生产 profile 不存在 | `T-P202` 已落地，**可删**；删前需确认无测试依赖（`AuthFlowIT`/`AuthLiveHttpIT` 仍在用） |
| R26 | `T-P108b`（层 3 鉴权）台账仍记"未执行" | 与实测不符 | **`T-P215` 时重新判定**，不要继续挂账 |
| R27 | 前端 `T-P105` 未开工 | 无 UI 可演示 | P2 门禁只认 HTTP+DB；UI 顺延 |
| R28 | P3 缺陷 16 条（QA 两轮累计） | 答辩前需收敛 | 见 P1 出口报告 §6 |
| **R30** | `sameRelease` 把"服务端算出的 outstanding"当参数比较 | 两次之间预留被部分消耗时，同 `requestId` 重试会判 422 而非幂等 | `T-P210` 设计三段流水时重新确认口径 |
| **R31** | 1062 后 `FOR UPDATE` 需排他锁，理论上仍可能死锁 | 已映射为 409（可重试），不落 500 | 保留；压测时观察 `1213` 频率 |
| **R32** | `T-P209`/`T-P213` 实现已落地但无独立验收 | 台账不能记 ✅ | 归 `T-P215` |
| **R34** | 触发器 `DEFINER = wxxm_migrator@localhost`（隔离库实测 7/7） | 删除该账号将使触发器报 `1449` | 账号不得删除；改名须同步重建触发器 |
| **R35** | `log_bin_trust_function_creators=1` 是**实例级**放宽 | 任何有 `TRIGGER` 权限的账号可建触发器（少了 SUPER 闸门） | 已 `SET PERSIST` 并记入 `db/README` §1；换机必须重设。替代方案是给账号 SUPER（更差） |
| **R33** | `act()` 链路上除"回读"外的语句（`releaseStock` 等）若遇锁等待超时/死锁，仍会落 500 | 极低概率的契约破坏 | 建议在 `GlobalExceptionHandler` 加 `PessimisticLockingFailureException → 409/4202` 兜底；由 `T-P113` 轮顺手做 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **后端** | `backend/`（`pom.xml` / `src/main/java/com/wxxm/**` / `src/test/java/com/wxxm/**` / `README.md`） |
| **契约** | `docs/api/api-spec.md`（`v2.2`）+ 三分册 + `api-acceptance-matrix.md` + `README.md`（冻结哈希） |
| **设计** | `docs/design/07-domain-arch.md`、`10-rbac-v9-design.md`、`11-p2-core-loop-arch.md`、`12-p2-contract-deltas.md`、**`13-db-migrator-least-privilege.md`** |
| **数据库** | `db/migrations/V1..V9`、`db/seed/R__seed_reference.sql`、`db/verify/`、`db/README.md`（**三轮零改动**） |
| 测试 | `docs/test/2026-10-28-p1-exit-gate.md`、`2026-10-28-t-p115*.md`、`2026-10-29-p2-stabilization.md`、`2026-10-28-t-p104-backend-skeleton.md`、`2026-10-28-t-p111-qa-audit.md` |
| 审查 | `docs/review/02-p2-checkpoint-independent-audit.md` |
| 治理 | `DECISIONS.md`（`ADR-0052`~`0055` 为本轮新增）、`TODO.md`、`HANDOFF.md`、`docs/journal/2026-10-29-qi-p2-stabilization.md` |
