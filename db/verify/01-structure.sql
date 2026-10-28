-- =============================================================================
-- 01-structure.sql —— 结构验收（可复现，不含任何主观判断）
-- 依据 docs/design/09-db-schema.md §2（24 表）、§3（逐表列/索引/约束/触发器）、§6.3
--
-- 运行方式（单会话，脚本内部用 TEMPORARY TABLE 承载期望值）：
--   MYSQL_PWD=$DB_PASSWORD "<mysql>" -h 127.0.0.1 -P 3306 -uroot \
--     --default-character-set=utf8mb4 --table wxxm_test < db/verify/01-structure.sql
--   或直接： bash db/verify/run-verify.sh
--
-- 输出约定：每个结果集固定 4 列 —— check_name / expected / actual / result(PASS|FAIL)
-- 判读：任何一行 result=FAIL 即结构不合格；run-verify.sh 以「行尾 TAB+FAIL」计数。
-- 注：TABLES / TRIGGERS 计数一律排除 flyway_schema_history（09 §8 第 28 行）。
-- =============================================================================

SET NAMES utf8mb4;

DROP TEMPORARY TABLE IF EXISTS t_exp_table;
DROP TEMPORARY TABLE IF EXISTS t_exp_uk;
DROP TEMPORARY TABLE IF EXISTS t_exp_idx;
DROP TEMPORARY TABLE IF EXISTS t_exp_gen;
DROP TEMPORARY TABLE IF EXISTS t_exp_trg;

-- 期望：24 张业务表（§2 / §6.3）
CREATE TEMPORARY TABLE t_exp_table (name VARCHAR(64) NOT NULL PRIMARY KEY);
INSERT INTO t_exp_table (name) VALUES
  ('branch'),('sys_user'),('sys_role'),('sys_menu'),('sys_user_role'),('sys_role_menu'),
  ('customer'),('device'),('part'),('part_stock'),
  ('repair_order'),('order_status_log'),
  ('diagnosis_revision'),('quote_version'),('quote_item'),
  ('part_stock_txn'),('part_usage'),
  ('qc_check'),('qc_item'),('report_version'),
  ('attachment'),('approval_record'),('after_sales_case'),
  ('idempotency_record');

-- 期望：24 个唯一键（逐表取自 §3，名称一字不改）
CREATE TEMPORARY TABLE t_exp_uk (tbl VARCHAR(64) NOT NULL, idx VARCHAR(64) NOT NULL);
INSERT INTO t_exp_uk (tbl, idx) VALUES
  ('branch','uk_branch_code'),
  ('sys_user','uk_sys_user_username'),
  ('sys_role','uk_sys_role_code'),
  ('sys_menu','uk_sys_menu_perm'),
  ('sys_user_role','uk_sys_user_role'),
  ('sys_role_menu','uk_sys_role_menu'),
  ('customer','uk_customer_phone'),
  ('device','uk_device_sn'),
  ('part','uk_part_code'),
  ('part_stock','uk_part_stock'),
  ('repair_order','uk_ro_order_no'),
  ('diagnosis_revision','uk_dr_order_rev'),
  ('quote_version','uk_qv_order_ver'),
  ('quote_version','uk_qv_active'),
  ('quote_item','uk_qi_version_line'),
  ('part_stock_txn','uk_pst_biz_key'),
  ('part_usage','uk_pu_order_part'),
  ('qc_check','uk_qc_order_round'),
  ('qc_item','uk_qci_check_code'),
  ('report_version','uk_rv_report_no'),
  ('report_version','uk_rv_order_ver'),
  ('after_sales_case','uk_asc_case_no'),
  ('after_sales_case','uk_asc_active'),
  ('idempotency_record','uk_idem_scope_key');

-- 期望：36 个二级索引（§3 逐表「索引」列）
CREATE TEMPORARY TABLE t_exp_idx (tbl VARCHAR(64) NOT NULL, idx VARCHAR(64) NOT NULL);
INSERT INTO t_exp_idx (tbl, idx) VALUES
  ('branch','idx_branch_parent'),
  ('sys_user','idx_sys_user_branch'),
  ('sys_menu','idx_sys_menu_parent'),
  ('sys_user_role','idx_sys_user_role_role'),
  ('sys_role_menu','idx_sys_role_menu_menu'),
  ('device','idx_device_customer'),
  ('repair_order','idx_ro_status_branch'),
  ('repair_order','idx_ro_customer'),
  ('repair_order','idx_ro_device'),
  ('repair_order','idx_ro_created'),
  ('repair_order','idx_ro_related'),
  ('repair_order','idx_ro_warranty_end'),
  ('repair_order','idx_ro_cancel'),
  ('order_status_log','idx_osl_order'),
  ('order_status_log','idx_osl_req'),
  ('order_status_log','idx_osl_created'),
  ('diagnosis_revision','idx_dr_order'),
  ('quote_version','idx_qv_order'),
  ('quote_item','idx_qi_version'),
  ('quote_item','idx_qi_part'),
  ('part_stock_txn','idx_pst_order'),
  ('part_stock_txn','idx_pst_part'),
  ('part_stock_txn','idx_pst_operated'),
  ('qc_check','idx_qc_order'),
  ('qc_item','idx_qci_check'),
  ('report_version','idx_rv_dr'),
  ('report_version','idx_rv_qv'),
  ('report_version','idx_rv_qc'),
  ('after_sales_case','idx_asc_order'),
  ('after_sales_case','idx_asc_status'),
  ('approval_record','idx_apr_biz'),
  ('approval_record','idx_apr_approver'),
  ('attachment','idx_att_biz'),
  ('attachment','idx_att_sha'),
  ('idempotency_record','idx_idem_expires'),
  ('idempotency_record','idx_idem_resource');

-- 期望：6 个生成列（V1 sys_user / V2 ×3 / V4 quote_version / V7 after_sales_case）
-- ⚠️ 与 T-P102 任务书「5 个」不一致：逐版本累加实为 6 个（见 README 「已知偏差」）。
CREATE TEMPORARY TABLE t_exp_gen (tbl VARCHAR(64) NOT NULL, col VARCHAR(64) NOT NULL);
INSERT INTO t_exp_gen (tbl, col) VALUES
  ('sys_user','active_flag'),
  ('customer','active_flag'),
  ('device','active_flag'),
  ('part','active_flag'),
  ('quote_version','active_flag'),
  ('after_sales_case','active_case');

-- 期望：7 个触发器（§6.2 方案 A）
CREATE TEMPORARY TABLE t_exp_trg (name VARCHAR(64) NOT NULL PRIMARY KEY);
INSERT INTO t_exp_trg (name) VALUES
  ('trg_quote_version_bu'),('trg_quote_item_bu'),('trg_quote_item_bd'),
  ('trg_qc_check_bu'),('trg_report_version_bu'),('trg_report_version_bd'),
  ('trg_after_sales_case_bu');

-- ---------------------------------------------------------------------------
-- 1. 表数
-- ---------------------------------------------------------------------------
SELECT '01a_table_count' AS check_name, '24' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 24, 'PASS', 'FAIL') AS result
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME NOT IN ('flyway_schema_history');

SELECT '01b_flyway_history_exists' AS check_name, '1' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 1, 'PASS', 'FAIL') AS result
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'flyway_schema_history';

-- ---------------------------------------------------------------------------
-- 2. 24 张表逐个存在
-- ---------------------------------------------------------------------------
SELECT CONCAT('02_table_exists:', e.name) AS check_name, 'EXISTS' AS expected,
       IF(i.TABLE_NAME IS NULL, 'MISSING', 'EXISTS') AS actual,
       IF(i.TABLE_NAME IS NULL, 'FAIL', 'PASS') AS result
  FROM t_exp_table e
  LEFT JOIN information_schema.TABLES i
         ON i.TABLE_SCHEMA = DATABASE() AND i.TABLE_NAME = e.name
 ORDER BY e.name;

-- ---------------------------------------------------------------------------
-- 3. 每张表的 ENGINE / TABLE_COLLATION
-- ---------------------------------------------------------------------------
SELECT CONCAT('03_engine_collation:', e.name) AS check_name,
       'InnoDB/utf8mb4_0900_ai_ci' AS expected,
       COALESCE(CONCAT(i.ENGINE, '/', i.TABLE_COLLATION), 'MISSING') AS actual,
       IF(i.ENGINE = 'InnoDB' AND i.TABLE_COLLATION = 'utf8mb4_0900_ai_ci', 'PASS', 'FAIL') AS result
  FROM t_exp_table e
  LEFT JOIN information_schema.TABLES i
         ON i.TABLE_SCHEMA = DATABASE() AND i.TABLE_NAME = e.name
 ORDER BY e.name;

-- ---------------------------------------------------------------------------
-- 4. 生成列：GENERATION_EXPRESSION 非空（6 个）
-- ---------------------------------------------------------------------------
SELECT CONCAT('04_generated_column:', e.tbl, '.', e.col) AS check_name,
       'GENERATION_EXPRESSION<>''' AS expected,
       COALESCE(NULLIF(c.GENERATION_EXPRESSION, ''), 'EMPTY_OR_MISSING') AS actual,
       IF(c.COLUMN_NAME IS NOT NULL AND c.GENERATION_EXPRESSION <> '', 'PASS', 'FAIL') AS result
  FROM t_exp_gen e
  LEFT JOIN information_schema.COLUMNS c
         ON c.TABLE_SCHEMA = DATABASE() AND c.TABLE_NAME = e.tbl AND c.COLUMN_NAME = e.col
 ORDER BY e.tbl, e.col;

-- ---------------------------------------------------------------------------
-- 5. 索引清单：24 个唯一键 + 36 个二级索引逐个存在且类型正确
-- ---------------------------------------------------------------------------
SELECT CONCAT('05a_unique_key:', e.tbl, '.', e.idx) AS check_name,
       'UNIQUE' AS expected,
       COALESCE(CAST(MAX(s.NON_UNIQUE) AS CHAR), 'MISSING') AS actual,
       IF(MAX(s.NON_UNIQUE) = 0, 'PASS', 'FAIL') AS result
  FROM t_exp_uk e
  LEFT JOIN information_schema.STATISTICS s
         ON s.TABLE_SCHEMA = DATABASE() AND s.TABLE_NAME = e.tbl AND s.INDEX_NAME = e.idx
 GROUP BY e.tbl, e.idx
 ORDER BY e.tbl, e.idx;

SELECT CONCAT('05b_index:', e.tbl, '.', e.idx) AS check_name,
       'NON_UNIQUE_INDEX' AS expected,
       IF(MAX(s.INDEX_NAME) IS NULL, 'MISSING', 'EXISTS') AS actual,
       IF(MAX(s.INDEX_NAME) IS NULL, 'FAIL', 'PASS') AS result
  FROM t_exp_idx e
  LEFT JOIN information_schema.STATISTICS s
         ON s.TABLE_SCHEMA = DATABASE() AND s.TABLE_NAME = e.tbl AND s.INDEX_NAME = e.idx
 GROUP BY e.tbl, e.idx
 ORDER BY e.tbl, e.idx;

-- ---------------------------------------------------------------------------
-- 6. CHECK 约束：总数 65（V1 6 + V2 6 + V3 9 + V4 17 + V5 8 + V6 8 + V7 9 + V8 2）
-- ---------------------------------------------------------------------------
SELECT '06a_check_constraint_total' AS check_name, '65' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 65, 'PASS', 'FAIL') AS result
  FROM information_schema.TABLE_CONSTRAINTS
 WHERE CONSTRAINT_SCHEMA = DATABASE() AND CONSTRAINT_TYPE = 'CHECK';

SELECT CONCAT('06b_check_count:', TABLE_NAME) AS check_name,
       CAST(exp_cnt AS CHAR) AS expected,
       CAST(act_cnt AS CHAR) AS actual,
       IF(act_cnt = exp_cnt, 'PASS', 'FAIL') AS result
  FROM (
    SELECT x.tbl AS TABLE_NAME, x.exp_cnt,
           (SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS tc
             WHERE tc.CONSTRAINT_SCHEMA = DATABASE()
               AND tc.CONSTRAINT_TYPE = 'CHECK'
               AND tc.TABLE_NAME = x.tbl) AS act_cnt
      FROM (
        SELECT 'branch' AS tbl, 2 AS exp_cnt UNION ALL
        SELECT 'sys_user', 1 UNION ALL
        SELECT 'sys_role', 1 UNION ALL
        SELECT 'sys_menu', 2 UNION ALL
        SELECT 'customer', 1 UNION ALL
        SELECT 'device', 1 UNION ALL
        SELECT 'part', 2 UNION ALL
        SELECT 'part_stock', 2 UNION ALL
        SELECT 'repair_order', 8 UNION ALL
        SELECT 'order_status_log', 1 UNION ALL
        SELECT 'diagnosis_revision', 5 UNION ALL
        SELECT 'quote_version', 7 UNION ALL
        SELECT 'quote_item', 5 UNION ALL
        SELECT 'part_stock_txn', 6 UNION ALL
        SELECT 'part_usage', 2 UNION ALL
        SELECT 'qc_check', 3 UNION ALL
        SELECT 'qc_item', 2 UNION ALL
        SELECT 'report_version', 3 UNION ALL
        SELECT 'attachment', 2 UNION ALL
        SELECT 'approval_record', 2 UNION ALL
        SELECT 'after_sales_case', 5 UNION ALL
        SELECT 'idempotency_record', 2
      ) x
  ) y
 ORDER BY TABLE_NAME;

-- ---------------------------------------------------------------------------
-- 7. 触发器：7 个逐个存在，且绑定的事件/时机正确
-- ---------------------------------------------------------------------------
SELECT CONCAT('07_trigger:', e.name) AS check_name,
       'BEFORE UPDATE|BEFORE DELETE' AS expected,
       COALESCE(CONCAT(t.ACTION_TIMING, ' ', t.EVENT_MANIPULATION), 'MISSING') AS actual,
       IF(t.ACTION_TIMING = 'BEFORE'
          AND t.EVENT_MANIPULATION IN ('UPDATE','DELETE'), 'PASS', 'FAIL') AS result
  FROM t_exp_trg e
  LEFT JOIN information_schema.TRIGGERS t
         ON t.TRIGGER_SCHEMA = DATABASE() AND t.TRIGGER_NAME = e.name
 ORDER BY e.name;

SELECT '08_trigger_total' AS check_name, '7' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 7, 'PASS', 'FAIL') AS result
  FROM information_schema.TRIGGERS
 WHERE TRIGGER_SCHEMA = DATABASE();

-- ---------------------------------------------------------------------------
-- 9. 种子行数（09 §7 契约；结构验收的一部分：种子没造业务单据）
-- ---------------------------------------------------------------------------
SELECT '09a_seed_branch' AS check_name, '1' AS expected,
       CAST((SELECT COUNT(*) FROM branch) AS CHAR) AS actual,
       IF((SELECT COUNT(*) FROM branch) = 1, 'PASS', 'FAIL') AS result;

-- 09b 口径（T-P111 / V9 之后）：sys_menu 总行数 = 37（5 目录 + 32 权限行）。
-- 深检（32 码集合 / 111 授权对 / 目录非空壳 / path 规则）交给 05-rbac.sql，本文件不重复。
SELECT '09b_seed_roles_users_menus' AS check_name, '7/5/37' AS expected,
       CONCAT((SELECT COUNT(*) FROM sys_role), '/',
              (SELECT COUNT(*) FROM sys_user), '/',
              (SELECT COUNT(*) FROM sys_menu)) AS actual,
       IF((SELECT COUNT(*) FROM sys_role) = 7
          AND (SELECT COUNT(*) FROM sys_user) = 5
          AND (SELECT COUNT(*) FROM sys_menu) = 37, 'PASS', 'FAIL') AS result;

SELECT '09c_seed_parts_stocks' AS check_name, '3/3' AS expected,
       CONCAT((SELECT COUNT(*) FROM part), '/', (SELECT COUNT(*) FROM part_stock)) AS actual,
       IF((SELECT COUNT(*) FROM part) = 3 AND (SELECT COUNT(*) FROM part_stock) = 3, 'PASS', 'FAIL') AS result;

SELECT '09d_no_business_documents' AS check_name, '0' AS expected,
       CAST((SELECT COUNT(*) FROM customer) + (SELECT COUNT(*) FROM device)
          + (SELECT COUNT(*) FROM repair_order) + (SELECT COUNT(*) FROM quote_version)
          + (SELECT COUNT(*) FROM report_version) + (SELECT COUNT(*) FROM after_sales_case) AS CHAR) AS actual,
       IF((SELECT COUNT(*) FROM customer) + (SELECT COUNT(*) FROM device)
          + (SELECT COUNT(*) FROM repair_order) + (SELECT COUNT(*) FROM quote_version)
          + (SELECT COUNT(*) FROM report_version) + (SELECT COUNT(*) FROM after_sales_case) = 0,
          'PASS', 'FAIL') AS result;

-- RBAC 两处「行数契约」的浅口径（T-P111 / 设计 10 §2.3、§4 A1/A7）。
-- 只断行数，不在这里断集合归属 —— 逐码对账在 05-rbac.sql（32 码集合 / 111 对双向差集）。
SELECT '09e_seed_menu_perm_codes' AS check_name, '32' AS expected,
       CAST((SELECT COUNT(*) FROM sys_menu WHERE perm_code IS NOT NULL) AS CHAR) AS actual,
       IF((SELECT COUNT(*) FROM sys_menu WHERE perm_code IS NOT NULL) = 32, 'PASS', 'FAIL') AS result;

SELECT '09f_seed_role_grant_pairs' AS check_name, '111' AS expected,
       CAST((SELECT COUNT(*) FROM sys_role_menu) AS CHAR) AS actual,
       IF((SELECT COUNT(*) FROM sys_role_menu) = 111, 'PASS', 'FAIL') AS result;

DROP TEMPORARY TABLE IF EXISTS t_exp_table;
DROP TEMPORARY TABLE IF EXISTS t_exp_uk;
DROP TEMPORARY TABLE IF EXISTS t_exp_idx;
DROP TEMPORARY TABLE IF EXISTS t_exp_gen;
DROP TEMPORARY TABLE IF EXISTS t_exp_trg;
