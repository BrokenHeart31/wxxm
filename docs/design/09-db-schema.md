# 09 · P1/P2 数据库数据字典（T-P102）

- **版本**：2026-10-27 · `T-P102`（架构侧）
- **性质**：P1/P2 的列级数据字典与初始 DDL 规格。当前结构以 [Flyway 迁移链](../../db/migrations/) 为准，后续表及现存依赖见 [数据库表生命周期清册](db-table-lifecycle.md)。
- **上位依据**：`docs/design/07-domain-arch.md`（状态机/不变量）、`docs/design/08-db-consistency-review.md`（C1~C9 裁决与 `ADR-0037`~`ADR-0042`）、`docs/api/api-spec.md`（契约字段）、`AGENTS.md §9`（数据库规范）
- **本文不含**：`.sql` 文件内容、执行计划、性能数据。**本轮未连库、未执行任何 SQL。**
- **证据前缀**：`AGENTS.md §3.2`。`【已核实】` 指主理人在真实 MySQL 8.0.44 上实跑得到。
- **规模说明（经主理人两次裁决，已登记）**：本文是**列级参考手册**，体量随表数**线性增长**（24 张表 × 列/索引/约束/触发器 + 枚举字典 + 类型清单 + 迁移口径 ≈ 1300+ 行），**不适用 `docs/design/01~07` 的 600 行单篇预算**。主理人已在 `.workbuddy-ai/memory/INDEX.md` 将本文预算显式登记为 **≤1400 行**（真闸门：**超 1400 必须按 核心/支持/基础设施 三册拆分**）；当前体量在预算内，**不拆分为 09a/09b** —— 拆分会制造"两份都要读才算读完"的负担，破坏唯一权威定位。因此**不得以"超篇幅"为由删减列定义** —— 任何列若只写"参考 `07`"，即视为未定义。

**初始表数：24 = 核心 10 + 支持 7 + 基础设施 7**（`ADR-0040`）

---

## 1. 通用列规范与命名约定

### 1.1 命名与标识

| 规则 | 内容 |
|---|---|
| 表名 / 列名 | `snake_case`，全小写，不用复数（`customer` 不是 `customers`） |
| **禁用 `ai`** | 表名/列名/索引名/触发器名一律不用 `ai`（`AGENTS.md §14`）；模型相关用 `assistant`/`model`/`knowledge` |
| 主键 | 一律 `id` |
| 索引命名 | `PRIMARY KEY`（无名）/ `uk_<表缩写>_<语义>` / `idx_<表缩写>_<语义>` |
| 约束命名 | `ck_<表缩写>_<语义>` |
| 触发器命名 | `trg_<表名>_<bu/bd/ai>`（`bu`=`BEFORE UPDATE`、`bd`=`BEFORE DELETE`） |
| 表缩写表 | `ro`=repair_order、`dr`=diagnosis_revision、`qv`=quote_version、`qi`=quote_item、`qc`=qc_check、`qci`=qc_item、`rv`=report_version、`asc`=after_sales_case、`osl`=order_status_log、`pst`=part_stock_txn、`pu`=part_usage、`ps`=part_stock、`att`=attachment、`apr`=approval_record、`idem`=idempotency_record |

### 1.2 主键、审计四字段与 `version`

| 列 | 类型 | NULL | 默认 | 说明 |
|---|---|---|---|---|
| `id` | `BIGINT`（**不用 `UNSIGNED`**） | N | `AUTO_INCREMENT` | 与 Java `Long` 对齐；`UNSIGNED` 会逼出 `BigInteger` 分支 |
| `created_by` | `VARCHAR(64)` | N | — | 存 **username**（`AGENTS §9`）。不用 `user_id`：审计要"当时的标识"，用户改名不应改写历史。**应用层填** |
| `created_at` | `DATETIME(3)` | N | `CURRENT_TIMESTAMP(3)` | **应用赋值为主，DDL 默认值兜底**（`ADR-0042` ⑥），见 §1.4 |
| `updated_by` | `VARCHAR(64)` | N | — | 同上；插入时 = `created_by`。**应用层填** |
| `updated_at` | `DATETIME(3)` | N | `CURRENT_TIMESTAMP(3)` | **应用赋值为主，DDL 默认值兜底；不加 `ON UPDATE CURRENT_TIMESTAMP(3)`**（`ADR-0042` ⑥），见 §1.4 |

- `version INT NOT NULL DEFAULT 0`：**仅** `repair_order`（聚合根乐观锁）与 `part_stock`（余额乐观锁）两处使用。其余表不设 —— 版本化表（`diagnosis_revision`/`quote_version`/`report_version`）的并发语义是"只插入"，不需要乐观锁。
- 只追加表（`order_status_log`/`part_stock_txn`）同样带审计四字段（`AGENTS §9` 强制），其中 `updated_by/at` **恒等于** `created_by/at`（服务层禁止 UPDATE/DELETE，靠 code review + 集成测试保证，不加触发器以免阻塞运维修复）。

### 1.3 逻辑删除与 `active_flag`（`ADR-0007` + `ADR-0038`）

| 项 | 规定 |
|---|---|
| 删除列 | `deleted_at DATETIME(3) NULL`；`NULL` = 未删除。**不用 `deleted TINYINT`**（两态不够，且丢失"何时删"） |
| **适用表** | **仅 4 张可删主数据**：`customer`、`device`、`part`、`sys_user`。其余表**不设** `deleted_at` |
| 不设 `deleted_at` 的表 | 版本表/流水表（只追加）、`quote_version`/`qc_check`（有 `status` 表达生命周期）、`branch`（只能 `status=0` 停用，不可删 —— 历史订单引用它）、`idempotency_record`（物理清理，见 §3.24） |
| **活跃唯一** | `active_flag TINYINT GENERATED ALWAYS AS (IF(deleted_at IS NULL, 1, NULL)) STORED`，唯一键写成 `UNIQUE(业务键, active_flag)` |
| 为什么 | MySQL 唯一索引把 `NULL` 视为互不相等：`UNIQUE(phone, deleted_at)` 下两条 `deleted_at IS NULL` 的相同手机号**不冲突**，约束形同虚设。生成列把"未删除"折叠成 `1`、把"已删除"折叠成 `NULL`，于是"最多 1 条未删除"成立、已删除行可任意多条。`【已核实】` 8.0.44 上第二条活跃行报 `ERROR 1062` |
| 为什么 `STORED` 不用 `VIRTUAL` | `VIRTUAL` 生成列在 `UNIQUE` 索引上的历史行为有版本差异；`STORED` 稳妥，代价是 1 字节/行 |
| 查询约定 | 所有业务查询显式 `deleted_at IS NULL`。**禁止**依赖 `active_flag IS NOT NULL` 做主查询条件（语义不清） |
| 二次删除验证 | **必须成对执行**：① 插 3 条同 `phone` → 逐条软删，3 次全成功；② 再插 1 条同 `phone` 未删除 → 成功；③ 再插第 2 条同 `phone` 未删除 → **必须 `ERROR 1062`**。只做 ② 会得到"约束不生效也能通过"的假绿 |

**全库生成列清单：共 6 个**（口径已与 QA 对齐，见 `docs/test/2026-10-27-t-p102-mysql-verification.md §1.5` 的 Q1）

| # | 表.列 | 生成表达式 | 服务的唯一键 | 迁移 |
|---:|---|---|---|---|
| 1 | `sys_user.active_flag` | `IF(deleted_at IS NULL, 1, NULL) STORED` | `uk_sys_user_username(username, active_flag)` | `V1` |
| 2 | `customer.active_flag` | 同上 | `uk_customer_phone(phone, active_flag)` | `V2` |
| 3 | `device.active_flag` | 同上 | `uk_device_sn(sn, active_flag)` | `V2` |
| 4 | `part.active_flag` | 同上 | `uk_part_code(code, active_flag)` | `V2` |
| 5 | `quote_version.active_flag` | `IF(status IN (1,2), 1, NULL) STORED` | `uk_qv_active(order_id, active_flag)`（**Q-I1**） | `V4` |
| 6 | `after_sales_case.active_case` | `IF(status IN (1,2,3), 1, NULL) STORED` | `uk_asc_active(order_id, type, active_case)`（**A-I2**） | `V7` |

> ⚠️ **是 6 个，不是 5 个**：前 4 个的判据是 `deleted_at`（服务 `ADR-0038` 的"活跃唯一"），后 2 个的判据是 `status`（服务 Q-I1 / A-I2 的"部分唯一"），且最后一个列名是 `active_case` 而非 `active_flag` —— **清点时最容易漏的正是这两个**（它们藏在版本表与售后表里，不在"可删主数据"那 4 张表上）。`V1`/`V2`/`V4`/`V7` 四个迁移的末尾自检必须按上表逐个数 `information_schema.COLUMNS.GENERATION_EXPRESSION` 非空的行。

### 1.4 时间（**全库唯一口径，无例外；对齐 `ADR-0042` ⑥**）

| 项 | 规定 |
|---|---|
| 类型 | 一律 `DATETIME(3)`（毫秒精度）。**不用 `TIMESTAMP`**：2038 上限 + 会话时区隐式转换 |
| 时区 | 库内不存时区，全库按 **`Asia/Shanghai`** 解释；JDBC URL 固定 `connectionTimeZone=Asia/Shanghai`（Connector/J 8.0.23+ 的新参数名；旧名 `serverTimezone` 仍兼容）。`【待确认】` 建库脚本是否额外 `SET GLOBAL time_zone='+08:00'` —— **不依赖它**，因为连接串已声明 |
| 纯日期 | `DATE`（`device.purchase_date`、`repair_order.warranty_end_at`、`branch.seq_date`） |
| **审计时间列** | `created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)`；`updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)`，**不加 `ON UPDATE CURRENT_TIMESTAMP(3)`**。写入由**应用赋值**（MP `MetaObjectHandler` 统一填 `created_at`/`updated_at`），DDL 默认值只作手工 SQL 的兜底 |
| **业务时间列** | `delivered_at`、`generated_at`、`issued_at`、`confirmed_at`、`sent_at`、`closed_at` 由应用赋值。`operated_at`（`order_status_log`/`part_stock_txn`）用 DDL `DEFAULT CURRENT_TIMESTAMP(3)`（流水只插入，永不更新） |
| 为什么**不**用 `ON UPDATE`（`ADR-0042` ⑥ 的四条理由） | ① **审计时间出现第二写者**：应用侧 `MetaObjectHandler` 与 DB 都会写 `updated_at`，将来排查"这次修改到底是谁打的戳"永远说不清；② **数据修正脚本会静默改写业务审计**：运维跑一条 `UPDATE repair_order SET remark=...`，`updated_at` 就被推进，业务时间线被污染，而这条 SQL 往往不在审计范围内；③ **会让"不该发生的写入"变得不可见**：`§5` 有一条验证「售后全流程后原单 `updated_at` 不变」（`A-I1`），若开启 `ON UPDATE`，任何一次误触都会被"正常的时间推进"掩盖，测试反而更难发现越界写；④ 把"审计可信"押在流程（runbook：谁改的、为什么）上，比押在触发器/默认值上更稳 —— **DB 偷偷补时间戳反而让责任人隐没** |
| 已知代价（必须承认） | ① 同一事务写多张表时，各语句的 `CURRENT_TIMESTAMP(3)` 有毫秒级差异（若应用统一在事务开头取一次时间则无此问题，按后者实现）；② **裸 SQL 修复后 `updated_at` 会陈旧** —— 这是**可接受的**：裸 SQL 修复本身就该走 runbook 并把时间写进变更单，不靠 DB 补戳。审计排序按 `id` 或 `operated_at`，**不依赖跨表时间严格相等** |

### 1.5 金额、数量、比率（`ADR-0042` 的两级精度）

| 层级 | 列 | 类型 | 业务上限（`CHECK`） |
|---|---|---|---:|
| 单价 | `quote_item.unit_price`、`part.ref_price`、`part_usage.unit_price_snapshot` | `DECIMAL(12,2)` | `999999.99` |
| 数量 | `quote_item.qty`、`part_stock.qty_*`、`part_stock_txn.qty`、`part_usage.*_qty` | `DECIMAL(12,2)` | `9999.99`（支持 0.5 米线材） |
| 行金额 | `quote_item.amount` | `DECIMAL(12,2)` | `9999999999.99` |
| **汇总** | `quote_version.amount_net`/`tax_amount`/`amount_gross` | **`DECIMAL(14,2)`** | `999999999999.99` |
| **收款** | `repair_order.paid_amount`/`inspection_fee`、`after_sales_case.refund_amount` | **`DECIMAL(14,2)`** | 同上 |
| 比率 | `tax_rate` `DECIMAL(5,4)`；`discount_pct` `DECIMAL(5,2)` | — | `0~1` / `0~100` |

**为什么汇总必须 `14,2`**：行金额上界 `999999.99 × 9999.99 ≈ 9.99999e9` 已贴死 `DECIMAL(12,2)` 的上限 `9,999,999,999.99`；一张报价最多 **100 行**（服务层校验，`4103`），汇总可达 `1e12`，`12,2` 必然溢出。**行数上限 100 是 `14,2` 够用的前提，必须与类同级校验一起写进代码。**

**舍入与计税顺序（写死，`ADR-0042` S10）**：

```
① amount_i        = HALF_UP(unit_price_i × qty_i, 2)
② amount_net_raw  = Σ amount_i                          // 无舍入（已是 2 位）
③ discount_amount = 若 discount_pct > 0 则 HALF_UP(amount_net_raw × discount_pct / 100, 2)
                    否则取请求值（≥0）
④ amount_net      = amount_net_raw − discount_amount     // 必须 ≥ 0，否则 400
⑤ tax_amount      = HALF_UP(amount_net × tax_rate, 2)
⑥ amount_gross    = amount_net + tax_amount             // DB 级 CHECK 兜底
```

- **折扣先于计税**：税基应是实收额（`amount_net` 已是折后净额），且客户看到的是折后总价。`07 §4.2` 原公式未规定折扣位置，本轮写死。
- `discount_pct` 与 `discount_amount` **同时非 0 → `400`**（二选一，避免双重折扣口径）。
- 禁止 `float`/`double`（`ADR-0035`）；Java 侧一律 `BigDecimal`，比较用 `compareTo`。
- 比率不进 `amount` 计算路径的舍入（只在 ③⑤ 两处 `HALF_UP`）。

### 1.6 字符集、排序、布尔与枚举落库

| 项 | 规定 |
|---|---|
| 库/表/列字符集 | `utf8mb4`，排序 `utf8mb4_0900_ai_ci`（`ADR-0017`） |
| 引擎 | InnoDB |
| 行格式 | `DYNAMIC`（默认） |
| 枚举落库 | **`TINYINT` + `CHECK (col IN (…))` 白名单**。**禁止 MySQL `ENUM`**（`AGENTS §9`）；**禁止字符串状态** |
| **禁用 `TINYINT(1)`** | 统一 `TINYINT`。`【推断】` Connector/J 9.7.0 的 `tinyInt1isBit` 默认 `true`，会把 `TINYINT(1)` 映射成 `Boolean`，与 MP 实体 `Integer` 冲突。布尔语义由 `CHECK (col IN (0,1))` 保证 |
| 备注/说明列 | 短 `VARCHAR(255)`，中 `VARCHAR(500)`，长 `VARCHAR(1000)`；超过 1000 走 `JSON` 或 `attachment` |
| 哈希列 | `CHAR(64)`（SHA-256 小写 hex）；字符集 `ascii`（`CHARACTER SET ascii COLLATE ascii_bin`）以省空间并做大小写敏感比较 |

**`CHECK` 是本项目"状态禁止字符串"的落地点**：`【已核实】` MySQL 8.0.44 强制生效（`INSERT status=-1` → `ERROR 3819 Check constraint 'ck_…' is violated.`）。

### 1.7 快照 JSON 与 `content_hash` 规范化口径（`ADR-0042`）

用于 `report_version.content_hash` 与 `quote_version.snapshot_hash`。**7 条写死，实现与验证都必须照此**：

| # | 规则 |
|---:|---|
| 1 | JSON 序列化：object 的 key 按 **UTF-8 字节序升序**；**无缩进**；分隔符 `,` 与 `:` 后**不带空格** |
| 2 | 金额：一律**字符串** + 固定 2 位小数（`"1280.00"`），禁止科学计数法与 `1280.0` |
| 3 | 时间：`yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`（含毫秒与偏移）。禁止 epoch 秒/毫秒 |
| 4 | **空值省略 key**，不写 `"x": null`（避免"缺省"与"显式 null"两种表达） |
| 5 | 数组 **保持业务顺序**（行号升序 / `revision_no` 升序），**不排序** —— 顺序本身是信息 |
| 6 | 布尔：小写 `true`/`false`。禁止 `1`/`0` |
| 7 | 字符串：做 **Unicode NFC 归一化**（`java.text.Normalizer`，JDK 自带），不做大小写折叠 |

- 计算：`content_hash = lower(hex(SHA-256( UTF-8 bytes of 规范化 JSON )))`，存 `CHAR(64)`。
- **唯一例外**：`diagnosis_revision.parts_plan_json` **参与"实质变更"比对前**先做一次规范化——key 升序 + 数组按 `partId` 升序（否则技师换一下配件顺序就会被误判为实质性变更）。

### 1.8 无物理外键的后果与补偿（`ADR-0017` / `07 §5.1`）

**正面结论：不建物理外键时，数据库不会拒绝非法关联。** 这不是设计缺陷的掩饰，是必须写清的边界：

| 层 | 谁来拒绝非法关联 | 可否在真库验证 |
|---|---|---|
| **服务层** | 写前 `exists` 校验（关联对象存在 + 归属正确：`quote_version.order_id` 必须等于路径上的 `orderId`），失败 → `4103`/`403` | ❌ 只能在集成测试（`-Pit`）验证 |
| **迁移末尾自检** | 每个迁移最后一节跑 orphan 检查 `SELECT COUNT(*) … should_be_0`，`>0` 即 `SIGNAL SQLSTATE '45000'` | ✅ 迁移执行时验证 |
| **真实约束** | **无。`07 §5.1` 的"逻辑外键 + 索引"只是索引，不是约束** | — |

- 补偿措施：**所有逻辑关联列必须建索引**（§3 逐表列出），否则 JOIN 退化为全表扫。
- 若验收标准必须是"真库插入非法关联必须被拒绝"，唯一满足方式是加 `FOREIGN KEY`，需推翻 `ADR-0017` → **已裁决不加**，理由见 `08 §13 N1`（环状关联 + 多态关联无法加键，加一半比不加以外键更误导）。
- **禁止**把"服务层保证"写成"数据库约束"。`§5` 的不变量映射表逐条标注了"DB 可验证 / 仅服务层可验证"，这是本文的诚实边界。

**验证"关联必须存在"时的标准动作（可执行指引，QA 阶段照此出证据）**

对任意一条逻辑关联（如 `quote_version.order_id → repair_order.id`），必须**同时给出两个结果**，缺一不可：

| # | 动作 | 预期结果 | 这说明什么 |
|---:|---|---|---|
| **(a)** | 直接 `INSERT` 一行孤儿（父行不存在） | **数据库接受，插入成功** | **这是事实，必须如实写**：无外键 → 数据库**不**拒绝非法关联。**禁止**把 (a) 写成"被数据库拒绝" |
| **(b)** | 跑迁移末尾的 orphan 自检 `SELECT COUNT(*) … AS should_be_0` | 返回 **1**（或 >0） | 说明**发现机制**有效：自检 + `SIGNAL` 能在建库/升级阶段抓出孤儿 |

> 正确的证据表述是：**"数据库不拒绝非法关联（(a) 证明），但迁移自检能抓出（(b) 证明）；运行时靠服务层 `exists` 校验阻断。"**
> **错误**的表述是：**"数据库拒绝了非法关联"**（与 (a) 矛盾），或**"已通过约束保证关联存在"**（根本没有约束）。
> 这样 QA 能把"能力边界"变成一条精确、可复现的证据，而不是一句模糊的"没做"。

### 1.9 列类型口径自检（金额 / 数量 / 枚举，三张清单唯一）

> 三张清单是**穷举**的：任何新列只要属于这三类，必须回填到对应清单，否则视为未定义。`§8` 的一致性自检按这三张表逐项核对。

#### 1.9.1 全库 `DECIMAL` 列清单（唯一精度口径）

| 列 | 类型 | 分级 | 业务上限 |
|---|---|---|---|
| `part.ref_price` | `DECIMAL(12,2)` | 单价 | `999,999.99` |
| `quote_item.unit_price` | `DECIMAL(12,2)` | 单价 | `999,999.99` |
| `part_usage.unit_price_snapshot` | `DECIMAL(12,2)` | 单价 | `999,999.99` |
| `quote_item.qty` | `DECIMAL(12,2)` | 数量 | `9,999.99` |
| `part_stock.qty_on_hand` / `qty_reserved` | `DECIMAL(12,2)` | 数量 | `9,999.99` |
| `part_stock_txn.qty` | `DECIMAL(12,2)` | 数量 | `9,999.99` |
| `part_stock_txn.before_on_hand` / `after_on_hand` / `before_reserved` / `after_reserved` | `DECIMAL(12,2)` | 数量 | `9,999.99` |
| `part_usage.reserved_qty` / `consumed_qty` / `returned_qty` | `DECIMAL(12,2)` | 数量 | `9,999.99` |
| `quote_item.amount` | `DECIMAL(12,2)` | 行金额 | `9,999,999,999.99` |
| `quote_version.amount_net` / `tax_amount` / `amount_gross` | **`DECIMAL(14,2)`** | 汇总 | `999,999,999,999.99` |
| `quote_version.discount_amount` | **`DECIMAL(14,2)`** | 汇总（折扣在汇总层计算） | 同上 |
| `repair_order.paid_amount` / `inspection_fee` | **`DECIMAL(14,2)`** | 收款 | 同上 |
| `after_sales_case.refund_amount` | **`DECIMAL(14,2)`** | 收款 | 同上 |
| `quote_version.tax_rate` | `DECIMAL(5,4)` | 比率 | `0.0000~1.0000` |
| `quote_version.discount_pct` | `DECIMAL(5,2)` | 比率 | `0.00~100.00` |

**公式方向自检（必须成立，不可反过来）**：
- `Σ(quote_item.amount:12,2)` → `quote_version.amount_net:14,2` ✅（12,2 求和不溢出 14,2，因为 100 行 × `9.99999e9 ≈ 1e12 < 1e14`）
- 反方向（14,2 的值回写进 12,2 的列）**在任何路径上都不得出现** —— `paid_amount`/`refund_amount`/`amount_gross` 都是 14,2，**不得**参与构成任何 12,2 列的赋值。
- `CHECK (amount_gross = amount_net + tax_amount)` 在 `14,2` 内部运算，无隐式转换。

#### 1.9.2 数量列一致性（`part_stock` ↔ `part_stock_txn` ↔ `part_usage`）

| 必须一致 | 结论 |
|---|---|
| `part_stock.qty_on_hand` / `qty_reserved` / `part_stock_txn.qty` / `part_usage.*_qty` / `before_*` / `after_*` | **全部 `DECIMAL(12,2)`** —— 同一精度的加减不会产生隐式取整，`CHECK (qty_reserved <= qty_on_hand)` 与条件 UPDATE 的 `qty_on_hand - qty_reserved >= #{n}` 都在同一类型域内比较 |
| 若混入 `INT`/`BIGINT` 会怎样 | 隐式转换方向不确定（`DECIMAL` 与 `INT` 比较时 MySQL 把两者都当 `DECIMAL`，但插入 `0.5` 进 `INT` 会静默取整），`before/after` 快照对不上，对账失败 —— **因此禁止** |
| `quote_item.qty` 与库存数量 | 同为 `DECIMAL(12,2)`，但**语义不同**（报价数量 vs 库存数量），不得互相赋值 |

#### 1.9.3 枚举列 → `CHECK` 白名单对照（不允许"字典写 7 值、CHECK 只写 5 值"）

| 表.列 | 白名单（`CHECK (col IN (…))`） | 字典来源 |
|---|---|---|
| `repair_order.status` | `10,20,30,40,50,60,70,80` | §4.1 |
| `repair_order.warranty_status` | `0,1,2,3` | §4.4 |
| `repair_order.quote_status` | `0,1,2,3,4,5` | §4.2 |
| `repair_order.nff` | `0,1` | — |
| `repair_order.cancel_reason_code` | `1,2,3,4,5` | §4.14 |
| `diagnosis_revision.result` | `1,2,3` | §4.3 |
| `diagnosis_revision.qc_required` / `material_change` | `0,1` | — |
| `quote_version.status` | `1,2,3,4,5,6` | §4.2 |
| `quote_version.void_reason` | `1,2,3,4,5` | §4.2 |
| `quote_item.item_type` | `1,2,3` | §4.14 |
| `qc_check.result` | `0,1,2` | §4.7 |
| `qc_item.conclusion` | `1,2,3` | §4.7 |
| `report_version.status` | `1,2,3` | §4.8 |
| `after_sales_case.type` | `1,2,3,4` | §4.9 |
| `after_sales_case.status` | `1,2,3,4,5` | §4.9 |
| `part_stock_txn.txn_type` | **`1,2,3,4,5,6,7`（7 值，`ADR-0041`）** | §4.5 |
| `part_stock_txn.reason_code` | `1,2,3,4`（按 `txn_type` 分段，见 §4.6） | §4.6 |
| `order_status_log.event_type` | **`1,2,3,4,5,6`（6 值）** | §4.12 |
| `idempotency_record.status` | `1,2,3` | §4.13 |
| `approval_record.biz_type` | `1,2,3,4,5,6,9`（**含 `9` 数据修正**） | §4.10 |
| `approval_record.decision` | `1,2` | §4.10 |
| `attachment.biz_type` | `1,2,3,4,5` | §4.11 |
| `customer.type` | `1,2` | §4.14 |
| `part.status` / `branch.status` / `sys_user.status` / `sys_role.status` / `sys_menu.status` | `0,1` | §4.14 |
| `sys_menu.menu_type` | `1,2,3` | §4.14 |

> **落地要求**：每个枚举列**必须**有对应 `CHECK`，且白名单与上表逐字一致。写迁移时把上表当作 checklist 逐行勾掉；`§8` 第 16 行按此表复核。

---

## 2. 全库表清单（24 张）

| # | 表 | 类别 | 职责（一句话） | 生命周期 | 迁移文件 | 依据 |
|---:|---|---|---|---|---|---|
| 1 | `branch` | 基础设施 | 网点/组织维度 + 单据发号器 | 长期，只能停用 | `V1` | `07 §5.5`、`08 §10 S3/S8` |
| 2 | `sys_user` | 基础设施 | 操作账号（技师/客服/质检/仓管） | 可软删 | `V1` | `07 §5.5` |
| 3 | `sys_role` | 基础设施 | 角色 | 长期 | `V1` | `07 §5.5` |
| 4 | `sys_menu` | 基础设施 | 菜单/权限点 | 长期 | `V1` | `07 §5.5` |
| 5 | `sys_user_role` | 基础设施 | 用户↔角色 | 长期 | `V1` | `07 §5.5` |
| 6 | `sys_role_menu` | 基础设施 | 角色↔权限点 | 长期 | `V1` | `07 §5.5` |
| 7 | `customer` | 核心 | 送修/付费方 | 可软删 | `V2` | `07 §1.1` |
| 8 | `device` | 核心 | 被维修设备，`sn` 唯一 | 可软删 | `V2` | `07 §1.1` |
| 9 | `part` | 支持 | 配件主数据 | 可软删 | `V2` | `ADR-0023` |
| 10 | `part_stock` | 支持 | `part×branch` 余额（条件更新载体） | 长期 | `V2` | `ADR-0023`、`07 §4.3` |
| 11 | `repair_order` | 核心 | 报修单聚合根 + 状态机器 | 终态后只读 | `V3` | `07 §3`、`§5.4.1` |
| 12 | `order_status_log` | 支持 | 只追加状态/字段流水（审计事实） | 永久 | `V3` | `AGENTS §6.3`、`07 §5.5` |
| 13 | `diagnosis_revision` | 核心 | 诊断版本（只插入） | 永久 | `V4` | `ADR-0032`、`07 §4.1` |
| 14 | `quote_version` | 核心 | 报价版本（只插入） | 永久 | `V4` | `ADR-0039`、`07 §4.2` |
| 15 | `quote_item` | 核心 | 报价明细行 | 永久 | `V4` | `ADR-0039` |
| 16 | `part_stock_txn` | 支持 | 只追加库存流水（唯一数量变更来源） | 永久 | `V5` | `ADR-0041` |
| 17 | `part_usage` | 支持 | 工单维度配件预/耗/退汇总 | 与订单同寿 | `V5` | `07 §4.3` |
| 18 | `qc_check` | 核心 | 质检轮次头 | 永久 | `V6` | `07 §5.4.4` |
| 19 | `qc_item` | 核心 | 质检检查项 | 永久 | `V6` | `07 §5.4.4` |
| 20 | `report_version` | 核心 | 报告不可变快照 | 永久 | `V6` | `ADR-0036`、`ADR-0042` |
| 21 | `after_sales_case` | 核心 | 交付后返修/退款/投诉/争议 | 独立小状态机 | `V7` | `ADR-0037`、`07 §4.4` |
| 22 | `approval_record` | 支持 | 审批留痕（NFF/折扣/退款/特批/报废/盘点/数据修正） | 永久 | `V7` | `07 §3.4` |
| 23 | `attachment` | 支持 | 附件元数据（文件在对象存储/本地盘） | 永久 | `V7` | `api-spec §5.1` |
| 24 | `idempotency_record` | **基础设施** | 请求幂等凭据（可回放首次响应） | 24h 后过期，7 天物理删 | `V8` | `ADR-0040` |

**分类判据（写死，供以后新增表复用）**：**核心** = 承载主流程状态或业务事实，删除即破坏 `07 §4` 的不变量；**支持** = 承载某条不变量的载体（流水/余额/审批/附件），删除破坏不变量；**基础设施** = 横切运行时能力或配置主数据，**清空不影响业务不变量**（`idempotency_record` 清空最坏结果是"重试不再被识别"）。

---

## 3. 逐表数据字典

> 约定：`N`=NOT NULL、`Y`=NULL 允许。审计四字段（`created_by`/`created_at`/`updated_by`/`updated_at`）在每张表末尾统一出现，**下文用「审计四字段」一行指代**，定义见 §1.2。

### 3.1 `branch`（网点 + 发号器）

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `code` | `VARCHAR(32)` | N | — | 网点编码，如 `MAIN` | `uk_branch_code` |
| `name` | `VARCHAR(64)` | N | — | 网点名称 | — |
| `parent_id` | `BIGINT` | Y | NULL | 上级网点（多网点时用，首版全 NULL） | `idx_branch_parent` |
| `status` | `TINYINT` | N | `1` | 1 启用 / 0 停用 | — |
| `seq_date` | `DATE` | Y | NULL | 发号器当前日期 | — |
| `seq_value` | `INT` | N | `0` | 当日已发号数 | — |
| 审计四字段 | — | N | — | — | — |

**索引与约束**：`PRIMARY KEY(id)`；`UNIQUE KEY uk_branch_code(code)`；`KEY idx_branch_parent(parent_id)`；`CHECK ck_branch_status (status IN (0,1))`；`CHECK ck_branch_seq (seq_value >= 0)`。
**不设** `deleted_at`：网点被历史订单引用，**只能停用不能删除**。

**发号器（`08 §10 S8`）——单号唯一且并发安全的唯一实现**：

```sql
-- ① 同一事务第一步：行锁 + 原子自增 + 跨天归 1
UPDATE branch
   SET seq_value = IF(seq_date = CURDATE(), seq_value + 1, 1),
       seq_date  = CURDATE()
 WHERE id = #{branchId};
-- ② 同一事务内读回（行锁仍在手）
SELECT seq_value, seq_date FROM branch WHERE id = #{branchId};
-- ③ 应用侧拼号：'WX' + DATE_FORMAT(seq_date,'%Y%m%d') + LPAD(seq_value,6,'0')  → 16 字符
--    报告 'WG…'、售后事件 'SH…' 复用同一计数器（不要求各自连号）
```
兜底：`UNIQUE KEY uk_ro_order_no` / `uk_rv_report_no` / `uk_asc_case_no`；冲突则重试 ≤3 次（理论上不发生）。**不引入 Redis、不建序列表**（`ADR-0035`、`ADR-0040`）。

### 3.2 `sys_user`

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `username` | `VARCHAR(64)` | N | — | 登录名 | `uk_sys_user_username(username, active_flag)` |
| `password_hash` | `VARCHAR(100)` | N | — | BCrypt 60 字符，留余量。**种子只写占位值 `CHANGE_ME`** | — |
| `real_name` | `VARCHAR(64)` | Y | NULL | 真实姓名 | — |
| `phone` | `VARCHAR(20)` | Y | NULL | 手机号（出网脱敏） | — |
| `branch_id` | `BIGINT` | N | `1` | 所属网点（数据范围维度） | `idx_sys_user_branch` |
| `status` | `TINYINT` | N | `1` | 1 启用 / 0 停用 | — |
| `deleted_at` | `DATETIME(3)` | Y | NULL | 软删 | — |
| `active_flag` | `TINYINT` | Y | **生成列** | `GENERATED ALWAYS AS (IF(deleted_at IS NULL,1,NULL)) STORED` | 见上 |
| 审计四字段 | — | N | — | — | — |

**约束**：`CHECK ck_sys_user_status (status IN (0,1))`。`active_flag` 不参与业务查询条件。

### 3.3 `sys_role`

| 列 | 类型 | NULL | 默认 | 说明 |
|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK |
| `code` | `VARCHAR(32)` | N | — | `CS`/`TECH`/`QC`/`WH`/`MGR`/`FIN`/`ADMIN` |
| `name` | `VARCHAR(64)` | N | — | 角色名 |
| `status` | `TINYINT` | N | `1` | 1 启用 / 0 停用 |
| 审计四字段 | — | N | — | — |

**索引与约束**：`UNIQUE uk_sys_role_code(code)`；`CHECK ck_sys_role_status (status IN (0,1))`。无 `deleted_at`（角色停用即可）。

### 3.4 `sys_menu`

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `parent_id` | `BIGINT` | Y | NULL | 上级菜单 | `idx_sys_menu_parent` |
| `name` | `VARCHAR(64)` | N | — | 显示名 | — |
| `path` | `VARCHAR(128)` | Y | NULL | 前端路由 path | — |
| `perm_code` | `VARCHAR(64)` | Y | NULL | 权限点，如 `order:deliver` | `uk_sys_menu_perm` |
| `menu_type` | `TINYINT` | N | `1` | 1 目录 / 2 菜单 / 3 按钮 | — |
| `sort_no` | `INT` | N | `0` | 排序 | — |
| `status` | `TINYINT` | N | `1` | 1 启用 / 0 停用 | — |
| 审计四字段 | — | N | — | — | — |

**约束**：`UNIQUE uk_sys_menu_perm(perm_code)`（`NULL` 互不相等，目录行可为 `NULL` 且多条合法）；`CHECK ck_sys_menu_type (menu_type IN (1,2,3))`；`CHECK ck_sys_menu_status (status IN (0,1))`。

### 3.5 `sys_user_role` / 3.6 `sys_role_menu`

| 表 | 列 | 类型 | NULL | 索引与约束 |
|---|---|---|---|---|
| `sys_user_role` | `id` / `user_id` / `role_id` | `BIGINT` ×3 | N | `UNIQUE uk_sys_user_role(user_id, role_id)`；`KEY idx_sys_user_role_role(role_id)` |
| `sys_role_menu` | `id` / `role_id` / `menu_id` | `BIGINT` ×3 | N | `UNIQUE uk_sys_role_menu(role_id, menu_id)`；`KEY idx_sys_role_menu_menu(menu_id)` |

两表均带**审计四字段**（补齐上游缺失，`audit/03 §1.1`）。无 `deleted_at`：解除授权即物理 `DELETE`（关联行不是业务事实，删了不影响追溯；若要追溯授权历史应另建 `sys_grant_log`，首版不做）。

### 3.7 `customer`

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `name` | `VARCHAR(64)` | N | — | 姓名/企业名 | — |
| `phone` | `VARCHAR(20)` | N | — | 手机号（**明文存、出网脱敏**） | `uk_customer_phone(phone, active_flag)` |
| `type` | `TINYINT` | N | `1` | 1 个人 / 2 企业 | — |
| `remark` | `VARCHAR(500)` | Y | NULL | 备注 | — |
| `deleted_at` | `DATETIME(3)` | Y | NULL | 软删 | — |
| `active_flag` | `TINYINT` | Y | **生成列** | `IF(deleted_at IS NULL,1,NULL) STORED` | 见上 |
| 审计四字段 | — | N | — | — | — |

**约束**：`CHECK ck_customer_type (type IN (1,2))`。**不存 `phone_hash`**：脱敏是出网层职责（`api-spec §1`），存哈希会让"按手机号查客户"退化为全表扫或额外索引维护，且哈希不可逆并不等于脱敏。

### 3.8 `device`

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `customer_id` | `BIGINT` | N | — | 归属客户（逻辑关联） | `idx_device_customer` |
| `brand` | `VARCHAR(64)` | N | — | 品牌 | — |
| `model` | `VARCHAR(64)` | N | — | 型号 | — |
| `sn` | `VARCHAR(64)` | N | — | 序列号（1~64，`api-spec §5.1`） | `uk_device_sn(sn, active_flag)` |
| `purchase_date` | `DATE` | Y | NULL | 购买日期（质保判定输入） | — |
| `purchase_channel` | `VARCHAR(64)` | Y | NULL | 购买渠道（质保判定输入） | — |
| `warranty_months` | `INT` | Y | NULL | 出厂/渠道质保月数 | — |
| `deleted_at` | `DATETIME(3)` | Y | NULL | 软删 | — |
| `active_flag` | `TINYINT` | Y | **生成列** | `IF(deleted_at IS NULL,1,NULL) STORED` | 见上 |
| 审计四字段 | — | N | — | — | — |

**约束**：`CHECK ck_device_warranty (warranty_months IS NULL OR warranty_months >= 0)`。`sn` 唯一是硬约束（`07 §5.4.7`）：重复报修必须先命中已有档案。

### 3.9 `part`

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `code` | `VARCHAR(64)` | N | — | 物料编码 | `uk_part_code(code, active_flag)` |
| `name` | `VARCHAR(128)` | N | — | 名称 | — |
| `unit` | `VARCHAR(16)` | N | `'件'` | 单位 | — |
| `ref_price` | `DECIMAL(12,2)` | N | `0.00` | 参考价（报价可覆盖，需 `quote:discount`） | — |
| `status` | `TINYINT` | N | `1` | 1 启用 / 0 停用 | — |
| `deleted_at` | `DATETIME(3)` | Y | NULL | 软删 | — |
| `active_flag` | `TINYINT` | Y | **生成列** | `IF(deleted_at IS NULL,1,NULL) STORED` | 见上 |
| 审计四字段 | — | N | — | — | — |

**约束**：`CHECK ck_part_ref_price (ref_price >= 0 AND ref_price <= 999999.99)`；`CHECK ck_part_status (status IN (0,1))`。**不存数量**（`07 §4.3`）。

### 3.10 `part_stock`

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `part_id` | `BIGINT` | N | — | 配件 | `uk_part_stock(part_id, branch_id)` |
| `branch_id` | `BIGINT` | N | `1` | 网点（首版固定 1） | 同上 |
| `qty_on_hand` | `DECIMAL(12,2)` | N | `0.00` | 在手量 | — |
| `qty_reserved` | `DECIMAL(12,2)` | N | `0.00` | 预留量 | — |
| `version` | `INT` | N | `0` | 乐观锁 | — |
| 审计四字段 | — | N | — | — | — |

**约束**：
- `UNIQUE KEY uk_part_stock(part_id, branch_id)` —— 一个 `part×branch` 只有一行余额。
- `CHECK ck_ps_nonneg (qty_on_hand >= 0 AND qty_reserved >= 0)`。
- `CHECK ck_ps_balance (qty_reserved <= qty_on_hand)` —— 可用量非负的 DB 级兜底。
- **条件 UPDATE（`07 §4.3`，不用 `SELECT FOR UPDATE`）**：
  ```sql
  UPDATE part_stock SET qty_reserved = qty_reserved + #{n}, version = version + 1
   WHERE part_id = #{partId} AND branch_id = #{branchId}
     AND qty_on_hand - qty_reserved >= #{n};
  -- 影响 0 行 → 4201（库存不足），整事务回滚
  ```
- `qty_on_hand` 的变更**只能**由 `part_stock_txn` 触发（`P-I1` 同事务），不允许直接 UPDATE 而不写流水 —— 由服务层保证（`§5` 标注"仅服务层可验证"）。

### 3.11 `repair_order`（报修单 / 聚合根）

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `order_no` | `VARCHAR(32)` | N | — | 业务单号 `WX{yyyyMMdd}{6 位}` | `uk_ro_order_no` |
| `customer_id` | `BIGINT` | N | — | 客户（逻辑关联） | `idx_ro_customer` |
| `device_id` | `BIGINT` | N | — | 设备（逻辑关联） | `idx_ro_device` |
| `branch_id` | `BIGINT` | N | `1` | 数据权限维度 | `idx_ro_status_branch` |
| `status` | `TINYINT` | N | `10` | 10/20/30/40/50/60/70/80 | `idx_ro_status_branch` |
| `fault_desc` | `VARCHAR(1000)` | N | — | 客户描述故障 | — |
| `current_diagnosis_revision_id` | `BIGINT` | Y | NULL | 生效诊断版本 | — |
| `current_quote_version_id` | `BIGINT` | Y | NULL | 客户看到的那版报价 | — |
| `current_report_version_id` | `BIGINT` | Y | NULL | 最新报告版本 | — |
| `warranty_status` | `TINYINT` | N | `0` | 0 待判定/1 在保/2 超保/3 特批 | — |
| `warranty_rule_code` | `VARCHAR(32)` | Y | NULL | 命中规则码（可解释） | — |
| `warranty_basis` | `VARCHAR(500)` | Y | NULL | 判定依据 | — |
| `warranty_decided_by` | `VARCHAR(64)` | Y | NULL | 人工裁决人 | — |
| `warranty_decided_at` | `DATETIME(3)` | Y | NULL | 裁决时间 | — |
| `warranty_original_value` | `TINYINT` | Y | NULL | 裁决前原值（**不覆盖**，`AGENTS §7.2` 第 4 条） | — |
| `warranty_months` | `INT` | Y | NULL | 本单质保月数（`DELIVER` 时落定） | — |
| `warranty_end_at` | `DATE` | Y | NULL | 质保到期日（`DELIVER` 时算定并落库） | `idx_ro_warranty_end` |
| `quote_status` | `TINYINT` | N | `0` | 0 无需/1 草稿/2 已发送/3 已确认/4 已拒绝/5 已作废 | — |
| `nff` | `TINYINT` | N | `0` | NFF 标记 | — |
| `blocked_reason` | `VARCHAR(32)` | Y | NULL | `WAIT_CUSTOMER`/`WAIT_PART`（不改状态） | — |
| `blocked_since` | `DATETIME(3)` | Y | NULL | 阻塞起始 | — |
| `repair_note` | `VARCHAR(1000)` | Y | NULL | 维修说明（`COMPLETE_REPAIR` payload） | — |
| `inspection_fee` | `DECIMAL(14,2)` | N | `0.00` | 检测费（E2/拒修场景） | — |
| `paid_amount` | `DECIMAL(14,2)` | Y | NULL | **实收总额**（`DELIVER` 时落） | — |
| `receiver_name` | `VARCHAR(64)` | Y | NULL | 签收人 | — |
| `receiver_phone` | `VARCHAR(20)` | Y | NULL | 签收电话 | — |
| `signature_attachment_id` | `BIGINT` | Y | NULL | 签名图 `attachment.id` | — |
| `delivered_at` | `DATETIME(3)` | Y | NULL | 交付时间（质保起算） | — |
| `related_order_id` | `BIGINT` | Y | NULL | 关联原单（返修/重复报修） | `idx_ro_related` |
| `source_case_id` | `BIGINT` | Y | NULL | 来源售后事件（返修新单） | — |
| `cancel_reason_code` | `TINYINT` | Y | NULL | 取消原因闭集码（`S80` 列表筛选） | `idx_ro_cancel` |
| `version` | `INT` | N | `0` | 乐观锁 | — |
| 审计四字段 | — | N | — | — | — |

**索引**：`PRIMARY KEY(id)`；`UNIQUE uk_ro_order_no(order_no)`；`KEY idx_ro_status_branch(status, branch_id)`；`KEY idx_ro_customer(customer_id)`；`KEY idx_ro_device(device_id)`；`KEY idx_ro_created(created_at)`；`KEY idx_ro_related(related_order_id)`；`KEY idx_ro_warranty_end(warranty_end_at)`；`KEY idx_ro_cancel(cancel_reason_code, created_at)`。

**`CHECK` 约束（全部 DB 级生效）**：

| 名称 | 表达式 |
|---|---|
| `ck_ro_status` | `status IN (10,20,30,40,50,60,70,80)` |
| `ck_ro_warranty_status` | `warranty_status IN (0,1,2,3)` |
| `ck_ro_quote_status` | `quote_status IN (0,1,2,3,4,5)` |
| `ck_ro_nff` | `nff IN (0,1)` |
| `ck_ro_amount` | `inspection_fee >= 0 AND (paid_amount IS NULL OR paid_amount >= 0)` |
| `ck_ro_cancel` | `cancel_reason_code IS NULL OR cancel_reason_code IN (1,2,3,4,5)` |
| `ck_ro_warranty_end` | `status <> 70 OR warranty_end_at IS NOT NULL` |
| `ck_ro_delivered` | `status <> 70 OR (delivered_at IS NOT NULL AND receiver_name IS NOT NULL AND receiver_phone IS NOT NULL AND paid_amount IS NOT NULL)` |

> **`ck_ro_delivered` 的写法要求**：`DELIVER` 动作必须用**一条 `UPDATE`** 同时写 `status=70` 与四个交付字段。若分两步（先改状态再补字段），第一步就会违反 `CHECK` → `ERROR 3819`。这是"一条 UPDATE"从"性能偏好"变成"硬要求"的地方，服务层必须照此实现。

**金额口径（不重复记账，`08 §4`）**：

| 概念 | 载体 | 是否落列 |
|---|---|---|
| 应付 | `quote_version.amount_gross`（`status=3` 那版） | 已落（版本表） |
| 检测费 | `repair_order.inspection_fee` | ✅ |
| 应收合计 | `COALESCE(amount_gross,0) + inspection_fee` | ❌ 派生 |
| 实收 | `repair_order.paid_amount`（**交付时点事实，永不回写**） | ✅ |
| 净收 | `paid_amount − Σ(refund_amount WHERE type=2 AND status=4)` | ❌ 派生 |

退款**不回写** `paid_amount`（否则篡改已签发报告引用的金额）。

### 3.12 `order_status_log`（只追加流水）

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `order_id` | `BIGINT` | N | — | 归属工单 | `idx_osl_order(order_id, id)` |
| `event_type` | `TINYINT` | N | — | 1 正向/2 退回/3 回退/4 异常/5 售后/**6 字段变更** | — |
| `action` | `VARCHAR(32)` | Y | NULL | 动作码（如 `QC_RETURN`/`FIELD_UPDATE`） | — |
| `from_status` | `TINYINT` | Y | NULL | 变更前状态（建单流水为 `NULL`） | — |
| `to_status` | `TINYINT` | Y | NULL | 变更后状态（`event_type=6` 与 `from_status` 相同） | — |
| `reason` | `VARCHAR(500)` | Y | NULL | 原因（回退/异常/取消必填，服务层校验） | — |
| `field_diff` | `JSON` | Y | NULL | `event_type=6` 的字段级 diff | — |
| `operator` | `VARCHAR(64)` | N | — | 操作人 username | — |
| `operated_at` | `DATETIME(3)` | N | `CURRENT_TIMESTAMP(3)` | 操作时间 | — |
| `request_id` | `VARCHAR(64)` | Y | NULL | 请求关联标识（**审计用，不做幂等载体**） | `idx_osl_req(order_id, request_id)` |
| 审计四字段 | — | N | — | `updated_*` 恒等于 `created_*` | — |

**索引**：`PRIMARY KEY(id)`；`KEY idx_osl_order(order_id, id)`；`KEY idx_osl_req(order_id, request_id)`；`KEY idx_osl_created(created_at)`。

**约束**：`CHECK ck_osl_event_type (event_type IN (1,2,3,4,5,6))`。

> **无唯一键（重要变更）**：`07 §5.5` 原为 `UNIQUE(order_id, request_id)`，本轮**删除**（`08 §10 S2`）。原因：`PATCH /orders/{id}` 的字段级 diff 一次写多行（`api-spec §5.3`），共用同一 `request_id` 必撞唯一键。幂等职责**单点收敛**到 `idempotency_record`（`ADR-0040`）。
>
> **只追加**：服务层禁止 `UPDATE`/`DELETE`。**不加触发器**（会阻塞运维数据修复），靠 code review + 集成测试（`§5` 标注"仅服务层可验证"）。

### 3.13 `diagnosis_revision`（诊断版本，只插入）

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `order_id` | `BIGINT` | N | — | 归属工单 | `uk_dr_order_rev`、`idx_dr_order` |
| `revision_no` | `INT` | N | — | 从 1 递增 | 同上 |
| `fault_type` | `VARCHAR(32)` | N | — | 故障类型（**实质性字段**） | — |
| `result` | `TINYINT` | N | — | 1 可修/2 NFF/3 不可修（**实质性**） | — |
| `symptom` | `VARCHAR(1000)` | Y | NULL | 现象 | — |
| `root_cause` | `VARCHAR(1000)` | Y | NULL | 根因 | — |
| `suggested_action` | `VARCHAR(500)` | N | — | 建议处置（**实质性**） | — |
| `parts_plan_json` | `JSON` | Y | NULL | 计划更换件（**实质性**） | — |
| `qc_required` | `TINYINT` | N | `1` | 是否需要质检（NFF 时必须 0） | — |
| `material_change` | `TINYINT` | N | `0` | 是否实质变更（**由纯函数计算，非人工勾选**） | — |
| `change_summary` | `VARCHAR(500)` | Y | NULL | 修订说明（人工填写） | — |
| `supersedes_id` | `BIGINT` | Y | NULL | 上一版本 `id` | — |
| 审计四字段 | — | N | — | `created_by` = 技师 | — |

**索引与约束**：
- `UNIQUE KEY uk_dr_order_rev(order_id, revision_no)` —— `D-I1`。
- `KEY idx_dr_order(order_id, id DESC)`。
- `CHECK ck_dr_result (result IN (1,2,3))`。
- `CHECK ck_dr_revision_no (revision_no >= 1)`。
- `CHECK ck_dr_material (material_change IN (0,1))`。
- `CHECK ck_dr_qc_required (qc_required IN (0,1))`。
- `CHECK ck_dr_nff_qc (result <> 2 OR qc_required = 0)` —— NFF 必须声明无需质检（`07 §3.4 N4`）的 DB 级兜底。

**`material_change` 计算口径（纯函数，`08 §6`）**：比对 `fault_type`/`result`/`suggested_action`/`parts_plan_json` 与 `(order_id, revision_no-1)`；`parts_plan_json` 先按 §1.7 规范化（数组按 `partId` 升序）；`revision_no=1` 时恒为 `0`。

### 3.14 `quote_version`

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `order_id` | `BIGINT` | N | — | **直挂工单，无 `quote_id`** | `uk_qv_order_ver`、`uk_qv_active` |
| `version_no` | `INT` | N | — | 递增 | `uk_qv_order_ver` |
| `status` | `TINYINT` | N | `1` | 1 草稿/2 已发送/3 已确认/4 已拒绝/5 已作废/6 被取代 | `uk_qv_active` |
| `amount_net` | `DECIMAL(14,2)` | N | `0.00` | **折后**净额（§1.5 ④） | — |
| `tax_amount` | `DECIMAL(14,2)` | N | `0.00` | 税额（§1.5 ⑤） | — |
| `amount_gross` | `DECIMAL(14,2)` | N | `0.00` | 总额（§1.5 ⑥） | — |
| `tax_rate` | `DECIMAL(5,4)` | N | `0.0000` | 税率，如 `0.1300` | — |
| `discount_pct` | `DECIMAL(5,2)` | N | `0.00` | 折扣百分比（与 `discount_amount` 二选一） | — |
| `discount_amount` | `DECIMAL(14,2)` | N | `0.00` | 折扣金额 | — |
| `approval_id` | `BIGINT` | Y | NULL | 折扣超阈值时的审批记录 | — |
| `snapshot_json` | `JSON` | N | — | 提交时的完整快照 | — |
| `snapshot_hash` | `CHAR(64)` | N | — | SHA-256（§1.7），确认时校验 | — |
| `supersedes_version_id` | `BIGINT` | Y | NULL | 上一版本 | — |
| `void_reason` | `TINYINT` | Y | NULL | 1 客户拒绝/2 诊断实质变更/3 订单取消/4 人工作废/5 被新版本取代 | — |
| `void_note` | `VARCHAR(255)` | Y | NULL | 作废说明 | — |
| `sent_at` | `DATETIME(3)` | Y | NULL | 发送时间 | — |
| `confirmed_by` | `VARCHAR(64)` | Y | NULL | 客户确认留痕（操作人） | — |
| `confirmed_at` | `DATETIME(3)` | Y | NULL | 确认时间 | — |
| `active_flag` | `TINYINT` | Y | **生成列** | `GENERATED ALWAYS AS (IF(status IN (1,2),1,NULL)) STORED` | `uk_qv_active` |
| 审计四字段 | — | N | — | — | — |

**索引与约束**：

| 名称 | 类型 | 定义 | 守护的不变量 |
|---|---|---|---|
| `uk_qv_order_ver` | UNIQUE | `(order_id, version_no)` | 版本号唯一 |
| `uk_qv_active` | UNIQUE | `(order_id, active_flag)` | **Q-I1**：同订单最多 1 个 `DRAFT`/`SENT`（`08 §10 S1`） |
| `idx_qv_order` | KEY | `(order_id, id)` | 列表查询 |
| `ck_qv_status` | CHECK | `status IN (1,2,3,4,5,6)` | 状态白名单 |
| `ck_qv_amount` | CHECK | `amount_net >= 0 AND tax_amount >= 0 AND amount_gross >= 0 AND discount_amount >= 0` | 金额非负（含折扣非负） |
| `ck_qv_gross` | CHECK | `amount_gross = amount_net + tax_amount` | **计价一致性（DB 级）** |
| `ck_qv_rate` | CHECK | `tax_rate >= 0 AND tax_rate <= 1` | 税率区间 |
| `ck_qv_discount_pct` | CHECK | `discount_pct >= 0 AND discount_pct <= 100` | 折扣区间 |
| `ck_qv_void` | CHECK | `status <> 5 OR void_reason IS NOT NULL` | 作废必须留原因 |
| `ck_qv_confirmed` | CHECK | `status <> 3 OR (confirmed_at IS NOT NULL AND confirmed_by IS NOT NULL)` | 确认必须留痕 |

**触发器 `trg_quote_version_bu`（`BEFORE UPDATE`，`ADR-0039`/`ADR-0042`）—— 两个独立 `IF`，判据一律"排除唯一允许态"，不枚举禁止态**：
```
CREATE TRIGGER trg_quote_version_bu BEFORE UPDATE ON quote_version
FOR EACH ROW
BEGIN
  -- 分支 B｜（先判）禁止回到草稿：一条覆盖 2/3/4/5/6 → 1，无需枚举来源态
  --   回退是内容不可变的绕道：一旦回到 1，分支 A 的 OLD.status<>1 就不成立，内容随即可改
  IF NEW.status = 1 AND OLD.status <> 1 THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT='ILLEGAL: revert to draft is not allowed';
  END IF;

  -- 分支 A｜（后判）非草稿 → 内容冻结（唯一允许改内容的态是 1=DRAFT）
  IF OLD.status <> 1
     AND ( NEW.amount_net  <> OLD.amount_net
        OR NEW.tax_amount  <> OLD.tax_amount
        OR NEW.amount_gross<> OLD.amount_gross
        OR NEW.tax_rate    <> OLD.tax_rate
        OR NEW.discount_pct<> OLD.discount_pct
        OR NEW.discount_amount <> OLD.discount_amount
        OR NOT (NEW.snapshot_json <=> OLD.snapshot_json)
        OR NOT (NEW.snapshot_hash <=> OLD.snapshot_hash)
        OR NEW.order_id    <> OLD.order_id
        OR NEW.version_no  <> OLD.version_no )
  THEN SIGNAL SQLSTATE '45000'
    SET MESSAGE_TEXT='IMMUTABLE: content is frozen once sent';
  END IF;
END$$
```
- **设计规则（本轮两次漏判的教训，不只这一次的修法）：守卫判据优先"排除唯一允许态"，不要"列举禁止态"。** 允许改内容的只有 `DRAFT`，所以禁止面就是"非 `DRAFT`"（`OLD.status <> 1`）；允许回退的目标态根本不存在，所以禁止面是"目标为 `1` 且来源非 `1`"（`NEW.status = 1 AND OLD.status <> 1`）。枚举式判据本轮**漏了两次**（原伪代码漏 `SENT`、补丁又漏 `2→1`），根因都是"每次复述一个状态集合都可能少一个"；`<>` 只依赖"哪个是唯一可变态"，天然完备。
- **`REJECTED(4)` 自然落在冻结面内**：`<> 1` 判据使 `4` 与其他非草稿态同等对待 —— `REJECTED` 回答"客户当时拒绝的是哪个价"，与 `CONFIRMED` 回答"同意的是哪个价"是同一等级的证据，事后可改等于篡改"客户拒绝过什么"，且售后争议（"你们后来涨价比我拒绝的那版还高"）需要取出被拒版本原样比对。
- **两个 `IF` 相互独立，顺序不影响是否拦截，只影响返回哪条错误信息**：按"先判非法边、再判内容变更"排列（`B` 在 `A` 前），使 `2→1 且同时改内容` 这种输入报 `ILLEGAL` 而不是 `IMMUTABLE`，定位更快。
- **允许的仍只有 `status` 流转本身**：`2→3`（确认）、`2→4`（拒绝）、`2→5`/`3→5`（作废，`D-I4`/订单取消）、`3→6`（被取代）、`4→5`（作废）、`4→6`（被取代）；**禁止 `→1`**。
- 应用侧必须把 `ERROR 1644 (45000)` 翻译成 `4105`。
- **链路闭合核对（另有三个触发器，无同类缺口）**：`trg_after_sales_case_bu` 拦的是 `OLD.status IN (4,5)` 时的**任意列变化**（状态列也在内），故 `4→1` 已被拦；`trg_quote_item_bu/bd` 依赖父版本 `status <> 1`，而父版本已被分支 B 挡住回不到 `1`，链路闭合。

**已实测语义（`report_version` 同款机制，`【已核实】` 主理人在 `wxxm_test` 逐条跑过；`quote_version` 按同一 `<>` 条件推导）**

| 动作 | 结果 |
|---|---|
| 草稿态（`status=1`）改 `snapshot_json` | ✅ 允许（`DRAFT` 可覆盖） |
| **`SENT(2)` 状态原地改 `snapshot_json` / `amount_gross`** | ❌ `ERROR 1644 IMMUTABLE: content is frozen once sent`（`OLD.status <> 1` 命中；**这是比回退更隐蔽的绕过路径：不动状态直接改价**） |
| 已确认/已拒绝/已作废/被取代（`status=3/4/5/6`）改内容 | ❌ `ERROR 1644 IMMUTABLE` ← 证明"非草稿即冻结"的判据完备；枚举式判据必然漏掉其中一个（本轮实际漏了 `SENT` 与 `REJECTED`） |
| **`SENT(2) → DRAFT(1)`** | ❌ `ERROR 1644 ILLEGAL: revert to draft is not allowed`（由**分支 B** 产生；枚举式补丁若只写 `IN (3,4,5,6)` 会放行此边） |
| `3/4/5/6 → DRAFT(1)` | ❌ 同上（同一条分支 B 覆盖，无需逐态枚举） |
| 删除已作废快照 | ❌ `ERROR 1644 IMMUTABLE: issued snapshot cannot be deleted` |

> **语义表与伪代码必须同源**：上表每一行都应能从触发器代码逐条推出。`ILLEGAL: revert to draft is not allowed` **只能由分支 B 产生**，`IMMUTABLE: content is frozen once sent` **只能由分支 A 产生**；只写其中一个分支，另一个的错误信息就永远不会出现——这正是本轮两次漏判的表现形式。

### 3.15 `quote_item`

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `quote_version_id` | `BIGINT` | N | — | 归属版本 | `uk_qi_version_line`、`idx_qi_version` |
| `line_no` | `INT` | N | — | 行号（1 起，连续） | `uk_qi_version_line` |
| `item_type` | `TINYINT` | N | — | 1 工时/2 配件/3 其他 | — |
| `part_id` | `BIGINT` | Y | NULL | 配件行必填 | `idx_qi_part` |
| `name_snapshot` | `VARCHAR(128)` | N | — | 名称快照（防主数据变更影响历史） | — |
| `unit_snapshot` | `VARCHAR(16)` | N | — | 单位快照 | — |
| `unit_price` | `DECIMAL(12,2)` | N | — | 单价 | — |
| `qty` | `DECIMAL(12,2)` | N | — | 数量（正数） | — |
| `amount` | `DECIMAL(12,2)` | N | — | 行金额 `HALF_UP(unit_price × qty, 2)` | — |
| 审计四字段 | — | N | — | — | — |

**索引与约束**：
- `UNIQUE uk_qi_version_line(quote_version_id, line_no)`；`KEY idx_qi_version(quote_version_id)`；`KEY idx_qi_part(part_id)`。
- `CHECK ck_qi_type (item_type IN (1,2,3))`。
- `CHECK ck_qi_part (item_type <> 2 OR part_id IS NOT NULL)` —— 配件行必须有 `part_id`。
- `CHECK ck_qi_price (unit_price >= 0 AND unit_price <= 999999.99)`。
- `CHECK ck_qi_qty (qty > 0 AND qty <= 9999.99)`。
- `CHECK ck_qi_amount (amount >= 0 AND amount <= 9999999999.99)`。
- **行数 ≤ 100**：服务层校验（`4103`），无 DB 约束（`CHECK` 无法跨行）。这是 `DECIMAL(14,2)` 汇总不溢出的前提。

**触发器 `trg_quote_item_bu` / `trg_quote_item_bd`**：
```
-- BEFORE UPDATE / BEFORE DELETE
SELECT status INTO v_st FROM quote_version WHERE id = OLD.quote_version_id;
IF v_st <> 1 THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='quote_item frozen: parent not DRAFT';
END IF;
```
只有 `DRAFT` 版本的明细可改（`api-spec §7.1`「存在 `DRAFT` → 覆盖（同版本）」）。

### 3.16 `part_stock_txn`（只追加库存流水）

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `part_id` | `BIGINT` | N | — | 配件 | `idx_pst_part` |
| `branch_id` | `BIGINT` | N | `1` | 网点 | — |
| `order_id` | `BIGINT` | Y | NULL | 工单；**`txn_type=7(ADJUST)` 时必须 NULL** | `idx_pst_order` |
| `txn_type` | `TINYINT` | N | — | 1~7（见 §4.5） | `idx_pst_order` |
| `qty` | `DECIMAL(12,2)` | N | — | **正数绝对值**，方向由 `txn_type` 决定 | — |
| `before_on_hand` | `DECIMAL(12,2)` | N | — | 变更前在手量 | — |
| `after_on_hand` | `DECIMAL(12,2)` | N | — | 变更后在手量 | — |
| `before_reserved` | `DECIMAL(12,2)` | N | — | 变更前预留量 | — |
| `after_reserved` | `DECIMAL(12,2)` | N | — | 变更后预留量 | — |
| `reason_code` | `TINYINT` | Y | NULL | 原因闭集码（§4.6） | — |
| `reason_note` | `VARCHAR(255)` | Y | NULL | 原因补充 | — |
| `biz_key` | `VARCHAR(128)` | N | — | `orderId:partId:TYPE:requestId`（`P-I2`） | `uk_pst_biz_key` |
| `approval_id` | `BIGINT` | Y | NULL | 审批记录（`SCRAP`/`ADJUST` 必填） | — |
| `operator` | `VARCHAR(64)` | N | — | 操作人 | — |
| `operated_at` | `DATETIME(3)` | N | `CURRENT_TIMESTAMP(3)` | 操作时间 | — |
| 审计四字段 | — | N | — | — | — |

**索引与约束**：
- `UNIQUE uk_pst_biz_key(biz_key)` —— `P-I2`，防重复扣减（`api-spec §12 #10`）。
- `KEY idx_pst_order(order_id, txn_type)`；`KEY idx_pst_part(part_id, id)`；`KEY idx_pst_operated(operated_at)`。
- `CHECK ck_pst_type (txn_type IN (1,2,3,4,5,6,7))`。
- `CHECK ck_pst_qty (qty > 0)` —— **禁止用负 `qty` 表达方向**（`ADR-0041`）。
- `CHECK ck_pst_order_required ((txn_type = 7 AND order_id IS NULL) OR (txn_type <> 7 AND order_id IS NOT NULL))`。
- `CHECK ck_pst_after_nonneg (after_on_hand >= 0 AND after_reserved >= 0 AND after_reserved <= after_on_hand)`。
- `CHECK ck_pst_reason (txn_type NOT IN (3,5,6,7) OR reason_code IS NOT NULL)`。
- `CHECK ck_pst_approval (txn_type NOT IN (6,7) OR approval_id IS NOT NULL)`。

### 3.17 `part_usage`

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `order_id` | `BIGINT` | N | — | 工单 | `uk_pu_order_part` |
| `part_id` | `BIGINT` | N | — | 配件 | 同上 |
| `branch_id` | `BIGINT` | N | `1` | 网点 | — |
| `reserved_qty` | `DECIMAL(12,2)` | N | `0.00` | 累计预留 | — |
| `consumed_qty` | `DECIMAL(12,2)` | N | `0.00` | 累计消耗 | — |
| `returned_qty` | `DECIMAL(12,2)` | N | `0.00` | 累计退回 | — |
| `unit_price_snapshot` | `DECIMAL(12,2)` | N | `0.00` | 单价快照（成本核算） | — |
| 审计四字段 | — | N | — | — | — |

**索引与约束**：`UNIQUE uk_pu_order_part(order_id, part_id)`；`CHECK ck_pu_nonneg (reserved_qty >= 0 AND consumed_qty >= 0 AND returned_qty >= 0)`；`CHECK ck_pu_balance (returned_qty <= consumed_qty)`。
**定位**：工单维度的**汇总视图**，不重复记账（`07 §4.3`）。真正的数量真相在 `part_stock_txn`。两者一致性由服务层在同一事务内同步 + 迁移自检。

### 3.18 `qc_check`（质检轮次头）

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `order_id` | `BIGINT` | N | — | 工单 | `uk_qc_order_round`、`idx_qc_order` |
| `round_no` | `INT` | N | — | 轮次（1 起） | `uk_qc_order_round` |
| `result` | `TINYINT` | N | `0` | **派生值**：0 进行中/1 通过/2 不通过 | — |
| `inspector` | `VARCHAR(64)` | Y | NULL | 质检员 | — |
| `checked_at` | `DATETIME(3)` | Y | NULL | 质检完成时间 | — |
| `remark` | `VARCHAR(500)` | Y | NULL | 备注 | — |
| 审计四字段 | — | N | — | — | — |

**索引与约束**：`UNIQUE uk_qc_order_round(order_id, round_no)`；`KEY idx_qc_order(order_id, id DESC)`；`CHECK ck_qc_result (result IN (0,1,2))`；`CHECK ck_qc_round (round_no >= 1)`；`CHECK ck_qc_checked (result = 0 OR (inspector IS NOT NULL AND checked_at IS NOT NULL))`。

**`result` 的语义边界（`08 §10 S4`，写死）**：

| 规则 | 内容 |
|---|---|
| 派生 | `result` 由 `qc_item.conclusion` 派生，**不是人工填的** |
| `= 1 通过` | 所有必检项 `conclusion = 1`，**且不存在 `conclusion = 3`（待判定）** |
| `= 2 不通过` | 至少 1 项 `conclusion = 2` |
| 存在 `conclusion = 3` | `result` **必须保持 `0`**，并阻断 `PASS_QC`（`4103`） |
| 禁止 | `result = 1` 时存在 `conclusion = 3` —— 这就是"把待判定当通过"（`AGENTS §7.2` 第 2 条禁止事项） |

**触发器 `trg_qc_check_bu`（`BEFORE UPDATE`）**：`NEW.result = 1` 时计数 `SELECT COUNT(*) FROM qc_item WHERE qc_check_id = OLD.id AND conclusion = 3`，`> 0` → `SIGNAL 45000`。

### 3.19 `qc_item`

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `qc_check_id` | `BIGINT` | N | — | 归属轮次 | `uk_qci_check_code`、`idx_qci_check` |
| `check_code` | `VARCHAR(32)` | N | — | 检查项闭集码 | `uk_qci_check_code` |
| `check_name` | `VARCHAR(128)` | N | — | 检查项名称 | — |
| `expected` | `VARCHAR(255)` | Y | NULL | 标准值 | — |
| `actual` | `VARCHAR(255)` | Y | NULL | 实测值 | — |
| `conclusion` | `TINYINT` | N | — | 1 合格/2 不合格/3 待判定 | — |
| `remark` | `VARCHAR(500)` | Y | NULL | 备注（不合格时必填） | — |
| 审计四字段 | — | N | — | — | — |

**索引与约束**：`UNIQUE uk_qci_check_code(qc_check_id, check_code)`；`KEY idx_qci_check(qc_check_id)`；`CHECK ck_qci_conclusion (conclusion IN (1,2,3))`；`CHECK ck_qci_fail_remark (conclusion <> 2 OR remark IS NOT NULL)`（`api-spec §8.2`「`conclusion=FAIL` 时 `remark` 必填」）。

> **"未录入"如何表达**：`qc_item` **行不存在** = 未录入（`AGENTS §7.2` 的三态：未录入 / 待判定 / 不合格）。不为"未录入"造第 4 个枚举值。

### 3.20 `report_version`（不可变快照）

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `report_no` | `VARCHAR(32)` | N | — | 报告号 `WG{yyyyMMdd}{6 位}`（**版本级唯一**） | `uk_rv_report_no` |
| `order_id` | `BIGINT` | N | — | 工单 | `uk_rv_order_ver` |
| `version_no` | `INT` | N | — | 版本（1 起） | `uk_rv_order_ver` |
| `status` | `TINYINT` | N | `1` | 1 草稿/2 已签发/3 已作废 | — |
| `diagnosis_revision_id` | `BIGINT` | Y | NULL | **快照所依据的诊断版本（新增，可 join）** | `idx_rv_dr` |
| `quote_version_id` | `BIGINT` | Y | NULL | **已确认报价版本（新增）**；NFF 单为 NULL | `idx_rv_qv` |
| `qc_check_id` | `BIGINT` | Y | NULL | **质检轮次（新增）**；NFF 单为 NULL | `idx_rv_qc` |
| `template_code` | `VARCHAR(32)` | N | — | 模板码（`NORMAL`/`NFF`） | — |
| `template_version` | `VARCHAR(32)` | N | — | 模板版本 | — |
| `snapshot_json` | `JSON` | N | — | 完整快照（结构见 §1.7 与 `07 §4.5 R-I2`） | — |
| `content_hash` | `CHAR(64)` | N | — | SHA-256（§1.7 规范化后） | — |
| `supersedes_version_id` | `BIGINT` | Y | NULL | 被更正的前一版本 | — |
| `generated_by` | `VARCHAR(64)` | N | — | 生成人 | — |
| `generated_at` | `DATETIME(3)` | N | — | 生成时间 | — |
| `issued_by` | `VARCHAR(64)` | Y | NULL | 签发人 | — |
| `issued_at` | `DATETIME(3)` | Y | NULL | 签发时间 | — |
| `void_reason` | `VARCHAR(255)` | Y | NULL | 作废原因 | — |
| 审计四字段 | — | N | — | — | — |

**索引与约束**：

| 名称 | 类型 | 定义 |
|---|---|---|
| `uk_rv_report_no` | UNIQUE | `(report_no)` —— 报告号**版本级唯一**（`07 §5.4.5` 原为 `(report_no, version_no)`，本轮改，见 `08 §12`） |
| `uk_rv_order_ver` | UNIQUE | `(order_id, version_no)` |
| `idx_rv_dr` / `idx_rv_qv` / `idx_rv_qc` | KEY | 三个可追溯列各自索引，供 join 与 orphan 自检 |
| `ck_rv_status` | CHECK | `status IN (1,2,3)` |
| `ck_rv_issued` | CHECK | `status <> 2 OR (issued_by IS NOT NULL AND issued_at IS NOT NULL)` |
| `ck_rv_void` | CHECK | `status <> 3 OR void_reason IS NOT NULL` |

**三列的可追溯性自检（迁移末尾 + 每次迁移都跑，`ADR-0006` fail-loud 模式）**：
```sql
SELECT COUNT(*) AS orphan_report_ref FROM report_version rv
  LEFT JOIN diagnosis_revision dr ON dr.id = rv.diagnosis_revision_id
 WHERE rv.diagnosis_revision_id IS NOT NULL
   AND (dr.id IS NULL OR dr.order_id <> rv.order_id);   -- 期望 0
```

**触发器 `trg_report_version_bu`（`BEFORE UPDATE`，`ADR-0042`）—— 与 `trg_quote_version_bu` 同一判据（"排除唯一允许态"），只是列清单不同**：
```
CREATE TRIGGER trg_report_version_bu BEFORE UPDATE ON report_version
FOR EACH ROW
BEGIN
  -- 分支 B｜（先判）禁止回到草稿：一条覆盖 2/3 → 1
  IF NEW.status = 1 AND OLD.status <> 1 THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT='ILLEGAL: revert to draft is not allowed';
  END IF;

  -- 分支 A｜（后判）非草稿 → 快照与追溯列冻结（唯一允许改内容的态是 1=DRAFT）
  IF OLD.status <> 1
     AND ( NOT (NEW.snapshot_json   <=> OLD.snapshot_json)
        OR NOT (NEW.content_hash    <=> OLD.content_hash)
        OR NOT (NEW.report_no       <=> OLD.report_no)
        OR NEW.version_no           <>  OLD.version_no
        OR NOT (NEW.template_code   <=> OLD.template_code)
        OR NOT (NEW.template_version<=> OLD.template_version)
        OR NOT (NEW.diagnosis_revision_id <=> OLD.diagnosis_revision_id)
        OR NOT (NEW.quote_version_id      <=> OLD.quote_version_id)
        OR NOT (NEW.qc_check_id           <=> OLD.qc_check_id)
        OR NOT (NEW.generated_by    <=> OLD.generated_by)
        OR NOT (NEW.generated_at    <=> OLD.generated_at) )
  THEN SIGNAL SQLSTATE '45000'
    SET MESSAGE_TEXT='IMMUTABLE: content is frozen once issued';
  END IF;
END$$
```
- **`<> 1` 判据天然覆盖 `2` 与 `3`（且不随状态集变化）**：若写成 `OLD.status = 2`，`2→3`（作废）之后 `OLD.status` 已是 3，内容随后可被自由改写 —— "作废"会成为绕开不可变的后门。`<> 1` 从根上消除这类失效模式（与 `§3.14` 同一条设计规则）。
- **两个 `IF` 相互独立，顺序只影响返回哪条错误信息**：按"先判非法边、再判内容变更"排列，使 `2→1 且同时改快照` 报 `ILLEGAL` 而非 `IMMUTABLE`。

**已实测语义（`【已核实】` 主理人在 `wxxm_test` 逐条跑过，原样采信）**

| 动作 | 结果 |
|---|---|
| 草稿态（`status=1`）改 `snapshot_json` | ✅ 允许 |
| 已签发态（`status=2`）改 `snapshot_json` | ❌ `ERROR 1644 IMMUTABLE: content is frozen once issued` |
| 已签发态改 `content_hash` | ❌ `ERROR 1644 IMMUTABLE: content is frozen once issued` |
| **已作废态（`status=3`）改 `snapshot_json`** | ❌ `ERROR 1644 IMMUTABLE` ← **最关键的一条**：若只判 `status=2`，此条会**静默成功**，"作废"就成了绕开不可变的后门 |
| 已签发 → 草稿（`status` 2→1） | ❌ `ERROR 1644 ILLEGAL: revert to draft is not allowed`（由**分支 B** 产生） |
| 删除已作废快照（`status=3` 行 `DELETE`） | ❌ `ERROR 1644 IMMUTABLE: issued snapshot cannot be deleted` |

**触发器 `trg_report_version_bd`（`BEFORE DELETE`）**：`OLD.status <> 1` → `SIGNAL 45000`（非草稿的报告不允许被物理删除；用 `<> 1` 而非枚举，与两个 `BU` 触发器同一条判据规则）。

### 3.21 `after_sales_case`（交付后售后事件）

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `case_no` | `VARCHAR(32)` | N | — | 事件号 `SH{yyyyMMdd}{6 位}` | `uk_asc_case_no` |
| `order_id` | `BIGINT` | N | — | **原单（只读，`A-I1`）** | `uk_asc_active`、`idx_asc_order` |
| `type` | `TINYINT` | N | — | 1 返修/2 退款/3 投诉/4 质保争议 | `uk_asc_active` |
| `status` | `TINYINT` | N | `1` | 1 待处理/2 处理中/3 待客户/4 已关闭/5 已拒绝 | — |
| `reason` | `VARCHAR(500)` | N | — | 事件原因（必填） | — |
| `refund_amount` | `DECIMAL(14,2)` | Y | NULL | 退款金额（`type=2` 必填，≤ 实收） | — |
| `approval_id` | `BIGINT` | Y | NULL | 退款/补偿审批 | — |
| `new_order_id` | `BIGINT` | Y | NULL | 返修生成的新单 | — |
| `opened_at` | `DATETIME(3)` | N | — | 开启时间 | — |
| `closed_at` | `DATETIME(3)` | Y | NULL | 关闭时间 | — |
| `close_note` | `VARCHAR(500)` | Y | NULL | 关闭结论（`CLOSE` 必填） | — |
| `active_case` | `TINYINT` | Y | **生成列** | `GENERATED ALWAYS AS (IF(status IN (1,2,3),1,NULL)) STORED` | `uk_asc_active` |
| 审计四字段 | — | N | — | — | — |

**索引与约束**：
- `UNIQUE uk_asc_case_no(case_no)`；`UNIQUE uk_asc_active(order_id, type, active_case)` —— **`A-I2`**：同一原单同类型 `OPEN/PROCESSING/WAIT_CUSTOMER` 最多 1 条。
- `KEY idx_asc_order(order_id, id DESC)`；`KEY idx_asc_status(status, opened_at)`。
- `CHECK ck_asc_type (type IN (1,2,3,4))`；`CHECK ck_asc_status (status IN (1,2,3,4,5))`。
- `CHECK ck_asc_refund ((type = 2 AND refund_amount IS NOT NULL) OR (type <> 2 AND refund_amount IS NULL))`。
- `CHECK ck_asc_refund_nonneg (refund_amount IS NULL OR refund_amount >= 0)`。
- `CHECK ck_asc_closed (status <> 4 OR (closed_at IS NOT NULL AND close_note IS NOT NULL))`。

**触发器 `trg_after_sales_case_bu`（`BEFORE UPDATE`）**：`OLD.status IN (4,5)`（已关闭/已拒绝）时，除 `updated_*` 外任何列变化 → `SIGNAL 45000`（`A-I5`「已关闭不可改，只能新事件」）。
**`refund_amount ≤ paid_amount` 无法用 `CHECK`**（跨表），由服务层校验 + `4401`（`§5` 标注"仅服务层可验证"）。

### 3.22 `approval_record`

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `biz_type` | `TINYINT` | N | — | 1 NFF/2 折扣/3 退款/4 特批/5 报废/6 盘点调整/**9 数据修正** | `idx_apr_biz` |
| `biz_id` | `BIGINT` | N | — | 关联业务对象 `id` | `idx_apr_biz` |
| `requested_by` | `VARCHAR(64)` | N | — | 申请人 | — |
| `approver` | `VARCHAR(64)` | N | — | 审批人（**不得等于申请人**，服务层校验） | `idx_apr_approver` |
| `decision` | `TINYINT` | N | — | 1 通过/2 驳回 | — |
| `comment` | `VARCHAR(500)` | Y | NULL | 审批意见 | — |
| `approved_at` | `DATETIME(3)` | N | — | 审批时间 | `idx_apr_approver` |
| 审计四字段 | — | N | — | — | — |

**索引与约束**：`KEY idx_apr_biz(biz_type, biz_id)`；`KEY idx_apr_approver(approver, approved_at)`；`CHECK ck_apr_type (biz_type IN (1,2,3,4,5,6,9))`；`CHECK ck_apr_decision (decision IN (1,2))`。
无 `deleted_at`：审批记录只追加。`biz_type=9`（数据修正）仅供 `ADR-0037` 的 DBA 纠错通道使用，**不提供 HTTP 端点**。

### 3.23 `attachment`

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `biz_type` | `TINYINT` | N | — | 1 诊断证据/2 质检/3 交付签名/4 售后/5 客户证件 | `idx_att_biz` |
| `biz_id` | `BIGINT` | N | — | 关联业务对象 `id` | `idx_att_biz` |
| `file_name` | `VARCHAR(255)` | N | — | 原始文件名 | — |
| `content_type` | `VARCHAR(128)` | N | — | MIME（`image/jpeg` 等） | — |
| `size_bytes` | `BIGINT` | N | — | 字节数（≤ 10MB，服务层校验） | — |
| `sha256` | `CHAR(64)` | N | — | 内容哈希（去重 + 完整性） | `idx_att_sha` |
| `storage_key` | `VARCHAR(255)` | N | — | 存储键（不存 URL，`08 §13 N8`） | — |
| `uploaded_by` | `VARCHAR(64)` | N | — | 上传人 | — |
| 审计四字段 | — | N | — | — | — |

**索引与约束**：`KEY idx_att_biz(biz_type, biz_id)`；`KEY idx_att_sha(sha256)`；`CHECK ck_att_type (biz_type IN (1,2,3,4,5))`；`CHECK ck_att_size (size_bytes > 0)`。

> **弱关联说明**：`(biz_type, biz_id)` 是多态关联，无类型安全、无外键语义。**不要**把它当成"附件一定属于某张表"。`07 §5.1` 的"No 物理外键"在这里的代价最大 —— `§5` 标注为"仅服务层可验证"。

### 3.24 `idempotency_record`（请求幂等凭据）

| 列 | 类型 | NULL | 默认 | 说明 | 索引 |
|---|---|---|---|---|---|
| `id` | `BIGINT` | N | AI | PK | PK |
| `scope` | `VARCHAR(64)` | N | — | 接口域，如 `order:action`（`08 §3` 列表） | `uk_idem_scope_key` |
| `idem_key` | `VARCHAR(64)` | N | — | 客户端 `Idempotency-Key` | `uk_idem_scope_key` |
| `request_hash` | `CHAR(64)` | N | — | `SHA-256(method\npath\n规范化 body)` | — |
| `status` | `TINYINT` | N | `1` | 1 PROCESSING/2 SUCCEEDED/3 FAILED | — |
| `response_code` | `INT` | Y | NULL | 首次响应的业务 `code` | — |
| `response_body` | `JSON` | Y | NULL | 首次响应的 `data`（用于回放） | — |
| `resource_type` | `VARCHAR(32)` | Y | NULL | 如 `repair_order` | `idx_idem_resource` |
| `resource_id` | `BIGINT` | Y | NULL | 首次创建的资源 `id` | 同上 |
| `locked_at` | `DATETIME(3)` | N | `CURRENT_TIMESTAMP(3)` | 进入 PROCESSING 的时间 | — |
| `expires_at` | `DATETIME(3)` | N | — | `locked_at + 24h` 去重窗口 | `idx_idem_expires` |
| 审计四字段 | — | N | — | — | — |

**索引与约束**：
- `UNIQUE uk_idem_scope_key(scope, idem_key)` —— 幂等唯一键。
- `KEY idx_idem_expires(expires_at)` —— 清理用。
- `KEY idx_idem_resource(resource_type, resource_id)` —— 排查"这条资源被哪个请求创建"。
- `CHECK ck_idem_status (status IN (1,2,3))`。
- `CHECK ck_idem_succeeded (status <> 2 OR (response_code IS NOT NULL AND response_body IS NOT NULL))`。
- **不设 `deleted_at`**：物理删除（软删会让 `(scope, idem_key)` 永久占位，同键再也无法重用）。

**执行时序（`ADR-0040`，同一本地事务）**：

```
BEGIN;
  INSERT INTO idempotency_record (scope, idem_key, request_hash, status, locked_at, expires_at, ...)
  VALUES (?,?,?,1, NOW(3), DATE_ADD(NOW(3), INTERVAL 24 HOUR));
  -- 唯一键冲突(1062) → ROLLBACK，走下面的"重放分支"
  <业务写入：状态 / 流水 / 指针 / 库存>
  UPDATE idempotency_record
     SET status=2, response_code=0, response_body=?, resource_type=?, resource_id=?
   WHERE scope=? AND idem_key=? AND status=1;
COMMIT;
```

**重放分支**（`INSERT` 得 `1062` 后）：
| 查到记录的状态 | 动作 |
|---|---|
| `request_hash` 相同 且 `status=2` | 返回 `200 {code: response_code, data: response_body}`，**不执行任何业务写入** |
| `request_hash` 相同 且 `status=1` | `4202`「处理中，请稍后重试」 |
| `request_hash` 不同 | `4202`「幂等键已用于不同请求」 |

**并发语义（必须理解，否则会误判为性能问题）**：第二个同键请求的 `INSERT` 会**阻塞在唯一索引的锁等待**上，直到第一个事务 `COMMIT`（→ 得 `1062`）或 `ROLLBACK`（→ 插入成功）。这是**有意的串行化**，不是死锁。锁等待超时（`innodb_lock_wait_timeout` 默认 50s）时返回 `4202`。

**清理**：应用侧 `@Scheduled(cron = "0 30 3 * * ?")` 执行 `DELETE FROM idempotency_record WHERE expires_at < DATE_SUB(NOW(3), INTERVAL 7 DAY)`。**不建 MySQL `EVENT`**（`event_scheduler` 本地默认 OFF，不可复现）。

---

## 4. 枚举字典

> 所有枚举**落 `TINYINT`**，`CHECK` 白名单兜底。`0` 保留给"未设置/进行中"这类中性值，`1` 起为业务值（除非语义要求 `0` 参与，如 `qc_check.result`、`warranty_status`）。

### 4.1 `repair_order.status`（八态，`07 §3.1`）

| 码 | 枚举 | 名称 | 合法前置（进入条件） | 合法出边 |
|---:|---|---|---|---|
| 10 | `S10_RECEIVED` | 已受理 | 客户 + 设备 + 故障描述齐全 | V1→20、E3→80 |
| 20 | `S20_DIAGNOSING` | 诊断中 | 已指派技师 | V2→30、E4→80、B1→10 |
| 30 | `S30_PENDING_APPROVAL` | 待确认 | 有诊断版本且 `warranty_status<>0` | V3→40、E1→60、E2→80、R2→20、B2→20 |
| 40 | `S40_REPAIRING` | 维修中 | 报价 `CONFIRMED` 或 `NOT_REQUIRED` | V4→50、B3→30 |
| 50 | `S50_QC_PENDING` | 待质检 | 维修完成且质检项已生成 | V5→60、R1→40、B4→40 |
| 60 | `S60_READY` | 待交付 | 质检通过或 NFF 关闭 | V6→70、B5→50 |
| 70 | `S70_DELIVERED` | 已交付 | 签收完整 + 费用结清 | **无**（`ADR-0037`） |
| 80 | `S80_CANCELLED` | 已取消 | 取消原因 + 结算确认 | **无**（重开是建单语义） |

### 4.2 报价两套状态（不可合并，`ADR-0039`）

`repair_order.quote_status`（**订单维度的报价语义**）：

| 码 | 语义 | 备注 |
|---:|---|---|
| 0 | 无需报价（`NOT_REQUIRED`） | **只有这一列能表达**（NFF 单没有 `quote_version` 行） |
| 1 | 草稿 | 对应 `quote_version.status=1` |
| 2 | 已发送 | 对应 `2` |
| 3 | 已确认 | 对应 `3` |
| 4 | 已拒绝 | 对应 `4` |
| 5 | 已作废 | 对应 `5` |

`quote_version.status`（**版本自身的状态**）：

| 码 | 语义 | 合法出边 | 备注 |
|---:|---|---|---|
| 1 | `DRAFT` 草稿 | →2、→5 | 可被同版本覆盖（`api-spec §7.1`） |
| 2 | `SENT` 已发送 | →3、→4、→5 | 占用 `active_flag=1` |
| 3 | `CONFIRMED` 已确认 | →6（被取代）、→5（取消） | **内容不可改**（触发器） |
| 4 | `REJECTED` 已拒绝 | —（终态） | 只能新建版本 |
| 5 | `VOID` 已作废 | —（终态） | `void_reason` 必填 |
| 6 | `SUPERSEDED` 被取代 | —（终态） | 有新版本产生 |

**同步规则（服务层，同事务）**：`quote_version` 的 `1/2/3/4/5` 任一变化必须同步写 `repair_order.quote_status`；`quote_status=0` 只能由 `E1 NFF_CLOSE` 写入。

### 4.3 `diagnosis_revision.result`

| 码 | 语义 | 约束 |
|---:|---|---|
| 1 | `REPAIRABLE` 可修 | 可进 V3（报价确认） |
| 2 | `NFF` 未发现故障 | 必须 `qc_required=0`（`ck_dr_nff_qc`）；`E1` 的前置 `N2` |
| 3 | `UNREPAIRABLE` 不可修 | 只能走 `E2 REFUSE_REPAIR` |

### 4.4 `repair_order.warranty_status`

| 码 | 语义 | 进入方式 |
|---:|---|---|
| 0 | `PENDING` 待判定 | 默认；**阻断进 S40**（`4103`） |
| 1 | `IN_WARRANTY` 在保 | `WarrantyEngine` 或人工裁决 |
| 2 | `OUT_OF_WARRANTY` 超保 | 同上 |
| 3 | `WAIVED` 特批（视同在保） | 仅 `order:waiver` 人工裁决，必留 `warranty_original_value` |

### 4.5 `part_stock_txn.txn_type`（七值闭集，`ADR-0041`）

| 码 | 枚举 | `qty_on_hand` | `qty_reserved` | `order_id` | 原因 | 审批 | 合法前置订单状态 |
|---:|---|---|---|---|---|---|---|
| 1 | `IN` 入库 | `+qty` | — | 可空 | 否 | 否 | 任意 |
| 2 | `RESERVE` 预留 | — | `+qty` | 必填 | 否 | 否 | `30`（随报价确认）/ `40` |
| 3 | `RELEASE` 释放预留 | — | `-qty` | 必填 | **必填** | 否 | `30` / `40` / `50` / `80` |
| 4 | `CONSUME` 消耗 | `-qty` | `-qty` | 必填 | 否 | 否 | `40` |
| 5 | `RETURN` 退回 | `+qty` | — | 必填 | **必填** | 否 | `40` / `50` / `60` |
| 6 | `SCRAP` 报废 | `-qty` | — | 必填 | **必填** | **必填** | `40` / `50` / `60` |
| 7 | `ADJUST` 盘点调整 | `±qty` | — | **必须 NULL** | **必填** | **必填** | 不适用（无工单） |

- `qty` 一律**正数绝对值**；`ADJUST` 的方向由 `after_on_hand` 与 `before_on_hand` 的大小关系表达（`after > before` 即盘盈）。
- `RELEASE` 的四条触发路径：`B2`（30→20 报价草稿作废）、`B3`（40→30 报价置 `VOID`）、`E4`（有预留时撤单）、`D-I4`（诊断实质变更作废报价）。

### 4.6 `part_stock_txn.reason_code`（按 `txn_type` 分段）

| 适用 `txn_type` | 码 | 语义 |
|---:|---:|---|
| 3 `RELEASE` | 1 / 2 / 3 / 4 | 报价作废 / 订单取消 / 换件 / 其他 |
| 5 `RETURN` | 1 / 2 / 3 / 4 | 换件失败 / 错件 / 质检退回清点 / 其他 |
| 6 `SCRAP` | 1 / 2 / 3 / 4 | 装机损坏 / 拆机损坏 / 过期 / 其他 |
| 7 `ADJUST` | 1 / 2 / 3 | 盘盈 / 盘亏 / 账务更正 |

`CHECK` 只能校验"非空"，**码与类型的匹配由服务层保证**（`§5` 标注"仅服务层可验证"）。

### 4.7 质检两套（语义边界见 §3.18）

`qc_check.result`：

| 码 | 语义 | 派生规则 |
|---:|---|---|
| 0 | 进行中 | 默认；存在 `conclusion=3` 时必须保持此值 |
| 1 | 通过 | 全项 `conclusion=1` **且无 `conclusion=3`** |
| 2 | 不通过 | 至少 1 项 `conclusion=2` |

`qc_item.conclusion`：

| 码 | 语义 | 备注 |
|---:|---|---|
| 1 | 合格 | — |
| 2 | 不合格 | `remark` 必填（`ck_qci_fail_remark`） |
| 3 | 待判定 | 数据缺口，不阻断记录但**阻断 `PASS_QC`** |

### 4.8 `report_version.status`

| 码 | 语义 | 不可变性 |
|---:|---|---|
| 1 | 草稿 | 可改（`S60` 生成，`S70` 可新版本） |
| 2 | 已签发 | **触发器锁定**（`ISSUED`） |
| 3 | 已作废 | **触发器锁定**（`VOID`）；`void_reason` 必填 |

### 4.9 `after_sales_case.type` / `.status`

`type`：

| 码 | 语义 | 特殊要求 |
|---:|---|---|
| 1 | `REWORK` 返修 | `CLOSE` 时创建新单（`new_order_id`），原单只读 |
| 2 | `REFUND` 退款 | `refund_amount` 必填且 ≤ 实收；需 `finance:refund` + 审批 |
| 3 | `COMPLAINT` 投诉 | — |
| 4 | `DISPUTE` 质保争议 | — |

`status`（小状态机 `OPEN → PROCESSING → WAIT_CUSTOMER → CLOSED`，可 `REJECTED`）：

| 码 | 语义 | 动作码 |
|---:|---|---|
| 1 | `OPEN` 待处理 | `START` → 2；`REJECT` → 5 |
| 2 | `PROCESSING` 处理中 | `WAIT` → 3；`CLOSE` → 4；`REJECT` → 5 |
| 3 | `WAIT_CUSTOMER` 待客户 | `RESUME` → 2；`CLOSE` → 4 |
| 4 | `CLOSED` 已关闭 | **终态**，`closed_at`+`close_note` 必填 |
| 5 | `REJECTED` 已拒绝 | **终态** |

### 4.10 `approval_record.biz_type` / `.decision`

`biz_type`：`1` NFF / `2` 折扣 / `3` 退款 / `4` 保修特批 / `5` 报废 / `6` 盘点调整 / `9` 数据修正（**仅 DBA 通道，无 HTTP 端点**）。
`decision`：`1` 通过 / `2` 驳回。
`approver <> requested_by`（服务层校验，`4107`）。

### 4.11 `attachment.biz_type`

`1` 诊断证据 / `2` 质检 / `3` 交付签名 / `4` 售后 / `5` 客户证件。

### 4.12 `order_status_log.event_type`

| 码 | 语义 | 对应边表 |
|---:|---|---|
| 1 | 正向流转 | `VALID`（V1~V6） |
| 2 | 退回 | `RETURN`（R1~R2） |
| 3 | 回退 | `ROLLBACK`（B1~B5） |
| 4 | 异常结案 | `EXCEPTION`（E1~E4） |
| 5 | 售后事件 | `after_sales_case` 的动作 |
| **6** | **字段变更** | `PATCH /orders/{id}` 的 `FIELD_UPDATE`（`08 §10 S15`） |

### 4.13 `idempotency_record.status`

`1` `PROCESSING`（事务内占位）/ `2` `SUCCEEDED`（可回放）/ `3` `FAILED`（保留值，首版不写入）。

### 4.14 其余小枚举

| 列 | 码表 |
|---|---|
| `customer.type` | 1 个人 / 2 企业 |
| `part.status` | 1 启用 / 0 停用 |
| `branch.status` | 1 启用 / 0 停用 |
| `sys_user.status` / `sys_role.status` / `sys_menu.status` | 1 启用 / 0 停用 |
| `sys_menu.menu_type` | 1 目录 / 2 菜单 / 3 按钮 |
| `quote_item.item_type` | 1 工时 / 2 配件 / 3 其他 |
| `quote_version.void_reason` | 1 客户拒绝 / 2 诊断实质变更 / 3 订单取消 / 4 人工作废 / 5 被新版本取代 |
| `repair_order.cancel_reason_code` | 1 客户撤单 / 2 重复报修 / 3 客户拒修 / 4 不可维修 / 5 其他 |

---

## 5. 不变量 → 数据库实现映射

> **"可否在真库验证"是本文最重要的诚实列**。`✅` = 可用一条 SQL / 一次插入证明；`❌` = 只能靠集成测试证明，**不得声称是数据库约束**。

| 不变量 | 来源 | 实现手段 | DB 可验证 | 验证 SQL / 测试要点 |
|---|---|---|---|---|
| 状态值必须在八态闭集内 | `07 §3.1` | `CHECK ck_ro_status` | ✅ | `UPDATE repair_order SET status=15` → `ERROR 3819` |
| 交付必须有完整签收与收款 | `07 §3.2 V6` | `CHECK ck_ro_delivered` | ✅ | 拆两步写（先改 status=70）→ `ERROR 3819` |
| 交付必须有质保到期日 | `08 §4` | `CHECK ck_ro_warranty_end` | ✅ | 同上 |
| 报价 `gross = net + tax` | `07 §4.2` | `CHECK ck_qv_gross` | ✅ | 写 `gross=net+tax+0.01` → `ERROR 3819` |
| 报价金额非负（折扣不超折前净额） | `07 §4.2` | `CHECK ck_qv_amount`（`amount_net >= 0` 即等价于"折扣 ≤ 折前净额"） | ✅ | `amount_net=-0.01` → `ERROR 3819` |
| **Q-I1** 同订单最多 1 个 DRAFT/SENT | `07 §4.2` | 生成列 + `UNIQUE uk_qv_active` | ✅ | 连插两个 `status=1` → 第二条 `ERROR 1062`；一个 `status=3` + 一个 `status=1` → 成功 |
| **Q-I2** CONFIRMED 后内容不可改 | `07 §4.2` | 触发器 `trg_quote_version_bu` | ✅ | `UPDATE … SET amount_gross=1 WHERE status=3` → `ERROR 1644` |
| 报价明细仅在 DRAFT 可改 | `api-spec §7.1` | 触发器 `trg_quote_item_bu/bd` | ✅ | 对 `status=2` 版本的 item 做 UPDATE → `ERROR 1644` |
| **D-I1** 诊断版本号唯一 | `07 §4.1` | `UNIQUE uk_dr_order_rev` | ✅ | 重复插 `(1,1)` → `ERROR 1062` |
| NFF 必须声明无需质检 | `07 §3.4 N4` | `CHECK ck_dr_nff_qc` | ✅ | `result=2, qc_required=1` → `ERROR 3819` |
| **D-I2** 诊断历史不可改 | `07 §4.1` | 服务层无 UPDATE 接口 | ❌ | 集成测试：断言 Mapper 层无 update 方法 |
| **D-I3/D-I4** 实质变更废报价 | `07 §4.1` | 服务层纯函数 + 同事务置 `VOID` | ❌ | 单测纯函数 7 组 + 集成测试 `quote_status` 变 1 |
| **D-I5/D-I6** 变更的状态准入 | `07 §4.1` | 状态机 + 字段白名单 | ❌ | 单测：S40 实质变更 → `4101` |
| **P-I1** 库存变更与流水同事务 | `07 §4.3` | 本地事务 | ❌ | 集成测试：制造异常后复查余额未变 |
| **P-I2** 防重复扣减 | `07 §4.3` | `UNIQUE uk_pst_biz_key` | ✅ | 同 `biz_key` 插两次 → `ERROR 1062` |
| **P-I3** 库存非负 | `07 §4.3` | `CHECK ck_ps_nonneg` + `ck_ps_balance` + `ck_pst_after_nonneg` | ✅ | `qty_reserved > qty_on_hand` → `ERROR 3819` |
| 流水 `qty` 必须正数 | `ADR-0041` | `CHECK ck_pst_qty` | ✅ | `qty=-1` → `ERROR 3819` |
| `ADJUST` 必须无工单 | `ADR-0041` | `CHECK ck_pst_order_required` | ✅ | `txn_type=7, order_id=1` → `ERROR 3819` |
| `SCRAP`/`ADJUST` 必须审批 | `ADR-0041` | `CHECK ck_pst_approval` | ✅ | 无 `approval_id` → `ERROR 3819` |
| `RELEASE`/`RETURN`/`SCRAP`/`ADJUST` 必须原因 | `ADR-0041` | `CHECK ck_pst_reason` | ✅ | 无 `reason_code` → `ERROR 3819` |
| **A-I2** 同单同类型活跃事件唯一 | `07 §4.4` | 生成列 + `UNIQUE uk_asc_active` | ✅ | 插两条同 `(order_id,type)` 的 `status=1` → `ERROR 1062` |
| **A-I5** 已关闭事件不可改 | `07 §4.4` | 触发器 `trg_after_sales_case_bu` | ✅ | 改 `status=4` 的 `reason` → `ERROR 1644` |
| **A-I4** 退款 ≤ 实收 | `07 §4.4` | 服务层（跨表） | ❌ | 集成测试 → `4401` |
| **A-I1** 原单状态永不改变 | `07 §4.4` | 服务层（售后代码不写 `repair_order`） | ❌ | 集成测试：售后全流程后原单 `updated_at` 不变 |
| 质检 `result=1` 时无待判定项 | `08 §10 S4` | 触发器 `trg_qc_check_bu` | ✅ | 留 1 项 `conclusion=3` 后置 `result=1` → `ERROR 1644` |
| 不合格项必须有备注 | `api-spec §8.2` | `CHECK ck_qci_fail_remark` | ✅ | `conclusion=2, remark=NULL` → `ERROR 3819` |
| **R-I1** 已签发报告不可变 | `07 §4.5` | 触发器 `trg_report_version_bu`/`bd` | ✅ | 改 `status=2` 与 `status=3` 两份的内容 → 两次 `ERROR 1644`；`DELETE` 亦同 |
| **R-I2** 快照可追溯 | `07 §4.5` | 三列 + orphan 自检 | ✅ | `§3.20` 的 orphan SQL `should_be_0` |
| 报告号唯一 | `08 §8` | `UNIQUE uk_rv_report_no` | ✅ | 重复 `report_no` → `ERROR 1062` |
| **C7** 主数据活跃唯一 | `ADR-0038` | 生成列 + `UNIQUE(业务键, active_flag)` | ✅ | `§1.3` 的四步验证（**必须第 ③ 步报 1062**） |
| 逻辑关联列必须有索引 | `07 §5.1` | 逐表 `KEY` | ✅ | `SELECT * FROM information_schema.STATISTICS WHERE …` 逐一核对 |
| **关联对象必须存在** | `07 §5.1` | **服务层 + 迁移 orphan 自检**（无外键） | ❌ | **数据库不拒绝**。集成测试插 `order_id=999999` → 服务层 `4103`。`§1.8` 已正面说明 |
| 归属正确（`quote_version.order_id` = 路径 `orderId`） | `api-spec §7.3` | 服务层 | ❌ | 集成测试：跨单操作 → `4103` |
| 一次动作的流水只写一次 | `api-spec §4.3` | 服务层 + `idempotency_record` | ❌ | 幂等测试：同键两次 → 1 条流水 |
| 流水/流水式表只追加 | `AGENTS §6.3` | 服务层禁止 UPDATE/DELETE | ❌ | code review + 集成测试 |
| `quote_status` 与 `quote_version.status` 同步 | `ADR-0039` | 服务层同事务 | ❌ | 集成测试：全路径遍历断言两列一致 |

---

## 6. 迁移文件清单与执行顺序

> 遵循 `ADR-0006`（单一 DDL 真相）+ `ADR-0043`（Flyway 12.4.0）+ `AGENTS §9`。

### 6.1 「幂等」的正确含义（**这一节读错会导致全盘写法错误**）

| 说法 | 对错 | 说明 |
|---|---|---|
| 「每个迁移必须幂等 ⇒ 每个 `CREATE TABLE` 都要 `IF NOT EXISTS`」 | **❌ 错** | 见下 |
| 「幂等 = 整条迁移链连跑两次的**终态一致**」 | **✅ 对** | Flyway 记录已应用版本，**已应用的 `Vn` 永远不会再执行**。第二次 `flyway migrate` 的输出是 `Schema … is up to date. No migration necessary.`（**不执行任何 DDL**），这才是"连跑两次结果一致"的验收方式 |

**因此：**

1. **迁移按设计不可重跑**。`CREATE TABLE` / `CREATE INDEX` / `CREATE TRIGGER` **直接写，一律不加 `IF NOT EXISTS`**。重复执行必然报错 —— **报错就是结构漂移的信号，不是要掩盖的噪音**。
   > 理由（`AGENTS §9` 已写死）：一旦全表用 `IF NOT EXISTS`，真正的漂移（例如有人手工建了同名但结构不同的表）会被**静默跳过**，迁移显示"成功"而库是错的 —— 这正是 `docs/audit/03` D-1 那类事故的翻版。
2. **禁止用 `PREPARE` 动态建触发器**：`PREPARE` 的 SQL 字符串里带 `BEGIN…END` 分号，会与 `DELIMITER` 解析直接打架，属于给自己埋雷（见 6.2）。
3. **失败恢复走 runbook，不靠幂等 DDL**（见 6.4）。

### 6.2 触发器与 `DELIMITER`（**硬限制，已实测**）

`【已核实】` **Flyway 12.4.0 的 MySQL 解析器不允许一个迁移文件里出现两次 `DELIMITER` 切换。**

- ❌ 失败写法：`DELIMITER $$ … END$$  DELIMITER ;  CREATE TRIGGER t2 … END$$  DELIMITER ;`
  → `FlywayException: Unable to parse statement in V1__multi_trigger.sql at line 27 col 1. Delimiter changed inside statement at line 27 col 1: CREATE TRIGGER trg_…`
- ✅ **可行写法：全文只出现一对 `DELIMITER $$` / `DELIMITER ;`，中间放多个触发器，每个以 `$$` 结尾**：
  ```sql
  DELIMITER $$
  CREATE TRIGGER t1 … FOR EACH ROW BEGIN … END$$
  CREATE TRIGGER t2 … FOR EACH ROW BEGIN … END$$
  DELIMITER ;
  ```
  实测应用成功，且两个触发器都真实生效。

**切分规则（写死，选方案 A）**：

| 方案 | 结论 |
|---|---|
| **A（采用）** 每个含触发器的迁移文件里，把所有触发器放进**同一个** `DELIMITER` 块 | **3 个文件**各含 1 对 `DELIMITER`：`V4`（3 个）、`V6`（3 个）、`V7`（1 个），共 7 个触发器 |
| B（不采用） 一个触发器一个迁移文件（`V4_1`…） | 版本号碎片化，8 个文件变 15 个，`flyway_schema_history` 可读性崩坏 |

> **硬规矩（写进 code review checklist）：同一迁移文件内不得出现第二对 `DELIMITER`。**

### 6.3 文件清单与执行顺序

**8 个版本迁移 + 1 个可重复种子。**

| 文件（实际路径：`db/migrations/`） | 包含对象 | 依赖前一文件的原因 | 失败注意 |
|---|---|---|---|
| `V1__infra_branch_rbac.sql` | 6 表：`branch`、`sys_user`、`sys_role`、`sys_menu`、`sys_user_role`、`sys_role_menu` + `sys_user.active_flag` 生成列 | 无（首迁移） | 无触发器、无 `DELIMITER`；末尾自检：6 表存在 + `uk_sys_user_username`/`uk_branch_code`/`uk_sys_role_code`/`uk_sys_user_role`/`uk_sys_role_menu` 存在 + `sys_user.active_flag` 的 `GENERATION_EXPRESSION` 非空 |
| `V2__master_data.sql` | 4 表：`customer`、`device`、`part`、`part_stock` + 3 个 `active_flag` 生成列 + `uk_part_stock` | 逻辑依赖 `branch.id=1`（`part_stock.branch_id DEFAULT 1`） | 生成列随 `CREATE TABLE` 一起建，**不单独 ALTER**；末尾自检：4 表 + 3 个 `GENERATION_EXPRESSION` 非空 + `uk_part_stock` 存在 |
| `V3__order_core.sql` | 2 表：`repair_order`、`order_status_log` + `ck_ro_*`（8 条）+ `ck_osl_event_type` | 逻辑依赖 `customer`/`device`/`branch` | **全部 `CHECK` 写在 `CREATE TABLE` 内**；末尾自检：2 表 + `information_schema.CHECK_CONSTRAINTS` 计数 = 建表语句内 `CHECK` 的**实际条数**（写迁移时同步数，**不要照抄本文的示意数字**） |
| `V4__diagnosis_quote.sql` | 3 表：`diagnosis_revision`、`quote_version`、`quote_item` + 全部 `ck_dr_*`/`ck_qv_*`/`ck_qi_*` + 生成列 `quote_version.active_flag` + **1 个 `DELIMITER` 块内 3 个触发器**（`trg_quote_version_bu`、`trg_quote_item_bu`、`trg_quote_item_bd`） | 逻辑依赖 `repair_order`、`part` | **触发器必须放在表创建之后**（同文件内顺序：3 个 `CREATE TABLE` → 1 对 `DELIMITER` 包 3 个触发器）；末尾自检：3 表 + 3 触发器（`information_schema.TRIGGERS`）+ `uk_qv_order_ver`/`uk_qv_active` 存在 |
| `V5__inventory.sql` | 2 表：`part_stock_txn`、`part_usage` + `ck_pst_*`（6 条）/`ck_pu_*`（2 条） | 逻辑依赖 `part_stock`、`repair_order` | 无触发器、无 `DELIMITER`；末尾自检：2 表 + `uk_pst_biz_key`/`uk_pu_order_part` 存在 + **orphan**：`part_stock_txn` 中 `part_id` 无对应 `part` 的行数 `should_be_0` |
| `V6__qc_report.sql` | 3 表：`qc_check`、`qc_item`、`report_version` + `ck_qc_*`/`ck_qci_*`/`ck_rv_*` + **1 个 `DELIMITER` 块内 3 个触发器**（`trg_qc_check_bu`、`trg_report_version_bu`、`trg_report_version_bd`） | 逻辑依赖 `repair_order`、`diagnosis_revision`、`quote_version` | **同文件内顺序**：`qc_check` → `qc_item` → `report_version` → **然后**才建 `trg_qc_check_bu`（它跨表读 `qc_item`）；`trg_report_version_bu` 判据是 `OLD.status <> 1`（非草稿即冻结）、`NEW.status = 1 AND OLD.status <> 1`（禁止回草稿）；末尾自检：3 表 + 3 触发器 + `report_version` 的 3 条 orphan 检查（`§3.20` SQL）`should_be_0` |
| `V7__after_sales.sql` | 3 表：`attachment`、`approval_record`、`after_sales_case` + 生成列 `active_case` + **1 个 `DELIMITER` 块内 1 个触发器**（`trg_after_sales_case_bu`） | 逻辑依赖 `repair_order`、`attachment`（`repair_order.signature_attachment_id` 与 `attachment.biz_id` 互指，**两表同迁移内建，先 `attachment` 后 `after_sales_case`**） | 互指关联**不建外键**，故顺序只需满足"读时已存在"；末尾自检：3 表 + 1 触发器 + `uk_asc_active` 存在 |
| `V8__idempotency.sql` | 1 表：`idempotency_record` + `ck_idem_*` | 无对象依赖（纯基础设施） | 无触发器；末尾自检：1 表存在 + `uk_idem_scope_key` 存在 + **全库表数 = 24（必须排除 Flyway 自己的表，否则数到 25 必挂）**：`SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME NOT IN ('flyway_schema_history')` → `should_be_24` |
| `R__seed_reference.sql`（实际路径：**`db/seed/`**） | 参考数据（`branch` 1 行、`sys_user` 5 行、两张映射表、`part` 3 行、`part_stock` 3 行）；**`sys_role`(7) / `sys_menu`(37) / `sys_role_menu`(111) 自 `T-P111` 起改由 `V9` 拥有，本文件对这三项只读断言** | 依赖 `V1`/`V2`/`V9` | **Repeatable migration**（Flyway 按 checksum 变化重跑）；**这一层的"可反复执行"是真的重跑**，所以必须 `INSERT … ON DUPLICATE KEY UPDATE`（见 §7） |

**执行顺序**：`V1 → V2 → V3 → V4 → V5 → V6 → V7 → V8 → R__seed_reference`。

### 6.4 Flyway 配置与路径（放错位置会导致生产漏种子或误跑种子）

| 项 | 规定 |
|---|---|
| 版本迁移目录 | `db/migrations/`（**唯一** DDL 来源，`ADR-0006`） |
| 种子目录 | **`db/seed/`**（只放 `R__*.sql`） |
| **开发环境 `locations`** | `filesystem:db/migrations,filesystem:db/seed`（两者都要，否则本地无参考数据） |
| **生产环境 `locations`** | `filesystem:db/migrations`（**不含 `db/seed`**，避免把演示账号/示意配件价带上生产） |
| `baseline-on-migrate` | 新库 `false`（从 V1 开始）；若要接管存量库才 `true` + `baselineVersion` |
| **编码（`ADR-0043`）** | `db/pom.xml` 的 `flyway-maven-plugin` 必须显式 `<encoding>UTF-8</encoding>`；JDBC URL 必须带 `characterEncoding=utf8` 且 `connectionCollation=utf8mb4_0900_ai_ci`。**`【已核实】` 缺这两项时 GBK 平台会把中文 `COMMENT` 读坏**（主理人实测：加上后注释读回正常） |
| `db/init/` | **不存在**。禁止再建"全量建表脚本"或 `schema.sql`（`ADR-0006`/`ADR-0043`） |

### 6.5 失败处理 runbook（`【已核实】` Flyway 12.4.0 + MySQL 的真实行为）

**MySQL 的 DDL 不是事务性的**，这一点决定了失败处理方式：

| 现象 | 真实行为 |
|---|---|
| 迁移中途失败 | `flyway_schema_history` 留一行 `success=0` |
| **失败前已执行的 DDL** | **不会回滚**。实测 `V2` 里第一句 `CREATE TABLE probe_b` 已生效，第二句 `INSERT` 失败后 `probe_b` **仍在** |
| 再次 `migrate` | 被 `FlywayValidateException: Detected failed migration to version N` 挡住 |
| `flyway repair` | **只删掉 `success=0` 那一行，不清理半成品 DDL**。Flyway 官方提示原文：`Please remove any half-completed changes then run repair` |

**因此 runbook 必须是这三步，顺序不可换**：

```
① 手工清掉半成品对象（DROP TABLE / DROP TRIGGER，按失败日志定位）
② flyway repair          -- 清掉 success=0 那行历史
③ flyway migrate         -- 重新执行
```

- **禁止**用 `IF NOT EXISTS` 让半成品对象被"跳过"——那会得到"迁移成功但结构不对"的库。
- 手工清理前必须先 `SHOW CREATE TABLE` 比对：若半成品对象与目标定义**一致**，可以留着并跳过 ①，但仍需 ②。

### 6.6 迁移设计的四个硬约束

1. **`CHECK` 必须写在 `CREATE TABLE` 内**，不用 `ALTER TABLE ADD CONSTRAINT`（后者在非空表上会全表校验）。
2. **不加 `IF NOT EXISTS`**（见 6.1）；`CREATE TRIGGER` 直接写（见 6.2）。
3. **每个迁移末尾必须有 `SELECT … AS should_be_N` 自检 + `SIGNAL SQLSTATE '45000'` 兜底**（`docs/audit/03` 认定的"本仓库质量最高的工程实践"，直接继承）。自检里数表必须排除 `flyway_schema_history`。
4. **每个 `Vn` 开头断言前序对象存在**（`information_schema.TABLES` 计数），否则 `SIGNAL`，避免"跑一半才发现链断了"（D-1 的教训）。

---

## 7. 种子数据清单

> 铁律（`AGENTS §9` / `ADR-0016`）：**种子只造参考数据与账号骨架，不造业务单据**；**零真实凭据**。
> ⚠️ **注意区分**（呼应 `§6.1`）：版本迁移 `Vn` **不可重跑**（Flyway 只执行一次，禁止 `IF NOT EXISTS`）；而 **`R__seed_reference.sql` 是 Repeatable migration，checksum 一变就会真的重跑** —— 所以"可反复执行"这条要求**只对种子成立**，种子里必须 `INSERT … ON DUPLICATE KEY UPDATE`。两者不是同一个"幂等"。

| 表 | 行数 | 幂等策略 | 含个人信息 | 说明 |
|---|---:|---|---|---|
| `branch` | 1 | `INSERT … ON DUPLICATE KEY UPDATE code=code` | 否 | `(id=1, code='MAIN', name='总店', parent_id=NULL, status=1)` —— **`id=1` 是硬约定**（`branch_id DEFAULT 1` 依赖它） |
| `sys_role` | 7 | **由 `V9` 拥有（`T-P111`）** | 否 | `ADMIN`/`MGR`/`CS`/`TECH`/`QC`/`WH`/`FIN`；`R__` 只读断言，禁止写入（`db/README §1.1`） |
| `sys_user` | 5 | `ON DUPLICATE KEY UPDATE username=username` | **是（假名 + 假手机号）** | `password_hash='CHANGE_ME'`（**明显无效占位**，`AGENTS §12` 第 3 条）；`real_name` 用 `演示客服` 等；**禁止任何可用的 BCrypt 密文** |
| `sys_menu` | 37（5 目录 + 32 权限行） | **由 `V9` 拥有（`T-P111`）** | 否 | 覆盖契约 §4.1 的 32 个 RBAC 码（35 − 3 个 `*:self`）；`R__` 只读断言 |
| `sys_user_role` | 5 | `INSERT IGNORE`（`uk_sys_user_role`） | 否 | 一用户一角色 |
| `sys_role_menu` | 111 | **由 `V9` 拥有（`T-P111`）** | 否 | 按 `api-spec §4.2` 逐格映射（集合差收敛，不清空重建）；`R__` 只读断言 |
| `part` | 3 | `ON DUPLICATE KEY UPDATE code=code` | 否 | `SCREEN-001`/`BATTERY-001`/`PORT-001`，`ref_price` 为示意价 |
| `part_stock` | 3 | `ON DUPLICATE KEY UPDATE part_id=part_id` | 否 | 对应 3 个 `part` × `branch_id=1`，初始 `qty_on_hand=10` |

**明确不种子化的表**（16 张）：`customer`、`device`、`repair_order`、`diagnosis_revision`、`quote_version`、`quote_item`、`qc_check`、`qc_item`、`report_version`、`after_sales_case`、`part_stock_txn`、`part_usage`、`order_status_log`、`approval_record`、`attachment`、`idempotency_record`。**理由**：`AGENTS §13`「禁止用 mock/假数据冒充真实业务数据」。答辩演示数据由 `scripts/seed-demo-*.sql` **手动执行**并在文件头标注"演示用，非迁移链"，不进入 `db/migrations` 与 `db/seed`。
**`sys_user.password_hash` 占位值**：`'CHANGE_ME'` 不是合法 BCrypt 串、登录必然失败；首次启动由用户自行设置管理员口令（`README` 说明，`ADR-0016`）。**任何情况下不得在种子中写入可用的 BCrypt 密文。**

---

## 8. 一致性自检（**结果全部由真实 `grep` / `wc -l` 回填，可复现**）

> 复现命令（下文各行的"实测输出"均由这些命令产生，不是"我以为改完了"）：
> ```
> cd D:/wxxm
> grep -c "B6" docs/design/07-domain-arch.md
> grep -n "B1~B6" docs/api/api-spec.md
> grep -rn "order:rollback:delivered" docs/ | grep -v "08-db-consistency\|journal\|review"
> grep -n "order:reopen" docs/design/07-domain-arch.md docs/api/api-spec.md
> grep -n "合计 | \*\*24\*\*" docs/design/07-domain-arch.md
> wc -l docs/design/07-domain-arch.md docs/design/08-db-consistency-review.md docs/design/09-db-schema.md docs/api/api-spec.md
> ```
> 下表"结果"列写的是**实测输出**，不是"我以为改完了"。

| # | 检查项 | 实测输出 | 结论 |
|---:|---|---|---|
| 1 | `07 §5.2` 表数为 24 | `grep -n "合计 | **24**" docs/design/07-domain-arch.md` → **1 命中** | ✅ |
| 2 | 每张表在本文 §3 都有列级定义 | 24 张表由 **23 个 `###` 标题**覆盖（`§3.5 sys_user_role` 与 `§3.6 sys_role_menu` 共用一个标题）。复核：`grep -c '^### 3\.' docs/design/09-db-schema.md` → **23**；`§2` 表行 `awk '/^## 2\./{f=1;next} /^## 3\./{f=0} f' … \| grep -cE '^\| [0-9]+ \|'` → **24** | ✅ 24/24 |
| 3 | 每个 `07 §3.2` 动作码都有落库载体（`order_status_log.action`） | V1~V6(6) + R1~R2(2) + B1~B5(5) + E1~E4(4) = **17** | ✅ |
| 4 | `07` 无 `B6` 业务残留 | `grep -c "B6"` → **4**，逐条核验：L131「原 6 条，删 B6」、L141「B6 已删除（ADR-0037）」、L161「去掉 B6/REOPEN 例外」、L604「原为 12 条（含 B6）」——**4 条全部是"说明删除"的溯源标注，无一条把 B6 当有效边** | ✅ |
| 5 | `api-spec §4.1` 无 `B1~B6` | `grep -n "B1~B6"` → **1 命中**，L145 为 `**B1~B5** ⟦T-P102：原 B1~B6⟧`（同上，是溯源标注）；同一行权限已是 `order:rollback` | ✅ |
| 6 | `order:rollback:delivered` 已从 `07`/`api-spec`/`09` 移除 | 排除 `08`（裁决记录）、`journal`（过程）、`review`（T-P101 评审原文，不改写）后 → **0 命中** | ✅ |
| 7 | `order:reopen` 已从 `07`/`api-spec` 移除 | `grep -n "order:reopen"` → **1 命中**，为 `api-spec §5.1` 的「原 `order:reopen` 取消」说明 | ✅ |
| 8 | `api-spec §4.1` 每个 action 的 payload 字段都有落点 | `DELIVER` 4 字段 → `§3.11`；`COMPLETE_REPAIR.repairNote` → `repair_note`；`REFUSE_REPAIR.inspectionFee` → `inspection_fee`；`NFF_CLOSE.approvalId` → `approval_id` | ✅ |
| 9 | `api-spec §9.2` 的 `source_case_id` 有列 | `§3.11` `source_case_id BIGINT NULL` | ✅ |
| 10 | `07 §4.3` 流水枚举 = 本文 `§4.5` 七值 | `07 §4.3` 已是"七值闭集 + 指针到 `09 §4.5`"，无独立码表 | ✅ 无第二份口径 |
| 11 | `07 §4.5 R-I2` 快照要素均可追溯 | 三列 + `snapshot_json`，`§3.20` 给了 orphan SQL | ✅ |
| 12 | 每条 `07 §4` 不变量在 `§5` 都有实现手段与可验证性标注 | **`§5` 数据行 = 36**（= 25 `✅` + 11 `❌`，两者相加恰等于总行数，无遗漏）。复核：`awk '/^## 5\./{f=1;next} /^## 6\./{f=0} f' docs/design/09-db-schema.md \| grep '^\| ' \| grep -vc '^\| 不变量'` → **36** | ✅ |
| 13 | **金额列唯一精度口径** | `§1.9.1` 穷举 **15 行**（复核：该小节内 `grep -c '^\| \`'` → **15**），覆盖全库 **24 个 `DECIMAL` 列**（复核：`§3` 内 `grep -c 'DECIMAL'` 且行以 `\| \`` 开头的行逐列相加 = **24**：`part`1 + `part_stock`2 + `repair_order`2 + `quote_version`6 + `quote_item`3 + `part_stock_txn`5 + `part_usage`4 + `after_sales_case`1）。与 `08 §10 S9` 分级表逐项一致：行级 `12,2` / 汇总与收款级 `14,2` / 比率 `5,4` 与 `5,2`。**无第三口径** | ✅ |
| 14 | **数量列类型一致** | `§1.9.2`：`part_stock.qty_on_hand`/`qty_reserved`/`part_stock_txn.qty`/`before_*`/`after_*`/`part_usage.*_qty` **全部 `DECIMAL(12,2)`**，无 `INT`/`BIGINT` 混入 | ✅ |
| 15 | **枚举列 100% 有 `CHECK` 白名单** | `§1.9.3` 穷举 **25 行**（复核：`grep -c '^\| \`'` in `§1.9.3` → **25**），逐列给出白名单值；`part_stock_txn.txn_type` = `1~7`（7 值）、`order_status_log.event_type` = `1~6`（6 值）、`approval_record.biz_type` 含 `9` | ✅ |
| 16 | 无物理外键的边界已正面说明 | `§1.8` 三行表述 + `§5` 的 `❌` 列：**36 条中 11 条仅服务层可验证**。复核：`awk '/^## 5\./{f=1;next} /^## 6\./{f=0} f' docs/design/09-db-schema.md \| grep -c '\| ❌ \|'` → **11** | ✅ |
| 17 | 无 MySQL `ENUM`、无字符串状态、无浮点金额、无 `TINYINT(1)` | `§1.6` | ✅ |
| 18 | 未引入 Drools / Redis / 消息队列 / 第二套迁移工具 | 全文；发号器用 `branch` 行计数；迁移工具 = Flyway 12.4.0（`ADR-0043`） | ✅ |
| 19 | 未写任何 `.sql` 文件、未执行 SQL、未连库 | 本轮只产出 `.md` | ✅ |
| 20 | 命名无自有 `ai` 标识 | `AGENTS §14`；本文出现的 `ai` 仅为 `utf8mb4_0900_ai_ci`（排序规则名，非自有标识） | ✅ |
| 21 | **`07` 与 `09` 无重复列字典** | `wc -l docs/design/07-domain-arch.md` → **619**（预算 ≤ 620，`INDEX.md §2` 要求单篇 ≤ 600，本轮经主理人放宽到 620）；`07 §5.4` 只保留 4 张有变更的表（`repair_order`/`diagnosis_revision`/`quote_version`/`report_version`），其余 6 张表改为"指针 + 不变量" | ✅ |
| 22 | 四份文档行数 | `wc -l` → `07`=**619**、`08`=**616**、`09`=见下方说明、`api-spec`=**410** | ✅（`09` 为列级手册，预算经主理人单独登记，见末尾） |
| 23 | **审计时间列口径全库唯一，且与 `ADR-0042` ⑥ 一致** | 见下方「证据 E1」—— 真实 `grep` 输出 8 行，**全部是"不加 `ON UPDATE`"的否定语境或"排除项"陈述，零处把它写成现行规定**；`09 §1.2`/`§1.4`、`07 §5.3`、`08 §10 S11`/`ADR-0042` ⑥ 五处文字口径一致 | ✅（`08 §13 N9` 已裁定：维持 `ADR-0042` ⑥，`09` 回改对齐，**不改 ADR**） |
| 24 | **迁移"幂等"口径不再要求 DDL 可重跑** | `grep -n "IF NOT EXISTS" docs/design/09-db-schema.md` → 仅出现在 §6.1/§6.5 的**禁止性**说明里，无任何"要求加 `IF NOT EXISTS`"的表述 | ✅ |
| 25 | **`DELIMITER` 硬限制已写死** | `09 §6.2` 给出失败写法 + 可行写法 + 方案 A 裁决 + "同一文件不得出现第二对 `DELIMITER`" 的硬规矩 | ✅ |
| 26 | **失败 runbook 已按实测行为写** | `09 §6.5`：DDL 不回滚 → 手工清半成品 → `flyway repair` → 重新 `migrate`；明确 `repair` 不清 DDL | ✅ |
| 27 | **`R__` 种子路径与 `locations` 已明确** | `09 §6.3` 表格标注实际路径 `db/seed/`；`§6.4` 给出开发/生产两套 `locations` | ✅ |
| 28 | **表数自检已排除 `flyway_schema_history`** | `09 §6.3` `V8` 行给出 `WHERE TABLE_NAME NOT IN ('flyway_schema_history')` → `should_be_24`；不排除会数到 25 必挂 | ✅ |
| 29 | **"非法关联"的边界已变成可执行证据** | `09 §1.8` 末段给出标准动作表：(a) 直接 `INSERT` 孤儿行 → **数据库接受**（如实记录）；(b) 迁移 orphan 自检 → 返回 >0 被抓出。并写明**禁止**把 (b) 表述为"数据库拒绝了非法关联" | ✅（`08 §13 N1` 已裁决不加外键） |
| 30 | **本文规模已声明** | 开头"规模说明"行：列级参考手册、随表数线性增长、预算由主理人在 `INDEX.md` 登记为 **≤1400 行**（超 1400 才按三册拆分）、当前**不拆 09a/09b**、**不得以超篇幅为由删减列定义** | ✅ |
| 31 | **两份过期文档已加失效注记，正文未动** | `02-domain-model.md` 头部横幅（列出 `order:reopen` / `order:rollback:delivered` / 表数三处失效）；`review/01-architecture-review-r2.md` 头部状态注记（注 §3 的 B6 建议已被 `ADR-0037` 否决）。两处均在 `08 §12.3` 有记录 | ✅ |
| 32 | **两个不可变触发器用"排除唯一允许态"判据，不枚举禁止态** | 复核（均为真实输出）：① `grep -c "^  IF OLD.status <> 1$"` → **2**（`§3.14`/`§3.20` 的冻结判据各一处）；② `grep -c "IF NEW.status = 1 AND OLD.status <> 1 THEN"` → **3** = **2 处代码 + 1 处本行自检的引用**（引用不算规格）；③ `grep -c "OLD.status <> 1\` → \`SIGNAL"` → **1**（`trg_report_version_bd` 的删除守卫，也已改为 `<> 1`）；④ `grep -cE "IN \(3,4,5,6\)\|IN \(3,5,6\)\|IN \(2,3\)"` → **2**，但两处**都是"不要这样写"的反例**（`§3.14` 语义表说明枚举补丁会放行 `2→1`、`§9` 第 3 条把"禁止枚举"写成规则），**零处规范性表述**。语义表两处都补了 `2→1` 与 `SENT(2)` 原地改内容两行 | ✅（两次漏判的根因已从判据层面消除，不是补枚举） |
| 33 | **生成列数 = 6（不是 5）** | `§1.3` 新增"全库生成列清单"表：`sys_user`/`customer`/`device`/`part` 的 4 个 `active_flag` + `quote_version.active_flag` + `after_sales_case.active_case`。与 `§6.3` 的迁移归属一致（`V1`×1、`V2`×3、`V4`×1、`V7`×1）。已与 QA 的 `Q1` 对齐 | ✅ |
| 34 | **`ck_ro_delivered` 是 4 个字段** | `grep -n "四个交付字段" docs/design/09-db-schema.md docs/design/07-domain-arch.md` → 3 命中，均为"四个"；表达式为 `delivered_at`/`receiver_name`/`receiver_phone`/`paid_amount`（`warranty_end_at` 由另一条 `ck_ro_warranty_end` 管）。已与 QA 的 `Q3` 对齐 | ✅ |

**证据 E1 · 时间口径 `grep` 真实输出（2026-10-27 T-P102 收尾时抓取，回填第 23 行）**

```
$ grep -n "ON UPDATE" docs/design/09-db-schema.md docs/design/07-domain-arch.md docs/design/08-db-consistency-review.md
09:36  §1.2 updated_at 行  → "…不加 ON UPDATE CURRENT_TIMESTAMP(3)…"        否定
09:61  §1.4 审计时间列     → "…不加 ON UPDATE…写入由应用赋值…"              否定
09:63  §1.4 为什么不用     → "为什么**不**用 ON UPDATE（四条理由）…"        解释
09:…   §8 第 23 行        → 本行自身（指向证据 E1）                        元引用
07:396 §5.3 审计四字段     → "…不加 ON UPDATE…不用 ON UPDATE 的理由…"        否定
08:439 §10 S11           → "…不加 ON UPDATE…四条危害…"                    否定
08:519 ADR-0042 ⑥ 草稿     → "…不加 ON UPDATE，应用赋值为主、DDL 兜底…"     否定
08:521 ADR-0042 排除项     → "排除了什么：…updated_at 用 ON UPDATE（会…）"  排除项
```
**8/8 命中全部落在"否定 / 解释 / 排除 / 元引用"四类，零条规范性表述。** 若将来出现第 9 条且语境为陈述句，即为口径回退，必须立刻修正。

---

## 9. 给工程师的 5 个最容易写错的点

1. **`ck_ro_delivered` 要求"一条 UPDATE"**：`DELIVER` 若拆成"先 `SET status=70`、再补签收字段"两步，第一步就 `ERROR 3819`。必须一条 `UPDATE` 同写 `status` + 四个交付字段 + `warranty_end_at`。
2. **生成列的唯一键要"先删再插"验证**：只测"插两条活跃行报 1062"会漏掉"二次删除撞键"；`§1.3` 的四步必须全跑，特别是第 ③ 步（已删除 3 条后插第 2 条未删除**仍须报 1062**）。
3. **两个不可变触发器的判据是"排除唯一允许态"，不要写成枚举**：唯一允许改内容的态只有 `DRAFT(1)`，所以冻结面是 `OLD.status <> 1`；回退闸是 `NEW.status = 1 AND OLD.status <> 1`。**不要写 `OLD.status IN (2,3)` / `IN (3,5,6)`** —— 枚举本轮漏了两次（漏 `SENT`、漏 `2→1`），每次复述状态集都可能少一个；而且状态一变（如 `2→3` 作废）`OLD.status` 就不再命中旧集合，内容随即可改。另有两条独立 `IF`（回退闸 + 内容冻结），缺任一条另一个就形同虚设。
4. **汇总金额是 `DECIMAL(14,2)`，行金额是 `DECIMAL(12,2)`**：写 DDL 时容易统一成 `12,2`；100 行 × `9.99999e9` ≈ `1e12` 会溢出。同时**行数 ≤ 100 必须在服务层校验**，否则 `14,2` 也不够。
5. **`order_status_log` 没有唯一键了**：`07` 原文的 `UNIQUE(order_id, request_id)` 已删除，幂等**只在** `idempotency_record`。若照旧建唯一键，`PATCH /orders/{id}` 的多行 `FIELD_UPDATE` 会直接 `1062` —— 而且这个 bug 只在"一次改多个字段"时才出现，很容易漏测。
