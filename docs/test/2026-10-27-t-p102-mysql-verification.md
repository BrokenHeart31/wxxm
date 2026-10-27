# T-P102 真实 MySQL 验收报告（执行结果与证据）

- **任务**：`T-P102`（数据库 DDL、单一迁移链与真实 MySQL 验证）
- **作者**：QA 严过关（`software-qa-engineer`）· 分支 `docs/p0-archaeology` · 工作区 `D:\wxxm`
- **被测对象**：`db/migrations/V1..V8` + `db/seed/R__seed_reference.sql` + `db/scripts/{migrate,reset-test-db}.sh`（`db/` 当时未入库，`git status` = `?? db/`，**无 commit 可记录**）
- **测试计划**：`docs/test/2026-10-27-t-p102-test-plan.md`（61 条用例的"目的/前置/操作/预期"）。**本文件只写结果**，两文件按 ID 对齐。
- **执行时间**：2026-10-27 14:47 – 15:10（GMT+8）
- **结论**：**55 ✅ / 3 ❌ / 3 ❌仅服务层**（合计 61）。**迁移链与数据库约束整体成立**：24 表 / 7 触发器 / 6 生成列 / 65 CHECK / 24 唯一键全部与我**从规格独立推导**的数字逐项一致；不可变的"双状态 + 非草稿即冻结"判据实测正确（含 `SENT(2)` 改内容、`2→1` 回退两个本轮最后补的洞）。**3 条 ❌ 中无一是数据模型缺陷**：2 条是"基线口径不可复现"，1 条是 `migrate.sh` **不传播失败退出码**的脚本缺陷。

# §0 本文件的使用规则

## 0.1 交叉引用纪律（拆文件带来的必做动作）

本文件与 test-plan 是**两篇**，按用例 ID 对齐。拆分**必然**产生"指向已不存在章节"的断链 —— 本轮真实发生过一次（`E0~E6` 随原 `§2` 搬走、两处引用仍指向旧小节号）。**每次移动/重命名章节后必须跑**：

```bash
grep -rn "§2\.3" docs/test/          # 把旧章节号换成你实际搬走的那个
grep -rn "见 §" docs/test/*.md       # 粗筛全部章节引用，逐条确认目标仍存在
```
实测（2026-10-27，修复后）：0 命中（本节刻意不写字面值，否则该 `grep` 会命中本节自身）。

## 0.2 证据纪律（硬规则）

1. **每条必须有**：可复制命令 + 原始输出摘录 + 时间戳。禁止只写"已通过"。
2. **关键数字必须在本文件正文里**。`_logs/` 被 `.gitignore` 排除（`.gitignore:44`），只存在那里的数字不算证据。
3. **三种状态只有三种**（`AGENTS.md §10`）：`✅` 通过 / `❌` 失败 / **待执行**（第三种仅用于"确实没跑"的条目；本文件**无待执行项**）。
4. **"预期失败"已标明**：B/C/D 组多数用例的预期结果就是报错（`1062`/`3819`/`1644`），下表"预期 1062/3819/1644"均为**预期失败**。

## 0.3 阶段二执行顺序（实际按此执行）

| # | 步骤 | 结果 |
|---:|---|---|
| 1 | `E0` 查 `wxxm_test` = 0 表 0 触发器 | ✅ 14:47:08 `tables=0 triggers=0` |
| 2 | `E3 before` 采 `lims`/`wxxm` | ✅ 14:47:49 |
| 3 | 首次 migrate → 采 FP1 → 二次 migrate → 比对 | ✅ 14:52:01 / 14:52:45 / 14:52:59 |
| 4 | A~G 全矩阵 | ✅ 14:53 – 15:09 |
| 5 | `E3 after` + `§5` 逐表比对 | ✅ 15:01:40 / 15:09:5x |
| 6 | 复位到 0 对象 | ✅ 15:09:45 |

## 0.4 不采信原则（本轮通则）

三类一律自己重采：**口头状态**（→ E0 自查）、**文档自述数字**（→ 见 E6）、**主理人给的基线数字**（→ §5，结果见 F-04/F-05 ❌）。

# §1 结论摘要

| 组 | 用例数 | ✅ | ❌ | ❌仅服务层 | 结论 |
|---|---:|---:|---:|---:|---|
| A 结构与迁移 | 10 | **10** | 0 | 0 | 24 表 / 7 触发器 / **6 生成列** / **65 CHECK** / 24 唯一键 / 9 历史行，**逐项与规格推导一致** |
| B 唯一键与生成列 | 8 | **8** | 0 | 0 | 含 `device.sn` 四步（第③步报 `Duplicate entry 'SN-QA-B02-1'`） |
| C CHECK 与数值边界 | 10 | **10** | 0 | 0 | 溢出为 **`ERROR 1264` 报错，非静默截断** |
| D 不可变与触发器 | 14 | **14** | 0 | 0 | `<> 1` 判据正确；含 D-06 正向对照、D-10 作废后仍冻结 |
| E 事务/并发/幂等 | 9 | 6 | 0 | 3 | 无超卖、无重复扣减；E-05/06/07 为**数据库做不到**（见 §1.1） |
| F 隔离性 | 5 | 3 | 2 | 0 | `lims` 逐表行数 **before≡after**；但 md5/len **口径无法复现** |
| G 迁移可重复性 | 5 | 4 | 1 | 0 | G-05：`Validate failed` 正确，但 `migrate.sh` **退出码 0** |
| **合计** | **61** | **55** | **3** | **3** | |

## 1.1 三条 `❌ 仅服务层`（数据库做不到，**不得记 ✅**）

| 用例 | 事实 | 边界 |
|---|---|---|
| **E-05** 幂等回放 | 同键同 `request_hash` 第二次 → `1062`。DB **只证明唯一性** | "返回首次 `response_code`/`response_body`、业务零写入"**仅服务层** |
| **E-06** 同键不同体 | 同键**不同** `request_hash` 第二次 → **同样 `1062`**。DB **无法区分**两种情况 | `4202`「幂等键已用于不同请求」**仅服务层** |
| **E-07** 状态与报价同步 | 构造 `status=20 + quote_status=3 + qv.status=3`：**写入无任何报错**；巡检 SQL 能查出 1 行 | **DB 允许错配、只能事后巡检，不能阻止**。同事务同步**仅服务层**（`ADR-0039`） |

# §2 逐条结果

> 命令列给出**可复制的核心语句**（完整脚本见 `command` 历史）。`q` = `mysql -h127.0.0.1 -P3306 -uroot --default-character-set=utf8mb4 wxxm_test`。
> 期望报错的用例均标注"**预期**"。

### 2.A 结构与迁移（10/10 ✅）

| 用例ID | 命令（核心） | 结果 | 证据（关键输出 + 时间） |
|---|---|---|---|
| **A-01** | `COUNT(*) TABLES` 排除 history / 不排除 | ✅ | `business_tables=24, all_tables=25`（14:52:45） |
| **A-02** | `TABLE_NAME IN (24 名单)` + 反向差集 | ✅ | 命中 **24**；差集 **0 行** |
| **A-03** | `ENGINE<>'InnoDB'` | ✅ | **0 行** |
| **A-04** | 表级 `TABLE_COLLATION<>utf8mb4_0900_ai_ci` / 列级 | ✅ | 表级 **0 行**；列级**恰 4 行** `ascii_bin`：`attachment.sha256`、`idempotency_record.request_hash`、`quote_version.snapshot_hash`、`report_version.content_hash`（与规格预测完全一致） |
| **A-05** | 无 PK 的表 / PK 列≠`id` | ✅ | 无 PK **0 行**；PK 列≠`id` **仅** `flyway_schema_history.installed_rank`（排除项，预期） |
| **A-06** | `GENERATION_EXPRESSION<>''` | ✅ | **恰 6 行，全部 `STORED GENERATED`**：`after_sales_case.active_case=if((status in (1,2,3)),1,NULL)`、`customer/device/part/sys_user.active_flag=if((deleted_at is null),1,NULL)`、`quote_version.active_flag=if((status in (1,2)),1,NULL)` |
| **A-07** | `information_schema.TRIGGERS` | ✅ | **恰 7 个，全 BEFORE**：`trg_after_sales_case_bu`、`trg_qc_check_bu`、`trg_quote_item_bd`、`trg_quote_item_bu`、`trg_quote_version_bu`、`trg_report_version_bd`、`trg_report_version_bu` |
| **A-08** | `COUNT(*) CHECK_CONSTRAINTS` / `TABLE_CONSTRAINTS(CONSTRAINT_TYPE='CHECK')` / `COUNT(DISTINCT CONSTRAINT_NAME)` + 分表分布 | ✅ | **三种口径全部 65**：`checks_cc=65`、`checks_tc=65`、`checks_distinct=65`（原样输出见下）。分表分布与 test-plan §1.2.A1 **逐表一致**（`repair_order=8`、`quote_version=7`、`part_stock_txn=6`、`diagnosis_revision=5`、`quote_item=5`、`after_sales_case=5`、`report_version=3`、`qc_check=3` …，`sys_user_role`/`sys_role_menu`=0） |
| **A-09** | `STATISTICS NON_UNIQUE=0` | ✅ | **24 个**，列序全部符合：`uk_qv_active=(order_id,active_flag)`、`uk_asc_active=(order_id,type,active_case)`、`uk_customer_phone=(phone,active_flag)`、`uk_device_sn=(sn,active_flag)`、`uk_part_code=(code,active_flag)`、`uk_sys_user_username=(username,active_flag)` 等 |
| **A-10** | `flyway_schema_history` | ✅ | **9 行**，version `1..8` 连续 + `R`，**全部 `success=1`**，`success=0` 计数 **0** |

> **A-08 原始输出（2026-10-27 15:14，`wxxm_test` 处于工程师最后一轮迁移态）**：
> ```text
> all_tables biz_tables triggers checks_cc checks_tc checks_distinct
> 25         24         7        65        65        65
> ```
> 三种口径（`CHECK_CONSTRAINTS` 计数 / `TABLE_CONSTRAINTS` 过滤 `CONSTRAINT_TYPE='CHECK'` / `COUNT(DISTINCT CONSTRAINT_NAME)`）**互相印证 = 65**。
> **纪律（本轮新增）**：**多表 join 统计必须校验 `COUNT(*)` 与 `COUNT(DISTINCT 约束名)` 一致**。`CHECK_CONSTRAINTS × TABLE_CONSTRAINTS` 若 join 条件不完整，一条约束会按列/按表展开成多行，把 65 放大成 149 —— 这与主理人早前 `GROUP_CONCAT` 被 1024 字节截断（见 test-plan §1.2.F）是**同一类错误：聚合/连接环节的静默失真**，执行成功、数字看起来合理，只有换一种口径交叉验证才能发现。

### 2.B 唯一键与生成列（8/8 ✅，均"预期失败"）

| 用例ID | 命令（核心） | 结果 | 证据 |
|---|---|---|---|
| **B-01** | 重复 `order_no` | ✅ | `ERROR 1062 (23000) Duplicate entry 'WX20261027000001' for key 'repair_order.uk_ro_order_no'`，退出码 **1** |
| **B-02** | `device.sn` **四步** | ✅ | ① 3 轮 插入→软删 **全部成功**，终态 `total=3 deleted=3 active=0`；② 插活跃行 **成功**；③ 插第 2 条活跃 → **`ERROR 1062 Duplicate entry 'SN-QA-B02-1' for key 'device.uk_device_sn'`**（`-1` 即 `active_flag=1` 参与唯一键的直接证据）；④ 终态 `total=4 deleted=3 active=1` |
| **B-03** | 同单两个 `status=1` / `3`+`1` | ✅ | ① `ERROR 1062 Duplicate entry '1-1' for key 'quote_version.uk_qv_active'`；② 新单先 `status=3`（`active_flag=NULL`）**成功**、再 `status=1` **成功**；终态 `order_id=2` 下 `status=3(active=NULL)` 与 `status=1(active=1)` 并存 |
| **B-04** | 重复 `(part_id,branch_id)` | ✅ | `ERROR 1062 Duplicate entry '4-1' for key 'part_stock.uk_part_stock'` |
| **B-05** | 重复 `biz_key` | ✅ | 首次成功；第二次 `ERROR 1062 Duplicate entry 'K1' for key 'part_stock_txn.uk_pst_biz_key'` |
| **B-06** | **版本级**报告号唯一 | ✅ | 同单 `version_no=2` 复用 `report_no` → `ERROR 1062 Duplicate entry 'WG20261027000001' for key 'report_version.uk_rv_report_no'`（若写成 `UNIQUE(report_no,version_no)` 此条会**静默通过**） |
| **B-07** | 幂等键重复 | ✅ | `ERROR 1062 Duplicate entry 'order:action-k-1' for key 'idempotency_record.uk_idem_scope_key'` |
| **B-08** | 唯一键**不含** `deleted_at` | ✅ | A-09 的 24 个键中无任何 `deleted_at`；4 个软删表均为 `(业务键, active_flag)`，`uk_qv_active`/`uk_asc_active` 用各自生成列 |

### 2.C CHECK 与数值边界（10/10 ✅）

| 用例ID | 命令（核心） | 结果 | 证据 |
|---|---|---|---|
| **C-01** | `SET status=15` | ✅ | `ERROR 3819 Check constraint 'ck_ro_status' is violated` |
| **C-02** | ①只改 `status=70` ②一条 UPDATE 写全 ③只缺 `receiver_phone` | ✅ | ① **`ck_ro_delivered`**（两约束同时违反，实报此条，**如实记录**）；② `affected=1`（**证明"必须一条 UPDATE"**）；③ `ck_ro_delivered`（4 字段全受约束，`receiver_phone` 单独也能挡住） |
| **C-03** | 四交付字段齐、仅 `warranty_end_at` NULL → 置 70 | ✅ | `ERROR 3819 Check constraint 'ck_ro_warranty_end' is violated`（**单变量隔离成功**） |
| **C-04** | `gross=113.01`（net+tax=113.00）；正例真变更 `net=200,tax=26,gross=226` | ✅ | 违规 → `ck_qv_gross`；正例 `affected=1`，回读 `200.00/26.00/226.00` |
| **C-05** | `qty_reserved=11 > qty_on_hand=10` | ✅ | `ck_ps_balance` |
| **C-06** | `qty_on_hand=-1` | ✅ | 首测命中 `ck_ps_balance`（`on_hand=-1`+`reserved=0` 同时违反两条）；**改为 `on_hand=-1,reserved=-2` 隔离后**命中 `ck_ps_nonneg`（见 §7 我的用例修正 #3） |
| **C-07** | `txn_type=7` 且 `order_id=1` | ✅ | `ck_pst_order_required` |
| **C-08** | `qty=-1` | ✅ | `ck_pst_qty`（`ADR-0041`"禁用负 qty 表达方向"落地） |
| **C-09** | `conclusion=2, remark=NULL` | ✅ | `ck_qci_fail_remark` |
| **C-10** | ①`quote_item.amount=10000000000.00` ②`amount_net=1000000000000.00` ③`999999999999.99` | ✅ | ① **`ERROR 1264 (22003) Out of range value for column 'amount'`**；② **`ERROR 1264 ... 'amount_net'`**；③ 写入成功、回读 `999999999999.99`。**结论：`STRICT_TRANS_TABLES` 下溢出是报错，不是静默截断**（这是 `§1.5` 金额分级的前提） |

### 2.D 不可变与触发器（14/14 ✅，口径 `OLD.status <> 1`）

| 用例ID | 命令（核心） | 结果 | 证据 |
|---|---|---|---|
| **D-01** | `status=3` 改 `amount_gross` | ✅ | `ERROR 1644 (45000) IMMUTABLE: quote content is frozen once sent` |
| **D-02** | `status=5` 改 `snapshot_json` | ✅ | 同上 |
| **D-03** | `status=6` 改 `tax_rate` | ✅ | 同上 |
| **D-04** | **`status=2`(SENT) 原地改 `amount_gross`** | ✅ | **1644 同上** —— 旧枚举 `IN (3,5,6)` 下此条会静默成功，**说明"非草稿即冻结"已生效** |
| **D-05** | **`status=4`(REJECTED) 改内容** | ✅ | **1644 同上** —— `ADR-0039` 原枚举漏掉的第四态已被 `<> 1` 自动覆盖 |
| **D-06** | **正向对照：`DRAFT(1)` 改 `snapshot_json` + `amount_gross`** | ✅ | 两次**均无报错**；回读 `snapshot_json={"draft": 1}`、`amount_net=100.00`、`gross=113.00`。**与 D-01~D-05 成对**，排除"无条件 `SIGNAL`"假实现 |
| **D-07** | 合法转换 `3→5`（同语句带 `void_reason`）、`3→6` | ✅ | 两次均成功；回读 `qv#6 status=5 void_reason=3`、`qv#10 status=6`（触发器未误伤"只改 status"） |
| **D-08** | **`2/3/4/5/6 → 1` 五种回退** | ✅ | **5 次全部 `ERROR 1644 ILLEGAL: revert to draft is not allowed`**；回读五条 `status` 仍为 `2/3/4/5/6`（**`2→1` 已被堵**，即我 14:5x 上报的洞） |
| **D-09** | 报告 `status=2` 改 `snapshot_json` / `content_hash` | ✅ | 两次均 `ERROR 1644 IMMUTABLE: report content is frozen once issued` |
| **D-10** | **报告 `status=3`（作废后）改 `snapshot_json`** | ✅ | **1644 同上** —— **双状态覆盖的关键证据**：只判 `OLD.status=2` 时此条会静默成功 |
| **D-11** | `DELETE` 报告 2 / 3 / 1 | ✅ | `status=2` → 1644 `issued report cannot be deleted`；`status=3` → 同样 1644；`status=1`（草稿）→ **删除成功**（回读列表已无 `rv#1`） |
| **D-12** | `quote_item`：父草稿改 / 父 `status=2` 改 / 删 | ✅ | 父草稿 → 成功；父 `status=2` 改 → `1644 quote_item frozen: parent quote_version is not DRAFT`；删 → `1644 ... (delete rejected)`。**注**：首次测②③时该父版本下无明细行，0 行匹配不触发行级触发器，补 1 行后重测（见 §7 修正 #4） |
| **D-13** | `after_sales_case status=4` 改 `reason` | ✅ | `ERROR 1644 after_sales_case is CLOSED/REJECTED: content immutable, open a new case` |
| **D-14** | `qc_check result=1` 但存在 `conclusion=3` | ✅ | `ERROR 1644 qc_check.result cannot be PASS(1) while any qc_item.conclusion = 3 (pending)`；**正向对照**：把明细改 `conclusion=1` 后同一 UPDATE **成功**，回读 `result=1` |

### 2.E 事务、并发、幂等（6 ✅ + 3 ❌仅服务层）

| 用例ID | 命令（核心） | 结果 | 证据 |
|---|---|---|---|
| **E-01** | `BEGIN;` 插 `order_status_log` + `repair_order` + **重复 order_no** `; ROLLBACK;` | ✅ | 前 `ro=9 osl=0`；第 3 句 → `ERROR 1062 ... uk_ro_order_no`（**证明前两句真的执行了**）；`ROLLBACK` 后仍 `ro=9 osl=0`。另证事务内可见性：`BEGIN; INSERT...; SELECT COUNT(*)=1; ROLLBACK;` → 提交后 0 行 |
| **E-02** | 并发：A `BEGIN` + 条件 UPDATE + `SLEEP(6)`；B 同语句（阻塞） | ✅ | **`A_rows=1` / `B_rows=0`**（B 阻塞 ~3s，A 提交后返回）；终态 `qty_on_hand=1.00 qty_reserved=1.00 available=0.00 version=1` —— **恰好 1 个会话成功、可用量不为负、version 只 +1** |
| **E-03** | 同 `biz_key` 事务内插流水 + 扣库存，然后重放 | ✅ | 首次 `qty_on_hand 10.00→9.00`；重放 → `ERROR 1062 ... uk_pst_biz_key`，**库存仍 9.00**（未二次扣减） |
| **E-04** | `UPDATE ... WHERE id=3 AND version=0` 连做两次 | ✅ | `first_affected=1`、`second_affected=0`；终态 `status=20 version=1` |
| **E-05** | 同键**同** hash 两次 | **❌ 仅服务层** | 第二次 `ERROR 1062 ... uk_idem_scope_key`。DB 只证唯一性；**"回放首次响应 + 业务零写入"数据库无法证明** |
| **E-06** | 同键**不同** hash 两次 | **❌ 仅服务层** | 第二次**同样** `ERROR 1062 ... uk_idem_scope_key`。**DB 无法区分"重放"与"同键不同请求"** → `4202` 语义只能服务层 |
| **E-07** | 构造 `ro.status=20 + quote_status=3 + qv.status=3` | **❌ 仅服务层** | 两次写入**均无报错**（DB 不阻止错配）；巡检 SQL 返回 1 行 `order_id=3 status=20 quote_status=3 qv_status=3`。**能发现、不能阻止** |
| **E-08** | 同 `(order_id,request_id)` 插 3 行（模拟 PATCH 多字段 diff） | ✅ | **3 行全部成功**（`same_req_rows=3`）；`idx_osl_req` 的 `NON_UNIQUE=1`（两列均为 1）。**这是 `PATCH` 多字段 diff 的必要条件**；若建了唯一键第 2 行即 `1062` |
| **E-09** | 孤儿关联双证据 | ✅ | **(a)** `INSERT quote_version(order_id=999999)` **成功**（`id=12`）→ **数据库不拒绝非法关联**；**(b)** orphan 自检 `COUNT(*)=1`。另两条规格自检：`orphan_report_ref=0`、`orphan_pst_part=0` |

### 2.F 隔离性与"原库未被修改"（3 ✅ / 2 ❌）

| 用例ID | 命令（核心） | 结果 | 证据 |
|---|---|---|---|
| **F-01** | `COUNT(*) TABLES WHERE SCHEMA='wxxm'` | ✅ | `0`（迁移前 14:47 与复位后 15:09 两次均为 0） |
| **F-02** | `COUNT(*) TABLES WHERE SCHEMA='lims'` | ✅ | `28`（前后一致） |
| **F-03** | 28 表逐表 `COUNT(*)`，before vs after | ✅ | before 与 after **逐行 `diff` 完全一致**（`IDENTICAL ✔`），`TOTAL=319`；复位后第三次采集**仍 `IDENTICAL`**。明细：`dept=6 product_lib=1 product_lib_item=5 sample_info=5 sample_item=13 sample_result=6 supervise_task=3 sys_menu=89 sys_role=4 sys_role_menu=149 sys_user=6 sys_user_role=6 tester_method=26`，其余 0 |
| **F-04** | `MD5(GROUP_CONCAT(列指纹))` before vs after，再比 v3 | **❌** | **不变量通过**：before = after = `2374a404825d9843a29f0aa0f7f26c47`。**但 ≠ 主理人 v3 的 `b18677ad…`** —— 见 §5 口径说明 |
| **F-05** | 同上取 `CHAR_LENGTH` | **❌** | **不变量通过**：before = after = **23150**。**但 ≠ 主理人 v3 的 `20857`** —— 同上 |

### 2.G 迁移可重复性（4 ✅ / 1 ❌）

| 用例ID | 命令（核心） | 结果 | 证据 |
|---|---|---|---|
| **G-01** | `bash db/scripts/migrate.sh`（空库） | ✅ | `[1/3] Schema version: << Empty Schema >>` → `Migrating ... version "1..8"` + `repeatable migration "seed reference"` → **`Successfully applied 9 migrations to schema wxxm_test, now at version v8 (execution time 00:01.621s)`**，退出码 0（14:52:01）。**"真首次"判据（采纳工程师口径）**：`installed_on` 9 条落在 **14:52:24~25 同秒**、rank 连续、无补版本、单次执行 1.621s —— 与"他人迁移"的形态（跨秒、耗时长、只补缺失版本）明确可区分 |
| **G-02** | 同命令再跑一次 | ✅ | `Schema version: 8` → **`Schema `wxxm_test` is up to date. No migration necessary.`**，退出码 0；`flyway_schema_history` 行数与 `max(installed_rank)` **不变**（仍 9 行）（14:52:59） |
| **G-03** | FP1（首次后）vs FP2（二次后） | ✅ | `ddl_len=20746 ddl_md5=747a71ae33d006eae5f9ce219086c3c8`、`idx_md5=f5824ed931803e6f95c6605fab924e25`、`tables=24 triggers=7 checks=65 gencols=6 unique_keys=24 history=9` —— **`diff` 输出空，完全一致** |
| **G-04** | 追加注释扰动 `R__` checksum → `migrate` → 比对种子行数 | ✅ | `Migrating schema wxxm_test with repeatable migration "seed reference"` → `Successfully applied 1 migration`（**真重跑**）；8 张种子表行数 before/after **`IDENTICAL`**：`branch=1 sys_role=7 sys_user=5 sys_menu=13 sys_user_role=5 sys_role_menu=23 part=3 part_stock=3`。**前置条件：必须在纯净库上跑**（见 §7 发现 F2） |
| **G-05** | 追加注释扰动 `V1` checksum → `migrate` → 复原 → 再 `migrate` | **❌** | 篡改后：`FlywayValidateException: Validate failed: Migrations have failed validation`、**`Migration checksum mismatch for migration version 1`**（`Applied to database: 451518748` / `Resolved locally: 1690763752`）、**`Migrating` 行数 = 0（无任何 DDL 被执行）** ✔；但 **`migrate.sh` 退出码 = 0** ✘ —— 见 §7 发现 F1。复原后 `diff` 与备份 `IDENTICAL`、`grep -c "QA G-05"` = 0、再次 `migrate` 回到 `up to date` ✔ |

# §3 环境与基线（实测值）

| 项 | 实测命令 | 值 |
|---|---|---|
| MySQL 版本 | `SELECT @@version` | **8.0.44** |
| `sql_mode` | `SELECT @@sql_mode` | `ONLY_FULL_GROUP_BY,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION` |
| 目标库门禁 | `SELECT DATABASE()` | `wxxm_test`（`GATE_OK`） |
| 迁移前 `wxxm_test` | `TABLES` / `TRIGGERS` | **0 / 0**（14:47:08） |
| `lims` 基线 | 表数 / 行数 | **28 / 319**（逐表与主理人 v3 完全一致） |
| `wxxm` | 表数 | **0** |
| 复位移后 | `information_schema` | 见下方 §3.2（**带命令与原始输出**） |

## 3.1 补充证据清单（E0~E6）

| # | 项 | 落点 | 结果 |
|---:|---|---|---|
| **E0** | reset 前后 `wxxm_test` 对象数 | 本文 §3 | ✅ 迁移前 0/0、复位后 0/0 **均我自己查** |
| **E1** | 迁移日志全文 | `_logs/{migrate-1,migrate-first,migrate-second,migrate-g04b,g05-tampered,migrate-restored,migrate-final}.log` | 关键行已摘录进 §4 |
| **E2** | `information_schema` 快照 | 按需（本文件已直接给出查询结果） | — |
| **E3** | `lims` before/after | §5 | ✅ |
| **E4** | 测试数据残留 | §7 末尾 | **已全部随复位清除，残留 0** |
| **E5** | 与工程师产物交叉核对 | §6 | ✅（声明数 vs 实测数） |
| **E6** | 引用文档自述数字的复核 | 本文件 §1/A-08 | `09 §5` 的 `❌` 行数我**自己数过 = 11**（`awk 'NR>=1112&&NR<=1155' … \| grep -c "❌"` → **12**，其中 1 行是表头说明文字，实数 11）。**本文件未引用"15"** |

## 3.2 复位实测（**命令 + 原始输出**，不引用脚本自述）

```console
$ bash db/scripts/reset-test-db.sh
      - branch
[3/3] 复核：
      tables=0 triggers=0 views=0 routines=0
[DONE] wxxm_test 已恢复为 0 对象（tables=0 triggers=0）。
reset exit=0

$ mysql -h127.0.0.1 -P3306 -uroot wxxm_test -N -e "SELECT CONCAT('TABLES=',(SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='wxxm_test'),' TRIGGERS=',(SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA='wxxm_test'),' VIEWS=',(SELECT COUNT(*) FROM information_schema.VIEWS WHERE TABLE_SCHEMA='wxxm_test'),' ROUTINES=',(SELECT COUNT(*) FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA='wxxm_test'))"
TABLES=0 TRIGGERS=0 VIEWS=0 ROUTINES=0        ← 我自己查的，非脚本输出
```

**稳定性复核**（复位后连续 10 次采样，间隔 3s）：

```text
15:15:15 tables=0 history_max_installed_on=-
15:15:22 tables=0 history_max_installed_on=-
…（10 次全 0）
15:16:17 tables=0 history_max_installed_on=-
```
`history_max_installed_on=-` 表示 `flyway_schema_history` **不存在** —— 这是"真复位"的判据（若只删业务表而留下 history，`MAX(installed_on)` 仍有值）。**观测窗口 15:15:15–15:16:17 内无任何外部迁移发生。**

# §4 迁移执行记录

| # | 命令 | 退出码 | 关键输出 | 时间 |
|---|---|---|---|---|
| 首次 `migrate` | `bash db/scripts/migrate.sh` | 0 | `Schema version: << Empty Schema >>` → `Successfully applied 9 migrations … now at version v8 (execution time 00:01.621s)` | 14:52:01 |
| 第二次 `migrate` | 同上 | 0 | `Schema `wxxm_test` is up to date. No migration necessary.` | 14:52:59 |
| 篡改 `V1` 后 | 同上 | **0（应非 0）** | `Validate failed: Migrations have failed validation` + `Migration checksum mismatch for migration version 1`；`Migrating` 计数 **0** | 15:07 |
| 直接 `mvn flyway:migrate`（对照） | `mvn -B -f db/pom.xml … flyway:migrate` | **1** | 同上 `Validate failed` | 15:07 |
| 复原后 | `bash db/scripts/migrate.sh` | 0 | `Schema version: 8` → `up to date` | 15:08 |
| `R__` 重跑（纯净库） | 同上 | 0 | `Migrating … repeatable migration "seed reference"` → `Successfully applied 1 migration` | 15:05:12 |
| 最终复位 | `bash db/scripts/reset-test-db.sh` | 0 | `tables=0 triggers=0 views=0 routines=0` | 15:09:45 |

# §5 `lims` / `wxxm` 未被修改

**逐表行数**（28 表；`before` 我在迁移前自采，`after` 在全部用例后自采；`diff` 全 0）：

| 表 | before | after | diff | 与主理人基线 |
|---|---:|---:|---:|---|
| `ai_conversation` | 0 | 0 | 0 | 一致 |
| `ai_hint_log` | 0 | 0 | 0 | 一致 |
| `ai_message` | 0 | 0 | 0 | 一致 |
| `basis` | 0 | 0 | 0 | 一致 |
| `customer` | 0 | 0 | 0 | 一致 |
| `dept` | 6 | 6 | 0 | 一致 |
| `gb_clause` | 0 | 0 | 0 | 一致 |
| `gb_document` | 0 | 0 | 0 | 一致 |
| `gb_import_job` | 0 | 0 | 0 | 一致 |
| `product_lib` | 1 | 1 | 0 | 一致 |
| `product_lib_item` | 5 | 5 | 0 | 一致 |
| `report_void` | 0 | 0 | 0 | 一致 |
| `sample_audit_log` | 0 | 0 | 0 | 一致 |
| `sample_data_archive` | 0 | 0 | 0 | 一致 |
| `sample_import_batch` | 0 | 0 | 0 | 一致 |
| `sample_info` | 5 | 5 | 0 | 一致 |
| `sample_item` | 13 | 13 | 0 | 一致 |
| `sample_result` | 6 | 6 | 0 | 一致 |
| `sample_rollback` | 0 | 0 | 0 | 一致 |
| `sample_status_log` | 0 | 0 | 0 | 一致 |
| `supervise_task` | 3 | 3 | 0 | 一致 |
| `sys_menu` | 89 | 89 | 0 | 一致 |
| `sys_operation_log` | 0 | 0 | 0 | 一致 |
| `sys_role` | 4 | 4 | 0 | 一致 |
| `sys_role_menu` | 149 | 149 | 0 | 一致 |
| `sys_user` | 6 | 6 | 0 | 一致 |
| `sys_user_role` | 6 | 6 | 0 | 一致 |
| `tester_method` | 26 | 26 | 0 | 一致 |
| **total** | **319** | **319** | **0** | **一致** |

**结构指纹**（我采用固定口径：8 字段 `表名~列名~类型~可空~默认~排序~EXTRA~生成表达式`，`ORDER BY` 拼接串，分隔符 `|`，**先 `SET SESSION group_concat_max_len=100000000`**）：

| 项 | 我采（迁移前 14:47:49） | 我采（迁移后 15:01:40） | 主理人 v3 | 判定 |
|---|---|---|---|---|
| `ddl_md5` | `2374a404825d9843a29f0aa0f7f26c47` | `2374a404825d9843a29f0aa0f7f26c47` | `b18677ad26ee6d1aee6b0c2380c3beb0` | **❌ 口径不一致** |
| `idx_md5` | `bc468d06f621bc5ce7a11d61dba0a663` | `bc468d06f621bc5ce7a11d61dba0a663` | `d72c12b1fb66a8d38b9403b6f36f13ff` | **❌ 口径不一致** |
| `columns_concat_len` | **23150** | **23150** | `20857` | **❌ 口径不一致** |

> **判定（按 §0.4）**：`before ≡ after` **完全相等** → **"`lims` 未被修改"这一实质结论成立且可证**；但与主理人 v3 的三项数值**全部不等**，故 F-04/F-05 记 **❌**，不记"与基线一致"。
> **已排除的失败原因**：不是截断（我显式设了 `group_concat_max_len=100000000`，长度稳定在 23150）；不是数据变化（逐表行数全等）。**纯属指纹拼接口径不同**：我试了 **10 种**字段/分隔符组合，长度落在 15626~24818，**无一等于 20857**（详见 §7 发现 F3，附全部候选值与 SQL，请主理人回发当初的 SQL 即可对齐）。

# §6 与工程师产物的交叉核对

**方式**：我未读取 `db/verify/*` 的断言内容（保持同源偏差防线），改为比对**工程师申报的关键数字**与**我独立实测的数字**：

| 项 | 工程师申报 | 我实测 | 一致？ |
|---|---|---|---|
| 首次 migrate | `Successfully applied 9 migrations` ~3.7s | `Successfully applied 9 migrations … 00:01.621s` | ✅（耗时不同属正常波动） |
| 第二次 migrate | `is up to date. No migration necessary.` | 原文一致 | ✅ |
| 表数 | 24 | **24** | ✅ |
| 触发器 | 7 | **7** | ✅ |
| 生成列 | 6 | **6** | ✅ |
| CHECK | 65 | **65** | ✅ |
| 唯一键 | （未申报） | **24**（规格推导亦为 24） | ✅ |
| `reset` 后 | 0 表 0 触发器 | **0 / 0** | ✅ |

**结论**：申报数与实测数 **8/8 一致**，无夸大。`db/verify/*` 的断言文本本轮**未逐条比对**（理由：我的用例已独立覆盖同一批不变量，且此刻库已复位；若主理人要求，我可在下一轮专门做文本级交叉核对）。

# §7 发现与遗留

## 7.1 实现/脚本缺陷（**非数据模型缺陷**）

| # | 问题 | 等级 | 证据 | 建议 |
|---|---|---|---|---|
| **F1** | **`db/scripts/migrate.sh` 不传播失败退出码**。`migrate` 段写成 `mvn … \| tee … \| grep … \|\| true` 之后取 `MIGRATE_STATUS=${PIPESTATUS[0]}`，而 `\|\| true` 已把 `PIPESTATUS` 重置为 `true` 的 0，**恒为 0**，失败分支永不触发 | **高** | 同一篡改态下：`mvn flyway:migrate` → **exit 1**；`bash migrate.sh` → **exit 0**（两次复现）。且 `[FAIL] … runbook` 提示从未打印 | 取状态改为 `mvn … \| tee … ; st=${PIPESTATUS[0]}`（不经 `grep`），或 `set -o pipefail` + 不做 `\|\| true`；**CI 若依赖该脚本退出码，会把迁移失败当成功** |
| **F2** | **`R__seed_reference.sql` 的幂等性只在"纯净库"成立**：其自检断言 `ck_assert_r_seed_row_counts` 要求 `part=3 / customer=0 / repair_order=0 / part_stock_txn=0` 等**精确值**，一旦库里有业务数据，重跑会被断言 `ERROR 3819` 拦下 | 中（**守门而非静默，方向正确**） | 有 fixture 的库上重跑：`SQL State HY000 / Error Code 3819 / Message Check constraint 'ck_assert_r_seed_row_counts' is violated / Line 157`；纯净库上重跑：Success 且行数不变 | 建议在 `db/README.md` 写明"`R__` 只能在无业务数据的库上重跑"，或把断言改为"种子键存在且唯一"而非"总行数等于 N"。**不属缺陷，属适用边界未声明** |
| **F3** | **主理人 v3 基线指纹口径不可复现**（见 §5） | 中 | 10 种候选口径长度：23150 / 18353 / 15626 / 18573 / 24818 / 18573 / 16131 / 18252 / 22724 / 18778，**均 ≠ 20857** | 回发当初算 v3 的 SQL；否则"`lims` 未被修改"只能用**我自己的 before/after 同口径比对**来证（已证） |

## 7.2 流程问题（影响本轮证据有效性，已恢复）

| # | 事实 | 影响 | 处置 |
|---|---|---|---|
| **P1** | 主理人 14:4x 通知"现场干净、可开工"后，**工程师于 14:48:15–17 跑了 migrate、14:50:2x 跑了 reset**，压在我的执行窗口上 | 我第一次 `migrate.sh` 的输出是 `up to date`（`Schema version: 8`），**"首次迁移"证据作废**；若发生在矩阵中途会整体作废 | 已即时上报并在 14:51:58 重新用干净窗口做**真首次**（`<< Empty Schema >>`）；此后每次写操作前复核 history 行数 |

## 7.3 我自己的用例错误（**已修正后重测，不是产品缺陷**）

| # | 用例 | 错误 | 修正 |
|---|---|---|---|
| 1 | **B-03②** | 硬编码 `order_id=2`，而新单实际拿到 `id=3` → 产生 **2 条孤儿** `quote_version`，污染了 E-09(b)（首测返回 3 而非 1） | 清理后 E-09(b) = **1**；B-03 的断言结论不受影响（`uk_qv_active` 不要求父行存在），但**孤儿是我造的**，已如实登记 |
| 2 | **C-04** 正例 | 用"无变化"的值重设 → MySQL 只计**实际变更行**，`ROW_COUNT()=0`，误判为失败 | 改用真变更 `net=200/tax=26/gross=226` → `affected=1` |
| 3 | **C-06** | `on_hand=-1, reserved=0` **同时**违反 `ck_ps_nonneg` 与 `ck_ps_balance`，实报 `ck_ps_balance` | 改 `reserved=-2` 使 balance 成立 → 精确命中 `ck_ps_nonneg`（单变量隔离） |
| 4 | **D-12** ②③ | 目标父版本下**没有明细行**，0 行匹配 → 行级 `BEFORE UPDATE/DELETE` 触发器根本不触发，误得"无报错" | 先插 1 行明细再测 → 两次均 `1644` |
| 5 | **E-04** | 用了 `id=2`，该 id 因 E-01 回滚产生自增空洞而**不存在** → `0/0` 误判 | 改 `id=3` → `1/0` |
| 6 | **G-04** 首测 | 在**有 fixture 的库**上跑，种子自检断言失败 → 误判为"种子不幂等" | 复位后**纯净库**重测 → 真重跑且行数不变（并因此发现 F2 的适用边界） |

## 7.4 未决 / 遗留

| # | 事项 | 状态 |
|---|---|---|
| U1 | `migrate.sh` 退出码（F1）是否修 | **待主理人派单给工程师**；本轮未改 `db/` 任何文件 |
| U2 | `lims` 指纹口径（F3）对齐 | **待主理人回发 SQL**；不影响"未修改"结论 |
| U3 | `R__` 重跑适用边界（F2）写入 `db/README.md` | 待派单 |
| U4 | 与 `db/verify/*` 的文本级交叉核对 | 本轮未做（库已复位），可按需单开一轮 |
| U5 | 测试数据残留 | **0**（复位后 `wxxm_test` = 0 表 0 触发器；`lims`/`wxxm` 未被写） |

## 7.5 现场状态：完整时间线（**含两次被外部重建，最后一次复位已实测 0**）

`flyway_schema_history.installed_on` 是**唯一无法伪造的时间锚**：每次 `reset` 会把它整表删掉，每次 `migrate` 会重新写入。因此"谁在什么时候动过库"可以逐次还原：

| 时间 | 事件 | 判据 |
|---|---|---|
| 14:47:08 | 我 `E0`：`TABLES=0 / TRIGGERS=0` | 我自己的查询 |
| 14:48:15–17 | **工程师** migrate（非我） | `installed_on` 14:48:15~17，9 条跨 3 秒、耗时 752/245/211/280/127/223/162/90/37 ms |
| 14:50:2x | **工程师** reset | 我 14:50:26 查到 `TABLES=0` |
| **14:52:24–25** | **我的真首次迁移** | `Schema version: << Empty Schema >>` → 9 条 **同秒完成**（`installed_on` 14:52:24~25），`execution time 00:01.621s`；9 条 rank 连续、无补版本 |
| 15:09:45 | **我** reset → 0 | 脚本输出 + **我自己查询** `TABLES=0 TRIGGERS=0 VIEWS=0 ROUTINES=0` |
| 15:11:54–55 | **外部**再次 migrate | `installed_on` 15:11:54~55；`db/scripts/.last-run.log` 首行 `# migrate.sh run at 2026-10-27 15:11:57` |
| **15:14:08–09** | **外部**第三次 migrate（我在 15:14 又查到一次） | `installed_on` 15:14:08~09 |
| **15:15 起** | **我** reset → 0，并连续 10 次采样 60s 确认稳定 | §3.2 的原始输出；`history_max_installed_on=-`（即 history 表已不存在） |

**当前状态（本报告定稿时）**：`wxxm_test` = **0 表 / 0 触发器 / 0 视图 / 0 存储过程**，`flyway_schema_history` **不存在**；`lims` = 28 表 / 319 行（逐表与迁移前 `IDENTICAL`）；`wxxm` = 0 表。

> **为什么 15:09:45 那次复位是真实发生的**：若没有复位，`installed_on` 会**一直是 14:52:24**。而 15:11:54 与 15:14:08 出现**两批新时间戳**，只有"history 被删过、又被重新迁移"才可能产生 —— **这是复位确实执行过的反证**，同时也证明**15:09 之后有两次外部重建**。

## 7.6 复盘：为什么"已复位"会被报成一句结论

**事实链**：15:09:45 我 reset 后**确实查询过**（`TABLES=0`，不是只看"命令没报错"）；但报告定稿时我**直接把 15:09:45 的结果写成了"现场已复位"的现在时结论**，没有在交付前重采一次。而 15:11:54 与 15:14:08 库被外部重建了 —— 于是**结论式表述在写下时就已经过期**。

**一句话结论**：**"复位"是易失状态，不是可交付的结论**。任何"当前现场为 X"的断言必须①带采集时刻、②在交付/交接前**重新采一次**，否则等同于把历史事实当现状。

**同类风险清单（本轮已连续踩到四次）**：①`07` 自检表把计划写成已核实；②主理人 v1 基线在截断串上算 md5；③工程师 README 把我的误判写成结论；④我的"已复位"。**四次的共同结构都是"结论沿用了过去的观测，而不是当下的观测"** —— 所以纪律落成两条可执行动作：
1. **状态类断言一律写成 `时刻 + 命令 + 原始输出` 三元组**，禁止写成"已 X"。
2. **交付前重采**：凡报告里出现"当前/现已"，定稿前必须重跑一次采集并更新时间戳。

**顺带一条方法论收获（采纳工程师的判据）**：区分"他人的迁移"与"自己的首次迁移"，不要看"有没有 history 表"（任何迁移后都有），而看**时间形态**：
- **自己的首次**：`<< Empty Schema >>` → 9 条**同秒**完成、rank 连续、无补版本；
- **他人的迁移**：**跨秒**、耗时长、往往**只补缺失的版本**（因为库里已有部分对象）。

据此，我 14:52 那次**是真首次**（判据成立），本节与 G-01 均按此表述，**不因为有干扰就把有效证据判成无效**；同时**干扰事实照实记录**（14:48/14:50 两次压在我窗口上，导致我第一次 `migrate.sh` 输出 `up to date`）。
**执行协议已加一条**：真库验收开工前须向主理人**申请独占窗口**，并在拿到"独占确认"后才开始，结束后显式交还。
