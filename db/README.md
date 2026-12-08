# db/ —— 唯一 DDL 迁移链、参考数据种子与真库验收

> **一句话定位**：本目录是 wxxm 平台**唯一**的结构真相（Flyway 12.4.0 + `db/migrations/`），
> 以及「结构/约束/不可变/事务并发」四层可复现验收的家。依据 `docs/design/09-db-schema.md`、
> `ADR-0006`、`ADR-0043`、`AGENTS.md §9`。

```
db/
├── pom.xml                      # 独立 Maven 工程，只配 flyway-maven-plugin:12.4.0（无口令）
├── migrations/                  # Vn__*.sql —— 14 个版本迁移，31 表 + 7 触发器（不可重跑）
├── seed/R__seed_reference.sql   # R__ 可重复迁移 —— 只造参考数据，不造业务单据
├── seed/demo/                   # T-P207 演示数据（**不进 Flyway 链**；生成器 + SQL + 验收/清理）
├── scripts/
│   ├── bootstrap-test-db.sh     # 只在 wxxm_test 不存在时建库
│   ├── migrate.sh               # 库名硬断言 + info → migrate → info（脱敏输出）
│   └── reset-test-db.sh         # 白名单内对象逆序清理，恢复到 0 对象
└── verify/
    ├── 01-structure.sql             # 结构（表/生成列/索引/CHECK/触发器/种子行数）
    ├── 02-constraints.sql           # CHECK/UNIQUE 双向（应成功 + 应失败）
    ├── 03-immutability.sql          # 触发器不可变双向
    ├── 04-transaction-and-concurrency.sh  # 真事务 + 真并发（5 组）
    ├── 05-rbac.sql                  # RBAC 权限对账（32 码 / 111 授权对 / 菜单树约定）
    ├── 06-part-return.sh            # 配件退回量追溯（6 组：CHECK 兜底/条件更新/biz_key/台账/RETURN 不结算预留/并发）
    └── run-verify.sh                # 串起上面六个，汇总 PASS/FAIL
```

---

## 1.1 数据所有权：`V9` 与 `R__` 的分界（`T-P111` 起，**越界即打回**）

RBAC 基础数据（角色 / 权限点 / 授权对）与参考数据（网点 / 账号 / 示意配件）**分属两个脚本**，
任何一方越界读写都会破坏「全新库 ≡ 存量库」的终态一致性。

| 数据 | Owner | 另一脚本的允许动作 |
|---|---|---|
| `sys_role`（7）/ `sys_menu`（37 = 5 目录 + 32 权限行）/ `sys_role_menu`（111） | **`V9__rbac_reconcile.sql`** | `R__` **只读断言**，禁止 INSERT/UPDATE/DELETE |
| `branch`(id=1) / `sys_user`(5) / `sys_user_role`(5) / `part`(3) / `part_stock`(3) | `R__seed_reference.sql` | `V9` 不读不写 |

**为什么 RBAC 基础数据不能留在 `R__`**（决定性理由两条，`design/10` §1）：

1. **执行顺序**：Flyway 在**同一次** `migrate` 里先跑全部版本化迁移（`V1..V9`）、再跑可重复迁移（`R__`）。
   全新库上 `R__` 在 `V9` **之后**运行 → `V9` 执行时 `sys_role` 还是空表，没有 `role_id` 可引用；
2. **生产可用性**：生产环境的 `locations` **只写** `filesystem:db/migrations`（去掉 `filesystem:db/seed`，§4）。
   权限矩阵若留在 `R__`，**生产将永远没有角色与权限点**。RBAC 基础数据是「结构等价物」，不是演示数据，必须走版本化迁移。

**两种库（全新 / 存量）的终态一致性口径**：只认**集合**，不认 `id`。

- `SELECT perm_code FROM sys_menu WHERE perm_code IS NOT NULL` 的 **32 元素集合**；
- `(role_code, perm_code)` 的 **111 元素集合**（`sys_menu.id` / `sys_role_menu.id` 不参与验收，`design/10` §2.3）；
- 比对方法必须是**逐码 `diff`**，不是只比行数：两条路径各导出一个集合文件再 `diff`（见 `05-rbac.sql` 的双向差集）。

> `V9` 用**显式 id**（`design/10` §2.1 的 canonical 37 行）做主键 upsert，因此两条路径落地的 `sys_menu`
> 行**逐字节相同（含 id）**是"加分项"；判据仍是上面两个集合。
> 存量库上 `V9` 走的是三条真路径：删 `quote:view`（先删授权再删行）、4 条原位改名
> （`order:list→order:read` / `qc:pass→qc:inspect` / `part:manage→part:read` / `after_sales:manage→after_sales:read`）、
> 授权集合差收敛（白名单只有 `('FIN','quote:confirm')` 与"目录行/悬空授权"）。**只跑全新库会漏掉这三条**。

---

## 1. 前置条件

| 项 | 要求 | 说明 |
|---|---|---|
| MySQL | **8.0.44** @ `127.0.0.1:3306` | `CHECK` 约束在 8.0.16+ 才强制生效 |
| mysql 客户端 | `D:\lims-tools\mysql-8.0.44-winx64\bin\mysql.exe` | **不在 PATH**。脚本用绝对路径，可用 `MYSQL_BIN=` 覆盖 |
| JDK | **21**（`JAVA_HOME=/d/lims-tools/jdk-21.0.12.1+1`） | PATH 上默认是 JDK 8，`migrate.sh` 会强校验版本 |
| Maven | 3.8.8（`mvn` 已在 PATH） | `flyway-maven-plugin:12.4.0` 与 `mysql-connector-j:9.7.0` 已在 `~/.m2` |
| 迁移账号 | **`wxxm_migrator@localhost`**（schema 级最小权限，V14 起含 `ALTER`） | `T-P113`/`ADR-0056`/`ADR-0076`。**普通迁移不得用 root**，`migrate.sh` 会硬拒绝 |
| 管理员账号 | `root@localhost`（仅本机） | 只用于**账号置备**与故障清理，不参与日常迁移 |
| 口令 | 迁移：**`WXXM_MIGRATOR_PASSWORD`**；管理：`DB_PASSWORD` | 两者**必须不同**（`provision-migrator.sh` 会拒绝相同）。禁止写入仓库任何文件 |
| 服务器前置 | `log_bin_trust_function_creators = 1` | `@@log_bin=1` 时，仅有 `TRIGGER` 权限的账号建触发器会报 `1419`。本机已 `SET PERSIST`；**换机必须重设** |
| 目标库 | **`wxxm_test`**（唯一允许写入的业务库）；隔离验证库 `wxxm_t113`（一次性） | `wxxm`（应用库）与 `lims`（上游只读，28 表）**绝对不许碰** |

```bash
export JAVA_HOME=/d/lims-tools/jdk-21.0.12.1+1
export DB_PASSWORD='<管理员口令>'              # 仅置备/清理时用
export WXXM_MIGRATOR_PASSWORD='<迁移账号口令>'  # 日常迁移用；≥16 位且不同于 DB_PASSWORD
```

权限矩阵与设计依据见 **`docs/design/13-db-migrator-least-privilege.md`**。

> **V14 起的权限变化（`ADR-0076`，必读）**：`assistant_conversation/message/adoption` 三张新表仍是
> 纯 `CREATE`，但 `model_call_log` 增加路由/成本列需要 **`ALTER`**。迁移账号因此从 8 项扩到 9 项
> （仍为 schema 级、无 `ON *.*`、无 `GRANT OPTION`、**仍无 `DROP`**）。
> 存量账号必须由管理员重跑 `bash db/scripts/provision-migrator.sh` 才会获得 `ALTER`；
> 未扩权时 V14 会以 `1142 ALTER command denied` 失败（这是**预期**的 fail-loud，不是脚本 bug）。
>
> **隔离库也能受控迁移（同日补）**：库名白名单按前缀增加 `wxxm_e2e_*`（`T-P321` 浏览器 E2E 专用 schema），
> 仍需 `WXXM_ALLOW_ISOLATED=1`。此前 E2E 库只能靠 root 旁路迁移，与最小权限原则相悖；
> 本轮已在 `wxxm_e2e_2026110402` 由 `wxxm_migrator` 完成 V14（31 表 / 7 触发器）。
> `wxxm` / `lims` / `mysql` / `sys` 及任何其它名字仍一律拒绝。

### 1.2 P5 二轮（V14）迁移要点

| 项 | 内容 |
|---|---|
| 新增表 | `assistant_conversation`（对话）/ `assistant_message`（消息，`uk_am_conv_seq`）/ `assistant_adoption`（采纳草稿，`uk_aa_source`） |
| 增列 | `model_call_log` +13 列：`requested_mode/routing_mode/fallback_used/fallback_reason/cloud_authorized/provider_attempts/conversation_id/finish_reason/usage_estimated/estimated_cost_micros/cost_currency/price_version/streamed` |
| RBAC | `assistant:admin`（仅 ADMIN）；`sys_menu` 42、`sys_role_menu` 124 |
| 不变式 | 对话不存 prompt / 检索候选集；消息只存已校验的结构化回答（含真实 `chunkId`）；采纳不触发业务动作 |
| 触发器 | **不新增**（避免 DEFINER 依赖扩散）；既有 7 个触发器的 DEFINER 复核仍按 `check-definer.sh` |

---

## 2. 首次建库 → 迁移 → 校验（可直接复制的三条命令）

在**仓库根目录**执行：

```bash
# ① 建库（管理员；仅当 wxxm_test 不存在时创建，已存在打印 WARN 并 exit 0）
bash db/scripts/bootstrap-test-db.sh

# ② 置备迁移账号（管理员，一次性；幂等，重复执行不会改口令）
#    授权：SELECT/INSERT/UPDATE/DELETE/CREATE/CREATE TEMPORARY TABLES/INDEX/TRIGGER
#    只作用于 wxxm_test.*，无 ON *.*、无 GRANT OPTION
bash db/scripts/provision-migrator.sh

# ③ 迁移（用 wxxm_migrator；首次应是：Successfully applied 10 migrations）
bash db/scripts/migrate.sh

# ④ 校验（结构 + 约束 + 不可变 + 事务并发 + RBAC 对账 + 配件退回量）
bash db/verify/run-verify.sh
```

> **二次运行**：再跑一次 ③，应输出 `Schema wxxm_test is up to date. No migration necessary.` 且 exit 0。
> 若输出 `Successfully applied` 说明上次没跑完，按 §5 处理。

> `db/pom.xml` 里的 `locations` 写的是 `filesystem:db/migrations`（相对仓库根），
> 而 Flyway 的 `filesystem:` 默认相对 `${project.basedir}`（即 `db/`）。
> 因此 pom 里显式设了 `<workingDirectory>${project.basedir}/..</workingDirectory>` 把基准上移一层。
> **不设这一步时 Flyway 会去找 `D:\wxxm\db\db\migrations` 并报 `not found`（已实测）。**
> 直接手工调用等价命令：`mvn -f db/pom.xml flyway:migrate`（任意 cwd 均可，基准已被钉死）。

### ③ 通过长什么样

```
[PASS] 01 结构检查：153 项 PASS
[PASS] 02 约束：成功侧 16 条全通过，失败侧 22+8 条全部按预期报错
[PASS] 03 不可变：成功侧 9 条全通过，失败侧 16 条全部被触发器拒绝
[PASS] 04 事务与并发：5 组全 PASS
[PASS] 05 RBAC 对账：35 项 PASS，0 项 FAIL
[PASS] 06 配件退回量追溯：11 项全 PASS
[RESULT] PASS —— 全部检查通过，退出码 0
```

> `05` 的 35 项 = 权限码集合（32）+ 菜单树约定（目录/父子/path/分型 11 项）+ 授权对双向差集 + 逐角色计数（7）
> + 两处种子错配的正/反例（`TECH` 正例、`FIN` 反例）+ `CUSTOMER` 非角色。
> `06` 的 11 项 = 组 1–6（`ck_pu_balance` 兜底 / 条件 UPDATE / `biz_key` / 台账聚合 / **RETURN 不结算预留** / 并发）+ 夹具清理；
> `ck_pu_balance` 兜底必须是 `ERROR 3819`，重复 `biz_key` 必须是 `ERROR 1062`。
> **未结预留口径 = `SUM(2:+ / 3:− / 4:−)`，不含 `5`**（`ADR-0041`：`RETURN` 只 +在手、不动预留；剩余预留只能由 `POST /parts/releases` 释放）。
> 组 5 就是这个口径的回归：把 `WHEN 5` 加进聚合会让 `N5` 放行而预留仍锁在库里（库存永久锁死）。

---

## 3. 「连跑两次」的验收方法（这是本项目对「幂等」的唯一口径）

**幂等 = 整条迁移链连跑两次的终态一致**，**不是**要求每个 `CREATE TABLE` 都能重跑（`09 §6.1`）。
Flyway 记录已应用版本，已应用的 `Vn` **永远不会再执行**。

```bash
bash db/scripts/migrate.sh     # 第一次
bash db/scripts/migrate.sh     # 第二次
```

第二次必须逐字出现：

```
[INFO] Schema `wxxm_test` is up to date. No migration necessary.
```

看到 `Migrating schema ... to version "N"` 或 `Migrating schema ... with repeatable migration` 出现在**第二次**输出里，就说明链被破坏（版本文件被改名/改内容且未 `repair`）。

> **注意 `R__` 的例外**：种子是 *Repeatable migration*，**checksum 一变就会真的重跑**。
> 重跑靠 `INSERT … ON DUPLICATE KEY UPDATE` / `INSERT IGNORE` 保证行数不变（见 §4）。
>
> **`V9` 的例外（上一层保险）**：`V9` 是纯 DML，Flyway 不会再重跑它，但**手工**再执行一次
> `mysql wxxm_test < db/migrations/V9__rbac_reconcile.sql` 也必须零变化（设计 §3 步骤 5，已实测）：
> 步骤 1 命中 0 行、步骤 2 全部走 `ON DUPLICATE KEY` 且 `updated_at` 不前进（§9 第 9 行）、
> 步骤 3 删 0 行 / 插 0 行、A1–A9 全过。指纹口径：
> `COUNT(*)` + 业务列 `MD5(GROUP_CONCAT(...))`（`sys_menu` / `sys_role_menu` / `sys_role` 各一组）。

---

## 4. `R__seed_reference.sql` 的定位与生产排除

| 项 | 内容 |
|---|---|
| 位置 | `db/seed/`（**只放 `R__*.sql`**） |
| 造什么 | `branch`(id=1 硬约定) / `sys_user` 5 / `sys_user_role` 5 / `part` 3 / `part_stock` 3（`qty_on_hand=10`） |
| **不造什么（Owner 是 `V9`）** | `sys_role`(7) / `sys_menu`(37) / `sys_role_menu`(111) —— 本文件对这三项**只读断言**（`SELECT COUNT`），**禁止** INSERT/UPDATE/DELETE，见 §1.1 |
| 不造什么 | **任何业务单据**：客户、设备、工单、诊断、报价、质检、报告、售后、流水一律不种（`AGENTS §13`） |
| 凭据 | `password_hash='CHANGE_ME'`，**不是合法 BCrypt，登录必然失败**；**任何情况下不得写入可用的 BCrypt 密文** |
| 可重跑 | 全部 `INSERT … ON DUPLICATE KEY UPDATE` / `INSERT IGNORE`；文件末尾自带行数断言（重跑后行数必须不变） |
| **生产排除** | 生产环境的 `locations` **只写** `filesystem:db/migrations`，**去掉** `filesystem:db/seed`（`09 §6.4`）——否则演示账号与示意配件价会被带上生产。RBAC 基础数据因此**不能**留在本文件（否则生产没有角色与权限点） |

演示数据（答辩用）应放 `scripts/seed-demo-*.sql` **手动执行**，文件头标注「演示用，非迁移链」，**不得进入 `db/migrations` 或 `db/seed`**。

---

## 4.1 演示数据（`T-P207`，**不进 Flyway 链**）

演示数据不是结构、不是参考数据，**禁止**写入 `db/migrations/**` 或 `db/seed/R__seed_reference.sql`（`ADR-0054`）：
`R__` 末尾断言 `customer=0 / device=0 / repair_order=0 / part_stock_txn=0`，一旦把演示段放进去，下次迁移会被自己的断言打死。

| 文件 | 作用 |
|---|---|
| `db/seed/demo/generate_demo_data.py` | 确定性生成器（含报价/报告快照的规范化哈希） |
| `db/seed/demo/demo-data.sql` | 生成产物；全部 `INSERT ... WHERE NOT EXISTS`，二跑 0 行写入 |
| `db/seed/demo/repair-parts.sql` | V23 后由已有权限的数据库维护人员向隔离演示库导入。12 个示例 SKU，库存只补缺，型号依据仅适用于列出的演示型号 |
| `db/seed/demo/verify-demo.sql` + `verify-expected.tsv` | 29 项验收，逐行 diff |
| `db/seed/demo/clean-demo.sql` + `verify-clean.sql` | 仅 `DM2026*` 范围清理并回种子基线 |
| `db/scripts/provision-demo.sh` | 管理员置备 `wxxm_demo@localhost`（逐表授权，无 DDL） |
| `scripts/reset-demo.sh` | 唯一入口：seed / --verify / --clean / --reset |

运行（口令只从环境变量读取）：

```bash
DB_PASSWORD=*** WXXM_DEMO_PASSWORD=*** bash db/scripts/provision-demo.sh
WXXM_DEMO_PASSWORD=*** bash scripts/reset-demo.sh
```

**与集成测试互斥**：演示数据与 `-Pit` 共用 `wxxm_test`；跑 `-Pit` 前先 `--clean`，演示前再 `--reset`。
**风险**：演示会把 `part_stock` 从种子基线 10/0 推进到终态；`--clean` 会恢复。改 `R__` 前必须先清理演示数据。
账号权限、隔离测试与限制见 `docs/design/14-demo-data-account.md`。

---

## 5. 失败处理 runbook（`09 §6.5`，顺序不可换）

MySQL 的 **DDL 不是事务性的**：迁移中途失败时，失败前已执行的 `CREATE TABLE` **不回滚**；
`flyway_schema_history` 会留一行 `success=0`；再次 `migrate` 会被
`FlywayValidateException: Detected failed migration to version N` 挡住；
`flyway repair` **只删那一行历史，不清半成品 DDL**。

```
① 【DBA】手工清掉半成品对象（DROP TRIGGER / DROP TABLE，按失败日志定位）
   —— 迁移账号**没有 DROP 权限**，这一步必须用管理员账号做（T-P113 有意如此）
② mvn -f db/pom.xml flyway:repair      # 只清 success=0 那行；DELETE 权限迁移账号即有
③ bash db/scripts/migrate.sh           # 重新执行（迁移账号）
```

- 清理前先 `SHOW CREATE TABLE` 比对：半成品若与目标定义**一致**，可保留并跳过 ①，但仍需 ②。
- **禁止**用 `IF NOT EXISTS` 让半成品对象被静默跳过 —— 那会得到「迁移成功但结构不对」的库。
- 测试库纠结时最快的路：`bash db/scripts/reset-test-db.sh` 回到 0 对象后重跑 ①→③。

---

### 5.1 一次性隔离库（`wxxm_t113`）的清理顺序

`DROP DATABASE` **不会**删除 `mysql.db` 里的 schema 级授权——只删库，账号对 `wxxm_t113.*` 的
8 项权限仍在，下次同名库一出现就自动获得权限。**两步都必须由管理员做**：

```sql
-- ① 先撤权（迁移账号无权自己删库，也不该保留已废弃库的授权）
REVOKE ALL PRIVILEGES ON `wxxm_t113`.* FROM 'wxxm_migrator'@'localhost';
-- ② 再删库
DROP DATABASE IF EXISTS `wxxm_t113`;
```

验证：`SHOW GRANTS FOR 'wxxm_migrator'@'localhost';` 应只剩 `wxxm_test.*` 那一行（+ 隐式 `USAGE`）。

---

## 6. 禁止事项（写在最前面，违反必打回）

| # | 禁止 | 为什么 |
|---:|---|---|
| 1 | `flyway clean` | `cleanDisabled=true` 已禁用，且 `ADR-0006` 只认「一条迁移链」。要用 `reset-test-db.sh` |
| 2 | `DROP DATABASE` | 任何脚本都没有、也不允许有。`reset-test-db.sh` 只删白名单对象 |
| 3 | `CREATE TABLE IF NOT EXISTS` | 会静默跳过真正的结构漂移（`docs/audit/03` D-1 事故的翻版） |
| 4 | 一个迁移文件里出现**第二对** `DELIMITER` | Flyway 12.4.0 报 `Delimiter changed inside statement`（已实测）。多个触发器必须放进**同一对** `DELIMITER $$` / `DELIMITER ;` |
| 5 | `PREPARE` 动态建对象 / 查 `information_schema` 再决定建不建 | 与 `DELIMITER` 解析打架；且让「重复执行必须报错」的漂移信号失效 |
| 6 | 口令写进任何文件（含 `pom.xml`、脚本、`.log`） | 只走环境变量（`WXXM_MIGRATOR_PASSWORD` / `DB_PASSWORD`）；所有脚本打印时恒显示 `***` |
| 6b | **用 root/全局账号跑普通迁移** | `T-P113`/`ADR-0056`：`migrate.sh` 硬拒绝 `DB_USER=root`，并断言 `CURRENT_USER()=wxxm_migrator` |
| 6c | 给迁移账号 `ON *.*`、`GRANT OPTION`、`SUPER`、`CREATE USER` | 等于把 R16 换个名字；`provision-migrator.sh` 有三条反向断言把关 |
| 7 | 连接或写入 `wxxm` / `lims` | `migrate.sh` 用**白名单**（`wxxm_test`，以及需 `WXXM_ALLOW_ISOLATED=1` 的 `wxxm_t113` 与 `wxxm_e2e_*` 隔离库，`ADR-0076`）；`reset-test-db.sh` / `04-*.sh` 硬断言 `== wxxm_test`。不在白名单即 `exit 1` |
| 8 | 建 `db/init/`、`schema.sql`、第二套迁移工具 | `ADR-0006` / `ADR-0043`：唯一 DDL 真相是 `db/migrations/` |
| 9 | 物理外键 | `ADR-0017` 已裁决不加；关联完整性靠服务层 + 迁移末尾 orphan 自检 |
| 10 | `TINYINT(1)` / MySQL `ENUM` / 字符串状态 | Connector-J 9.7.0 的 `tinyInt1isBit` 默认 `true` 会映射成 `Boolean`；枚举一律 `TINYINT` + `CHECK` |
| 11 | `updated_at` 加 `ON UPDATE CURRENT_TIMESTAMP(3)` | `ADR-0042 ⑥`：只写 `DEFAULT CURRENT_TIMESTAMP(3)`，由应用赋值 |

---

## 7. 迁移文件命名规则与纪律

| 规则 | 内容 |
|---|---|
| 版本文件名 | `V<n>__<snake_case_描述>.sql`（**两个下划线**）。当前：`V1__infra_branch_rbac` → `V9__rbac_reconcile` |
| 种子文件名 | `R__<描述>.sql`（**无版本号**）。当前：`R__seed_reference` |
| **已执行文件不可改** | 已进过任何环境 `flyway_schema_history` 的 `Vn` **视为不可变历史**：改一个空格都会导致 checksum 不匹配（`validateOnMigrate=true`）。**改结构只能新增版本** |
| 每个 `Vn` 的骨架 | ① 文件头注释（依据 `09 §x.y`）→ ② **开头断言前序对象存在**（`information_schema.TABLES` 计数，不足则 fail-loud）→ ③ DDL 主体（`CHECK` 全部写在 `CREATE TABLE` 内）→ ④ **末尾自检** `<度量> AS should_be_N` + fail-loud 断言 |
| 数表必须排除 `flyway_schema_history` | 否则 24 张表会数成 25，`V8` 必挂（`09 §8` 第 28 行） |
| 触发器放置 | 同一文件内：先建全部表 → 再进**唯一一对** `DELIMITER` 建全部触发器（`V4` 3 个、`V6` 3 个、`V7` 1 个） |

### 本仓库的 fail-loud 实现定式：**临时表 + CHECK**（重要，别改错）

MySQL 8.0 **不允许在存储程序之外写 `IF … THEN … END IF`**（实测 `ERROR 1064`），
`BEGIN NOT ATOMIC` 在本机同样不支持；而一个迁移文件里只能有一对 `DELIMITER`（且被触发器占满）。
所以「条件式失败」不能直写，本仓的断言定式是：**把条件变成一行数据，让约束去抛错**。

```sql
SET @v3_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v3_tables_should_be_12 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v3_tables_should_be_12 CHECK (ok = 1));
INSERT INTO t_assert_v3_tables_should_be_12 (ok) VALUES (@v3_tables = 12);
DROP TEMPORARY TABLE t_assert_v3_tables_should_be_12;
```

- 条件成立 → 静默通过；
- 条件不成立 → **`ERROR 3819 (HY000): Check constraint 'ck_assert_v3_tables_should_be_12' is violated.`**
  → Flyway 立刻把该迁移标为失败（`flyway_schema_history.success=0`）→ **这就是真 fail-loud**。
- 为什么用 `TEMPORARY`：会话级对象，连接释放即消失，**不进 `information_schema.TABLES`**，
  所以既不污染「24 张表」的计数，也不需要清理。

本仓当前采用 **临时表 + `CHECK`**（`ERROR 3819`）作为断言定式。选择它的理由是**报错直接点名约束名**（`ck_assert_*`），排查快。

曾评估并真实实现过另一种**同样有效**的写法：**标量子查询 + `UNION ALL`**（条件不成立时返回多行 → `ERROR 1242 Subquery returns more than 1 row`）。两种都能让 Flyway 把迁移标记失败。

> ⚠️ **不要**因为"看起来只是多返回两行、语句照样成功"就判定 `UNION ALL` 写法无效 —— 外层是**标量子查询**，多行即报错。**这是主理人本轮的真实误判**（凭外观判断、未实测），由工程师用实测反驳。记录在此，避免后人重犯同一个错误。
> 教训：判断一段 SQL 会不会失败，**跑一次**，不要看长相。

本仓另有一条**判据口径**纪律（写触发器时必守）：
**排除唯一允许态，不要列举禁止态**。`OLD.status <> 1` / `OLD.status NOT IN (1,2,3)`
比 `OLD.status IN (3,5,6)` 安全 —— 枚举式判据本轮漏过两次（漏 `SENT(2)`、漏 `2→1`），
而且将来新增状态时不会静默失效。

---

## 8. 验收脚本怎么跑、怎么看

| 脚本 | 怎么跑 | 怎么看 |
|---|---|---|
| `01-structure.sql` | `MYSQL_PWD=... mysql ... -B -N wxxm_test < db/verify/01-structure.sql` | 每行 4 列 `check_name / expected / actual / result`；`result` 只允许 `PASS`/`FAIL` |
| `02-constraints.sql` | 同上，**必须加 `--force`**（否则第一个预期错误就中断） | 输出里每个 `ERROR 3819`/`ERROR 1062` 对应一条「应失败」用例；每个 `OKnn` 对应一条「应成功」用例；文件末 `-- EXPECT:` 行是计数契约 |
| `03-immutability.sql` | 同上，**必须加 `--force`** | 同上，错误码只应有 `ERROR 1644`；脚本**整体跑在一个事务里、末尾 `ROLLBACK`**，`90_rollback_left_nothing` 行确认夹具 0 行残留 |
| `04-transaction-and-concurrency.sh` | `bash db/verify/04-transaction-and-concurrency.sh` | 打印 `[PASS]/[FAIL]` 与关键数字（affected rows、行数、version） |
| `05-rbac.sql` | `MYSQL_PWD=... mysql ... -B -N wxxm_test < db/verify/05-rbac.sql` | 与 `01` 同格式（四列）；**只读**，不写业务表。判据条数契约 = **35**（`run-verify.sh` 会比对，少一条即 FAIL） |
| `06-part-return.sh` | `bash db/verify/06-part-return.sh` | 打印 `[PASS]/[FAIL]`；夹具 `order_id ≥ 9900`、`biz_key` 前缀 `VERIFY:`，末尾必清 |
| `run-verify.sh` | `bash db/verify/run-verify.sh` | 汇总 `PASS/FAIL`；任一 FAIL → 退出码 1。日志落在 `db/scripts/.verify-0{1,2,3,4,5,6}.log` |

> **耗时参考**：整套 `run-verify.sh` 约 **40 秒**（本机实测）。几乎全部耗在 04 —— Windows 的 `mysql.exe` 单次启动约 1.5s，而 04 需要开约 20 个连接。**看到 40 秒没结束不代表卡死**，不要中途 Ctrl-C。

**为什么要 `--force`**：mysql 客户端遇错即中断，而 02/03 的主体就是「故意让它报错」。
`--force` 让脚本继续跑完，再用「错误码计数 vs 契约计数」比对 —— 少一条错误 = 约束没生效 = FAIL。
**只测失败侧会写出永远通过的空测试**，所以 02/03 每类约束都同时覆盖成功侧（`OKnn` 标记）。

---

## 9. 已知偏差与边界（实现时实测发现，**不是**待办清单）

| # | 位置 | 现象 | 我的处理 |
|---:|---|---|---|
| 1 | `09 §1.2/§1.4/§5` vs `ADR-0042 ⑥` | `09` 写 `updated_at` 带 `ON UPDATE CURRENT_TIMESTAMP(3)`，`ADR-0042 ⑥` 写「**不用** `ON UPDATE`，应用赋值为主」 | **按 `ADR-0042 ⑥` 实现**（只写 `DEFAULT CURRENT_TIMESTAMP(3)`）。`09 §8` 第 23 行自己也标了「`ADR-0042 ⑥` 需一句修订」，说明这是已知不一致。**后果**：谁都不写 `updated_at` 时它不会自动前进，服务层必须显式赋值 |
| 2 | `09 §3.14/§3.20` 伪代码 vs 其「已实测语义」表 | 实测表承诺了 `ILLEGAL: issued -> draft not allowed`，但伪代码只做内容比对，**且内容比对漏了 `SENT(2)`**（客户已看到的价格可原地改） | **已按 team-lead 本轮裁决补齐**：内容冻结改为 `OLD.status <> 1`，并新增 `NEW.status = 1 AND OLD.status <> 1` 的回退守卫；`V7` 也同步改为 `OLD.status NOT IN (1,2,3)`。原伪代码的枚举判据本轮漏过两次（漏 `SENT`、漏 `2→1`），故**全仓不再有「列举禁止态」的触发器判据** |
| 3 | 任务书「生成列 5 个」；`09 §6.3` 写「V1 有 2 个」 | 生成列实为 **6 个**，按文件 `V1`=1（`sys_user`）+ `V2`=3（`customer`/`device`/`part`）+ `V4`=1（`quote_version`）+ `V7`=1（`after_sales_case`）= 6。`V1` 里**只有 `sys_user` 有 `deleted_at`**（`sys_role`/`sys_menu`/`branch` 无软删），所以 `V1` 只有 1 个 `active_flag`；`09 §6.3` 的「V1 有 2 个」是笔误（架构侧已修） | `V1` 的自检断言写死 `should_be_1_generated_column`，`01-structure.sql` 按 **6** 个验收 |
| 4 | 任务书「`ck_pu_*` 3 条」 | `09 §3.17` 只定义 **2 条**（`ck_pu_nonneg`、`ck_pu_balance`） | 按 `09` 实现 **2 条**（文档是唯一权威）。`V5` 的 CHECK 合计 8 条 |
| 5 | `09 §3.15` 的 `quote_item` 触发器 | 伪代码是 `IF v_st <> 1`；父 `quote_version` 行**不存在**时 `v_st` 为 `NULL`，`NULL <> 1` → `NULL` → **不触发**。这是 MySQL 三值逻辑的必然结果，**不是 bug** | 按伪代码原样实现。**明确记录：孤儿 `quote_item`（父行缺失）的可变性触发器兜不住**，只能靠「服务层 `exists` 校验（4103）+ 迁移末尾 orphan 自检」。`V4` 注释与本表都写死这一点，**不暗示触发器能兜住** |
| 6 | `09 §6.4` 的 `locations` | Flyway 的 `filesystem:` 默认相对 `${project.basedir}`（= `db/`），直接跑会去找 `db/db/migrations`（已实测 not found） | pom 加 `<workingDirectory>${project.basedir}/..</workingDirectory>` 把基准钉死为仓库根，**因此与 cwd 无关**：实测从仓库根、从 `/tmp`、从 `db/` 三种 cwd 调用 `mvn -f … flyway:info` 均 BUILD SUCCESS。**若有人删掉这一行**，则必须在**仓库根**（不是 `db/`）执行，否则路径解析成 `db/db/migrations` |
| 7 | `09 §2` 未含 `flyway_schema_history` | 迁移自检与 `01-structure.sql` 数表都排除它，但它确实是库里的一张表 | 所有计数 SQL 统一 `TABLE_NAME NOT IN ('flyway_schema_history')`；`reset-test-db.sh` 会显式删它 |
| 8 | 审计时间列 `COMMENT` | 原注释写「（DDL 拥有）」，与 `ADR-0042 ⑥` 冲突（时间戳并非由数据库统一生成） | 全部改为「（**应用赋值，默认值兜底**）」：`created_at`/`updated_at` 由 `MetaObjectHandler` 赋值，DDL 的 `DEFAULT CURRENT_TIMESTAMP(3)` 只作手工 SQL 兜底 |
| 9 | `10-rbac-v9-design` §2.2 vs §3 步骤 5 | §2.2 要求 `V9` 的 upsert 写 `updated_at=CURRENT_TIMESTAMP(3)`；§3 步骤 5 又要求「重跑后行数与**内容**不变」。无条件写时间戳会让"内容"每次重跑都变 → 两句自相矛盾（实现时实测：业务列 MD5 不变，只有 `max(updated_at)` 前进） | `V9` 把 `updated_at` 写成**条件式**：`updated_at = IF(<业务列都 <=> 新值>, updated_at, CURRENT_TIMESTAMP(3))`。于是两句同时成立：内容真变化 → 审计时间前进；纯重跑 → **逐字节不变**（手工再执行一次 `V9`，`COUNT(*)` 与全列 MD5 完全相同，`diff` 为空） |
| 10 | `V9` 的临时表用法 | MySQL **不允许**同一条语句里两次引用同一张 `TEMPORARY` 表（`ERROR 1137 Can't reopen table: 'e'`，实测）—— 双向差集若写成一条 SQL 结构会直接失败 | `V9` 与 `05-rbac.sql` 的双向差集一律拆成**两条** `SET` 语句求值再相加（`@v9_a4_db_not_exp + @v9_a4_exp_not_db = 0`）。**判据不减弱**，只是不能塞进一条语句 |
| 11 | `V9` 步骤 0 的 `DROP TEMPORARY TABLE IF EXISTS` | 每个会话首次执行这三条必然报 `Warning 1051 Unknown table`（`DROP … IF EXISTS` 的正常行为），会以 `[WARNING] DB: Unknown table` 出现在 Flyway 输出里 | **无害，不要"修"**：临时表是会话级对象，新会话里本就不存在；`IF EXISTS` 正是为此存在。它不是错误码，不影响事务与断言 |
| 12 | 迁移执行身份（`T-P111` QA `D-2`） | 迁移以 `root@localhost` + `ON *.*` 执行，`lims`/`wxxm` 的隔离**不靠数据库权限**，只靠 `migrate.sh` / `reset-test-db.sh` 内的库名硬断言；理论上 `mvn -f db/pom.xml flyway:migrate -Ddb.name=lims` 可绕过脚本断言 | **已落地（`T-P113`/`ADR-0056`）**：迁移改用 `wxxm_migrator@localhost`，只授 8 项 schema 级权限（无 `ON *.*`、无 `GRANT OPTION`），`migrate.sh` 硬拒绝 root 并断言 `CURRENT_USER()`；**仍然禁止**绕过脚本直接调 `flyway:migrate`。设计与证据见 `docs/design/13-db-migrator-least-privilege.md` |
| 13 | `V9` 的 `ON DUPLICATE KEY UPDATE … VALUES(col)`（`T-P111` QA `D-5`） | MySQL 8.0.44 起 `VALUES()` 函数被标记弃用，每次迁移刷 `Error Code: 1287` 告警；迁移文件受 checksum 约束，**已写入 `flyway_schema_history` 后不可原地改** | **不改 `V9`**：`VALUES()` 在 8.0.x 全系可用，属告警不属错误；改它会造成 `V9` 校验和漂移，代价大于收益。**后续新迁移**（`V10+`）一律用行别名 `INSERT … AS new … ON DUPLICATE KEY UPDATE col = new.col`；若将来升级到移除该语法的版本，按 `V10` 补偿迁移处理 |
| 14 | `06-part-return.sh` 的夹具与取值（`T-P111` QA `D-7`/`D-8`/`D-9`） | ① 早期版本直接改**种子** `part_stock(part_id=3)` 的 `qty_reserved`，`cleanup` 不复位 `version` → 多次运行把种子 `version` 写成 2；② 无 `trap` 时硬杀会留残留，下一轮出现"数据已 2.00 却报 affected=0"的**假失败**；③ `ROW_COUNT()` 后另起连接读状态，在 Windows/MSYS 上偶发读到旧快照 | 已改为：**自建夹具 `part 9900` + `part_stock 9900`，全程不碰种子行**；每组自建、`cleanup` 直接 `DELETE` 夹具；`SELECT @rc` 与状态读数**压在同一连接**；并发用例先确认无其他 `06`/`run-verify` 进程再跑（**两个验收脚本不得同时跑**，会互相清夹具） |

---

## 10. 对象清单（`V9` 终检口径：**24 表 / 7 触发器** —— V9 纯 DML，不新增对象）

| 版本 | 表 | 触发器 | CHECK 数 |
|---|---|---:|---:|
| `V1__infra_branch_rbac` | branch, sys_user, sys_role, sys_menu, sys_user_role, sys_role_menu | 0 | 6 |
| `V2__master_data` | customer, device, part, part_stock | 0 | 6 |
| `V3__order_core` | repair_order, order_status_log | 0 | 9 |
| `V4__diagnosis_quote` | diagnosis_revision, quote_version, quote_item | 3（`trg_quote_version_bu`, `trg_quote_item_bu`, `trg_quote_item_bd`） | 17 |
| `V5__inventory` | part_stock_txn, part_usage | 0 | 8 |
| `V6__qc_report` | qc_check, qc_item, report_version | 3（`trg_qc_check_bu`, `trg_report_version_bu`, `trg_report_version_bd`） | 8 |
| `V7__after_sales` | attachment, approval_record, after_sales_case | 1（`trg_after_sales_case_bu`） | 9 |
| `V8__idempotency` | idempotency_record | 0 | 2 |
| `V9__rbac_reconcile` | **（无新表 —— 纯 DML）** | 0 | 0 |
| **合计** | **24** | **7** | **65** |

> `V9` 是**唯一**一个不建表和触发器的版本化迁移（纯 DML：纠错 → canonical upsert → 授权集合差收敛 → A1–A9 断言）。
> 它**不动** `attachment` / `part_usage` / `part_stock_txn` 的 DDL，也不改 `V1`–`V8` 任何一行
> （改了 `checksum` 会让 `validateOnMigrate` 直接失败）。
> 附件三态语义（`biz_id=0` 暂存 / `order.id` / `revision.id`）只在 `V9` 的注释里固化，**不加列、不加约束**
> （`design/10` §5 方案 A：零 DDL）。
