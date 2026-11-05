# 13 · 数据库迁移账号最小权限设计（T-P113）

> 目标：把"迁移用 root `ON *.*`"换成**可验证的 schema 级最小权限账号**，并在隔离库证明
> 迁移链仍然完整可用、越权一律被拒。
> 决策记录：`ADR-0056`。执行手册：`db/README.md` §1/§2/§5。
> 本文所有数字与报错均来自 2026-10-29 本机实测（MySQL 8.0.44）。

---

## 1. 改造前的事实（风险 R16）

| 项 | 实测值 |
|---|---|
| 实例上的账号 | 仅 `root@localhost`（+ 3 个 MySQL 内置账号），**没有任何业务/迁移专用账号** |
| `root@localhost` 授权 | `... ON *.* TO root@localhost WITH GRANT OPTION`（含 `SUPER`/`FILE`/`CREATE USER`/`PROCESS`/`SHUTDOWN`/…） |
| 迁移入口 | `db/scripts/migrate.sh` 默认 `DB_USER=root` |
| Flyway 配置 | `db/pom.xml` 默认 `<db.user>root</db.user>` |
| 隔离手段 | 只有脚本里的**库名硬断言**（`DB_NAME == wxxm_test`）；账号本身没有任何边界 |

> 结论：迁移路径与"能删掉 `lims`/`wxxm`、能建用户、能关实例"的账号是同一个。这就是 `R16`。

---

## 2. 权限需求矩阵（从真实 SQL 反推，不靠"Flyway 大概需要什么"）

统计口径：`db/migrations/V1..V9` + `db/seed/R__seed_reference.sql` 中以行首关键字计数。

| 实际操作 | 数量 | 证据（示例） | 需要的权限 | 是否授予 |
|---|---:|---|---|---|
| `CREATE TABLE`（含内联 `KEY`/`CHECK`/生成列） | **24** | `V1:…`、`V2__master_data.sql:96` | `CREATE` | ✅ |
| `CREATE TEMPORARY TABLE`（fail-loud 断言载体） | **33** | `V1__infra_branch_rbac.sql:175`；V9 有 18 组 | **`CREATE TEMPORARY TABLES`** | ✅ |
| `DROP TEMPORARY TABLE` | 33 | 同上（成对出现） | 同上（**不需要** `DROP`） | ✅（同项） |
| `CREATE TRIGGER` | **7** | `V4` ×3、`V6` ×3、`V7` ×1 | `TRIGGER`（+ 见 §3 的服务器前置） | ✅ |
| `INSERT`（业务基线 + 种子 + 断言行） | 40 | `V1:…`、`R__seed_reference.sql` | `INSERT` | ✅ |
| `UPDATE`（V9 授权收敛） | 4 | `V9__rbac_reconcile.sql` | `UPDATE` | ✅ |
| `DELETE`（V9 集合差收敛） | 1 | `V9__rbac_reconcile.sql` | `DELETE` | ✅ |
| `SELECT`（自检、`information_schema` 统计） | 48 | 每个 `Vn` 末尾 `should_be_*` | `SELECT` | ✅ |
| `SET @var`（会话变量） | 17 | 各 `Vn` | 无需权限 | — |
| Flyway 自建历史表 | 1 | `CREATE TABLE flyway_schema_history` | `CREATE` | ✅ |
| Flyway 历史表**二级索引** | 1 | `flyway_schema_history_s_idx (success)` | **`INDEX`**（`CREATE INDEX` 于已存在表） | ✅ |
| Flyway 历史表读写 | 每版本 | `INSERT`/`UPDATE`/`SELECT` | 同上 DML | ✅ |
| 物理外键 | **0** | `grep -ri "FOREIGN KEY"` 无命中 | 不需要 `REFERENCES` | ❌ 不授予 |
| `ALTER TABLE` | **0** | V1–V9 无 | 不需要 `ALTER` | ❌ 不授予（见 §6 风险） |
| `DROP TABLE`/`DROP TRIGGER` | **0** | 迁移链内无 | 不需要 `DROP` | ❌ 不授予（故障清理交 DBA） |
| 视图/存储过程/事件 | **0** | 无 | 不需要 `CREATE VIEW/ROUTINE/EVENT` | ❌ |
| 跨库访问（`lims`/`wxxm`） | **0** | 迁移只碰目标库 | 不需要任何跨库权限 | ❌ |

### 2.1 最终授权（逐项列举，schema 级）

```sql
GRANT SELECT, INSERT, UPDATE, DELETE,
      CREATE, CREATE TEMPORARY TABLES, INDEX, TRIGGER
  ON `wxxm_test`.* TO 'wxxm_migrator'@'localhost';
```

- **没有** `ON *.*`；`SHOW GRANTS` 里唯一一条全局行是 MySQL 强制的
  `GRANT USAGE ON *.*`（= 无任何全局权限）。
- **没有** `WITH GRANT OPTION`。
- **没有** `CREATE USER` / `SUPER` / `FILE` / `PROCESS` / `RELOAD` / `SHUTDOWN`。
- **没有** 对 `lims` / `wxxm` 的任何授权。

> 特别说明：`CREATE TEMPORARY TABLES` 是**最容易漏掉**的一项。只看 `CREATE TABLE` 会以为
> `CREATE` 就够；实际 V1 第 175 行就 `CREATE TEMPORARY TABLE`，漏授会立刻 `1044`（见 §5.3 实测）。

---

## 3. 触发器：为什么不需要 `SUPER`，以及代价是什么

### 3.1 服务器前置（实测踩到）

本机 `@@log_bin=1`、`@@log_bin_trust_function_creators=0`。此时**仅有 `TRIGGER` 权限的账号建触发器会失败**：

```
ERROR 1419 (HY000): You do not have the SUPER privilege and binary logging is enabled
(you *might* want to use the less safe log_bin_trust_function_creators variable)
```

两条出路，二选一：

| 方案 | 评价 |
|---|---|
| 给迁移账号 `SUPER` | ❌ **拒绝**：全局权限，等于把 R16 换个名字 |
| `SET PERSIST log_bin_trust_function_creators = 1` | ✅ **采用**：账号仍最小；代价是实例级放宽（见 §6 R2） |

已执行并持久化（`performance_schema.persisted_variables` 可见 `log_bin_trust_function_creators=ON`）。
**这是环境前置条件，不是账号权限**——换机器部署时必须先确认这一项，否则 V4 会 `1419`。

### 3.2 `DEFINER` 行为（重要运维约束）

触发器由谁创建，`DEFINER` 就是谁。隔离库实测：

```
trg_quote_version_bu      wxxm_migrator@localhost
trg_report_version_bu     wxxm_migrator@localhost
…（7/7 全部为 wxxm_migrator@localhost）
```

含义：**触发器以 `wxxm_migrator` 的身份执行**。因此：

1. 只要库里还有触发器，`wxxm_migrator` 就**不能被删除**，否则触发时报
   `The user specified as a definer ('wxxm_migrator'@'localhost') does not exist`（`1449`）。
2. 迁移账号的权限**不能收得比"触发器体内需要的操作"更窄**。当前 7 个触发器只读写本库表，
   授 `SELECT/INSERT/UPDATE` 已足够。
3. 历史库（`wxxm_test`，由 root 迁移）的触发器 `DEFINER` 仍是 `root@localhost`——
   **本轮不重建这些对象**（不改 V1–V9、不 DROP 既有表），故两种 DEFINER 会短期共存。
   重建库（`reset-test-db.sh` + 迁移）后即统一为 `wxxm_migrator`。

---

## 4. 职责分离

| 角色 | 账号 | 能做什么 | 不能做什么 | 入口 |
|---|---|---|---|---|
| 管理员 / 账号置备 | `root@localhost`（本机） | 建库、建用户、授权、故障时清半成品 DDL | **不得**用于日常迁移 | `db/scripts/provision-migrator.sh`、`bootstrap-test-db.sh`、`reset-test-db.sh` |
| **迁移专用** | `wxxm_migrator@localhost` | 在 `wxxm_test` 上执行 V1–V9 + `R__` | 建库/删库、建用户、授权、跨库、`DROP`/`ALTER` | `db/scripts/migrate.sh`（**硬拒绝 root**） |
| 应用运行 | 尚未创建（P3 之前） | 业务读写 | DDL、账号管理 | 后续任务 |
| 演示数据 | 尚未创建 | 仅演示表的 DML | DDL、跨库、迁移账号 | `T-P207`（`ADR-0054`） |

**分离的硬保证**（都在代码里，不靠自觉）：

1. `migrate.sh` 若检测到 `DB_USER=root|admin` → **直接 exit 1**（提示走管理员路径）。
2. `migrate.sh` 只读 `WXXM_MIGRATOR_PASSWORD`；**不再读** `DB_PASSWORD`（管理员口令）。
   Flyway 的 pom 历史上只认 `env.DB_PASSWORD`，故脚本在**自己进程内**就近导出，不落盘、不进 argv。
3. 连上后二次断言 `CURRENT_USER()` 必须是 `wxxm_migrator@…`，否则 exit 1。
4. `provision-migrator.sh` 拒绝"迁移账号口令 == 管理员口令"，并做三条反向断言
   （全局授权 0 条、`WITH GRANT OPTION` 0 处、schema 白名单）。

---

## 5. 验证（全部为真实命令输出）

### 5.1 账号与授权

```
GRANT USAGE ON *.* TO `wxxm_migrator`@`localhost`
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, INDEX, CREATE TEMPORARY TABLES, TRIGGER
  ON `wxxm_test`.* TO `wxxm_migrator`@`localhost`
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, INDEX, CREATE TEMPORARY TABLES, TRIGGER
  ON `wxxm_t113`.* TO `wxxm_migrator`@`localhost`   -- 一次性隔离库，验证完成后随库一并 REVOKE
```

> 隔离库的 8 项授权与主库**完全一致**（不是放宽），区别只在 schema 名。

### 5.2 迁移

| 场景 | 命令 | 结果 |
|---|---|---|
| 既有库二次运行 | `bash db/scripts/migrate.sh` | `Schema wxxm_test is up to date. No migration necessary.`，exit **0**，24 表/7 触发器 |
| **隔离库全新迁移** | `WXXM_ALLOW_ISOLATED=1 DB_NAME=wxxm_t113 bash db/scripts/migrate.sh` | `Successfully applied 10 migrations`，exit **0** |
| 隔离库二次运行 | 同上 | `is up to date`，exit **0** |
| 结构等价性 | 与 `wxxm_test` 比对 | 表 **25/25 完全一致**；`CHECK` **65=65**；索引 **86=86**；触发器 **7=7** |

> 全新迁移由**迁移账号**完成（日志中 `CURRENT_USER() = wxxm_migrator@localhost`），
> V1–V9 内置的 `should_be_*` fail-loud 断言全部通过（否则迁移会以非零退出）。

### 5.3 缺权限必须失败（不是"迁移成功但结构不对"）

临时 `REVOKE CREATE TEMPORARY TABLES` 后重跑全新迁移：

```
[ERROR] Migration of schema `wxxm_t113` to version "1 - infra branch rbac" failed!
[ERROR] Error Code : 1044
[ERROR] Message    : Access denied for user 'wxxm_migrator'@'localhost' to database 'wxxm_t113'
[ERROR] Location   : db/migrations/V1__infra_branch_rbac.sql
[ERROR] Line       : 175
```

- 脚本退出码 **1**（`[FAIL] flyway:migrate 失败（exit=1）`）。
- 失败态如实留痕：`tables=7`、`flyway_schema_history` **1 行 `success=0`** ——
  没有被伪装成成功，也印证了"MySQL DDL 非事务性"的既有认知。
- 原始日志：`_logs/t113-migrate-denied.log`（gitignored）。之后为复现干净的全新迁移把该库
  DROP 重建，故**库内的 `success=0` 行已不复存在**——这一项的持久证据是日志，不是库状态。

### 5.4 越权拒绝（15 条，全部 PASS）

`db/scripts/verify-migrator-denials.sh`（可重复执行）：

| 类别 | 用例 | 实测 |
|---|---|---|
| 服务器级 | `CREATE DATABASE t113_evil` | `1044` |
| 服务器级 | `DROP DATABASE wxxm_test` / `lims` / **`wxxm_t113`（自己的库）** | `1044` |
| 账号 | `CREATE USER` | `1227` |
| 账号 | `GRANT ALL ON *.* TO 自己` | `1045`（MySQL 对无权授权返回登录期拒绝） |
| 服务器级 | `SET GLOBAL max_connections` | `1227` |
| 跨库 | `SELECT FROM lims.ai_conversation` | `1142` |
| 跨库 | `SELECT FROM mysql.user` | `1142` |
| 跨库 | `CREATE TABLE wxxm.…` | `1142` |
| 跨库 | `SHOW TABLES FROM lims` | `1044` |
| 目标库内 | `DROP TABLE` / `ALTER TABLE` / `TRUNCATE` / `CREATE VIEW` | `1142` |

`PASS=15 FAIL=0`，脚本 exit **0**。

### 5.5 一次性环境清理（管理员，两步）

`DROP DATABASE` 不会清掉 `mysql.db` 里的 schema 级授权，故必须**先撤权再删库**（顺序见 `db/README` §5.1）：

```sql
REVOKE ALL PRIVILEGES ON `wxxm_t113`.* FROM 'wxxm_migrator'@'localhost';
DROP DATABASE IF EXISTS `wxxm_t113`;
```

清理后实测：

| 检查 | 结果 |
|---|---|
| `information_schema.SCHEMATA` 中 `wxxm_t113` | **0 行** |
| `SHOW GRANTS` | 只剩 `USAGE ON *.*`（隐式）+ 一行 `ON wxxm_test.*` 的 8 项权限 |
| 清理后再跑 `migrate.sh` | exit **0**，`CURRENT_USER() = wxxm_migrator@localhost`，24 表/7 触发器 |
| 清理后再跑越权测试 | `PASS=15 FAIL=0`，exit **0** |

> 迁移账号全程**没有**删库能力：`DROP DATABASE`（含它自己的 `wxxm_t113`）被 `1044` 拒绝（见 §5.4）。

---

## 6. 残余风险与边界（如实登记）

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| **R2** | `log_bin_trust_function_creators=1` 是**实例级**放宽 | 任何有 `TRIGGER`/`CREATE ROUTINE` 的账号都能在开 binlog 时建触发器/函数（少了 SUPER 闸门） | 已 `SET PERSIST` 并记录；换机/重装必须重设，见 `db/README` §1；不接受的替代方案是给账号 `SUPER`（更差） |
| **R3** | 迁移账号**无 `ALTER`** | 未来 `V10+` 只要出现 `ALTER TABLE` 就会 `1142` 失败 | 这是**有意的最小化**：加列/改列属结构变更，应按需扩权并留痕（见 §6.1），而不是预先给 |
| **R4** | 迁移账号**无 `DROP`** | 迁移半失败时无法自行清理半成品 | runbook 已改：① 由 DBA 用管理员账号 `DROP`；② `flyway:repair`（`DELETE` 权限够用）；③ 重跑 |
| **R5** | 触发器 `DEFINER = wxxm_migrator` | 删号即触发器失效（`1449`） | 账号不得删除；如需改名，必须同步重建触发器（新迁移） |
| **R6** | `wxxm_test` 现有 7 个触发器仍是 `DEFINER=root@localhost` | 两种 DEFINER 短期共存 | 本轮不重建既有对象；`reset-test-db.sh` + 重跑迁移后统一 |
| **R7** | 只有一个迁移账号，无"只读审计账号" | 审计只能靠 root | 超出本轮范围；`T-P215` 记录实际身份即可 |
| **R8** | **应用运行账号仍是 root**（`application.yml` 的 `WXXM_DB_USER` 默认 `root`） | 应用侧仍持全局权限，`R16` 只解决了"迁移"这一半 | 任务边界：本轮只做迁移账号；应用账号属后续任务，须在建 API 前收口 |

### 6.1 将来需要 `ALTER` 时怎么加（不要偷偷改脚本）

```sql
-- 由管理员执行，并在此文档 §2 矩阵补一行、在 DECISIONS 记一条
GRANT ALTER ON `wxxm_test`.* TO 'wxxm_migrator'@'localhost';
```

原则：**权限扩展必须有对应的真实 SQL 与新迁移文件**，不能"先给了再说"。

> **落地记录（2026-11-05，P5 二轮 / `ADR-0076`）**：上面的"将来"已经发生。
> `V14__assistant_conversation_routing.sql` 需要对 `model_call_log` **增加 13 列**，
> 迁移账号由 8 项扩到 **9 项**（`+ALTER`，仍 schema 级、无 `DROP`/`TRUNCATE`/`CREATE VIEW`、
> 无 `ON *.*`、无 `GRANT OPTION`）。对应的真实 SQL 与新迁移文件齐备，
> 并按本节要求留了决策记录；`db/scripts/provision-migrator.sh` 的 `PRIVILEGES` 与
> `verify-migrator-denials.sh` 的反例断言已同步（后者不再断言 `ALTER` 被拒）。
> 存量账号必须由管理员**显式重跑**置备脚本，未扩权时 V14 以 `1142` fail-loud（预期行为）。
>
> 本轮同时把 `migrate.sh` / `provision-migrator.sh` 的库名白名单按前缀扩展到
> **`wxxm_e2e_*`**（`T-P321` 的浏览器 E2E 专用隔离 schema），并要求显式
> `WXXM_ALLOW_ISOLATED=1`；`wxxm` / `lims` / `mysql` / `sys` 及任何其它名字仍一律拒绝。
> 起因：E2E 隔离库停在 V13 时无法用受控账号迁移，只能靠 root 旁路——这与本文 §1 的结论相悖，
> 故一并收口。本文 §2~§5 的 8 项矩阵与 2026-10-29 实测数字**保持原样**，作为历史证据不改写。

---

## 7. 与后续任务的约定

| 任务 | 约定 |
|---|---|
| `T-P204`/`T-P210`（配件） | 业务写入走**应用运行账号**（后续创建），不得用迁移账号处理每笔库存流水 |
| `T-P207`（演示数据） | 演示脚本**不得**用迁移账号或 root；应单独评估其目标表与操作范围（`ADR-0054` 已定"不进 Flyway 链"） |
| `T-P215`（全链路验收） | 验收报告必须写明实际连接身份（`CURRENT_USER()`），不能只写"连接成功" |
| 生产部署 | 换机时三件事：① `log_bin_trust_function_creators=1`；② 用 `provision-migrator.sh` 建号；③ 确认 `SHOW GRANTS` 无 `ON *.*` |
