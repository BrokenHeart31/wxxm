# 演示数据专用账号与安全边界（T-P207）

> 决策：`ADR-0054`（演示数据不进 Flyway 链）+ `ADR-0058`（独立受限账号、逐表授权）。
> 入口：`scripts/reset-demo.sh`；账号置备：`db/scripts/provision-demo.sh`。
> 证据：`docs/test/2026-10-29-t-p207-demo-data.md`。

---

## 1. 身份

| 项 | 值 |
|---|---|
| 账号 | `wxxm_demo@localhost` |
| 目标库 | `wxxm_test`（脚本硬编码 allowlist，不接受覆盖） |
| 口令 | 只从 `WXXM_DEMO_PASSWORD`（≥16 位，`[A-Za-z0-9_-]`）读取；不入库、不入日志、不进命令行参数 |
| 与 root / `wxxm_migrator` | **不同账号、不同口令**；脚本硬拒绝复用 |

设计理由：演示数据是**业务数据写入**，不是结构迁移。复用迁移账号会把"能建表/建触发器"的能力带到日常数据灌入；复用 root 则等于没有边界。演示账号只应能对**明确列出的表**做 SELECT/INSERT/DELETE（`part_stock` 另需 UPDATE），不能 DDL、不能跨库、不能建号。

---

## 2. 逐表权限（18 条 GRANT，零全局授权）

| 表 | 权限 | 用途 |
|---|---|---|
| `customer` | SELECT, INSERT, DELETE | 8 位演示客户 |
| `device` | SELECT, INSERT, DELETE | 8 台演示设备 |
| `repair_order` | SELECT, INSERT, DELETE | 10 张演示工单 |
| `order_status_log` | SELECT, INSERT, DELETE | 状态/字段流水 |
| `diagnosis_revision` | SELECT, INSERT, DELETE | 诊断版本 |
| `quote_version` | SELECT, INSERT, DELETE | 报价版本 |
| `quote_item` | SELECT, INSERT, DELETE | 报价明细 |
| `qc_check` | SELECT, INSERT, DELETE | 质检轮次 |
| `qc_item` | SELECT, INSERT, DELETE | 质检明细 |
| `report_version` | SELECT, INSERT, DELETE | 报告草稿（签发受触发器约束） |
| `part_stock_txn` | SELECT, INSERT, DELETE | 库存流水 |
| `part_usage` | SELECT, INSERT, DELETE | 工单配件累计 |
| `approval_record` | SELECT, INSERT, DELETE | NFF 审批夹具 |
| `attachment` | SELECT, INSERT, DELETE | 签名/NFF 证据元数据 |
| `part` | SELECT | 读取种子件 1–3 |
| `branch` | SELECT | 网点断言 |
| `sys_user` | SELECT | 操作人姓名/角色（只读） |
| `part_stock` | SELECT, **UPDATE** | 从种子基线推进到演示终态 / 清理时回基线 |

**显式不授**：`ON *.*`、`GRANT OPTION`、`SUPER`、`CREATE USER`、`CREATE`/`DROP`/`ALTER`、`CREATE TEMPORARY TABLES`、`FILE`、`PROCESS`。

> 为什么需要 DELETE：演示数据必须可被明确范围清理，且 `report_version` 草稿删除受触发器允许；清理不靠 `TRUNCATE`，不靠重建库。

---

## 3. 置备与反向断言

`db/scripts/provision-demo.sh`（管理员执行）：

1. 校验 `DB_PASSWORD` 存在、`WXXM_DEMO_PASSWORD` 长度/字符集/与 root、migrator 不同；
2. 在**内存临时 SQL 文件**（umask 077、结束后删除）里生成 CREATE/ALTER USER 与 GRANT；口令不出现于 argv/日志；
3. `REVOKE ALL PRIVILEGES, GRANT OPTION` 后逐表重授（可重复执行）；
4. 反向断言：
   - `SHOW GRANTS` 中除 `USAGE ON *.*` 外无全局授权；
   - 无 `WITH GRANT OPTION`；
   - 表级授权行数 ≥ 18；
   - 六类越权必须失败：建库、读 `lims`、UPDATE `repair_order`、DROP `part`、CREATE TABLE、DELETE `part`。

2026-10-29 实测：`table-scoped=18, global=USAGE only, grant-option=none`；6 类越权全部被 MySQL 拒绝（脚本 `denied as expected`）。

---

## 4. 演示数据范围

| 实体 | 数量 | 业务键/标识 |
|---|---:|---|
| 客户 `customer` | 8 | `remark LIKE 'DEMO:DM-SEED%'`，手机号 `1550000000x` |
| 设备 `device` | 8 | `sn LIKE 'DM-SN-%'` |
| 工单 `repair_order` | 10 | `order_no LIKE 'DM2026%'` |
| 诊断 `diagnosis_revision` | 9 | 每单 1 版（S10 无诊断） |
| 报价 `quote_version` / `quote_item` | 7 / 14 | 覆盖 SENT / CONFIRMED / REJECTED / VOID |
| 质检 `qc_check` / `qc_item` | 2 / 8 | 四类必检项全 PASS |
| 报告 `report_version` | 1 | 草稿（status=1），交付单 `DM20261018000007` |
| 库存流水 `part_stock_txn` | 7 | `biz_key LIKE '%:DMSEED%'`，覆盖 2/3/4 |
| `part_usage` | 4 | 工单×配件累计 |
| 审批/附件 | 1 / 2 | NFF 审批与签名/证据 |

**八态覆盖**：

| 状态 | 工单号 | 场景 |
|---|---|---|
| 10 已受理 | `DM20261020000001` | 屏幕碎裂，待接单 |
| 20 诊断中 | `DM20261020000002` | 电池鼓包，已接单 |
| 30 待客户确认 | `DM20261021000003` | 进水检修，报价已发送 |
| 30 待客户确认 | `DM20261021000009` | 摄像头异响，客户已拒绝报价（异常分支） |
| 40 维修中 | `DM20261021000004` | 屏幕总成更换，已预留 1 件 |
| 50 待质检 | `DM20261022000005` | 键盘排线更换，已消耗 1 件 |
| 60 待交付 | `DM20261022000006` | 电池更换，质检 PASS |
| 60 待交付 | `DM20261023000010` | NFF 结案（异常分支，审批+证据） |
| 70 已交付 | `DM20261018000007` | 尾插更换，质保至 2027-01-20，报告草稿 |
| 80 已取消 | `DM20261019000008` | 主板进液，客户拒修，检测费 50 |

**库存终态**（种子基线 10/0 → 演示）：

| 配件 | 在手 | 预留 | 来源 |
|---|---:|---:|---|
| 1 SCREEN-001 | 10.00 | 1.00 | 工单 8200004 预留 1 |
| 2 BATTERY-001 | 9.00 | 0.00 | 工单 8200005 预留+消耗 1 |
| 3 PORT-001 | 9.00 | 0.00 | 工单 8200007 预留+消耗 1 |

---

## 5. 幂等与清理

### 5.1 幂等策略

- 业务行全部使用 `INSERT ... SELECT ... WHERE NOT EXISTS (<业务键>)`；**不用** `INSERT IGNORE`（会吞 CHECK 错误），**不用** `ON DUPLICATE KEY UPDATE`（会触碰报价/报告不可变触发器）。
- 只有 `part_stock` 的 3 条**余额推进 UPDATE** 是例外（守卫"当前仍是种子基线"），不是业务行 upsert。
- 业务键：`customer.phone`、`device.sn`、`repair_order.order_no`、`(order_id, revision_no)`、`(order_id, version_no)`、`(order_id, round_no)`、`report_no`、`biz_key`、`(order_id, part_id)`。
- 余额推进只在"当前仍是种子基线 10/0"时执行；二跑时已是终态 → 0 行更新。**不覆盖他人的库存写入**：若既非基线也非终态，脚本 fail-loud。
- 不修改任何非 `DM2026*` 范围的业务行。

### 5.2 清理

`clean-demo.sql` 按业务键删除：报告草稿 → **记录报价版本 id** → 删父行 → 按 id 删子行 → 质检 → 诊断 → 流水/累计 → 附件/审批 → 工单 → 设备 → 客户（`remark LIKE 'DEMO:DM-SEED%'`）；最后把 `part_stock` 从演示终态恢复到 10/0。

**为什么"先记 id、删父、再按 id 删子"**：`trg_quote_item_bd` 在父版本非 DRAFT 时拒绝删除。先删父行后，触发器内 `SELECT status INTO v_st` 得到 `NULL`，`NULL <> 1` 为 `NULL`，不触发 SIGNAL——这是 `V4` 注释已如实记录的"孤儿行不可变拦不住"边界，仅在受控清理中复用，**不得**用于业务删除。

**不能删完父行再用子查询找子行**：父行已删，子查询必为空（独立 QA `P1-1` 实测遗留 14 行孤儿）。因此用同一 mysql 会话的 `@demo_qv_ids` 先保存父 id，再 `FIND_IN_SET` 删除。`verify-clean.sql` 同时断言 `quote_items=0`、`quote_item_orphans=0`。

**已签发报告不可清理**：`trg_report_version_bd` 对 `status <> 1` 一律拒绝。`reset-demo.sh --clean` 会先检测；若存在已签发/已作废的演示报告，给出非零退出与 DBA 处理建议，绝不静默留下孤儿。

---

## 6. 验收证据（2026-10-29）

| 项 | 结果 |
|---|---|
| 首次灌入 | `seed done` + `verify OK: 29 checks`，exit 0 |
| 二跑（幂等） | 前后 `orders=10 / customers=8 / stock_txns=7` 不变，`verify OK`，exit 0 |
| 清理 | 回到基线 `stock 10/0`；`quote_version=0 / quote_item=0 / orphan=0`；`verify-clean` 全等，exit 0 |
| 清理后重灌 | `--reset`：clean + seed + verify，exit 0 |
| 快照哈希 | 3 个报价 + 1 个报告，Python 复刻规范化后 `hash_match=True` |
| 真实 API 读取 | `admin` 登录 200；`GET /orders`、`/orders/8200004`、时间线、报价、`/parts`、库存、报告正文均 200 |
| 隔离 | 6 类越权全部拒绝；无全局授权、无 GRANT OPTION |
| 口令 | 仓库 grep 无明文；只存在 gitignored `_logs/demo.env` |

---

## 7. 已知限制与风险

| # | 限制 | 影响 | 处理 |
|---|---|---|---|
| 1 | 演示数据在 `wxxm_test` 与 `-Pit` 集成测试共享 | 同时跑会互相污染 | 固定顺序：`--clean` → `-Pit` → `--reset`；已写入运行手册 |
| 2 | 修改 `part_stock` 种子值 | 与"种子行 10/0"基线不同 | 清理恢复；脚本只接受基线/终态两种前置 |
| 3 | `R__seed_reference.sql` 断言 `customer=0/order=0/txn=0` | 若该可重复迁移因 checksum 变化重跑，会被演示数据打死 | ADR-0054 已知；改 `R__` 前必须先清演示数据 |
| 4 | 已签发报告不可删 | 清理不完整 | 脚本前置检测并失败；DBA 处理 |
| 5 | 报价明细删除依赖 `V4` 的 NULL 边界 | 清理顺序不可交换 | 已在 SQL 注释与本文说明；业务删除仍走状态机 |
| 6 | 演示账号 `DELETE` 范围包含业务表 | 误删风险 | 所有 DELETE 以 `DM2026*/DM-SN-/DEMO:DM-SEED` 或固定业务键限定；无 `TRUNCATE` |

---

## 8. 复现命令

```bash
# 置备（管理员；口令只走环境变量）
DB_PASSWORD=*** WXXM_DEMO_PASSWORD=*** bash db/scripts/provision-demo.sh

# 灌入 + 验收
WXXM_DEMO_PASSWORD=*** bash scripts/reset-demo.sh

# 二跑验证幂等
WXXM_DEMO_PASSWORD=*** bash scripts/reset-demo.sh

# 清理 / 重灌
WXXM_DEMO_PASSWORD=*** bash scripts/reset-demo.sh --clean
WXXM_DEMO_PASSWORD=*** bash scripts/reset-demo.sh --reset
```
