# 数据库不变量守卫：七个会让人写出"看起来生效、其实可绕过"的坑

- **来源**：2026-10-27 `T-P102`（真实 MySQL 8.0.44 + Flyway 12.4.0 实测）
- **适用**：MySQL 8.0.16+ / Flyway 10+ / MyBatis-Plus 项目
- **一句话**：**"约束存在"与"约束生效"是两件事。每一条不变量都要有"应该失败"和"应该成功"两侧证据，只测失败侧会得到假绿。**

---

## 1. 守卫判据：排除"唯一允许态"，不要"列举禁止态"（本轮最贵的教训）

**现象**：给"已确认报价不可改"写触发器，判据写成枚举：

```sql
-- 第一版（伪代码）：只判 ISSUED
IF OLD.status = 2 THEN ... END IF;
-- 第二版：补成枚举
IF OLD.status IN (3, 5, 6) THEN ... END IF;
-- 第三版（补丁）：再加状态回退
IF OLD.status IN (3,4,5,6) AND NEW.status IN (1,2) THEN ... END IF;
```

**三次都漏**：
| 版本 | 漏在哪 | 后果 |
|---|---|---|
| 只判 `= 2` | `2→3`（作废）后 `OLD.status` 已不是 2 | **作废后内容随便改** |
| `IN (3,5,6)` | `SENT(2)` 不在集合 | **客户已看到的价格可原地改**，连状态回退都不需要 |
| `IN (3,4,5,6) AND NEW IN (1,2)` | 漏 `2→1` | `SENT` 回草稿后内容可改 |

**根因**：状态集被**复述**了三次，每次都漏一个。枚举是"禁止面"的完整列举，而禁止面会随状态机演进增长。

**正确写法**：只描述"唯一允许态"，禁止面由 `<>` 自动完备。

```sql
-- A：非草稿即冻结（1 = DRAFT 是唯一可变态）
IF OLD.status <> 1 AND ( <内容列任一变化> ) THEN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='IMMUTABLE: content is frozen once sent';
END IF;
-- B：禁止回到草稿（一条覆盖 2/3/4/5/6 → 1）
IF NEW.status = 1 AND OLD.status <> 1 THEN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='ILLEGAL: revert to draft is not allowed';
END IF;
```

> **推广**：任何"某状态之后不可变"的守卫，都问一句"**哪个状态是唯一可变的？**"，然后用 `<>`。不要问"哪些状态要拦"。
> **例外**：若业务上存在多个可变态且互不连续（如 `DRAFT` 与 `PENDING_REVIEW` 都可改），则用 `IN (可变态)`——**列举允许面**，仍然不列举禁止面。

**验证必须两侧都测**（缺一侧会放过"无条件 `SIGNAL`"这种假实现）：

| 操作 | 预期 |
|---|---|
| 可变态改内容 | **成功** |
| 非可变态改内容 | `ERROR 1644` |
| 非可变态 → 可变态 | `ERROR 1644` |
| 非可变态 → 另一个非可变态（如 `CONFIRMED→SUPERSEDED`） | **成功** |

---

## 2. `UNIQUE(业务键, deleted_at)` 不生效

**现象**：想表达"未删除行内唯一、已删除行可重复"，写成 `UNIQUE(phone, deleted_at)`。
**为什么不行**：MySQL 唯一索引认为 `NULL` 互不相等，两条 `deleted_at IS NULL` 的同号行**不冲突** —— 约束形同虚设。

**正确写法**：STORED 生成列折叠成 `1` / `NULL`：

```sql
active_flag TINYINT GENERATED ALWAYS AS (IF(deleted_at IS NULL, 1, NULL)) STORED,
UNIQUE KEY uk_phone (phone, active_flag)
```

**同一手法可表达"部分唯一"**（MySQL 无部分索引）：

```sql
-- 同订单至多一个 DRAFT/SENT 报价
active_flag TINYINT GENERATED ALWAYS AS (IF(status IN (1,2), 1, NULL)) STORED,
UNIQUE KEY uk_qv_active (order_id, active_flag)
```

**验证必须四步**（只测前两步会假绿）：
1. 插 1 条活跃 → 成功；
2. 再插同键活跃 → `ERROR 1062`；
3. 把第 1 条软删，再插同键活跃 → 成功；
4. **再插第二条同键活跃 → 必须 `ERROR 1062`**（第 4 步才是"约束真生效"的证据；只做 3 会得到"没约束也能过"）。

---

## 3. `GROUP_CONCAT` 默认截断 1024 字节 → 指纹假绿

**现象**：用 `MD5(GROUP_CONCAT(...))` 做"库结构指纹"，看起来是 32 位十六进制，很可信。
**实测**：`@@group_concat_max_len = 1024`；`lims` 库列指纹真实长度 **20857 字节**，被**静默截断到 1024** —— 按表名排序后第 10 张表之后的列**根本没进 MD5**。用它证明"库没被改过"，是假绿。

**修法**（无副作用，成本为零）：

```sql
SET SESSION group_concat_max_len = 100000000;
SELECT MD5(GROUP_CONCAT(... ORDER BY ... SEPARATOR ';')) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='x';
```

**并且同时记录长度**，作为第二重判据（长度一致能挡住"改了两处刚好撞 md5"的极小概率）：

```sql
SELECT LENGTH(GROUP_CONCAT(...))  -- 期望与基线相等
```

> **通用原则**：任何"静默截断/静默转换"的聚合函数（`GROUP_CONCAT`、`JSON_ARRAYAGG`、`STRING_AGG`）用于校验时，都必须显式设上限并记录长度。

---

## 4. Flyway + MySQL 的三个硬限制

| 限制 | 实测现象 | 规避 |
|---|---|---|
| **一个文件不能出现第二对 `DELIMITER`** | `FlywayException: Unable to parse statement … Delimiter changed inside statement` | 全文只用**一对** `DELIMITER $$` / `DELIMITER ;`，中间放**多个**触发器，每个以 `$$` 结尾 |
| **DDL 非事务**：迁移中途失败不回滚已执行语句 | `V2` 里先 `CREATE TABLE probe_b` 再失败，`probe_b` **仍在** | 失败恢复：**手工清半成品 → `flyway repair` → 重新 `migrate`** |
| **`repair` 不清半成品对象** | 只删 `success=0` 那行历史；官方提示 `Please remove any half-completed changes then run repair` | 同上；**禁止**用 `IF NOT EXISTS` 让半成品被"跳过" |

**"连跑两次结果一致"的正确验收**：第二次 `migrate` 输出 `Schema … is up to date. No migration necessary.`（**不执行任何 DDL**），而不是靠 `IF NOT EXISTS` 让 DDL 重跑成功。后者会**静默掩盖结构漂移**。

**编码**：迁移文件含中文 `COMMENT` 时，`<encoding>UTF-8</encoding>` + JDBC `characterEncoding=utf8` 都必须显式写；GBK 平台默认会读坏。

---

## 5. 触发器"语义表"与"伪代码"必须同源

**现象**：文档的"触发器实测语义表"里写着 `已签发 → 草稿 ❌ 1644 ILLEGAL`，但**伪代码里没有这条分支**。照着伪代码实现，这条语义不会发生。
**根因**：语义表是从"探针触发器"的真实行为抄来的，而伪代码只搬了内容比对那半 —— **两处来源不同，必然分叉**。

**纪律**：规格里的每一条"预期行为"都必须能指向实现它的那段代码/伪代码；做不到就说明该行为还没设计。**写完语义表，回头逐行核对伪代码是否有对应分支**。

---

## 6. `TINYINT(1)` 会被驱动映射成 `Boolean`

`MySQL Connector/J` 的 `tinyInt1isBit` 默认 `true`，`TINYINT(1)` 列读出来是 `Boolean`，与 MyBatis-Plus 实体的 `Integer` 冲突（表现为类型转换异常或赋值失败）。

**做法**：统一写 `TINYINT`（不带显示宽度），布尔语义用 `CHECK (col IN (0,1))` 保证。

---

## 7. MySQL 8 的 `CHECK` 是**强制**的（8.0.16+）

不要因为"MySQL 忽略 CHECK"的旧印象而放弃它。实测：

```sql
CREATE TABLE t (n INT NOT NULL, CONSTRAINT ck_n CHECK (n >= 0));
INSERT INTO t(n) VALUES (-1);
-- ERROR 3819 (HY000): Check constraint 'ck_n' is violated.
```

**推论**：库存非负、金额非负、`gross = net + tax`、枚举白名单、`status=70` 必须同时具备四个交付字段（组合 `CHECK`）——**这些都能成为数据库级保证，不需要"靠服务层自觉"**。

**代价**：组合 `CHECK` 会把"分两步写"变成硬失败。例如"先改 `status=70`、再补签收字段"会在第一步就 `ERROR 3819`，因此服务层必须**用一条 `UPDATE` 同写**。这从"性能偏好"升级成"硬要求"，要写进接口实现说明。

---

## 8. 普通 SQL 脚本里怎么做"条件式 fail-loud"

`SIGNAL` 可以裸用，但**条件式**不行：`IF … THEN … END IF` 是复合语句，只能在存储程序/触发器体里出现。
实测：`mysql -e "IF 1=1 THEN SELECT 1; END IF;"` → `ERROR 1064` 语法错误。

两种**都有效**的写法（都能让 Flyway 把迁移标记失败）：

### 写法 A：临时表 + `CHECK`（本仓采用）

```sql
SET @n := (SELECT COUNT(*) FROM information_schema.TABLES
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert (ok TINYINT NOT NULL, CONSTRAINT ck_assert CHECK (ok = 1));
INSERT INTO t_assert (ok) VALUES (@n = 12);
DROP TEMPORARY TABLE t_assert;
```
- 条件不成立 → `ERROR 3819 Check constraint 'ck_assert' is violated.`
- 选它的理由：**报错直接点名约束名**，一眼知道是哪条断言挂了。
- `TEMPORARY` 表是会话级，不进 `information_schema.TABLES`，不污染"共 N 张表"的计数，也不需要清理。

### 写法 B：标量子查询 + `UNION ALL`

```sql
SELECT (SELECT 1 FROM DUAL WHERE @n = 12
        UNION ALL SELECT 2 FROM DUAL WHERE @n <> 12
        UNION ALL SELECT 3 FROM DUAL WHERE @n <> 12) AS `ASSERT_tables_should_be_12`;
```
- 条件不成立 → **`ERROR 1242 (21000): Subquery returns more than 1 row`**
- 这**不是**"只多返回两行、语句照样成功"——外层是**标量子查询**，多行就是错误。**这是一种真实的 fail-loud**（本仓主理人在此踩过误判，特此记下）。
- 缺点：错误信息不指向具体断言，排查慢一点；优点：零对象。

> **教训**：判断一段 SQL 是否"会失败"，不要看它长什么样，**跑一次**。本轮主理人凭外观判 B 无效，被工程师用实测反驳——这正是"可复现优先于直觉"。

---

## 9. 一句话清单（贴到 code review checklist）

- [ ] 守卫判据是 `<>`（排除唯一允许态）还是枚举？枚举→问自己漏了哪个。
- [ ] 每条不变量都有"应成功"与"应失败"两侧证据？
- [ ] 生成列唯一键的验证跑满四步（含"已删多条后再插第二条活跃"）？
- [ ] 校验用 `GROUP_CONCAT` 时设了 `group_concat_max_len` 且记录了长度？
- [ ] 迁移文件只有一对 `DELIMITER`？没有 `IF NOT EXISTS`？末尾有 `should_be_N`？
- [ ] 语义表里的每条行为都能在伪代码里找到对应分支？
- [ ] 布尔列是 `TINYINT` 不是 `TINYINT(1)`？
