# 03 · 数据库与测试体系考古（只读审计）

- **审计时间**：2026-10-27 09:00 ~ 09:40 (GMT+8)
- **执行者**：工程师 寇豆码（software-engineer-2）
- **审计对象**：参考仓库 `_reference/lims`（HEAD `f557e0c`，2026-10-11）
- **本轮性质**：**只读**。除本文件与 `04-knowledge-module-audit.md` 外**未创建/修改任何文件**；参考仓库受版本控制文件**零改动**（见 §3.4 的 `git status --porcelain` 证据）。
- **不在本文范围**：后端认证/状态机/规则/报告实现细节（归 `01-backend-audit.md`）、前端 UI（归 `02-frontend-audit.md`）、知识模块/RAG 链路（归 `04-knowledge-module-audit.md`）。

> 证据等级：`【已核实】`= 本轮命令/源码可复现；`【文档记载-未复验】`= 仅见历史文档；`【推断】`= 基于证据的合理推论；`【待确认】`= 需外部条件才能定论。
> **纪律**：数据库**无法执行**（本机无 MySQL、3306 无监听），因此所有 DDL/迁移结论均为**静态审查**，任何"脚本能跑通"的表述一律不出现。

---

## 0. 结论摘要（先看这 8 条）

| # | 结论 | 等级 |
|---|---|---|
| 1 | 实体表 **28 张**（`db/init/*.sql`），另有 **12 个迁移脚本**、**5 个种子脚本**、**1 个存量库启用脚本** | 【已核实】 |
| 2 | **发现 1 个会直接打挂接口的真缺陷**：`sample_info.void_status` 只存在于迁移 `V8`，**未回落进 `db/init/05`**，而实体 `Sample.java:164` 映射该字段 → 走「全新部署（init）路径」的库在 MP 全列查询时会 `Unknown column 'void_status'` | 【已核实】 |
| 3 | 迁移幂等机制统一为「`information_schema` 判定 + `PREPARE` 动态 SQL」，`V1` 另用**存储过程 + `SIGNAL SQLSTATE '45000'` fail-loud 断言**兜底切分质量 | 【已核实】 |
| 4 | 存在 **2 条「幂等口径分裂」**：`db/enable` 脚本缺 `V11` 的 `batch_no`/`step_count`；`db/init/02` 的 `ALTER TABLE dept` 无存在性判断 | 【已核实】 |
| 5 | 测试资产：**27 个测试类 / 261 个 `@Test`**（与 `STATUS.md` 声称的 261 数字**吻合**） | 【已核实】 |
| 6 | 但 **261 项全部是 JUnit5 + Mockito 纯单测**：`@SpringBootTest`=0、`MockMvc`=0、`@Transactional` 测试=0、无 `src/test/resources`、pom 无 H2 → **无任何集成/数据库测试** | 【已核实】 |
| 7 | 5 类重点能力里，**权限 401/403、事务回滚「无测试覆盖」**；「报告签发后不可改」只有**间接覆盖**、无直接断言 | 【已核实】 |
| 8 | 构建真实复跑：Maven **3.8.8 存在**、`~/.m2` 已缓存 Spring Boot 3.3.2 全套依赖（**离线可解析**），但本机 JDK 只有 8/11 → `mvn -o -DskipTests compile` **退出码 1**，JDK11 下首要报错原文 `错误: 不支持发行版本 17` | 【已核实】 |

---

## 1. 数据库全表地图

### 1.1 全表清单（28 张，含逻辑外键与索引）

> 生成命令：`grep -n "CREATE TABLE \`" db/init/*.sql` → 28 行（另 2 行是注释里出现的 `CREATE TABLE IF NOT EXISTS，幂等）。` 字样，用 `grep -c "CREATE TABLE"` 会得到 **30** 的假数，**不要用 30**）【已核实】

| # | 表名 | 业务含义 | 主键 | 逻辑外键（无物理 FK） | 关键索引/唯一键 | 状态/枚举字段 | 审计四字段 | 逻辑删除 |
|---|---|---|---|---|---|---|---|---|
| 1 | `basis` | 判定依据（标准号/名称） | `id` | — | `idx_basis_code`、`idx_basis_name` | — | ✅ | `deleted` TINYINT |
| 2 | `customer` | 客户/受检单位 | `id` | — | `idx_customer_name` | `status` VARCHAR(20)（自由文本） | ✅ | TINYINT |
| 3 | `dept` | 部门（数据权限树） | `id` | `parent_id`→自关联 | `uk_dept_code`、`idx_dept_parent` | — | ✅ | TINYINT |
| 4 | `product_lib` | 项目标准库-产品头 | `id` | 被 `product_lib_item` 引用 | `uk_product_code` | — | ✅ | TINYINT |
| 5 | `product_lib_item` | 标准库-检测项明细 | `id` | `product_lib_id`→`product_lib.id` | `idx_pli_product/basis/item_name` | `judge_type` TINYINT(1/2/3)、`is_reference` | ✅ | TINYINT |
| 6 | `sys_user` | 用户 | `id` | `dept_id`→`dept.id` | `uk_sys_user_username`、`idx_sys_user_dept` | `status` TINYINT(1/0) | ✅ | TINYINT |
| 7 | `sys_role` | 角色 | `id` | — | `uk_sys_role_code` | — | ✅ | TINYINT |
| 8 | `sys_menu` | 菜单+按钮权限一体 | `id` | `parent_id`→自关联 | `uk_sys_menu_permission`、`idx_sys_menu_parent` | `menu_type`(1/2/3)、`visible` | ✅ | TINYINT |
| 9 | `sys_user_role` | 用户-角色 | `id` | `user_id`、`role_id` | `uk_user_role(user_id,role_id)`、`idx_ur_role` | — | ❌ **缺** | ❌ **无** |
| 10 | `sys_role_menu` | 角色-菜单 | `id` | `role_id`、`menu_id` | `uk_role_menu(role_id,menu_id)`、`idx_rm_menu` | — | ❌ **缺** | ❌ **无** |
| 11 | `supervise_task` | 监抽任务 | `id` | `task_no` 被 `sample_info` 引用 | `uk_supervise_task_no`、`idx_task_name/status` | `status` VARCHAR **中文字典值** | ✅ | TINYINT |
| 12 | `tester_method` | 检验方法-检验员资质 | `id` | `tester_no`→`sys_user.username`；`method_no`→`product_lib_item.methods` | `uk_tester_method(method_no,tester_no)` + 3 idx | `qual_status` TINYINT(1/0) | ✅ | TINYINT |
| 13 | **`sample_info`** | **样品登记（核心主表）** | `id` | `task_no`→`supervise_task.task_no` | `uk_sample_no`、`idx_sample_task_no/status/name` | `status` TINYINT **状态机 S10~S90**、`conclusion`、`report_type`、`void_status`(仅迁移有) | ✅ | TINYINT |
| 14 | `sample_import_batch` | 采样单导入批次（A1 防重） | `id` | — | `uk_import_batch_marker(file_marker)` | `success_count`/`fail_count` | ✅ | TINYINT |
| 15 | **`sample_item`** | **样品检测单项（分解+指派）** | `id` | `sample_id`→`sample_info.id`；`lib_item_id`→`product_lib_item.id`；`tester_no`→`sys_user.username` | `uk_sample_item_order(sample_id,item_order,deleted)` + 5 idx | `judge_type`、`is_reference`、`source_type`(1/2)、`assign_status`(0/1)、`assign_type`(0/1/2/3) | ✅ | **BIGINT＝行自身 id** |
| 16 | **`sample_result`** | **检验结果（原始值+派生结论）** | `id` | `sample_item_id`→`sample_item.id`；`sample_id` | `uk_result_sample_item(sample_item_id,deleted)`、`idx_result_sample_id/conclusion` | `conclusion`(1/2/3)、`conclusion_source`(1/2) | ✅ | **BIGINT＝行自身 id** |
| 17 | **`sample_audit_log`** | **审核/退回/签发流水（追加型）** | `id` | `sample_id` | `idx_audit_log_sample_id/action/operated_at` | `action`(1/2/3)、`from_status`、`to_status`、`abnormal_confirmed` | ✅ | TINYINT |
| 18 | `sys_operation_log` | 系统操作日志（只追加） | `id` | — | `idx_oplog_operator_id`、`idx_oplog_created_at`、`idx_oplog_module` | `result`(1/0)、`status_code` | ✅（`updated_*` 业务不使用） | TINYINT（不使用） |
| 19 | **`sample_status_log`** | **统一状态流水（正向+逆向）** | `id` | `sample_id`、`rollback_id`、`batch_no` | `idx_ssl_sample_id_id`、`operated_at`、`event_type`、`sample_no`、`batch_no` | `event_type`(1~7)、`from/to_status` | ✅ | TINYINT（不使用） |
| 20 | `sample_rollback` | 回退记录（可撤销） | `id` | `sample_id`、`batch_no` | `idx_sr_sample_id_id`、`operated_at`、`batch_no` | `edge_group`(1/2)、`can_recover`、`recovered`、`step_count` | ✅ | TINYINT（不使用） |
| 21 | `sample_data_archive` | 失效前整行快照（取证） | `id` | `sample_id`、`rollback_id` | `idx_sda_sample_id_id`、`idx_sda_row(table_name,row_id)`、`rollback_id` | `archive_reason`(1/2/3) | ✅ | TINYINT（不使用） |
| 22 | `report_void` | 报告作废/召回（不改 status） | `id` | `sample_id` | `idx_rv_sample_id_id`、`operated_at` | `void_type`(1/2)、`status_at_void`、`second_confirmed` | ✅ | TINYINT（不使用） |
| 23 | **`gb_document`** | **GB 标准文档（知识库入口）** | `id` | 被 `gb_clause` 引用 | `uk_gb_doc_checksum(sha256)`、`idx_gb_doc_std_no` | `source_type`(1~5)、`ocr_derived`、`status`(1/2) | ✅ | TINYINT |
| 24 | **`gb_clause`** | **条款切块（检索索引）** | `id` | `document_id`→`gb_document.id` | `idx_gbc_doc(document_id,chunk_order)`、`idx_gbc_std_no`、**`FULLTEXT ft_gbc_content(content) WITH PARSER ngram`**、**`FULLTEXT ft_gbc_title(clause_title) WITH PARSER ngram`** | — | ✅ | TINYINT |
| 25 | `gb_import_job` | 导入任务（进度/失败可查） | `id` | 无（`file_name` 弱关联） | `idx_gbj_status_id` | `status`(0/1/2/3) | ✅ | TINYINT |
| 26 | `ai_conversation` | AI 会话 | `id` | `user_no`→`sys_user.username` | `idx_aic_user_no_id` | `model` VARCHAR | ✅ | TINYINT |
| 27 | `ai_message` | AI 消息（引用/拒答留痕） | `id` | `conversation_id` | `idx_aim_conv_seq(conversation_id,seq)` | `role`(1/2)、`domain`(business/standard/other)、`refused` | ✅ | TINYINT |
| 28 | `ai_hint_log` | AI 主动提示留痕 | `id` | `conversation_id`、`sample_no` | `idx_ahk_hint_key`、`idx_ahk_user_id`、`idx_ahk_std_no` | `clicked`(0/1) | ✅ | TINYINT（不使用） |

**全表共性问题（3 条）**【已核实】：

1. **零物理外键**。全部关联都是"逻辑外键 + 索引"，脚本用 `SET FOREIGN_KEY_CHECKS = 0` 包裹（`db/init/01_basic_tables.sql:15`）。→ 跨表一致性全靠服务层 + 迁移末尾的 `SELECT` 自检（如 `V8__rollback_and_ai.sql:77-80` 的 `orphan_result` 检查）。**新项目必须保留这一点并补服务层断言**，否则孤儿数据无兜底。
2. **两张关联表（`sys_user_role` / `sys_role_menu`）缺审计四字段、缺 `deleted`**（`db/init/02_rbac_tables.sql:85-105`）→ 违反其自身 `AGENTS 6.1` 的"新表规范"，且角色授权变更**无留痕、只能物理删除**。这是审计合规上的真实缺口。
3. **三套"逻辑删除"语义并存**：①`TINYINT deleted`（大多数表）；②`BIGINT deleted 非0=行自身id`（`sample_item`/`sample_result`，为绕开"唯一键含 deleted 只能 0/1 两态"的撞键问题，见 `V8__rollback_and_ai.sql:36-50`）；③**无 deleted**（两张关联表）。→ 任何通用"软删除"工具函数都必须区分表，不能一刀切。

### 1.2 核心链路表：字段级说明

#### ① `sample_info`（`db/init/05_sample_tables.sql:31-82`）—— 状态机主表

| 关键字段 | 约束 | 说明 |
|---|---|---|
| `sample_no` | **NOT NULL + UNIQUE `uk_sample_no`** | 样品编号；唯一键**不含** `deleted` → 逻辑删除后**无法重建同编号**（真实限制） |
| `status` | **NOT NULL DEFAULT 10** | 状态机 code（S10=10…S90=90），落库 TINYINT；强制经 `SampleStatusTransition.assertTransition` |
| `conclusion` | NULL | 整体结论 1/2/3，**派生值**（V4 注释：任一非参考项不合格→2；有待判定→3；全合格且≥1→1；全参考项/有未录入→3） |
| `confirmed_by/at` | NULL | S10→S20 落值 |
| `audit_by/at/opinion` | NULL | S60→S70 落值，退回时清空（当前有效值，非流水） |
| `sign_by/at` | NULL | S70→S80 落值 |
| `report_type/report_generated_at/report_generated_by` | NULL | S80→S90 落值；`report_type` 1=CMA 2=CMA-CATL |
| `void_status` | **缺失于 init，仅 V8 有** | ★见 §1.5 缺陷 D-1 |
| 审计四字段 + `deleted` | `deleted` NOT NULL DEFAULT 0 | — |

> **设计要点【已核实】**：`sample_info` 上同时保存"当前有效审核/签发人"，而完整流水在 `sample_audit_log`。这是**刻意的双写**（`db/init/08_audit_tables.sql:10-13` 自述理由：报告打印避免反查流水）。代价是"两处真相"，只能靠服务层在同一事务内同步；**没有数据库约束保证二者一致**。

#### ② `sample_item`（`db/init/06_item_tables.sql:30-77`）—— 标准库快照 + 指派

| 关键字段 | 约束 | 说明 |
|---|---|---|
| `(sample_id, item_order)` | **UNIQUE `uk_sample_item_order(sample_id,item_order,deleted)`** | 唯一键**含 `deleted`**；因 `deleted` 存"自身 id"，同一 `(sample_id,item_order)` 可被反复失效/重建而不撞键 |
| `item_name` | **NOT NULL** | 检验项目名 |
| `std_value / judge_type / is_reference / lower_limit / basis_code / methods / unit / method_note` | 快照字段（`judge_type` NOT NULL DEFAULT 1） | 从 `product_lib_item` **复制下沉**，固化为检验时点的判定依据；判定引擎**只读本表** |
| `source_type` | NOT NULL DEFAULT 1 | 1=标准库自动套用 2=人工新增 |
| `assign_status / assign_type / tester_no / tester_name / assigned_at / assigned_by` | `assign_status` DEFAULT 0 | 指派粒度＝**检测单项** |
| `deleted` | **BIGINT NOT NULL DEFAULT 0** | 非 0 = 该行自身 id |

> **软删除参与唯一键的处理方式【已核实】**：`(sample_id,item_order,deleted)` 只有 0/1 两态时，"先逻辑删旧明细再全量 INSERT"一旦被回退触发**二次失效**就会撞 1062；改存"自身 id"后 `(sample_id,item_order,deleted)` 永不碰撞（`V8__rollback_and_ai.sql:36-50` 有完整推演）。
> **⚠️ 该方案的隐性前提**：**禁止 `baseMapper.delete(...)`** —— MP 的 `@TableLogic` 会写死 `deleted=1`，立刻退回撞键状态。这条约束只写在 SQL 注释和 `V8` 里，**没有编译期/运行期强制**，是一处"靠自觉"的架构约束（→ 建议新项目改为 `deleted_at` 时间戳 + 唯一键不含删除位，或加 DB 触发器兜底）。

#### ③ `sample_result`（`db/init/07_result_tables.sql:31-63`）—— 原始值 + 派生结论分层

| 关键字段 | 约束 | 说明 |
|---|---|---|
| `sample_item_id` | **NOT NULL** + `uk_result_sample_item(sample_item_id,deleted)` | 一个单项一行结果；重复保存＝覆盖式更新 |
| `test_value` | NULL，VARCHAR(100) | **原始值**（白名单 2 形态：数值 / 未检出）；引擎不改写 |
| `conclusion` | **NOT NULL DEFAULT 3** | 1/2/3；3=待判定 |
| `conclusion_source` | **NOT NULL DEFAULT 1** | 1=引擎自动 2=人工判定（jt3 感官项） |
| `judge_basis` | NULL VARCHAR(255) | 人可读判定依据，供人工复核回放"哪条规则+哪个原始值" |
| `entered_by / entered_at` | NULL | 录入留痕 |
| `deleted` | **BIGINT＝自身 id** | 同 `sample_item` |

> **冗余字段**：`sample_no`、`item_order`、`item_name` 三列从上游冗余下来（报告打印/排序用），**无触发器保证与 `sample_item` 同步**；`V8` 只做了一次性 `orphan_result` 自检，不是持续约束。

#### ④ 其余核心表（`sample_audit_log` / `sample_status_log` / `sys_operation_log` / `gb_*`）审计要点

| 表 | 审计定位 | 关键约束/风险 |
|---|---|---|
| `sample_audit_log` | 审核/退回/签发的**追加型事件流** | 无唯一键（同一状态可重复留痕是设计意图）；`abnormal_confirmed` 承载"放行前是否确认异常项"的合规留痕 |
| `sample_status_log` | **统一**正向/逆向状态流水（覆盖旧 `audit_log` 的职责） | 无唯一键；靠 `(sample_id,id)` 索引支撑时间线；`batch_no` 是"一次跨级回退"的聚合键（`V11:35-46` 定义了不变式③） |
| `sys_operation_log` | 写请求（POST/PUT/DELETE）集中留痕 | 由 `config/OperationLogInterceptor`（HandlerInterceptor）写入；**不用 AOP** 的原因是离线仓无 `spring-boot-starter-aop`（`db/init/09_operation_log.sql:9-13`），本轮已实测该依赖确实不在 `~/.m2`（§3.2） |
| `gb_document` / `gb_clause` | 知识库**派生索引**（允许物理重建） | `uk_gb_doc_checksum` 是幂等导入键；`gb_clause` 双 FULLTEXT（content + title）——检索层细节见 `04-knowledge-module-audit.md` |

### 1.3 迁移脚本的幂等性与前置断言审查

#### 机制 A：`information_schema` 判定 + `PREPARE` 动态 SQL（主流写法，V4~V11 一致）【已核实】

真实例子 1 —— 加列幂等（`db/migrations/V4__add_sample_conclusion.sql:20-34`）：

```sql
SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME='sample_info' AND COLUMN_NAME='conclusion');
SET @ddl := IF(@col_exists = 0,
  'ALTER TABLE `sample_info` ADD COLUMN `conclusion` TINYINT ...',
  'SELECT ''sample_info.conclusion 已存在，跳过'' AS msg');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
```
原因写在注释里：**MySQL 8.0 无 `ADD COLUMN IF NOT EXISTS`**。此写法在 `V5`（5 列一次加）、`V6`（+`signature_url`）、`V8`（+`void_status`、`deleted` 类型升级）、`V9`（+`ocr_derived`）、`V11`（+`batch_no`/`step_count` 与 2 个索引）中被复用，是本仓库最稳定的工程惯例。

真实例子 2 —— 索引幂等（`db/migrations/V10__gb_clause_title_fulltext.sql:29-44`）：判 `information_schema.STATISTICS` 中是否已有 `ft_gbc_title`，否则 `ALTER TABLE gb_clause ADD FULLTEXT KEY ... WITH PARSER ngram`。

真实例子 3 —— 建表幂等（`db/migrations/V7__add_operation_log.sql:16`、`V9__ai_flow_assistant.sql:22`）：`CREATE TABLE IF NOT EXISTS`，且注释**明确警告"绝不 DROP，避免清空留痕"**。

#### 机制 B：存储过程 + `SIGNAL SQLSTATE '45000'` fail-loud 断言（仅 V1）【已核实】

`db/migrations/V1__import_legacy_data.sql:168-210` 建了临时过程 `_v1_assert_item_split_ok()`，对迁移后的 `product_lib_item` 做**三条前置断言**，任一 >0 即 `SIGNAL` 中止整脚本：

1. 切分缺陷签名：`CHAR_LENGTH(item_name)=1 AND unit LIKE '%,%'`（旧"按首个逗号切分"的残留形态）；
2. 单位越界：非空 `unit` 不在 7 项白名单（`mg/kg, μg/kg, mg/100g, CFU/g, g/kg, mg/L, μg/L, /`）内；
3. 乱码特征：`HEX(...)` 命中 `C2(8x|9x)`（UTF-8 被 Latin-1 误读后重编码的签名）。

> 这是本仓库**质量最高**的一段工程实践：不静默通过、先输出明细结果集再 `SIGNAL`（因为 `MESSAGE_TEXT` ≤128 字符装不下明细）。**新项目的迁移应直接继承这个模式。**

#### 发现的真实缺陷 / 风险（4 条，均有据可查）

**D-1（严重，功能性）`sample_info.void_status` 只存在于迁移，未回落进 init**
- 证据链：`db/migrations/V8__rollback_and_ai.sql:19-27` 新增该列；`db/enable/2026-09-18-enable-existing-db.sql:271-276` 也有；但 `db/init/05_sample_tables.sql:31-82`（全量建表口径）**没有**该列 —— `grep -rn "void_status" db/` 命中仅 `enable` 与 `V8`。
- 后果：实体 `backend/src/main/java/com/lims/entity/Sample.java:164` 映射 `private Integer voidStatus;`，MP 默认 `SELECT` 全列 → 走 init 路径建库的实例，**任何 sample 查询都会 `Unknown column 'void_status'`**（静态推导，本轮无法执行验证）。
- 反面证据：`V4/V5/V6` 每个都写明"与 `db/init/*.sql` 列定义保持一致（init 全量重建口径 / migration 存量书增量口径）"——**V8 破了这条自家规矩**。这是"双轨 DDL"必然腐化的教科书案例，也是新项目应**只保留单一 DDL 来源（迁移即真相）**的直接理由。

**D-2（中，运维）存量库启用脚本缺 V11 的两列**
- `db/enable/2026-09-18-enable-existing-db.sql` 的 A1/A2 建表版本**没有** `batch_no` / `step_count`（`grep -n "batch_no\|step_count"` 该文件 **0 命中**），而 `db/init/10_rollback_tables.sql:47-49,72-74` 有。
- 该脚本头部自称是"存量库启用的**唯一入口**、可安全重复执行任意次"（`:16`），但严格执行它**不会**得到与 init 等价的 schema → 还必须额外跑 `V11`。而 V11 的存在只在 V11 自己的注释里说明，`db/enable` 头部未提。（同类：`db/enable` 头部 `:18` 引用的 `db/seed/02_ai_flow_rbac_seed.sql` **文件不存在**，实际文件是 `db/seed/04_rbac_ai_rollback_seed.sql`。）

**D-3（低，局部非幂等）`db/init/02_rbac_tables.sql:111-113` 的 `ALTER TABLE dept ADD COLUMN parent_id` 无存在性判断**
- 它依赖"`01_basic_tables.sql` 先 `DROP TABLE dept`"才安全。单独重跑 `02` 会失败；且它是 28 张表里**唯一**一个"建表脚本内部做 ALTER"的地方，破坏了"init 文件彼此独立可读"的性质。

**D-4（低，语义漂移）`sys_operation_log` 两处 DDL 注释不一致**
- init 版本表注释为 `'系统操作日志（只追加，供用户菜单「操作日志」消费）'`（`db/init/09_operation_log.sql:41`），V7 版本为 `'系统操作日志（只追加）'`（`V7__add_operation_log.sql:45`）。列结构一致，仅注释漂移；但说明"同一张表两个维护点"已经开始了。

> **未发现**：迁移脚本里**没有**发现"缺 `WHERE` 的全表 `UPDATE`/`DELETE`"这类破坏性写法。`V11:75-82` 的回填 `UPDATE` 带 `WHERE batch_no IS NULL`、`V11:98` 的 `DELETE FROM sys_role_menu WHERE menu_id = 13` 均带条件，重跑结果一致【已核实】。

### 1.4 种子数据审查

| 脚本 | 幂等方式 | 覆盖业务场景 | 风险 |
|---|---|---|---|
| `db/seed/01_rbac_seed.sql`（267 行） | **不幂等**。按固定 id 先 `DELETE ... WHERE id BETWEEN`再插入；`sys_menu` 直接 `DELETE FROM sys_menu`（全表清空） | 6 部门 / 4 角色（R100/R1/R2/R3）/ 6 用户 / 完整菜单与按钮权限 / 角色授权 | **① 含真实凭据**：`sys_user.password` 为 BCrypt 密文，明文规则是"口令=账号名"（自述 `01:5`）；位置 `db/seed/01_rbac_seed.sql:42-49`。**本文不抄录任何哈希值**。② 全表 `DELETE FROM sys_menu` 在活库重跑会连带删掉业务新增菜单与授权 |
| `db/seed/02_demo_task_seed.sql`（27 行） | ✅ 按 `task_no` 清场后插入 | 3 条监抽任务（省级水产/市级农残/省级瘦肉精），覆盖 3 个 `status` 与 3 个环节 | 无 |
| `db/seed/03_demo_flow_seed.sql`（272 行） | ✅ 只清 `sample_no LIKE 'DEMO-%'`；项目库按 `product_code` 判重（`WHERE NOT EXISTS`） | **全角色可自测链路**：DEMO-001(S10)→002(S30)→003(S40)→004(S60,含 1 个待判定项，可验放行红线)→005(S70)；并补"河蟹"标准库条目使既有样品可套库 | 依赖 `@lib_id` 会话变量；若 `product_lib_item` 先 `DELETE` 后 INSERT 中途失败，会留下"有头无明细"的半成品 |
| `db/seed/04_rbac_ai_rollback_seed.sql`（85 行） | ✅ 全 `INSERT IGNORE`（`sys_menu` 按主键、`sys_role_menu` 按唯一键去重） | AI 菜单 12 + 4 个按钮权限；131~134 四个**根级隐藏**回退/作废权限位；4 角色授权矩阵 | 文件头自述"存量库不要只跑本脚本，先跑 V11"（`:28-31`）——与 D-2 是同一类"执行顺序知识只存在于注释"的问题 |
| `db/seed/05_data_hygiene.sql`（181 行） | ✅ "目标态赋值 + 变更守卫"（`AND (judge_type <> 1 OR ...)`）与"按条件删除" | 数据修正：F22-a 菌落总数结果错填为文本、F22-b 缺最低检出限导致长期误报、F24 清理陈旧 `TEST-*` | 头部自述"属数据修正，请低峰执行、先备份"；**无事务包裹**（多条 `UPDATE` 逐条提交），中途失败会留下部分修正态 |

> **凭据纪律**：本仓库种子里的口令是"开发者占位 + BCrypt 密文"，非生产密钥；`lims.jwt.secret` 同样是 dev-only 占位串（`backend/src/main/resources/application.yml:3-4` 自述）。**新项目必须：(a) 种子不得含任何可用口令；(b) 首次启动强制改密；(c) JWT 密钥从环境变量读取。** 本文仅登记位置，未抄录值。

### 1.5 实体映射一致性抽样（3 张核心表）

| 抽样表 | DDL 位置 | 实体 | 一致性判定 |
|---|---|---|---|
| `sample_info` | `db/init/05_sample_tables.sql:31-82` | `entity/Sample.java` | ❌ **发现真不一致**：实体 `:164 voidStatus` 在 init DDL 中**无对应列**（仅 V8 有）→ D-1。其余 `status`→`SampleStatus`（`@EnumValue` 见 `common/enums/SampleStatus.java:49`）、`conclusion`→`ResultConclusion`(`:37`)、`reportType`→`ReportType`(`:39`)、`signature_url` 在 `sys_user`、金额 `fee`→`BigDecimal` 均一致 |
| `sample_result` | `db/init/07_result_tables.sql:31-63` | `entity/SampleResult.java` | ⚠️ **字段级一致**（12 个业务字段逐一对应，含 `remark`）；枚举 `conclusion`→`ResultConclusion`、`conclusion_source`→`ConclusionSource`（`common/enums/ConclusionSource.java:28` 有 `@EnumValue`）。**类型层不一致**：DDL `deleted BIGINT`，而基类 `entity/BaseEntity.java:41 private Integer deleted;`（所有实体共享）→ 见下方 R-1 |
| `product_lib_item` | `db/init/01_basic_tables.sql:107-131` | `entity/ProductLibItem.java` | ✅ 11 个业务字段全对应，`judge_type`→`Integer`（`ProductLibItem.java:47`）而非枚举。**规范偏差（非缺陷）**：`judge_type` 是判定算法分支而非业务状态，用 Integer 可接受，但与 `AGENTS 4.3`"业务状态字段用枚举"的口径不一致，未在 DECISIONS 登记 |

**R-1（潜在不一致，需登记）**：`BaseEntity.deleted` 为 `Integer`，而 `sample_item`/`sample_result` 的 `deleted` 是 `BIGINT` 且语义为"行自身 id"。`@TableLogic` + `@TableField(select = false)`（`BaseEntity.java:39-42`）意味着**读永不触发**，写只走 `SampleDataDisposer` 的显式 SQL，所以当前不炸。但这属于"类型不匹配却靠用法规避"，一旦有人用 `entity.setDeleted(...)` 就会静默截断/覆盖。**新项目应让逻辑删除列类型与实体一致，或干脆用 `deleted_at DATETIME NULL`。**

---

## 2. 测试资产盘点

### 2.1 精确数字（附命令）

```bash
# ① 测试类数量
$ find backend/src/test -name "*.java" | wc -l
27

# ② @Test 方法总数
$ grep -r "@Test" --include=*.java backend/src/test | wc -l
261

# ③ 测试类型注解命中（全部为 0 的项是重点）
$ for f in $(find backend/src/test -name "*.java"); do grep -m5 -nE "@SpringBootTest|@WebMvcTest|@MybatisTest|MockMvc|@Transactional|@Disabled|@Tag" $f; done
（无输出）

# ④ 测试资源与内存库
$ find backend/src/test/resources -type f        → No such file or directory（目录不存在）
$ grep -n "h2\|H2" backend/pom.xml               → 无输出（无 H2 依赖）

# ⑤ 框架导入统计
$ grep -rho "import org\.\(junit\|mockito\|springframework\)[a-zA-Z.]*" backend/src/test --include=*.java | sort | uniq -c | sort -rn
     27 import org.junit.jupiter.api.Test
     27 import org.junit.jupiter.api.DisplayName
     17 import org.junit.jupiter.api.BeforeEach
     10 import org.mockito.ArgumentCaptor
     10 import org.junit.jupiter.api.BeforeAll
      3 import org.junit.jupiter.api.AfterEach
      2 import org.springframework.security.core.context.SecurityContextHolder
      1 import org.mockito.InOrder
      1 import org.junit.jupiter.api.Nested
```
【已核实】**结论：27 类 / 261 项，100% 为 JUnit5 + Mockito 的纯单测；没有任何 Spring 上下文、没有 MockMvc、没有数据库、没有测试专用 profile、不使用 H2、不使用 `@Transactional` 回滚。**

> 这解释了 `STATUS.md` 的"261 项通过"为何与"后端不可编译"可以并存：**261 是 `@Test` 注解的静态条数（本轮可核实），"通过"是需要编译才能产生的结论（本轮不可核实，标 `【文档记载-未复验】`）**。

### 2.2 测试分类表（27 类，按 `@Test` 数量降序）

| 测试类 | 覆盖对象 | 类型 | 依赖 DB | 覆盖的业务链路 |
|---|---|---:|:---:|---|
| `judge/JudgeEngineTest` (34) | 判定引擎 jt1/jt2/jt3 + `--` 矩阵 | 纯单测 | ❌ | 结果判定（含边界值） |
| `impl/AuditServiceImplTest` (20) | 审核/退回/签发 | 纯单测(Mock mapper) | ❌ | S60→S70→S80、退回 S60→S50、放行红线 |
| `impl/ResultServiceImplTest` (19) | 结果录入/自动判定 | 纯单测 | ❌ | S40→S50→S60、覆盖式保存 |
| `impl/RollbackServiceImplTest` (15) | 回退服务编排 | 纯单测 | ❌ | 回退/恢复入口 |
| `impl/ItemServiceImplTest` (14) | 项目分解（套库） | 纯单测 | ❌ | S20→S30 |
| `common/enums/SampleStatusTransitionTest` (14) | 状态机白名单 | 纯单测 | ❌ | 正向/退回/回退三张表 |
| `impl/AssignServiceImplTest` (13) | 任务安排/自动分配/改派 | 纯单测 | ❌ | S30→S40 |
| `ai/parser/ParsersTest` (11) | 正文/表格解析器 | 纯单测 | ❌ | 知识入库前处理 |
| `common/enums/RollbackEdgePolicyTest` (11) | 回退边策略/可达目标/二次确认 | 纯单测 | ❌ | 回退白名单与敏感边 |
| `ai/GbRetrieverTest` (10) | ngram 检索串构造/降级 | 纯单测 | ❌ | 标准检索 |
| `rollback/RollbackExecutorTest` (9) | 单样品链式回退执行器 | 纯单测 | ❌ | 跨级回退 |
| `ai/AiAssistantServiceOfflineTest` (9) | AI 离线降级矩阵 | 纯单测 | ❌ | 4201/4203 降级 |
| `rollback/SampleDataDisposerTest` (8) | 下游数据失效/留档 | 纯单测 | ❌ | `deleted=自身id` 处置 |
| `impl/ReportVoidServiceImplTest` (8) | 报告作废/召回 | 纯单测 | ❌ | S80/S90 治理动作 |
| `config/OperationLogInterceptorTest` (8) | 路径→模块/动作派生 | 纯单测 | ❌ | 操作日志 |
| `ai/DomainGuardTest` (7) | 领域护栏词表/判序 | 纯单测 | ❌ | 越界拒答 |
| `ai/ChunkSplitterTest` (7) | 切块器（200~500 字目标） | 纯单测(含 `@TempDir`) | ❌ | 知识切分 |
| `ai/BusinessRuleAssemblerTest` (7) | 业务域确定性装配 | 纯单测 | ❌ | 业务问答零模型 |
| `ai/AiDomainIsolationTest` (7) | AI 域隔离红线 | 纯单测 | ❌ | AI 只写 `ai_*`/`gb_*` |
| `impl/SampleStatusLogServiceImplTest` (5) | 状态流水写入 | 纯单测 | ❌ | 流水追加 |
| `ai/flow/FlowGuideDeterministicTest` (5) | 流程引导确定性 | 纯单测 | ❌ | 同问同答 |
| `impl/ReportGenerateServiceImplTest` (4) | 报告生成门禁 | 纯单测 | ❌ | S80→S90 |
| `ai/companion/CompanionAndAnchorTest` (4) | 伴随查询/数值对齐 | 纯单测 | ❌ | 上下文触发 |
| `ai/OllamaClientOfflineTest` (4) | Ollama 离线路径 | 纯单测 | ❌ | HTTP 客户端降级 |
| `ai/OllamaHealthCheckerTest` (3) | 健康检查 fail-soft | 纯单测 | ❌ | `/ai/status` |
| `ai/GbIndexWorkerTest` (3) | 导入后台执行器 | 纯单测 | ❌ | 建索引 |
| `excel/SampleImportListenerTest` (2) | 采样单导入监听器 | 纯单测 | ❌ | Excel 导入 |

**"依赖 DB"一列全为 ❌ 的含义**：所有 mapper 都是 `mock(...)` 出来的替身（例：`impl/ResultServiceImplTest.java:14-20` 引入 `MybatisConfiguration` + `TableInfoHelper` 仅为让 MP 的 `LambdaQueryWrapper` 能解析实体元数据，**不连库**）。→ **SQL 正确性、索引有效性、唯一键冲突、事务边界，全部在测试视野之外。**

### 2.3 五类重点能力逐个核对（要求：给到 `测试类.方法名`）

| # | 能力 | 是否有测试 | 证据（类.方法:行） |
|---|---|:---:|---|
| 1 | **状态机非法迁移** | ✅ **有，较充分** | `SampleStatusTransitionTest.shouldRejectIllegalTransitions` (:41)、`shouldThrowBizExceptionWithCode400` (:58)、`shouldAllowOnlyS10ToS20ForRegistrationConfirm` (:67)、`shouldHaveNoOutgoingEdgeAtTerminalState` (:75)、`shouldMapCodeToEnumStrictly` (:83)、`shouldOnlyAllowReturnFromS60` (:126)、`shouldThrowBizExceptionOnIllegalReturn` (:141)、`shouldRejectIllegalRollbacks` (:176)、`rollbackTableIsIndependentFromForwardAndReturn` (:195)、`shouldThrowBizExceptionOnIllegalRollback` (:212)；另 `RollbackEdgePolicyTest` 11 项覆盖回退边/敏感边/二次确认 |
| 2 | **规则判定边界值** | ✅ **有，是全仓最扎实的一组** | `JudgeEngineTest.equalsLimit` (:111，`≤` 闭区间)、`belowLowerLimit` (:138，低于检出限视同未检出)、`scaleInsensitiveCompare` (:149，`0.5` vs `0.50` 走 `compareTo`)、`nullLowerLimitFallsThrough` (:161)、`detectedAtLimit` (:188)、`numericWithNullLowerLimit` (:210，**禁止默判合格，必须待判定+WARN**)、`atOrAboveLimit` (:251)、`dashVariants` (:282，全角破折号/单个 `-`)、`jt3` 组 `manualQualified/manualUnqualified/未选择→待判定` (:299/:312/:317) |
| 3 | **权限 401/403** | ❌ **无测试覆盖** | `grep -rn "401\|403\|AccessDenied\|@PreAuthorize" backend/src/test` **零命中**（唯一像命中是 `ItemServiceImplTest.java:43` 注释里的"（T-401，…）"任务号）。`RollbackEdgePolicyTest.java:48-56` 只断言**权限标识字符串常量**（`"rollback:sensitive"`/`"rollback:execute"`），不涉及鉴权行为。生产代码的两个出口 `config/SecurityConfig.java:76-77`（`restAuthenticationEntryPoint` / `restAccessDeniedHandler`）**无任何测试** |
| 4 | **报告签发后不可改** | ⚠️ **间接、不完整**；**无直接断言** | 间接：`ReportGenerateServiceImplTest.非「已签发」（如 S60）→ 400` (:205)、`ReportVoidServiceImplTest.作废：S80→写 report_void，status 保持 80` (:95)、`召回：voidStatus=2，status 保持 90` (:139)、`AuditServiceImplTest.明细：已审核(S70)→allowSign=true、allowAudit=false` (:588)、`RollbackEdgePolicyTest` 断言 S80/S90 出发一律 4102/4103 (:96-109)。**缺口**：`grep -rn "S80\|S90" backend/src/test` 在 `ResultServiceImplTest` / `ItemServiceImplTest` / `AssignServiceImplTest` / `SampleImportListenerTest` 中**零命中** → 没有"样品已 S80/S90 后调用录入/分解/改派/导入接口必须被拒"的用例。考虑到 `ReportVoidServiceImplTest` 证明了"已签发后仍存在写入路径（作废/召回）"，这条边界**必须补测** |
| 5 | **事务回滚** | ❌ **无测试覆盖** | 生产代码有 39 处 `@Transactional`（`grep -rn "@Transactional" backend/src/main/java \| wc -l` → 39，分布于 `AssignServiceImpl/AuditServiceImpl/ItemServiceImpl/ReportGenerateServiceImpl/ReportVoidServiceImpl/ResultServiceImpl/RollbackServiceImpl/AiAssistantServiceImpl/GbIndexServiceImpl` 等），但**测试侧 0 处 `@Transactional`、0 个 Spring 上下文** → 单测里 mock mapper 抛异常只能验证"异常被抛出"，**无法验证"已写入的行被回滚"**。这是本项目测试体系最大的结构性缺口 |

### 2.4 测试基类 / 配置

- **无测试基类**（`grep -rn "abstract class .*Test" backend/src/test` 无命中）；每个测试类自带 `@BeforeEach`/`@BeforeAll`。
- **不使用 H2**（pom 无 `h2` 依赖）。
- **不使用 `@Transactional` 回滚**（无 Spring 上下文，无从谈起）。
- **无测试专用 profile**：`src/test/resources` 目录不存在，因此**没有 `application-test.yml`**；任何依赖 `@Value`/`@ConfigurationProperties` 的类只能靠 `new` + 反射/构造注入（这也解释了为何 `AiProperties` 的默认值都被写死在字段上，见 `04` 文档）。
- **`@TempDir` 仅 1 处**（`ChunkSplitterTest`），用于切块器落盘断言。

> **判据提醒（题目要求）**：本文所有"有/无覆盖"的判断**均基于方法名 + 断言内容 + 注解**，**未**使用"测试文件数量/`@Test` 数量"替代覆盖判断。`@Test` 数量只用于核对 `STATUS.md` 的 261 这个声明。

---

## 3. 构建与门禁真实复跑

### 3.1 `pom.xml` 与工具链事实

| 项 | 实测值 | 证据 |
|---|---|---|
| Spring Boot | **3.3.2** | `backend/pom.xml:9-10`（`spring-boot-starter-parent`） |
| `java.version` | **17** | `backend/pom.xml:21` |
| `maven.compiler.release` | **未显式声明** → 由 starter-parent 从 `java.version` 派生 | `grep -n "release\|source>\|target>" backend/pom.xml` 无命中；编译日志显示 `javac [debug parameters release 17]` |
| `project.build.sourceEncoding` | UTF-8 | `backend/pom.xml:22` |
| 关键依赖 | mybatis-plus 3.5.7 / jjwt 0.12.6 / easyexcel 3.3.4 / jsoup 1.18.3 / lombok 1.18.34 | `backend/pom.xml:24-27,105-106,149` |
| Maven | **3.8.8 存在**（`D:\Program Files\apache-maven-3.8.8`），默认 `Java version: 1.8.0_504` | `mvn -v`【已核实】 |
| JDK | 仅 `jdk-8`、`jdk-11`（`/d/Program Files/Java/`），**无 17** | `ls "/d/Program Files/Java"`【已核实】 |

> ⚠️ **与 `00-environment-baseline.md` 的冲突**：基线 §3 记"Maven 未安装（`mvn` 不存在）""`C:\Program Files\Java` 不存在"。本轮实测 **Maven 3.8.8 可用、Java 装在 `D:\Program Files\Java\jdk-8|jdk-11`**（不在默认 `C:\Program Files\Java`，且 `java` 在 PATH 上指向 jdk-8）。详见 §4.2。

### 3.2 复跑 1：默认 JDK 8

```bash
$ cd /d/wxxm/_reference/lims/backend && mvn -o -DskipTests compile
EXIT=1
```
- `[INFO] Compiling 303 source files with javac [debug parameters release 17] to target\classes`（**注意：依赖解析、resources 插件全部成功，才走到 compile**）
- `[ERROR] COMPILATION ERROR :` 共 **209 行 ERROR**，涉及 **8 个源文件**
- 关键报错原文（日志为 GBK，`iconv` 转码后）：
  - `OperationLogInterceptor.java:[140,39] 需要')'`、`[140,43] 非法的表达式开始`
  - `DomainGuard.java:[66,39] 非法字符: '\u3001'`、`[67,23] 非法字符: '\uff1a'`
- 特征统计：含 `\u3001`/`\uff1a` 的行 18 行 → **症状是"javac 用平台编码 GBK 读 UTF-8 源码"**。

### 3.3 复跑 2：切到 JDK 11（隔离根因）

```bash
$ JAVA_HOME="/d/Program Files/Java/jdk-11" mvn -o -DskipTests compile
EXIT=1
[INFO] Compiling 303 source files with javac [debug parameters release 17] to target\classes
[ERROR] Failed to execute goal ...:maven-compiler-plugin:3.13.0:compile ...:
        Fatal error compiling: 错误: 不支持发行版本 17
Total time: 3.122 s     ERROR 行数 = 7
```
**判定【已核实】**：
1. **根因是 JDK 版本不足**（不是依赖缺失）：JDK11 干净地报 `不支持发行版本 17`，3 秒失败。
2. **JDK8 那次是"编码错误掩盖了版本错误"**：javac 8 对 `--release 17` 未给出"不支持的 release"而是逐文件报语法/非法字符，噪声淹没了真因。→ 判"编码问题是否 JDK8 专属伪像"为 **【待确认】**（JDK11 更早失败，无法观察到编码阶段）。
3. **离线仓库侧已就绪**：两次运行都在 compile 阶段才失败，说明 3.3.2 全栈依赖离线可解析。抽查：
   ```bash
   $ ls ~/.m2/repository/org/springframework/boot/spring-boot/        → 3.3.2
   $ ls ~/.m2/repository/org/springframework/boot/spring-boot-starter-web/ → 3.3.2
   $ ls ~/.m2/repository/com/baomidou/                                → mybatis-plus* 6 个 artifact
   $ ls ~/.m2/repository/com/alibaba/easyexcel/                       → 3.3.4
   $ ls ~/.m2/repository/io/jsonwebtoken/                             → jjwt-api/impl/jackson/root
   $ ls ~/.m2/repository/org/jsoup/                                   → 1.18.3
   $ ls ~/.m2/repository/org/projectlombok/lombok/                    → 1.18.34
   $ ls ~/.m2/repository/org/springframework/boot/spring-boot-starter-aop
     → No such file or directory          ← 唯一缺口，与 09_operation_log.sql 的设计说明吻合
   $ du -sh ~/.m2/repository                                          → 95M
   ```
4. **推论【推断】**：**装上 JDK 17 后离线构建大概率可行**（依赖齐备、AOP 缺口已被架构规避）。**未执行验证**，因为本轮禁止安装 JDK。

### 3.4 前端门禁复跑 + 产物清理

```bash
$ cd /d/wxxm/_reference/lims/frontend && ls node_modules | wc -l   → 164   （顶层条目数）
$ npx vue-tsc --noEmit                                             → EXIT=0
$ wc -l /tmp/vuetsc.log                                            → 0 /tmp/vuetsc.log
```
- 【已核实】**类型检查通过：退出码 0、输出 0 行**（耗时 ~21s）。未执行 `npm install`；未执行 `vite build`（避免产生 `dist-*`；基线 §6.1 已核实过构建，本文不重复）。
- 清理与洁净性验证（**参考仓库零污染**）：
  ```bash
  $ rm -rf backend/target
  $ git -C /d/wxxm/_reference/lims status --porcelain
  （空输出）
  $ git -C /d/wxxm/_reference/lims status --porcelain | wc -l
  0
  $ git log --oneline -1
  f557e0c docs(test,knowledge): 会话隔离回归脚本入库 + 选型与验收口径沉淀
  ```
  → **工作区仍干净，HEAD 未变**。

---

## 4. 结论：可复现 / 不可复现

### 4.1 本轮结论表

| 项 | 可否复现 | 结论 | 等级 |
|---|---|:---:|---|
| 28 张实体表的存在与结构 | ✅ | 静态审查完成，全部字段/索引/约束已登记 | 【已核实】 |
| `db/init/*.sql` 可成功执行 | ❌ | 无 MySQL、3306 无监听 → 只能静态审查；且已定位 D-1 会使 init 路径跑出的库与后端不兼容 | 【已核实】为"不可执行" |
| `db/migrations/*.sql` 幂等性 | ⚠️ 部分 | 机制审查证实（information_schema + PREPARE、V1 的 SIGNAL 断言），**但"重跑两次结果一致"未执行验证** | 机制【已核实】/ 效果【待确认】 |
| 种子数据可执行、覆盖场景 | ⚠️ 部分 | 幂等口径已逐脚本判定；执行未验证 | 同上 |
| 27 类 / 261 `@Test` 的存在 | ✅ | 命令可复现 | 【已核实】 |
| 261 项**通过** | ❌ | 无 JDK17 → 不可编译 → 不可跑 | 【文档记载-未复验】 |
| 测试覆盖状态机/判定边界 | ✅ | 逐方法核对，结论"有且较扎实" | 【已核实】 |
| 测试覆盖 401/403、事务回滚 | ✅（结论是"无"） | grep + 注解全量核对 | 【已核实】 |
| 后端可编译 | ❌ | 退出码 1，JDK 版本不足（JDK11 原文 `不支持发行版本 17`） | 【已核实】 |
| 前端 `vue-tsc` 通过 | ✅ | 退出码 0、0 行输出 | 【已核实】 |
| 参考仓库未被污染 | ✅ | `git status --porcelain` 空、HEAD `f557e0c` | 【已核实】 |

### 4.2 与 `00-environment-baseline.md` §6 的交叉核对

| 基线记载 | 本轮实测 | 判定 |
|---|---|:---:|
| §6「前端 `vue-tsc`/eslint/`vite build` 全绿 → ✅ 已核实」 | `npx vue-tsc --noEmit` 退出码 0、0 行输出 | ✅ **一致（新增独立证据）** |
| §6「后端 261 项单测通过 → ❌ 不可验证（无 JDK/Maven）」 | 261 这个**数字**本轮可核实（`grep -c`）；不可核实的是"通过" | ⚠️ **补充**：基线未区分"条数可核实"与"结果不可核实"，易被误读为"连测试有多少都不知道" |
| §3「Maven 未安装（`mvn` 不存在）」 | `mvn` 存在，**3.8.8**，`Maven home: D:\Program Files\apache-maven-3.8.8` | ❌ **冲突（基线过期/环境已变）** |
| §3「JDK 未安装（`C:\Program Files\Java` 不存在）」 | JDK **8/11 已安装于 `D:\Program Files\Java\`**，`java` 在 PATH（指向 jdk-8） | ❌ **冲突（路径判断有误）**；但"**无 17**"这一点**一致** |
| §3「Ollama 零模型 `{"models":[]}`」 | 本轮复核 `curl -s http://127.0.0.1:11434/api/tags` → `{"models":[]}` | ✅ **一致** |
| §6.1「npm 安装 **225** 包」 | `ls node_modules \| wc -l` → **164** 个顶层条目 | ⚠️ **口径不同**（npm 计传递包总数，`ls` 计顶层目录）。非冲突，但**结论里不应写成"225 个包存在于 node_modules"** |
| §3.1「离线仓缺 AOP → 改用 HandlerInterceptor」 | `~/.m2/.../spring-boot-starter-aop` 确不存在；其余 3.3.2 全栈齐备（95MB） | ✅ **一致，且新增了"其余依赖齐备，装 JDK17 后可离线构建"这一正向证据** |

### 4.3 对目标项目的 5 条硬建议（来自本轮数据考古）

1. **单一 DDL 真相**：只保留"迁移链"，禁止 `db/init` 与 `db/migrations` 双轨并行（D-1 的根因）。若必须保留 init，加一条 CI 断言："用 init 建库后的 `information_schema` 与用迁移链建库后的信息模式**必须逐列相等**"。
2. **逻辑删除重设计**：用 `deleted_at DATETIME NULL` + 唯一键不含删除位（或 `(业务键, deleted_at)`），彻底摆脱"BIGINT 存自身 id + 禁写 baseMapper.delete"的隐性约束（R-1 与 `sample_item` 方案）。
3. **补三类测试**（按风险排序）：① 用 Testcontainers-MySQL 或 H2+MySQL 模式的**仓储/事务集成测试**（验唯一键、`@Transactional` 回滚、乐观 UPDATE 影响 0 行）；② `@SpringBootTest + MockMvc` 的 **401/403 矩阵**；③ **终态不可变测试**（S80/S90 对录入/分解/改派/导入接口必须 400）。
4. **迁移安全网**：把 V1 的 `SIGNAL SQLSTATE` fail-loud 断言模式固化为团队规范；每个迁移末尾附 `SELECT ... should_be_N` 自检（本仓库已做到，值得继承）。
5. **种子不含凭据** + 首次启动强制改密 + JWT 密钥走环境变量（本仓库是 dev 占位，但"口令=账号名"的规则**绝不能带进新项目**）。

---

## 附录 A：本轮执行命令清单（可复现）

| # | 命令 | 用途 |
|---|---|---|
| 1 | `grep -n "CREATE TABLE \`" db/init/*.sql` | 枚举 28 张表 + 行号定位 |
| 2 | `wc -l db/init/*.sql db/migrations/*.sql db/seed/*.sql db/enable/*.sql` | 3300 行 SQL 规模 |
| 3 | `grep -rn "void_status" db/ backend/src/main/java` | 定位 D-1 |
| 4 | `grep -n "batch_no\|step_count" db/enable/2026-09-18-enable-existing-db.sql` | 定位 D-2（0 命中） |
| 5 | `find backend/src/test -name "*.java" \| wc -l` / `grep -r "@Test" --include=*.java backend/src/test \| wc -l` | 27 / 261 |
| 6 | `grep -rc "@Test" --include=*.java backend/src/test \| sort -t: -k2 -rn` | 每类 @Test 数 |
| 7 | `grep -rn "401\|403\|AccessDenied\|@PreAuthorize" backend/src/test` | 权限测试缺失证据 |
| 8 | `grep -rn "@Transactional" backend/src/main/java --include=*.java \| wc -l` | 39 处生产事务注解 |
| 9 | `mvn -o -DskipTests compile` / `JAVA_HOME=jdk-11 mvn -o -DskipTests compile` | 退出码 1 / 1，根因隔离 |
| 10 | `ls ~/.m2/repository/org/springframework/boot/*` / `du -sh ~/.m2/repository` | 离线仓齐备性（95M） |
| 11 | `npx vue-tsc --noEmit` | 退出码 0、0 行 |
| 12 | `rm -rf backend/target && git status --porcelain` | 产物清理 + 洁净性 |

## 附录 B：本文未做的事（交接注意）

- **未执行**任何 SQL：所有"能否跑通"的判断都是静态推导，**不含执行证据**。
- **未安装** JDK17 / MySQL / Docker（本轮禁止改动环境）。
- **未跑** `mvn test`：连 compile 都不通过，`test` 必然失败，跑它只会产生无信息量的日志。
- **未审查**前端测试资产（参考仓库 `frontend` 无测试目录，归 `02` 文档）。
