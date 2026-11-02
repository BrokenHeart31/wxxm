# R60 整改方案：触发器 DEFINER 最小化

> 日期：2026-11-02 · 状态：**设计完成，未执行**（需 `T-P305` 备份恢复 + 显式授权）
> 审计依据：`docs/audit/06-r60-trigger-definer-audit.md`

---

## 1. 问题陈述（一句话）

`wxxm_test` 的 7 个守卫触发器**只需要 2 张表的 `SELECT`**，却以持有 `ON *.* WITH GRANT OPTION` 的 `root` 身份执行。

## 2. 方案对比

| 方案 | 做法 | 优点 | 致命问题 | 结论 |
|---|---|---|---|---|
| **A** 不动 | 维持 `root@localhost` | 零改动 | 权限倒挂永久存在；`DROP USER root` 或改 `root@%` 会让 7 个守卫同时失效且**静默**；新老环境不一致 | ❌ |
| **B** 重建为 `wxxm_migrator` | 用迁移账号 `DROP`+`CREATE` 这 7 个触发器 | ① DEFINER 自动变 migrator；② migrator 仅 8 项 schema 级权限（无 `SUPER`/`CREATE USER`/`GRANT OPTION`/`DROP`/`ALTER`）；③ **新环境天然一致**（`migrate.sh` 本来就用它）；④ 不需要 `SET_USER_ID`；⑤ migrator 已被 `ADR-0056` 声明"不可删除"，账户存续有保障 | migrator 的 8 项权限成为**运行时**依赖（但它本来就不可删） | ✅ **推荐** |
| **C** 专用 `wxxm_trigger` | 新建只有 `SELECT(qc_item,quote_version)+TRIGGER` 的账号作 DEFINER | 权限最窄（最贴近真实需要） | **无法在 Flyway 流程内实现**：MySQL 8 中 `DEFINER` 默认取 `CURRENT_USER`，要指定他人必须持 `SET_USER_ID`。要么迁移时切换登录身份（Flyway 不支持多账号），要么给 migrator `SET_USER_ID`（等于允许冒充任意用户，**比现状更危险**） | ❌ 不作为首选 |
| **D** 删触发器，改纯应用层校验 | 去掉 DB 守卫 | 无 DEFINER 问题 | 失去"最后一道防线"：报价/报告冻结退化为纯应用校验，任何绕过 API 的写入（运维、脚本、未来新代码）都能改已签发报告 | ❌ |
| **E** 触发器内不读其他表 | 把跨表校验挪到应用层，触发器只做 OLD/NEW 比较 | 7 个都可降到"零额外权限" | 需要改业务语义（`qc_check` 查 `qc_item` 是跨表校验，无法用 OLD/NEW 表达）；回归面大 | ⏸ 备选，需另立任务 |

**选择 B。** 理由排序：安全性（8 项 vs 全权）> 一致性（新老同源）> 可实施性（不破坏 Flyway 单一入口）。

> 方案 C 的"更小权限"很诱人，但它换来的是一个**必须给 migrator 加 `SET_USER_ID`** 的世界——那等于把"能冒充任意用户"变成一个日常权限。**用一个更大的洞去补一个小洞，不划算**。

## 3. 授权矩阵

### 3.1 整改后各账号

| 账号 | 全局 | schema 级 | 用途 | 是否 DEFINER |
|---|---|---|---|---|
| `root` | `ALL` + `GRANT OPTION` | — | DBA / 账号置备（**不参与运行时**） | ❌ 不再是 |
| `wxxm_migrator` | `USAGE` | `SELECT,INSERT,UPDATE,DELETE,CREATE,INDEX,CREATE TEMPORARY TABLES,TRIGGER` | 迁移 + **触发器 DEFINER** | ✅ **7 个** |
| `wxxm_app` | `USAGE` | `SELECT,INSERT,UPDATE,DELETE` | 应用运行 | ❌ |
| `wxxm_it` | `USAGE` | 同上 | 集成测试 | ❌ |
| `wxxm_demo` | `USAGE` | 逐表 `SELECT/INSERT/DELETE` | 演示 | ❌ |

**不变式**：任何 DEFINER 都**不得**持有 `GRANT OPTION` / `SUPER` / `SET_USER_ID` / `CREATE USER` / `FILE` / `SHUTDOWN`。

### 3.2 触发器实际需要 vs migrator 现有（**已由 8.0.44 实测修正**）

> 原判断"只需 2 张表 `SELECT`"**是错的**。实测（`docs/test/2026-11-02-p35-r60-probe.md §3`）证明：
> **`TRIGGER` 权限是执行必需**（撤掉即 `1142`），**`SELECT(触发表)` 也必需**（缺则 `1143`）。
> 正确的最小集是：`TRIGGER(触发表) + SELECT(触发表) + SELECT(体内引用的表)`，**不需要写权限**。

| 触发器 | 触发表 | 体内引用 | 实测最小集 |
|---|---|---|---|
| `trg_after_sales_case_bu` | `after_sales_case` | — | `TRIGGER+SELECT(after_sales_case)` |
| `trg_qc_check_bu` | `qc_check` | `qc_item` | `TRIGGER+SELECT(qc_check)` + `SELECT(qc_item)` |
| `trg_quote_item_bu` / `_bd` | `quote_item` | `quote_version` | `TRIGGER+SELECT(quote_item)` + `SELECT(quote_version)` |
| `trg_quote_version_bu` | `quote_version` | — | `TRIGGER+SELECT(quote_version)` |
| `trg_report_version_bu` / `_bd` | `report_version` | — | `TRIGGER+SELECT(report_version)` |

合计：**5 张表 `TRIGGER+SELECT` + 1 张表 `SELECT`**。
migrator 现有 8 项全 schema → 其中 `INSERT/UPDATE/DELETE` **触发器不需要**（但迁移需要），属 B 方案的固有超额。

**残留风险（必须写明）**：migrator 仍有 `INSERT/UPDATE/DELETE`。若将来有人把写语句塞进触发器 body，它会以 migrator 身份执行。
→ **缓解**：① `V10+` 的触发器变更必须走 review（本文件的 §6 规范）；② `T-P307` 后加"触发器 body 不含写语句"的巡检（可做成 SQL 断言）。

## 4. 重建步骤（**需授权后执行**）

### 4.1 前置

1. `T-P305` 备份恢复**必须先完成**（真删真还原一次）；
2. 记录当前 7 个触发器的 `SHOW CREATE TRIGGER` 全文（回滚用）；
3. 确认 `DATABASE()` 与 `CURRENT_USER()` 分别是 `wxxm_test` 与 `wxxm_migrator`（**不是 root**）。

### 4.2 执行（用 `wxxm_migrator` 连接，不是 root）

```bash
cd /d/wxxm
set -a; . _logs/env-local.sh; set +a
# 注意：这里必须用 WXXM_MIGRATOR_PASSWORD，不是 DB_PASSWORD
MYSQL_PWD="$WXXM_MIGRATOR_PASSWORD" "$MYSQL_BIN" -u wxxm_migrator -h 127.0.0.1 \
  -D wxxm_test --default-character-set=utf8mb4 <<'SQL'
SELECT DATABASE(), CURRENT_USER();     -- 必须：wxxm_test / wxxm_migrator@localhost

START TRANSACTION;                      -- 注意：DDL 会隐式提交，此处的 TRANSACTION 只对防护性 SELECT 有效
-- 1) 备份现状到一张表（可选，用于对照）
-- 2) 删除旧触发器（TRIGGER 权限即可，不需要 DROP 权限）
DROP TRIGGER IF EXISTS trg_after_sales_case_bu;
DROP TRIGGER IF EXISTS trg_qc_check_bu;
DROP TRIGGER IF EXISTS trg_quote_item_bd;
DROP TRIGGER IF EXISTS trg_quote_item_bu;
DROP TRIGGER IF EXISTS trg_quote_version_bu;
DROP TRIGGER IF EXISTS trg_report_version_bd;
DROP TRIGGER IF EXISTS trg_report_version_bu;
SQL
```

然后用**迁移脚本里的原始 DDL**（`V4`/`V6`/`V7` 中的 7 条 `CREATE TRIGGER`）**原样重放**——不要手抄、不要改写 body：

```bash
# 从迁移文件中精确提取（不改一个字），以 migrator 身份执行
for f in V4__diagnosis_quote.sql V6__qc_report.sql V7__after_sales.sql; do
  awk '/CREATE TRIGGER/,/END\$\$|END;/' "db/migrations/$f"
done
# 需人工核对提取结果恰为 7 条，再交给 migrator 执行
```

> **为什么用原始 DDL 而不是 `SHOW CREATE TRIGGER` 导出**：`SHOW CREATE` 会带上 `DEFINER=root@localhost`，直接重放会把 root 又写回去。**必须用不带 DEFINER 的原始迁移语句**，让 MySQL 取当前用户。

### 4.3 验证

```sql
SELECT TRIGGER_NAME, DEFINER FROM information_schema.TRIGGERS
 WHERE TRIGGER_SCHEMA='wxxm_test' ORDER BY TRIGGER_NAME;
-- 期望：7 行全部 wxxm_migrator@localhost
```

功能回归（每个守卫至少一条正向 + 一条反向）：

| 触发器 | 正向（应成功） | 反向（应 `45000`） |
|---|---|---|
| `trg_quote_item_bu` | 草稿态改明细 | 非草稿态改明细 |
| `trg_quote_version_bu` | 草稿态改内容 | 非草稿态改内容列 |
| `trg_report_version_bu` | 草稿态改内容 | 已签发改内容 |
| `trg_report_version_bd` | 删草稿 | 删已签发 |
| `trg_qc_check_bu` | 合格且无不合格项 | 合格但存在 `conclusion=3` |
| `trg_after_sales_case_bu` | 未结案改关键列 | 已结案改关键列 |
| `trg_quote_item_bd` | 删草稿明细 | 删非草稿明细 |

**验收口径**：`238` 集成 + `140` 单测 + `73` E2E 全绿，且上表 14 条正反向断言全部符合预期。

### 4.4 回滚

```sql
-- 若功能回归失败：用 §4.1 记录的 SHOW CREATE TRIGGER 原文重放（此时 DEFINER=root）
-- 或：回滚到 T-P305 的备份（整库级）
```

DDL 无法事务回滚，**所以 §4.1 的"记录 SHOW CREATE 全文"是硬前置**。

## 5. 对 Flyway 的影响

| 项 | 结论 |
|---|---|
| 是否需要新迁移 `V10`？ | **不需要**。触发器 DDL 已在 V4/V6/V7，本次只是**换执行身份重建**，不改结构 |
| 会不会让 Flyway 校验和不一致？ | 不会。`flyway_schema_history` 只记录脚本校验和，与 DEFINER 无关 |
| 新环境还需要这一步吗？ | **不需要**。新环境用 `migrate.sh`（migrator）灌库，DEFINER 天然是 migrator |
| 老环境（`wxxm_test`） | 需要一次性重建（本文件 §4） |
| 生产首次部署 | 若用 `migrate.sh`，天然正确；**若用 root 手工跑 SQL，会重现 R60** |

→ **结论**：这是一次**存量数据修复**，不是迁移脚本变更。**`db/migrations` 保持不动**（符合 P2 冻结面）。

## 6. `V10+` 维护规范（防止复发）

1. **禁止**在迁移脚本里写 `DEFINER=`（除非本 ADR 被取代）；
2. **禁止**用 `root` 执行 `db/migrations/*.sql`——`migrate.sh` 已硬拒绝，任何人不得绕过；
3. 新增触发器必须：① body 内**只做 OLD/NEW 比较 + `SELECT` + `SIGNAL`**；② 若必须读其他表，在本文档 §3.2 的矩阵里登记；
4. 每次迁移后跑一次校验：
   ```sql
   SELECT TRIGGER_SCHEMA, TRIGGER_NAME, DEFINER FROM information_schema.TRIGGERS
    WHERE TRIGGER_SCHEMA NOT IN ('sys','mysql')
      AND DEFINER NOT LIKE 'wxxm_migrator@%';
   -- 期望：0 行
   ```
   建议纳入 `T-P309`（CI 门禁）或 `T-P307` 巡检。
5. 任何"给 migrator 加权限"的动议，必须先回答"为什么不能改触发器 body 而是加权限"。

## 7. 与环境不一致的治理

| 场景 | 处理 |
|---|---|
| 新建开发库 | 用 `migrate.sh` → 天然 migrator |
| 现有 `wxxm_test` | 一次性重建（§4） |
| 生产 | 首次部署必须走 `migrate.sh`；已存在的生产库需同样重建 |
| 检测手段 | §6 第 4 条的 SQL 断言，纳入巡检 |

## 8. 工作量与任务拆分

| 步骤 | 内容 | 前置 | 预估 |
|---|---|---|---|
| 1 | `T-P305` 备份 + 真恢复演练 | 无 | 本阶段必做 |
| 2 | 导出 7 个 `SHOW CREATE TRIGGER` 存档 | 无 | 分钟级 |
| 3 | 提取 V4/V6/V7 的 7 条原始 DDL 并**人工核对条数与 body** | 无 | 分钟级 |
| 4 | 用 migrator 执行 DROP + CREATE（**需授权**） | 1-3 | 分钟级 |
| 5 | DEFINER 断言 + 14 条正反向回归 + 全量门禁 | 4 | 半小时 |
| 6 | 巡检 SQL 纳入 CI/巡检 | 5 + `T-P309` | 后续 |

## 9. 本轮状态

**仅完成审计与设计。未执行任何 `DROP TRIGGER` / `CREATE TRIGGER`。**
下一步需用户显式授权，且 `T-P305` 必须先完成。

---

## 10. 实测补充（2026-11-02 隔离实验，见 `docs/test/2026-11-02-p35-r60-probe.md`）

1. **权限矩阵已修正**（§3.2）：`TRIGGER` 与 `SELECT(触发表)` 均为执行必需，原"只需 2 表 SELECT"作废。
2. **`ACCOUNT LOCK` 不影响触发器执行**（实测 rc=0），只拒绝登录（`3118`）→ 本方案"锁定 DEFINER"是安全的。
3. **改密不影响触发器**（实测），DEFINER 按账户名匹配，与口令无关。
4. **`DROP USER` / `RENAME USER` 在 8.0.44 上会成功执行**，随后触发器报 `1449 definer does not exist`。
   → 这是**静默失效**：删账号时不报错，下次业务写入才炸。整改后必须把"DEFINER 账号不可删"写成硬约束。
5. **备份恢复会把 DEFINER 带回来**：从整改前的 `db.sql` 恢复到新库，7 个触发器仍是 `root@localhost`。
   → **恢复后必须校验 DEFINER**，否则一次回滚会把整改悄悄撤销。
6. **B vs C 的最终取舍**：推荐仍为 B，但理由已改为"失败可听见 + 单一真相"，不再是"权限足够小"。
   若将来触发器 DDL 能独立成唯一真相文件并有强制应用步骤，应重新评估 C。
