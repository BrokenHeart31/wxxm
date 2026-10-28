# 10 · V9 设计与裁决（`T-P111`：RBAC 权限点补齐）

> **状态：设计（未执行）**。本文只做设计与裁决：不写迁移实现，不改 `db/**`、`docs/api/**`、`DECISIONS.md`、`STATUS.md`、`TODO.md`、`HANDOFF.md`。
> 文中所有"保证"均为**静态推理**（从 DDL/契约推出），动态验证方案见 §6.3，由工程师在 `wxxm_test` 执行。**不要**把本文当"已验证"。

**口径基线（权威：契约 §4.1/§4.2）**：注册表 35 个权限码，其中 3 个 `*:self`（`order:read:self`/`order:create:self`/`quote:reject:self`）是客户令牌 scope、**不进 `sys_menu`** → **`sys_menu` 权限行 = 32**；角色矩阵 **111 个授权对**（`_logs/t-p111/expected_grants.txt`：ADMIN 32 / MGR 31 / CS 18 / TECH 11 / QC 8 / WH 5 / FIN 6）。
**登记契约矛盾**：`api-spec §11.3 N-2` 曾按"35 − 1"写成"34 个 RBAC 码"，与 §4.1 注 / §4.2 注的"32 = 35 − 3"冲突 → **以 32 为准**；该处已由主理人订正为契约 `v2.1`。其余同源错误见 §8。

---

## 1. 决策 1：V9 与 `R__seed_reference.sql` 的数据所有权

**结论**：`sys_role` + `sys_menu` + `sys_role_menu` **三者全部归 `V9`**。决定性理由两条：① 全新库上 `R__` 在 `V9` **之后**运行，`V9` 执行时 `sys_role` 是空表 —— 若 `sys_role` 留在 `R__`，`V9` 无 role_id 可引用；② **生产环境 `locations` 不含 `db/seed`**（`db/README §4`）→ 若权限矩阵留在 `R__`，**生产永远没有角色与权限点**。RBAC 基础数据是"结构等价物"而非演示数据，必须走版本化迁移。

| 数据 | Owner | 另一脚本允许的动作 |
|---|---|---|
| `branch`（id=1）/ `sys_user`（5）/ `sys_user_role`（5）/ `part`（3）/ `part_stock`（3） | `R__` | `V9` **不得**读写 |
| `sys_role`（7）/ `sys_menu`（37 = 5 目录 + 32 权限）/ `sys_role_menu`（111） | **`V9`** | `R__` **只读断言**（`SELECT COUNT`），禁止任何 INSERT/UPDATE/DELETE |
| 迁移实现 | `V9__rbac_reconcile.sql` | 文件名**不再**叫 `rbac_and_attachment`：本轮**不动** `attachment` DDL（见 §5），TODO 标题随之改 |

**两种库如何逐码一致**：`V9` 用**显式 id**（§2.1 的 canonical 表）做主键 upsert，因此全新库（空表 `INSERT`）与存量库（先纠错、再按 id 覆盖）落地的 `sys_menu` 行**逐字节相同（含 id）**；验收口径仍是**集合**（32 码 / 111 对，§4 的 A1/A4/A7）。`R__` 改动：删 3 段 INSERT（`sys_role`/`sys_menu`/`sys_role_menu`），保留其余 5 张并按只读口径把断言改为 `7 角色 / 37 菜单 / 111 授权`。

---

## 2. 决策 2：菜单树与 canonical id 表

### 2.1 canonical 表（37 行，按 id 升序；`menu_type` 1 目录 / 2 菜单 / 3 按钮）

| id | parent_id | perm_code | type | sort_no | path | name |
|---:|---:|---|:--:|---:|---|---|
| 1 | 100 | `order:read` | 2 | 1 | `/orders` | 工单列表 |
| 2 | 100 | `order:create` | 3 | 10 | NULL | 建单 |
| 3 | 100 | `order:deliver` | 3 | 12 | NULL | 交付 |
| 4 | 100 | `order:rollback` | 3 | 13 | NULL | 回退 |
| 5 | 100 | `order:cancel` | 3 | 11 | NULL | 取消/拒修 |
| 6 | 100 | `order:waiver` | 3 | 14 | NULL | 保修特批 |
| 8 | 100 | `quote:create` | 3 | 20 | NULL | 建报价 |
| 9 | 100 | `quote:confirm` | 3 | 22 | NULL | 确认/拒绝报价 |
| 10 | 102 | `qc:inspect` | 2 | 1 | `/qc` | 待质检 |
| 11 | 102 | `report:issue` | 3 | 12 | NULL | 签发报告 |
| 12 | 101 | `part:read` | 2 | 1 | `/parts` | 配件与库存 |
| 13 | 103 | `after_sales:read` | 2 | 1 | `/after-sales` | 售后事件 |
| 14 | 100 | `order:update` | 3 | 16 | NULL | 改基础信息 |
| 15 | 100 | `order:exception_close` | 3 | 15 | NULL | 异常结案 |
| 16 | 100 | `diagnosis:write` | 3 | 17 | NULL | 诊断 |
| 17 | 100 | `repair:write` | 3 | 18 | NULL | 维修记录 |
| 18 | 100 | `quote:send` | 3 | 21 | NULL | 发送报价 |
| 19 | 100 | `quote:discount` | 3 | 23 | NULL | 填折扣 |
| 20 | 100 | `quote:approve` | 3 | 24 | NULL | 审批折扣 |
| 21 | 101 | `part:issue` | 3 | 10 | NULL | 预留/发放 |
| 22 | 101 | `part:consume` | 3 | 11 | NULL | 消耗 |
| 23 | 101 | `part:return` | 3 | 12 | NULL | 退回未用件 |
| 24 | 102 | `qc:return` | 3 | 2 | NULL | 质检退回 |
| 25 | 102 | `report:generate` | 3 | 11 | NULL | 生成报告草稿 |
| 26 | 102 | `report:read` | 2 | 10 | `/reports` | 报告与下载 |
| 27 | 103 | `after_sales:create` | 3 | 2 | NULL | 建售后事件 |
| 28 | 103 | `after_sales:handle` | 3 | 3 | NULL | 售后流转 |
| 29 | 103 | `finance:refund` | 3 | 4 | NULL | 退款 |
| 30 | 104 | `customer:read` | 2 | 1 | `/customers` | 客户 |
| 31 | 104 | `device:read` | 2 | 2 | `/devices` | 设备 |
| 32 | 104 | `device:write` | 3 | 3 | NULL | 改设备信息 |
| 33 | 100 | `attachment:upload` | 3 | 90 | NULL | 上传附件 |
| 100 | NULL | NULL | 1 | 10 | NULL | 工单 |
| 101 | NULL | NULL | 1 | 20 | NULL | 配件 |
| 102 | NULL | NULL | 1 | 30 | NULL | 质检与报告 |
| 103 | NULL | NULL | 1 | 40 | NULL | 售后与财务 |
| 104 | NULL | NULL | 1 | 50 | NULL | 主数据 |

**id 来源（一一对应，无"按顺序自己排"的余地）**：`1–6、8–13` = 存量 12 行**原地改名复用**（`order:list→order:read`、`qc:pass→qc:inspect`、`part:manage→part:read`、`after_sales:manage→after_sales:read`，其余 8 个码本就一致）；`14–33` = 20 个新码（上表逐行给定）；`100–104` = 目录。**id 7 删除后留空洞不复用**（备份/审计里 id 7 曾 = `quote:view`，回收会让排查指向错误语义）。计数：权限行 32 = 菜单 **7**（`order:read`/`qc:inspect`/`part:read`/`report:read`/`after_sales:read`/`customer:read`/`device:read`）+ 按钮 **25**；此数由全表 `type` 列直接数出（`2`→7 行、`3`→25 行），**以 `type` 列为唯一事实源，§4 的断言一律不写死菜单/按钮计数**。

### 2.2 结构理由（每条都可解释，无凑数目录）

- **报价不进独立目录**：报价 4 个端点全是 `/api/orders/{id}/quotes…`（`api-spec §8` 第 20–23 行），是工单详情页的子视图 → `quote:*` 挂 100；`quote:view`（种子 id 7）废弃，它的两个子行 8/9 改挂 100。
- **`qc:inspect`/`report:read` 同目录、`finance:refund` 挂售后**：质检与报告是同一交付链（`§9` `B6→B7`）且各有独立页面；退款只能由售后事件发起（`POST /api/after-sales-cases` + `biz_type=3` 审批），无独立退款页 → 不建"财务"目录。
- **`attachment:upload` 挂 100（工单目录，`sort_no=90`）**：附件上传是工单域内跨场景（诊断证据 / 质检签名 / 售后件）的通用动作，全部以工单为中心；单建"附件"目录属凑数。**按钮必须挂在某个菜单/目录下**（按钮是页面内动作，根级按钮在菜单树里是结构性错误，A3 已把这条纳入断言）。
- `path` 规则：目录 `NULL`（只分组不落路由）；菜单 = 真实前端路由；按钮 `NULL`。`sort_no` 规则：目录 10/20/30/40/50；同父下菜单 1..n、按钮 10..10n（`attachment:upload` 取 90，排在工单域末位）。

### 2.3 验收口径

**只认集合**：`SELECT perm_code FROM sys_menu WHERE perm_code IS NOT NULL` 的 32 元素集合、以及 `(role_code, perm_code)` 的 111 元素集合；`sys_menu.id` / `sys_role_menu.id` **不参与验收**（两种库 id 一致是加分项，不是判据）。

---

## 3. 决策 3：`V9__rbac_reconcile.sql` 的三段式算法（可重跑）

前置：本文件纯 DML（**无 DDL、无触发器、无 `DELIMITER`**）；`CREATE TEMPORARY TABLE` 在 MySQL 8 **不隐式提交**，故 Flyway 的迁移事务仍能包住整个文件（此点需工程师按 §9-③ 实测一次）。步骤 0：`DROP TEMPORARY TABLE IF EXISTS t_v9_expected_grant, t_v9_actual_extra, t_v9_allowed_removal;`（临时表是会话级，唯一允许 `IF EXISTS` 的对象）。

**步骤 1 · 先纠错**（存量 13 行，全部靠**旧码**定位；全新库上全部 0 行命中，天然安全）
1. `sys_role` upsert：显式 id 1–7 + `ON DUPLICATE KEY UPDATE name=VALUES(name), status=1`（全新库落 7 行，存量库幂等）。
2. 改名 4 条（**保留原 id**）：`UPDATE sys_menu SET perm_code='order:read' WHERE perm_code='order:list'`；同理 `qc:pass→qc:inspect`、`part:manage→part:read`、`after_sales:manage→after_sales:read`（拆分的旧行**改名为"基础码"**，其余新码走步骤 2 插入，**不会**再给"基础码"分配新 id）。
3. 废弃 1 条（**先清授权再删行**，`sys_role_menu` 无物理外键但是逻辑引用）：`DELETE rm FROM sys_role_menu rm JOIN sys_menu m ON m.id=rm.menu_id WHERE m.perm_code='quote:view';` 然后 `DELETE FROM sys_menu WHERE perm_code='quote:view';`

**步骤 2 · 再补缺 + 统一结构**（canonical 主键 upsert）
1. **前置守卫（fail-loud，防"覆盖无关行"）**，两条都必须 = 0，否则立即 `ERROR 3819` 停止（不是静默覆盖）：
   ① `COUNT(*) FROM sys_menu WHERE id BETWEEN 1 AND 104 AND id <> 7 AND perm_code IS NOT NULL AND perm_code NOT IN (<32 码>)` = 0 —— 我们要占用的 id 段里没有"外来码"；
   ② `COUNT(*) FROM sys_menu WHERE perm_code IN (<32 码>) AND id NOT IN (1,2,3,4,5,6,8,…,33)` = 0 —— 契约码不在我们要占用的 id 段之外（否则 ODKU 会命中别人的行）。
2. 37 行（§2.1 逐行）`INSERT INTO sys_menu (id, parent_id, name, path, perm_code, menu_type, sort_no, status, created_by, updated_by) VALUES ... ON DUPLICATE KEY UPDATE parent_id=VALUES(parent_id), name=VALUES(name), path=VALUES(path), perm_code=VALUES(perm_code), menu_type=VALUES(menu_type), sort_no=VALUES(sort_no), status=1, updated_by='v9', updated_at=CURRENT_TIMESTAMP(3);`
- 目录行 `perm_code=NULL` 不参与 `uk_sys_menu_perm`（MySQL 多 NULL 互不相等）→ 只靠 PK 幂等，正确。
- 存量库上本步同时完成"改父/改类型/改排序"，与步骤 1 的改名结果一致（幂等叠加，不自相矛盾）。

**步骤 3 · 授权集合差收敛**（**不是删光重建**）
1. 期望集入临时表 `t_v9_expected_grant(role_code, perm_code, PRIMARY KEY)` ← **111 行 `VALUES` 必须内联在 V9 文件里**（`_logs/` 是不入库的临时目录，`git ls-files _logs` = 0；**绝不能**写 `LOAD DATA` / 外部文件引用，否则换台机器迁移就断）。生成方式：`_logs/t-p111/expected_grants.txt`（`|`→`,`）转成 `VALUES` 后贴入，**一次性**动作。
2. 把"库里存在但期望集没有"的算到 `t_v9_actual_extra`（**仅限 7 个种子角色**，未来新增角色不被静默清空）：
   `INSERT INTO t_v9_actual_extra SELECT r.code, m.perm_code FROM sys_role_menu rm JOIN sys_role r ON r.id=rm.role_id LEFT JOIN sys_menu m ON m.id=rm.menu_id LEFT JOIN t_v9_expected_grant e ON e.role_code=r.code AND e.perm_code=m.perm_code WHERE r.code IN ('ADMIN','MGR','CS','TECH','QC','WH','FIN') AND e.perm_code IS NULL;`（`m.perm_code IS NULL` 的目录行授权也落进 extra）
3. **防护**：`t_v9_allowed_removal` 只允许 `('FIN','quote:confirm')` 与 `(任一角色, NULL 目录行)`；若 extra 中出现白名单外的行 → 断言失败（**fail-loud，绝不静默删掉运维手工加的权限**）。
4. 删除 extra（`DELETE rm FROM sys_role_menu rm JOIN ...`，逐行 id 定位）；插入缺失：
   `INSERT INTO sys_role_menu (role_id, menu_id, created_by, updated_by) SELECT r.id, m.id, 'v9','v9' FROM t_v9_expected_grant e JOIN sys_role r ON r.code=e.role_code JOIN sys_menu m ON m.perm_code=e.perm_code LEFT JOIN sys_role_menu rm ON rm.role_id=r.id AND rm.menu_id=m.id WHERE rm.id IS NULL;`

**为什么这不违反"禁止删光重建"**：全程无 `DELETE FROM`/`TRUNCATE` 全表语句；删除集合 = `期望集 ∖ 实际集` 的**精确差**，且被步骤 3.3 白名单二次约束；仍有效的 111 − K 行授权**保留原 `id`/`created_at`/`created_by`**，授权历史不丢。差异是"集合差 + 白名单"，不是"清空后重灌"。

**步骤 4 · 末尾断言**：见 §4。**步骤 5 · 可重跑性**（人工复验用，Flyway 不会重跑 V9）：在同一状态上再执行一次 → 步骤 1 命中 0 行、步骤 2 全部 `ON DUPLICATE KEY`、步骤 3 删除 0 行 / 插入 0 行、断言全过、`sys_menu`/`sys_role_menu` 行数与内容不变。**这是验收判据之一**（工程师须贴两次执行的 `COUNT(*)` 对比）。

---

## 4. 断言清单（`V9` 末尾，全部 fail-loud：临时表 + `CHECK` → `ERROR 3819`）

| # | 断言 | 判据 |
|---|---|---|
| A1 | 权限码数 = **32** | `COUNT(*) FROM sys_menu WHERE perm_code IS NOT NULL` = 32 |
| A2 | 无重复 + 唯一键仍在 | `COUNT(DISTINCT perm_code)` = 32 且 `uk_sys_menu_perm` 存在于 `information_schema.STATISTICS` |
| A3 | 无孤儿父节点 + 无根级按钮 | `parent_id IS NOT NULL AND 父行不存在` = 0；且 `menu_type=3 AND parent_id IS NULL` = 0 |
| A4 | 权限码集合 = 契约注册表 | `sys_menu.perm_code`（32）与 `DISTINCT t_v9_expected_grant.perm_code`（32）**双向差集 = 0**（防多码/少码/错拼写） |
| A5 | `TECH` 持 `diagnosis:write` = **1** | 计数 = 1（种子错配①的回归） |
| A6 | `FIN` 持 `quote:confirm` = **0** | 计数 = 0（种子错配②的回归） |
| A7 | 授权总对 = **111** 且对称差 = 0 | `COUNT(*) FROM sys_role_menu rm JOIN sys_role r JOIN sys_menu m` 与期望集双向差集 = 0 |
| A8 | 授权不指向目录行 + 目录无空壳 | `perm_code IS NULL` 的授权行 = 0；5 个目录各 ≥1 子行；目录行数 = 5 |
| A9 | 步骤 2 前置守卫（占用 id 段干净） | §3 步骤 2.1 的两条计数均 = 0 |

---

## 5. 决策 4：附件暂存与单归属 —— **选方案 A（零 DDL）**

排除 B 的理由：契约 `§1.1` 已**冻结**"不新增 `biz_type`、不改 DDL"；B 需新表 + 双写 + 改契约 + 改验收矩阵，推翻已冻结契约且扩大本轮爆炸半径。按"单值属性 / 引用完整性 / 转换授权"三层拆开看，B **只在第一层**把"列单值"换成"唯一索引"，后两层同样不保证（`owner_id` 仍是多态）→ 收益小、成本高。`T-P111` 标题里的"附件暂存可空化"同理作废：`biz_id=0` 哨兵保留，`V9-4` 仍是候选。

**可写进 ADR 的原话**（三行，可直接搬进 `DECISIONS.md`）：
> **DB 保证**：① `attachment.biz_id` 是单个 `NOT NULL` 列，一行在任一时刻**只有一个归属值** —— "同一附件不能同时属于订单池与某个诊断版本"由**列的单值性**保证，不需要任何约束（也不存在多值关联表）；② `UPDATE attachment SET biz_id=:to WHERE id IN (...) AND biz_id=:from AND uploaded_by=:me AND biz_type=1` 的"判定 + 写入"是**单语句原子 CAS**：并发两个请求认领同一附件，至多 1 个事务 `affected=1`，另一个必然 `affected=0`（→ `403`）。
> **DB 不保证**：① `biz_id` 指向的行**存在**（无外键）；② 指向的对象**属于本单/本网点**（`biz_id` 是多态列，值域随 `biz_type` 变，DB 无从判断）；③ 状态转换**方向**（`0 → order.id → revision.id` 单向，无触发器、无 CHECK 能表达跨行/跨值比较）；④ "谁有权改"（RBAC 与所有权校验在应用层）；⑤ 同一文件不会被重复入库（`idx_att_sha` 是**普通索引不是 UNIQUE**，"按 `sha256` 去重"只能服务层先查后插，存在竞态窗口）。
> **因此"单归属"的正确表述是**：结构上"不存在两个归属值"，而非语义上"归属一定正确"。语义正确性 = 服务层条件更新 + 反例测试（非本人认领 / 已被他处认领 / 跨单认领 / 并发认领，四条）共同保证。

---

## 6. 决策 5：配件退回量追溯 —— **台账聚合足够，不新增 `released_qty`，`V9-3` 关闭**

### 6.1 六问逐条

1. **有没有足够的业务标识**：有。`part_stock_txn.biz_key`（`{orderId}:{partId}:{txnType}:{requestId}`）是 `NOT NULL UNIQUE`，粒度就是"一次请求"；`order_id` 对 `txn_type≠7` **强制非空**（`ck_pst_order_required`），`idx_pst_order(order_id, txn_type)` 直接支撑按单按类型聚合。三段（`order_id`+`part_id`+`biz_key`）够。
2. **退回流水能否唯一关联原使用记录**：**能到"该单该件"粒度，不能到批次** —— `part_usage` 是 `UNIQUE(order_id, part_id)` 的**汇总行**，所以"某次退回"的粒度只存在于流水（`biz_key`/`id`），`part_usage` 只回答"这单这件累计退了多少"。**这是正确分层，不是缺陷**。注意 `DECISIONS.md` L150 称 `part_usage`"含批次或序列号"，但 `V5` 实际**无 `batch_no`/`serial_no` 列**（全仓 `grep` 0 命中）→ 该表述需修正或登记为技术债（本轮不动 DDL）。
3. **相同请求重复退回如何被挡**：`uk_pst_biz_key` → 第二次 `INSERT` 抛 `ERROR 1062` → 服务层先读后判（一致 `200` 回放 / 不一致 `422`+`BIZ_KEY_CONFLICT`），与既有 `04` 组 3 同构，`06` 里复刻本场景。
4. **累计退回量能否可靠计算**：能，两条独立路径互为校验：① `SUM(qty) WHERE txn_type=5 AND order_id=? AND part_id=?`；② `part_usage.returned_qty`（同事务累加）。两者必须相等（巡检 SQL 可查）。
5. **超额退回如何被拒**：主闸门是服务层 `qty ≤ consumed_qty - returned_qty`（契约 `quote-part §7 ⑤`，→ `4103`）；DB 侧 `ck_pu_balance (returned_qty <= consumed_qty)` 是**最后一道**，被绕过时会 `ERROR 3819`（宁可 500 也不静默写坏）。
6. **并发两请求同时退回**：把判据压进 `WHERE`，让"检查-然后-写"的窗口消失：
   ```sql
   UPDATE part_usage SET returned_qty = returned_qty + :qty, updated_by = :me, updated_at = CURRENT_TIMESTAMP(3)
    WHERE order_id = :orderId AND part_id = :partId AND consumed_qty - returned_qty >= :qty;
   -- affected = 0 → 4103（超额）；affected = 1 → 继续
   UPDATE part_stock SET qty_on_hand = qty_on_hand + :qty, version = version + 1, updated_by = :me
    WHERE part_id = :partId AND branch_id = :branchId;
   ```
   并发时第二个请求 `affected=0`（行锁 + 判据一起原子），不会出现 `returned_qty > consumed_qty`。**锁序硬约定**：`part_stock_txn`(INSERT，先占 `biz_key`) → `part_usage`(UPDATE) → `part_stock`(UPDATE)，所有配件端点（预留/释放/消耗/退回）**统一**此顺序，避免交叉死锁。

**`released_qty` 为什么不需要**：`V9-3` 的原意是表达"未结预留"，而 `part_usage.reserved_qty` 是**累计值、不因 RELEASE 回减**，所以 `reserved_qty − consumed_qty` **必错**。反例：预留 5 → 释放 2 → 消耗 3，真实未结 = 0，但 `5 − 3 = 2`。台账聚合口径 `SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END)` 得 `5 − 2 − 3 = 0`，正确。加列还要回填历史并同步三处写路径，收益（一个可由流水推出的冗余列）远小于风险。**结论：不新增列，`V9-3` 关闭**（关闭理由由主理人写入 `DECISIONS.md`/`api-spec §11.2`）。
**唯一残留风险（写进代码注释）**：台账聚合是查询时计算，**没有约束能阻止有人直接写坏 `before/after_on_hand`**；聚合值只在"流水完整"前提下正确 → 库存变更**只允许**走服务层三条更新路径，禁止手工 SQL 改余额（由 `04` 组 2/3 机制兜底）。

### 6.2 可复现验证方案（工程师在 `wxxm_test` 执行；**新建** `db/verify/06-part-return.sh`，沿用 `04` 的 `[PASS]/[FAIL]` + 夹具清理风格：id ≥ 9900、`biz_key` 前缀 `VERIFY:`、末尾必清）

```sql
-- 夹具
INSERT INTO part_usage (order_id, part_id, branch_id, reserved_qty, consumed_qty, returned_qty,
                        unit_price_snapshot, created_by, updated_by)
VALUES (9905, 3, 1, 0.00, 2.00, 1.00, 0.00, 'verify', 'verify');
-- 组 1（ck_pu_balance 兜底，绕过条件 UPDATE 直写）：必须 ERROR 3819
UPDATE part_usage SET returned_qty = 3.00, updated_by='verify' WHERE order_id=9905 AND part_id=3;
-- 组 2（条件 UPDATE）：第一次 affected=1（1+1=consumed 2，恰好用尽）；同语句第二次 affected=0
UPDATE part_usage SET returned_qty = returned_qty + 1.00, updated_by='verify'
 WHERE order_id=9905 AND part_id=3 AND consumed_qty - returned_qty >= 1.00;
SET @rc := ROW_COUNT(); SELECT @rc;
-- 组 3（重复 requestId）：同 biz_key 插两次，第二次必须 ERROR 1062，且该 biz_key 计数 = 1
INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand,
       before_reserved, after_reserved, reason_code, biz_key, operator, created_by, updated_by)
VALUES (3, 1, 9905, 5, 1.00, 10.00, 11.00, 0.00, 0.00, 1, 'VERIFY:9905:3:5:REQ1', 'verify','verify','verify');
-- 组 4（台账聚合口径）：插 2:(+2) 3:(-1) 4:(-1) → outstanding=0；再插 2:(+2) 未结 → outstanding=2
--      （txn_type=3 落在 ck_pst_reason 范围，必须带 reason_code，否则先被 3819 挡住）
SELECT part_id, SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END) AS outstanding
  FROM part_stock_txn WHERE order_id = 9905 GROUP BY part_id HAVING outstanding > 0;
```
组 5（**并发**，照 `04` 组 2 的双连接模板）：两连接同时对 `qty=1` 执行组 2 的条件 UPDATE → 必须恰 1 个 `affected=1`、另一个 `0`，且最终 `returned_qty ≤ consumed_qty`。

---

## 7. 决策 6：`T-P112`（开发期口令置备）—— **分离**，并写成 `T-P104` 的启动硬门禁

理由：① 文件域不相交（`T-P112` 动 `backend/**` + `.gitignore`，`T-P111` 只动 `db/**`），合并会污染 V9 的"二跑 `No migration necessary`"验收；② 但它是 `T-P104` 的**真门禁**：`/api/auth/login` 对 `'CHANGE_ME'` 必返 `401`（契约 `§2.1 ⑤` 要求**先拦**，因为该串不是合法 BCrypt，`matches` 会抛异常）→ 骨架联调第一步 100% 卡死，且 `TODO` 的依赖图里 `T-P104` **不依赖** `T-P112`（只在备注写"见 `T-P112`"），靠依赖图挡不住。建议由主理人在 `HANDOFF.md` 首段写"`T-P104` 开工前先跑一次置备脚本，否则登录联调必失败"，并把 `TODO` 中 `T-P104` 的依赖补上 `T-P112`。**禁止**把可用 BCrypt 写进 `db/seed`（`AGENTS §12`）。

---

## 8. 受影响文件与断言清单（交工程师 / 主理人分头落）

| 类别 | 文件 · 位置 | 改什么 |
|---|---|---|
| 新建 | `db/migrations/V9__rbac_reconcile.sql` | §3 算法 + §4 断言（纯 DML，111 对**内联**） |
| 新建 | `db/verify/05-rbac.sql` | 可重复执行的权限对账，沿用 `01` 的四列格式（`check_name/expected/actual/PASS|FAIL`）：32 码集合、111 授权对双向差集、`TECH` 正例 / `FIN` 反例、`CUSTOMER` 不是角色（`sys_role` 无此码）、无重复码、无孤儿父节点、目录无空壳、无根级按钮 |
| 新建 | `db/verify/06-part-return.sh` | §6.2 的组 1–5（含并发），沿用 `04` 的 `[PASS]/[FAIL]` 与夹具清理风格 |
| 改 | `db/verify/run-verify.sh` | 串起 `05`/`06`（各自独立产物名 `05-rbac.log`/`06-part-return.log`）；**00 段对象计数 `24 表 / 7 触发器` 不变**（V9 不建表、不加触发器）；`04` 的 `-ge 4` 阈值**不动**（`04` 仍是 4 组） |
| 改 | `db/seed/R__seed_reference.sql` L29–37、L56–70、L85–103、L127–158 | 删 3 段 INSERT；断言 `13→37`、`23→111`；头注释"行数契约"同步 |
| 改 | `db/verify/01-structure.sql` L267–273（`09b`） | `'7/5/13'` → `'7/5/37'`（RBAC 深检交给 `05`，不在 `01` 重复） |
| 改 | `db/README.md` §3 迁移链表、§4 种子"造什么"行 | 加 `V9` 行；`sys_role/sys_menu/sys_role_menu` 从种子表格移到迁移表格（§1 所有权） |
| 改 | `docs/design/09-db-schema.md` §7（`~12`/`~20` 行数与 `13` 处）、§3.4 注 | 37/111；补"目录 `path=NULL`、菜单=路由、按钮 `path=NULL`、按钮不得根级"约定 |
| 改（主理人，`§11.3` 已订正） | `api-spec §4.3` 末条（"34 行"→**32**、"`T-P104` 建 V9"→**`T-P111`**）、`DECISIONS.md` L294（→32）/L150（`part_usage` 批次表述）、`TODO.md` `T-P111`（标题、"34 个"→**32**、句柄 `V9__rbac_reconcile`）、`T-P104` 依赖补 `T-P112`、`HANDOFF.md` L59/L87（"35 个"→"32 个进 `sys_menu`"） | 口径统一为 32 = 35 − 3 |

**不受影响（本轮明确不动）**：`attachment` DDL、`part_usage` DDL、`part_stock_txn` DDL、`db/verify/04-transaction-and-concurrency.sh`（**4 组保持原样**）、`V1`–`V8` 任何一行。

---

## 9. 回滚 / 补偿触发条件

| # | 触发 | 处置 |
|---|---|---|
| ① | 任一断言 `ERROR 3819`（A1–A9）/ 步骤 2 前置守卫非 0 | 迁移即失败 → 按 `db/README §5` runbook：定位半成品 → `flyway:repair` → 重跑。**禁止**为通过断言而放宽判据或跳过守卫 |
| ② | 步骤 3.3 白名单外出现待删授权 | 立即 `ERROR 3819`（保护运维手工授权）：确有合法例外，**加进白名单并留下变更理由**，不允许放开判据 |
| ③ | 实测发现 `CREATE TEMPORARY TABLE` 破坏了迁移事务原子性（故意造一条失败断言，验证"失败后 0 残留"） | 退化为内联派生表（`SELECT ... UNION ALL ...` 三次内联），脚本长度 ×3；仍不允许 `PREPARE` 动态 SQL（`db/README §6` 第 5 条禁止） |
| ④ | 二跑出现 `Migrating schema ... to version "9"` 第二次 | checksum 漂移或有人改了 V9 → **停止**，比对 `flyway_schema_history`，不得用 `repair` 掩盖 |
| ⑤ | 存量环境上 `sys_menu` 已被人工加过码（A4 双向差集 ≠ 0） | 不自动收敛：先人工确认新增码是否该进契约；契约先行，再改 V9 |
| ⑥ | 集成测试 `403` 但断言全过 | 排查 `perms[]` 取数链路（`sys_user_role → sys_role_menu → sys_menu.perm_code`），不属 V9 断言范围，另开缺陷单 |

---

## 10. 未决与假设

1. **假设**：`wxxm_test` 现为 0 表 → "存量库"形态只能在跑过 `V1–V8` + 旧 `R__` 的临时库上复现。**工程师必须两种库各跑一遍**：① 存量模拟（migrate 到 V8 + 旧种子 → 再上 V9）；② 全新库（0 对象 → 全链）。只跑第二种会漏掉"删 `quote:view` + 4 条改名 + 收敛 FIN 授权"三条真路径。
2. **未决（须由 `T-P107` 收口）**：① `sys_menu.status=0` 的语义未定义（停用菜单是否等于停用权限）—— V9 一律 `status=1`，鉴权只查 `sys_role_menu` 关联、**不过滤 `status`**，此约定必须写进 RBAC 拦截器规格，否则改 `status` 会出现"菜单隐藏但接口仍通"的错觉；② `perms[]` 在令牌里固化 30 分钟（`§2` 已知限制①）—— V9 落地后权限变更的最坏生效延迟仍是 30 分钟，**不是** V9 能解决的问题（`V9-6`）。
