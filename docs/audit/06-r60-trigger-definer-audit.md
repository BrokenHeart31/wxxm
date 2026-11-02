# R60 触发器 DEFINER 审计（只读）

> 日期：2026-11-02 · 分支 `feat/p3-frontend-experience` · 基线 `1a742a8`
> **本轮未执行任何 `DROP TRIGGER` / `CREATE TRIGGER` / `ALTER`**。全部为 `information_schema` + `SHOW GRANTS` + 文件 grep。
> 证据分级沿用 `AGENTS.md §3.2`。

---

## 0. 连接与环境

| 项 | 值 |
|---|---|
| 连接身份 | `root@localhost`（只读查询） |
| 服务器 | MySQL **8.0.44** |
| 库清单 | `information_schema` / `lims` / `mysql` / `performance_schema` / `sys` / `wxxm` / `wxxm_spike` / `wxxm_test` |
| 非系统库中的触发器 | **仅 `wxxm_test` 有 7 个**；`wxxm`（0 表）、`wxxm_spike`（1 表）、`lims` **均无触发器** |
| 隔离迁移库 `wxxm_t113` | **已不存在**（`ADR-0056` 的临时验证库已清理） |

> 任务书要求"逐个 schema 检查"。实测结论：**不存在"其他 schema 也有同类触发器"的情况**，R60 的爆炸半径就是 `wxxm_test` 这 7 个。

## 1. 七个触发器逐条清单【已核实】

| # | 触发器 | 表 | 事件 | 时机 | DEFINER | 读其他表 | 动态 SQL |
|---|---|---|---|---|---|---|---|
| 1 | `trg_after_sales_case_bu` | `after_sales_case` | UPDATE | BEFORE | `root@localhost` | 无 | 否 |
| 2 | `trg_qc_check_bu` | `qc_check` | UPDATE | BEFORE | `root@localhost` | **`qc_item`** | 否 |
| 3 | `trg_quote_item_bd` | `quote_item` | DELETE | BEFORE | `root@localhost` | **`quote_version`** | 否 |
| 4 | `trg_quote_item_bu` | `quote_item` | UPDATE | BEFORE | `root@localhost` | **`quote_version`** | 否 |
| 5 | `trg_quote_version_bu` | `quote_version` | UPDATE | BEFORE | `root@localhost` | 无 | 否 |
| 6 | `trg_report_version_bd` | `report_version` | DELETE | BEFORE | `root@localhost` | 无 | 否 |
| 7 | `trg_report_version_bu` | `report_version` | UPDATE | BEFORE | `root@localhost` | 无 | 否 |

**共同特征**（对全部 7 个成立）：
- 都是 **BEFORE** 触发器，用途是**守卫**：非法变更时 `SIGNAL SQLSTATE '45000'` 中止语句；
- **没有一条 `INSERT` / `UPDATE` / `DELETE` 语句**（即：触发器不写任何表）；
- **没有 `PREPARE` / 动态 SQL**（不存在"拼接 SQL 提权"路径）；
- 都不访问其他 schema。

SQL_MODE 均为 `ONLY_FULL_GROUP_BY,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION`（标准严格模式）。

### 1.1 语义（从 body 归纳）

| 触发器 | 它实际在保护什么 |
|---|---|
| `trg_after_sales_case_bu` | 已结案（status ∉ 1/2/3）的售后单，`case_no/order_id/type/status` 等关键列不可改 |
| `trg_qc_check_bu` | `qc_check.result=1`（合格）时，若仍有 `qc_item.conclusion=3`（不合格项）则拒绝 |
| `trg_quote_item_bu/bd` | 父 `quote_version.status <> 1`（非草稿）时，报价明细不可改不可删 |
| `trg_quote_version_bu` | 非草稿态下内容列一律冻结（用 `NOT (NEW.x <=> OLD.x)` 处理 NULL） |
| `trg_report_version_bu/bd` | 已签发（status<>1）报告的内容不可改、不可删 |

> 这 7 个触发器是**数据不可变性的最后一道防线**。它们坏了，报价/报告/质检的"冻结"就退化成纯应用层校验。

## 2. 账号授权实况【已核实】

| 账号 | 全局 | schema/表 | 关键点 |
|---|---|---|---|
| `root@localhost` | `ALL ON *.* WITH GRANT OPTION` + 25 个动态权限（含 `SET_USER_ID`、`SYSTEM_USER`、`FILE`、`SUPER`） | — | 可指定**任意** DEFINER |
| `wxxm_migrator@localhost` | `USAGE` | `SELECT,INSERT,UPDATE,DELETE,CREATE,INDEX,CREATE TEMPORARY TABLES,TRIGGER ON wxxm_test.*` | 有 `TRIGGER` 与 `CREATE`，**无** `SET_USER_ID`/`SUPER` |
| `wxxm_app@localhost` | `USAGE` | `SELECT,INSERT,UPDATE,DELETE ON wxxm_test.*` | 4 项 DML |
| `wxxm_it@localhost` | `USAGE` | 同上 | 测试专用 |
| `wxxm_demo@localhost` | `USAGE` | **逐表** `SELECT/INSERT/DELETE`（`quote_version` 等表无 `UPDATE`） | 演示专用 |

**没有跨 schema 权限**（除 root）；**没有第二个 `GRANT OPTION`**。

### 2.1 应用权限 vs 触发器权限（必须分开看）

| 层 | 身份 | 权限 |
|---|---|---|
| 应用直接 SQL | `wxxm_app` | 4 项 DML |
| **触发器执行** | **`root`（DEFINER）** | **`ON *.*` 全权 + GRANT OPTION** |
| 迁移 | `wxxm_migrator` | 8 项 schema 级 |

→ **上一轮"应用全链路只有 4 个 DML 权限"的表述不准确**。准确说法是：
> 应用**自己发的 SQL** 只有 4 项 DML；但应用触发的 **7 个 BEFORE 触发器以 `root` 身份执行**，其权限是 `ON *.*`。

## 3. 触发器权限矩阵（实际需要 vs 当前被授予）

| 触发器 | 事件表上的动作 | 触发器体内读取 | **最小所需权限** | 当前 DEFINER 权限 |
|---|---|---|---|---|
| `trg_after_sales_case_bu` | 比较 OLD/NEW + SIGNAL | 无 | **无额外权限** | `ON *.*` |
| `trg_qc_check_bu` | 同上 | `SELECT qc_item` | `SELECT ON qc_item` | `ON *.*` |
| `trg_quote_item_bd` | 同上 | `SELECT quote_version` | `SELECT ON quote_version` | `ON *.*` |
| `trg_quote_item_bu` | 同上 | `SELECT quote_version` | `SELECT ON quote_version` | `ON *.*` |
| `trg_quote_version_bu` | 同上 | 无 | **无额外权限** | `ON *.*` |
| `trg_report_version_bd` | 同上 | 无 | **无额外权限** | `ON *.*` |
| `trg_report_version_bu` | 同上 | 无 | **无额外权限** | `ON *.*` |

**汇总：7 个触发器合计只需要 2 张表的 `SELECT`（`qc_item`、`quote_version`），却由持有 `ON *.* WITH GRANT OPTION` 的 `root` 执行。**

这是 R60 的真实风险形状：**不是"触发器权限不够"，而是"权限比需要大若干个数量级"**。

### 3.1 是否存在"提权通道"

- 当前**不构成对应用用户的提权**：`wxxm_app` 本就有全 schema `SELECT`，触发器能读的它自己也能读。
- **但是**：一旦将来把 `wxxm_app` 收窄到逐表（例如只给业务表、不给 `qc_item`），这 7 个触发器仍以 root 读取 `qc_item`/`quote_version` —— 形成**应用无法直接读、却能通过触发器间接影响**的隐性通道。
- 更现实的风险：**若某个触发器将来被误改（或有人加一条 `INSERT`），它会以 root 身份执行**，绕过 `wxxm_app` 的 4 项 DML 边界。当前 7 个 body 都没有写操作，所以这个风险是**潜在的**，不是现行的。

## 4. `wxxm_test` 与新迁移环境的差异（关键）

| 问题 | 结论 | 证据 |
|---|---|---|
| 迁移 SQL 里写死了 `DEFINER=root` 吗？ | **没有**。全仓 `db/migrations/*.sql` 中 **`DEFINER` 零命中** | `grep -rn DEFINER db/migrations` 无输出 |
| 触发器在哪些迁移里创建？ | `V4__diagnosis_quote.sql`（3 个）、`V6__qc_report.sql`（3 个）、`V7__after_sales.sql`（1 个） | `grep -c "CREATE TRIGGER"` |
| 迁移用谁执行？ | `migrate.sh` 默认 `MIGRATOR_USER='wxxm_migrator'`，且**硬拒绝 `root`** | `migrate.sh:28,38,62` |
| 那 `wxxm_test` 为什么是 root？ | **T-P113 之前**用 root 跑的迁移。MySQL 在未显式指定 `DEFINER` 时，取**执行 `CREATE TRIGGER` 的当前用户** | 迁移无 DEFINER + 历史执行身份 |
| 新环境会落谁？ | **将是 `wxxm_migrator`** | 【推断，依据 MySQL 语义 + `migrate.sh` 用 migrator】 |
| 能否升级为【已核实】？ | **不能**——`wxxm_t113` 已删，本机无第二套已迁移库 | 需在隔离库实跑一次（**需授权**，见 §6） |
| 生产会不同吗？ | 只要生产也用 `migrate.sh` + `wxxm_migrator`，就一致；**若有人用 root 手工执行迁移，就会重现 root DEFINER** | 流程约束问题 |

**结论**：这不是"脚本写错了"，而是**"历史库是用 root 灌出来的"**。新部署天然正确，老库是历史遗留。

## 5. 风险结论（四层，必须分开表述）

| 层 | 现状 | 风险等级 |
|---|---|---|
| ① 应用直接 SQL 权限 | `wxxm_app` 仅 4 项 DML | ✅ 已收敛（`ADR-0064`） |
| ② 触发器 DEFINER 权限 | `root`，`ON *.* WITH GRANT OPTION` | ⚠️ **过宽**：实际只需 2 张表 `SELECT` |
| ③ 迁移身份 | `wxxm_migrator`，8 项 schema 级 | ✅ 已收敛（`ADR-0056`） |
| ④ 触发器写入能力 | 7 个 body **全部只读 + SIGNAL**，无写语句 | ✅ 当前无越权写入 |

### 5.1 纠正上一轮的两处不准确表述

| 上一轮说法 | 实际情况 |
|---|---|
| "root **改密**后触发器将失效" | **错误**。MySQL 执行触发器**不校验 DEFINER 的口令**。改密不影响。真正的失效条件是：账户被 `DROP`/`RENAME`/`ACCOUNT LOCK`，或其**权限被回收**，或对象（表）被删/改名 |
| "应用全链路只有 4 个 DML 权限" | **不准确**。应用自身 SQL 是 4 项 DML，但**其触发的 7 个触发器以 root 全权执行** |

### 5.2 是否需要立即整改

**不需要"立即"（无现行可利用漏洞），但必须在 P3.5 内整改**，理由：

1. **权限倒挂**：一段只做 `SELECT` 的守卫逻辑，握着 `GRANT OPTION`。任何一次误改都会放大成 root 级写入。
2. **运维脆弱**：若有人图省事 `DROP USER root`（或改用 `root@%`），7 个触发器同时失效，**报价/报告/质检的冻结保护会静默消失**——而且不会报错给最终用户，只会在写入时报 `definer does not exist`。
3. **环境不一致**：新部署是 `wxxm_migrator`，老库是 `root`。同一份代码在不同机器上安全属性不同，这是最难排查的一类问题。
4. **审计叙事**：无法再声称"应用栈只持有最小权限"，因为 root 仍在写入路径上。

**优先级**：高于 `T-P316`(R49) 与 `T-P317`(R50)，低于"会造成数据损坏"的问题。
**前置**：`T-P305`（备份恢复）必须先做——重建触发器是 DDL，必须能回滚。

## 6. 把"新环境 DEFINER"从推断升级为已核实的验证计划（**需授权**）

```sql
-- 全部在隔离库，不碰 wxxm_test / wxxm / lims
CREATE DATABASE wxxm_r60_probe CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
GRANT SELECT,INSERT,UPDATE,DELETE,CREATE,INDEX,CREATE TEMPORARY TABLES,TRIGGER
  ON wxxm_r60_probe.* TO 'wxxm_migrator'@'localhost';
-- 以 wxxm_migrator 身份执行：
--   CREATE TABLE t(id INT PRIMARY KEY, v INT);
--   CREATE TRIGGER trg_t_bu BEFORE UPDATE ON t FOR EACH ROW
--     BEGIN IF NEW.v < OLD.v THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='no downgrade'; END IF; END;
-- 以 root 查：
SELECT TRIGGER_NAME, DEFINER FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA='wxxm_r60_probe';
-- 期望：wxxm_migrator@localhost
DROP DATABASE wxxm_r60_probe;  -- 清理
```

**验收**：`DEFINER = wxxm_migrator@localhost` ⇒ 新部署一致性成立，整改只需处理存量库。

**风险**：创建/删除一个临时库；不触碰任何现有 schema。**本轮未执行，等待授权。**

## 7. 结论摘要

| 项 | 结论 |
|---|---|
| 范围 | 仅 `wxxm_test` 7 个；其他 schema 无触发器 |
| DEFINER | 全部 `root@localhost`（`ON *.* WITH GRANT OPTION`） |
| 实际需要 | **2 张表 `SELECT`**（`qc_item`、`quote_version`） |
| 触发器是否写数据 | **否**（7/7 只读 + SIGNAL） |
| 是否有动态 SQL / 跨 schema | **否**（0/7） |
| 新环境是否一致 | 【推断】会是 `wxxm_migrator`；【待确认】需隔离库实跑 |
| 是否立即整改 | 不紧急，但 P3.5 内必须做；**前置 `T-P305` 备份恢复** |
| 本轮动作 | **仅审计，未改任何触发器** |

整改方案与授权矩阵见 `docs/design/28-r60-trigger-definer.md`。
