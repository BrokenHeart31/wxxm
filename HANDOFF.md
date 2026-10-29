# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**T-P113 迁移账号最小权限化（2026-10-29）**。

---

## 0. 三十秒版

`T-P113` 完成：迁移不再用 `root@localhost`（`ON *.* WITH GRANT OPTION`），改用 **`wxxm_migrator@localhost`**，
只持 **8 项 schema 级权限**（`SELECT/INSERT/UPDATE/DELETE/CREATE/CREATE TEMPORARY TABLES/INDEX/TRIGGER`），
**0 条全局授权、无 `GRANT OPTION`、不能建库/删库/建用户/跨库**。在一次性隔离库 `wxxm_t113` 上
用该账号跑通 V1–V9（10 版本，24 表/7 触发器，与基线结构等价），二次运行 `up to date`；
临时收回一项权限后迁移**失败并 exit 1**（未被伪装成成功）；15 条越权尝试全部被 MySQL 拒绝。

**P2 仍未冻结**：`T-P215` 全链路验收未执行。

**下一轮唯一入口：`T-P207`（可重复演示数据）**——前置 `T-P113` 已解除，见 §6。

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | 权限需求矩阵（从 V1–V9 真实 SQL 反推：24 `CREATE TABLE`、33 临时表、7 触发器、40 `INSERT`、4 `UPDATE`、1 `DELETE`、48 `SELECT`） | `docs/design/13-db-migrator-least-privilege.md §2` |
| 2 | 管理员置备脚本（含三条反向断言：全局授权 0 / 无 GRANT OPTION / schema 白名单） | `db/scripts/provision-migrator.sh` |
| 3 | 迁移脚本改造：硬拒绝 root、只读 `WXXM_MIGRATOR_PASSWORD`、`CURRENT_USER()` 身份断言、schema 白名单（`wxxm_test` + `wxxm_t113`） | `db/scripts/migrate.sh` |
| 4 | 越权拒绝测试（15 条，可重复执行） | `db/scripts/verify-migrator-denials.sh` |
| 5 | Flyway 默认账号由 `root` 改为 `wxxm_migrator` | `db/pom.xml` |
| 6 | `ADR-0056` | `DECISIONS.md` |
| 7 | 执行手册更新（前置条件/四步流程/runbook/禁止项 +2） | `db/README.md` |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | `feat/p1-exit-p2-core`（**无 upstream，从未推送**） |
| 代码/脚本 | 本轮改动**尚未提交**（待独立 QA 复核后一并提交） |
| `db/migrations/V1..V9` | **零改动**（历史迁移不可变） |
| `wxxm` / `lims` 库 | **未被写入**（`wxxm` 仍 0 表；`lims` 28 表未变） |
| `wxxm_test` | **未清空、未重建**；仅以迁移账号做了幂等二次运行 |
| `_logs/**` | gitignored，不入库 |

## 3. 验证真实结果（2026-10-29 本机实测）

| 项 | 结果 |
|---|---|
| 授权 | `SHOW GRANTS`：`USAGE ON *.*`（隐式，无权限）+ 8 项 `ON wxxm_test.*` / `ON wxxm_t113.*`；`WITH GRANT OPTION` **0 处** |
| 既有库二次运行 | `Schema wxxm_test is up to date. No migration necessary.`，exit **0** |
| 隔离库全新迁移 | `Successfully applied 10 migrations`，exit **0**，`tables=24 triggers=7` |
| 结构等价性 | 表 25/25 一致；`CHECK` 65=65；索引 86=86；触发器 7=7 |
| 缺权限 | 收回 `CREATE TEMPORARY TABLES` 后 V1 第 175 行 `1044`，脚本 **exit 1**，`flyway_schema_history` 留 1 行 `success=0` |
| 越权拒绝 | `PASS=15 FAIL=0`，exit **0** |
| 触发器 `DEFINER` | 7/7 = `wxxm_migrator@localhost`（见 `R34`） |

> 证据日志：`_logs/t113-migrate-rerun.log`、`t113-migrate-fresh2.log`、`t113-migrate-denied.log`、`t113-denials.log`（均 gitignored）。

## 4. 未解决问题与风险（按优先级）

1. **`R2` 服务器变量是实例级放宽**：`log_bin_trust_function_creators=1` 已 `SET PERSIST`。
   换机/重装 MySQL 必须重设，否则 V4 建触发器报 `1419`。**这条不写进部署清单就会踩**。
2. **`R34` 触发器 `DEFINER = wxxm_migrator`**：该账号**不得删除**，否则触发器报 `1449`。
   迁移账号改名 = 需要新迁移重建 7 个触发器。
3. **`R3` 迁移账号无 `ALTER`**：`V10+` 一旦出现 `ALTER TABLE` 会 `1142` 失败。
   这是有意的最小化；扩权须按 design §6.1 走管理员操作并留痕。
4. **`R4` 迁移账号无 `DROP`**：半成品 DDL 清理只能由 DBA 做（runbook 已改）。
5. **`R6` `wxxm_test` 现有 7 个触发器仍是 `DEFINER=root@localhost`**（历史库未重建）；
   隔离库是 `wxxm_migrator`。两种 DEFINER 短期共存，重建库后统一。
6. **`R16` 已关闭**，但本机 `setup-mysql.bat` 里仍有 root 口令（不在仓库）。
7. **`T-P215` 未过** → P2 未冻结。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| 演示数据重建脚本 | `T-P207`，本轮禁止提前开发 |
| 配件业务（`T-P204`/`T-P210`） | 同上 |
| 应用运行账号 / 演示数据账号 | 任务明确"其他账号仅做现状核查"，本轮只做迁移账号 |
| 修改 `V1..V9` | 历史迁移不可变 |
| 清空/重建 `wxxm_test` | 任务明令禁止 |
| `git push` / 改 `main` | 未授权；分支保持无 upstream |

## 6. 下一轮从哪开始（唯一入口）

```
T-P207 可重复演示数据（ADR-0054：db/seed/demo/ + scripts/reset-demo.sh）
   |  前置：T-P113 ✅（本轮完成）
   |  约束：演示脚本**不得**用 wxxm_migrator / root；须单独定义受限身份与目标表范围
   v
T-P215 全链路验收门禁（17 边流水断言 / T-P213 / T-P209 / T-P108b 复核）
   |  T-P215 报告必须写明实际连接身份（CURRENT_USER()），不能只写"连接成功"
   v
P2 冻结判定
```

配件线（`T-P204` → `T-P210`）可并行，但业务写入必须走**应用运行账号**（后续创建），
不得用迁移账号处理每笔库存流水。

### 6.1 启动前必读（按序，≤25 分钟）

1. `docs/design/13-db-migrator-least-privilege.md`（矩阵 + 触发器 DEFINER + 残余风险）
2. `db/README.md` §1（账号/口令/服务器前置）与 §5（runbook：DROP 属 DBA）
3. `docs/test/2026-10-29-p2-stabilization.md` §6（`T-P215` 剩余项）
4. `DECISIONS.md`：`ADR-0054`（演示数据不进 Flyway 链）、`ADR-0056`（迁移账号）
5. `docs/journal/2026-10-29-qi-p2-stabilization.md` §4（四个坑）

### 6.2 启动门禁

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 单测 | `mvn -o -B clean test` **≥106** 且全绿 |
| 2 | 集成 | `mvn -o -B -Pit test` **≥132** 且全绿 |
| 3 | 迁移身份 | `bash db/scripts/migrate.sh` 输出 `CURRENT_USER() = wxxm_migrator@localhost` |
| 4 | 无全局授权 | `SHOW GRANTS` 中除 `USAGE ON *.*` 外无 `ON *.*` |
| 5 | 越权 | `bash db/scripts/verify-migrator-denials.sh` → `FAIL=0` |
| 6 | 库卫生 | `wxxm_test` 无夹具残留；`part`/`part_stock` 为 3/3 |

## 7. 下一轮开工前必须知道的约束

1. **迁移唯一入口** `db/scripts/migrate.sh`，账号固定 `wxxm_migrator`；root 会被硬拒绝。
2. **两套口令**：`WXXM_MIGRATOR_PASSWORD`（迁移）/ `DB_PASSWORD`（管理员，仅置备与清理）。两者不得相同。
3. **`wxxm_test` 独占**：`-Pit` 与 `db/verify` 不得同时跑。
4. **换机三件事**：`log_bin_trust_function_creators=1` → `provision-migrator.sh` → 核对 `SHOW GRANTS`。
5. **不要删 `wxxm_migrator`**（触发器 DEFINER 依赖它）。
6. **不要给迁移账号加 `ALTER`/`DROP`** 来"图省事"：扩权要有真实迁移与记录。
7. 切片夹具 `@Profile("slice")` 隔离；集成夹具 `@Transactional` 回滚 + 自建行（不改种子行）。
8. 带不可变触发器的表（`quote_version`/`quote_item`/`report_version`）夹具只能在事务内造。
9. 判断"并发是否已写入"必须用当前读（`FOR UPDATE`）。
