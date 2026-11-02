# T-P314 只读安全审计：E2E 演示数据清理

> 日期：2026-11-02 · 分支 `feat/p3-frontend-experience` · 审计基线 commit `94b3819`
> **本轮未执行任何删除**。`--apply` 与 `WXXM_CONFIRM_CLEANUP=yes` 从未同时出现。
> 证据分级沿用 `AGENTS.md §3.2`。

---

## 0. 连接身份与只读声明

| 项 | 实测值 |
|---|---|
| 连接命令 | `mysql -u root -h 127.0.0.1 -P 3306 -D wxxm_test` |
| `DATABASE()` | `wxxm_test` |
| `CURRENT_USER()` | **`root@localhost`**（印证 `R16`：应用库账号仍为 root） |
| 服务器版本 | MySQL 8.0.44 |
| 库清单 | `lims` / `wxxm` / `wxxm_spike` / `wxxm_test` / `information_schema` / `mysql` / `performance_schema` / `sys` |
| 触碰范围 | **仅 `wxxm_test` 的 SELECT**。`lims`、`wxxm` 未连接写入、未执行 DDL/DML |
| `wxxm` 库状态 | **0 张业务表**（`repair_order` 不存在），说明历史 E2E 未污染应用库，污染只在 `wxxm_test` |

**本轮执行的动作**：`bash tools/cleanup-e2e-data.sh`（默认 dry-run，只跑 COUNT）+ 只读 SELECT + `find`。
**未执行**：`--apply`、`mysqldump`、任何 `DELETE`/`TRUNCATE`/`DROP`、任何磁盘删除。

---

## 1. dry-run 输出（原始，未编辑）

```
连接身份：wxxm_test	root@localhost（库名已核对为 wxxm_test）
== 只统计，不删除（加 --apply 且 WXXM_CONFIRM_CLEANUP=yes 才执行） ==
customer            581
device              581
repair_order        581
order_status_log    2698
diagnosis_revision  485
quote_version       303
qc_check            67
report_version      9
part_usage          93
part_stock_txn      124
after_sales_case    52
attachment          210
```

与 `docs/test/2026-11-02-p3-round2.md §11`、`STATUS.md:22` 记录的 **581 / 2698 / 210 完全一致**【已核实】。

库总量：`repair_order` **592**、`customer` **590**、`attachment` **219**。
→ 保留工单 = 592 − 581 = **11**；保留附件 = 219 − 210 = **9**。

---

## 2. 逐条清单（已落盘，可复算）

| 文件 | 行数 | SHA-256 |
|---|---|---|
| `t-p314-pending-orders.tsv` | 581 | `c53df7b9174adaa12c014b39b105e755336d68186eaf09ee09c407d3c6513a78` |
| `t-p314-pending-attachments.tsv` | 210 | `91de39c07c8d44681385609ed69605cd59bd46417bd1902d4ef59346ecbc6a67` |
| `t-p314-kept-attachments.tsv` | 9 | `103471631cdafeb309b07889832e923792c759796e75f82a94ba921214751757` |
| `t-p314-seed-orders.tsv` | 11 | `561a9ca1e9be63aa393c692a05167c6dea0d31bc8493249a60f322f2fe0dd4da` |

校验：`cd docs/test/cleanup && sha256sum -c SHA256SUMS.txt`。

> **哈希口径**：本机 `core.autocrlf=true`，清单以 **CRLF** 检出，哈希基于该状态计算（实测 4/4 OK）。
> 若在 LF 环境校验，不要直接比 `SHA256SUMS.txt`——用 `git show HEAD:docs/test/cleanup/<file> | sha256sum`
> 与仓库内 LF 版本比对，或在克隆时设 `core.autocrlf=true`。这一点已写进报告，避免"哈希对不上"被误判为数据不符。

**待删工单 ID 区间**：`9990062` – `9990775`（581 张，`order_no` 形如 `WX20261029000043`…`WX20261102000302`）。
客户名全部匹配 `E2E 客户 <10 位随机数>`。

> 注意：`9990049`（`WX20261029000035`，客户「P2 演示客户」）**在种子侧，不在待删清单**。它与 E2E 区间相邻但不重叠，是最容易被误删的一张单——本清单可证明它未被包含。

---

## 3. 种子工单保留证明

`t-p314-seed-orders.tsv` 共 11 行，全部满足 `customer.name NOT LIKE 'E2E 客户 %'`：

| 工单 ID | 单号 | 状态 |
|---|---|---|
| 8200001–8200010 | `DM20261020000001` … `DM20261023000010` | 10/20/30/40/50/60/70/80… |
| 9990049 | `WX20261029000035` | 70 |

**保留机制是「客户名前缀」而非「ID 区间」**：删除条件为 `customer.name LIKE 'E2E 客户 %'`，
种子客户名（张伟/李娜/王强/陈静/刘洋/赵敏/孙磊/周雨/`P2 演示客户`，共 9 个）无一命中该前缀。
→ **11 张种子单被保留是可证明的，不依赖 ID 顺序。**

（客户中文名以 UTF-8 落盘；终端直接打印会因 Windows 控制台代码页显示为乱码，`--default-character-set=utf8mb4` + 重定向到文件后正常。）

---

## 4. 关联关系核验：**数据库 0 个外键**

```
SELECT COUNT(*) FROM information_schema.referential_constraints
 WHERE constraint_schema='wxxm_test';   -- → 0
```

**这是本次审计最重要的结构性事实**：全部「外键」都是应用层维护的逻辑关联，**无 DB 级约束、无 ON DELETE CASCADE**。

推论：
1. 删除顺序错误**不会报错**，只会静默产生孤儿行；
2. 脚本必须自己枚举并手工排序所有子表——一旦漏表，数据库不会兜底；
3. 任何"删除成功"的绿灯都**不能**用"没报错"来证明，必须靠删除前后的行数对账。

25 张表中含关联列的有 14 张：`after_sales_case`、`approval_record`、`attachment`、`device`、`diagnosis_revision`、`order_status_log`、`part_stock_txn`、`part_usage`、`qc_check`、`qc_item`、`quote_version`、`repair_order`、`report_version`、`quote_item`(间接)。

脚本覆盖了 13 张，**遗漏 `quote_item`**（见 §6 P1-1）。

---

## 5. 附件：四分支覆盖是**正确**的（原疑点已排除）

### 5.1 疑点与排除过程

初看脚本，第 74–82 行与第 98–101 行把 `biz_type IN (1,3)` 当作工单附件，而 `V7__after_sales.sql:27`
定义 `biz_type` 为 `1 诊断证据/2 质检/3 交付签名/4 售后/5 客户证件`——**`1` 同时出现在两处**，疑似误删诊断证据。

查 `AttachmentService.resolveOrderOf()`（`:235-263`）后确认：

```java
case TYPE_DIAGNOSIS -> {
    RepairOrder byOrder = repairOrderMapper.findById(bizId);   // 先按工单解析
    if (byOrder != null) return byOrder;
    DiagnosisRevision revision = diagnosisRevisionMapper.findById(bizId); // 再按诊断版本解析
    return revision == null ? null : repairOrderMapper.findById(revision.orderId);
}
```

`biz_type=1` 的 `biz_id` **本来就是双语义**：上传时是 `order.id`，`POST /diagnoses` 提交诊断时**同事务改绑到 `revision.id`**
（`docs/test/2026-11-02-p3-round2.md §2.2` 第 3 步）。所以脚本的 order 分支 + revision 分支**都必须存在**，
不是冗余，更不是误删。**原疑点不成立。**

### 5.2 真实归属分布（实测）

| `biz_type` | 挂 `order.id` | 挂 `revision.id` | 暂存(`biz_id=0`) | 孤儿 |
|---|---|---|---|---|
| 1 | 27 | 144 | 6 | **0** |
| 3 | 42 | — | 0 | **0** |
| 2 / 4 / 5 | 0 | — | — | — |

`biz_type` 全库只有 1 与 3 两种（合计 219 = 177 + 42）。

### 5.3 无重复计数

脚本四分支并集的 `COUNT(DISTINCT a.id)` = **210**，与 dry-run 的 `attachment 210` 一致。
→ 各分支无交集，**不存在"多算"导致少删**的情况。

### 5.4 删除后 `storage_key` 生命周期（`t-p314-key-lifecycle.tsv`）

| `storage_key` | 总引用 | 待删 | 删后剩余 | 文件在磁盘 | 结论 |
|---|---|---|---|---|---|
| `att/20261102/c414…png` | 174 | 174 | 0 | 是 | **变孤儿**（70 B） |
| `att/20261030/c414…png` | 16 | 16 | 0 | 是 | **变孤儿**（70 B） |
| `att/20261102/49c2…pdf` | 11 | 10 | **1**（暂存） | 是 | 保留 |
| `att/20261102/936e…jpg` | 10 | 10 | 0 | 是 | **变孤儿**（70 B） |
| `att/20261102/80db…webp` | 1 | 0 | 1（暂存） | 是 | 保留 |
| `att/20261102/4e0a…png` | 1 | 0 | 1（暂存） | 是 | 保留（**10 MB**） |
| `…22505 / 3bac / f2fe` | 各 1 | 0 | 各 1 | 是 | 保留 |
| `demo/2026/10/8800007.png` | 1 | 0 | 1 | **否** | **文件缺失（既存）** |
| `demo/2026/10/8800010.jpg` | 1 | 0 | 1 | **否** | **文件缺失（既存）** |
| `p2demo/sign/143215` | 1 | 0 | 1 | **否** | **文件缺失（既存）** |

- **磁盘 → 库**：9 个文件全部能在库中找到引用，**零磁盘孤儿**。
- **库 → 磁盘**：12 个 key 中 **3 个没有对应文件**（均为种子演示附件）→ 演示时点击下载会 404。**既存缺陷，非清理引入。**
- 删除 210 行后 **3 个文件失去全部引用**，共 210 字节；脚本明确不删磁盘文件，故清理后需人工回收（收益极小，可忽略）。

---

## 6. 缺陷清单

### P1-1 · `quote_item` 未被删除 → 303 条孤儿

- **证据**：`quote_item` 全量 **318** 行；`JOIN quote_version → repair_order → customer(E2E)` = **303** 行。
- **脚本行为**：第 90 行删 `quote_version`，但全文无 `quote_item`。
- **后果**：303 条 `quote_item` 保留，其 `quote_version_id` 指向已删除的版本行。因库无外键，不会报错。
- **影响面**：报价明细在正常读路径下随 `quote_version` 一起被过滤，用户看不到；属**垃圾数据残留**，不影响业务正确性，但会让"清理后库是否干净"这一验收无法成立，且后续若加外键/做统计会踩坑。
- **建议修复**（下一轮，需授权）：
  ```sql
  DELETE qi FROM quote_item qi
    JOIN quote_version qv ON qv.id = qi.quote_version_id
    JOIN repair_order o ON o.id = qv.order_id
    JOIN customer c ON c.id = o.customer_id
   WHERE c.name LIKE 'E2E 客户 %';
  ```
  必须插在 `DELETE qv` **之前**。

### P2-1 · 6 条暂存附件不会清理（含 1 个 10 MB 文件）

- **证据**：`attachment` 中 `biz_type=1 AND biz_id=0` 共 **6 行**，`uploaded_by` 全为 `STAFF:4`；
  其 `storage_key` 即磁盘上 6 个文件，其中一个 `4e0a…png` 恰为 **10 485 760 字节（10 MB，上传上限测试件）**。
- **脚本行为**：所有 DELETE 分支都要求 `biz_id` 能解析到工单/版本，暂存件（`biz_id=0`）**不在任何分支**。
- **后果**：按设计暂存件只对上传人本人可见，因此**不会出现在演示界面**；但会永久占用磁盘（10 MB）与 6 行元数据。
- **判定**：**不是误删，是漏删**。属"清理后残留"，可接受但必须写明，否则会被误认为"库已干净"。
- **建议**：清理时附带 `AND uploaded_by='STAFF:4' AND created_at < NOW() - INTERVAL 1 DAY` 的暂存件清理，或明确列入"保留项"。

### P2-2 · 库存流水删除后结存失去依据

- **证据**：`part_stock` 3 行（`part_id` 1/2/3，`branch_id=1`），`qty_on_hand` 均为 **10.00**。
  `part_stock_txn` 共 **131** 行，其中 **124 行属于 E2E**，且**全部集中在 `part_id=2`**。
- **后果**：删除后 `part_id=2` 的流水由 124 → **0**，但 `qty_on_hand` 仍为 10.00。
  → 该配件结存**没有任何流水支撑**；`part_id=1/3` 也只剩 7 条历史流水。
- **既存不一致（非清理引入）**：`part_id=3` 当前 `qty_on_hand=10`，而最后一条流水 `after_on_hand=9`，本就不连续。
- **判定**：脚本"只删流水、不回滚结存"在方向上是**安全**的（不会凭空增减库存），但会让"库存台账"在演示时显得不完整。
- **建议**：清理后同步把 `part_stock.qty_on_hand` 重置为种子基线，或保留流水并在演示文案中说明。**需用户决策，本轮不动。**

### P2-3 · 脚本提示路径错误（3 处）

- 第 9、10、114 行均写 `bash scripts/cleanup-e2e-data.sh`，但脚本实际在 **`tools/`**（`scripts/` 属 P2 冻结面，已确认零变更）。
- 用户照抄提示会得到 `No such file or directory`。
- **建议**：改为 `bash tools/cleanup-e2e-data.sh`（仅字符串，不影响逻辑）。

### P3-1 · 无显式 `ROLLBACK`，依赖客户端断连

- 脚本为 `START TRANSACTION; … COMMIT;`，无 `ROLLBACK` 语句。
- **实际安全性**：`mysql` 客户端在批处理模式下遇错即中止并退出（未加 `--force`），
  配合 `set -eo pipefail`，进程退出时连接关闭，InnoDB 对未提交事务**自动回滚**。→ **行为正确，但是隐式的**。
- **风险**：若将来有人加 `--force` 或改成 `source` 单条执行，将失去该保护；且无 `ROLLBACK` 使"失败即回滚"不可从代码直接读出。
- **建议**：显式加 `ROLLBACK;` 并配 `--force` 禁用说明，或改用 `START TRANSACTION; … COMMIT;` + 前置 `SET autocommit=0` 的显式包裹。

### P3-2 · 无备份步骤

脚本内 `grep -i backup|mysqldump` **零命中**。删除前不落任何快照。
- 用户已明确要求"提供删除前备份和恢复方案"（见 §7）。

---

## 7. 备份与恢复方案（本轮只设计，不执行）

### 7.1 删除前备份（必须人工执行）

```bash
cd /d/wxxm
set -a; . _logs/env-local.sh; set +a
TS=$(date +%Y%m%d-%H%M%S)
mkdir -p _backup
# 1) 逻辑全量备份（含建表语句，便于整库恢复）
MYSQL_PWD="$DB_PASSWORD" /d/lims-tools/mysql-8.0.44-winx64/bin/mysqldump \
  -u root -h 127.0.0.1 -P 3306 --single-transaction --routines --triggers \
  --default-character-set=utf8mb4 wxxm_test > "_backup/wxxm_test-$TS.sql"
# 2) 仅备份将被删除的行（581 单及其级联），用于"精准回插"
#    以 t-p314-pending-orders.tsv 的 id 列表为准，逐表 --where 导出
sha256sum "_backup/wxxm_test-$TS.sql" | tee -a _backup/SHA256SUMS.txt
```

**验收标准**：备份文件非空、`grep -c "CREATE TABLE" ` ≥ 25、`sha256sum -c` 通过。

### 7.2 附件文件备份

```bash
tar -czf "_backup/attachments-$TS.tar.gz" -C backend/_data/attachments .
```

### 7.3 恢复路径

| 场景 | 操作 |
|---|---|
| 清理后发现问题、需整体回退 | `mysql … wxxm_test < _backup/wxxm_test-$TS.sql`（**先确认库名**） |
| 只回退被删业务数据 | 从全量备份中按 `t-p314-pending-orders.tsv` 的 id 列表导出后回插 |
| 附件文件 | `tar -xzf _backup/attachments-$TS.tar.gz -C backend/_data/attachments` |

**恢复前必须再次核实 `SELECT DATABASE(), CURRENT_USER();`**，避免把备份灌进 `wxxm` 或 `lims`。

### 7.4 一致性保障（脚本层面建议）

1. 备份 → dry-run 存证 → `--apply` 三步**串行**，任一步失败即停；
2. `--apply` 末尾增加**断言**：清理后 `repair_order` 应恰为 11、`attachment` 应为 9、`quote_item` 应为 15（318−303）；
   任一不符即非零退出（当前脚本只打印 COUNT，不判定）；
3. 磁盘文件回收**延后 24 小时**执行，避免与正在写入的上传冲突。

---

## 8. 结论与授权请求

| 项 | 结论 |
|---|---|
| 默认 dry-run | ✅ 是（无参数只统计） |
| 双闸门 | ✅ `--apply` + `WXXM_CONFIRM_CLEANUP=yes` |
| 库名硬编码 | ✅ `wxxm_test`，执行前打印 `DATABASE()/CURRENT_USER()` |
| 范围受限 | ✅ 仅 `E2E 客户 %` 前缀及其级联 |
| 单事务 | ✅ `START TRANSACTION … COMMIT`（回滚为隐式，见 P3-1） |
| 附件覆盖 | ✅ 四分支完整、无重复计数、无越界误删 |
| 种子保留 | ✅ 11 张可证明保留 |
| 泄露敏感信息 | ✅ 脚本只打印库名与用户名，不含口令；`storage_key` 不出现在脚本输出 |
| **残留** | ⚠️ `quote_item` 303 / 暂存附件 6 / 库存流水归零 / 孤儿文件 3 |
| **可执行性** | ⚠️ 提示路径错误（P2-3）；无备份步骤（P3-2） |

**审计判定：脚本可以安全地"不误删"，但不能"删干净"。**

建议在获得授权后：
1. 先修 P1-1（补 `quote_item`）、P2-3（路径）、P3-1（显式 ROLLBACK）、P3-2（备份步骤）；
2. 再按 §7 备份 → dry-run 存证 → `--apply`；
3. `--apply` 后用 §7.4 的断言复核。

**本轮不执行删除。等待用户明确授权。**
