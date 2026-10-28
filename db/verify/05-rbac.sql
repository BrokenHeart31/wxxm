-- ============================================================================
-- 05-rbac.sql —— RBAC 权限对账（T-P111 / V9 落地后的独立判据）
-- 依据 docs/design/10-rbac-v9-design.md §2.3（只认集合）、§4（A1–A9）、§8
--
-- 运行（只读，不写任何业务表；临时表是会话级对象，连接释放即消失）：
--   MYSQL_PWD=... mysql -h 127.0.0.1 -P 3306 -uroot -B -N \
--       --default-character-set=utf8mb4 wxxm_test < db/verify/05-rbac.sql
--
-- 输出格式与 01-structure.sql 完全一致：check_name / expected / actual / PASS|FAIL
--   · result 只允许 PASS / FAIL 两个值，由 run-verify.sh 计数比对
--   · 本文件**不引用** _logs/ 下任何文件：111 个授权对与 32 个权限码全部内联，
--     否则换台机器就断（_logs 不入库）
--
-- 为什么单独成脚本而不塞进 01：01 是「结构」验收（表/列/索引/约束/触发器），
-- RBAC 是「数据集合」验收（码集合与授权对逐码对齐），两者的失败含义不同。
-- 01 的 09b 只保留「7 角色 / 5 用户 / 37 菜单」的行数口径。
--
-- 口径提醒：sys_menu.id / sys_role_menu.id **不参与**验收（§2.3）。
--           全新库与存量库的 id 一致只是加分项，判据是集合。
-- ============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 判据夹具（期望集）：32 个进 sys_menu 的权限码（35 − 3 个 *:self）
-- ---------------------------------------------------------------------------
DROP TEMPORARY TABLE IF EXISTS t_exp_perm;
CREATE TEMPORARY TABLE t_exp_perm (
  perm_code VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL,
  PRIMARY KEY (perm_code)
) ENGINE = InnoDB;

INSERT INTO t_exp_perm (perm_code) VALUES
('after_sales:create'),('after_sales:handle'),('after_sales:read'),('attachment:upload'),('customer:read'),('device:read'),('device:write'),('diagnosis:write'),('finance:refund'),('order:cancel'),('order:create'),('order:deliver'),('order:exception_close'),('order:read'),('order:rollback'),('order:update'),('order:waiver'),('part:consume'),('part:issue'),('part:read'),('part:return'),('qc:inspect'),('qc:return'),('quote:approve'),('quote:confirm'),('quote:create'),('quote:discount'),('quote:send'),('repair:write'),('report:generate'),('report:issue'),('report:read');

-- ---------------------------------------------------------------------------
-- 判据夹具（期望集）：111 个 (role_code, perm_code) 授权对
-- 分布：ADMIN 32 / MGR 31 / CS 18 / TECH 11 / QC 8 / WH 5 / FIN 6
-- ---------------------------------------------------------------------------
DROP TEMPORARY TABLE IF EXISTS t_exp_grant;
CREATE TEMPORARY TABLE t_exp_grant (
  role_code VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL,
  perm_code VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL,
  PRIMARY KEY (role_code, perm_code)
) ENGINE = InnoDB;

INSERT INTO t_exp_grant (role_code, perm_code) VALUES
  ('ADMIN','after_sales:create'),
  ('ADMIN','after_sales:handle'),
  ('ADMIN','after_sales:read'),
  ('ADMIN','attachment:upload'),
  ('ADMIN','customer:read'),
  ('ADMIN','device:read'),
  ('ADMIN','device:write'),
  ('ADMIN','diagnosis:write'),
  ('ADMIN','finance:refund'),
  ('ADMIN','order:cancel'),
  ('ADMIN','order:create'),
  ('ADMIN','order:deliver'),
  ('ADMIN','order:exception_close'),
  ('ADMIN','order:read'),
  ('ADMIN','order:rollback'),
  ('ADMIN','order:update'),
  ('ADMIN','order:waiver'),
  ('ADMIN','part:consume'),
  ('ADMIN','part:issue'),
  ('ADMIN','part:read'),
  ('ADMIN','part:return'),
  ('ADMIN','qc:inspect'),
  ('ADMIN','qc:return'),
  ('ADMIN','quote:approve'),
  ('ADMIN','quote:confirm'),
  ('ADMIN','quote:create'),
  ('ADMIN','quote:discount'),
  ('ADMIN','quote:send'),
  ('ADMIN','repair:write'),
  ('ADMIN','report:generate'),
  ('ADMIN','report:issue'),
  ('ADMIN','report:read'),
  ('CS','after_sales:create'),
  ('CS','after_sales:handle'),
  ('CS','after_sales:read'),
  ('CS','attachment:upload'),
  ('CS','customer:read'),
  ('CS','device:read'),
  ('CS','device:write'),
  ('CS','order:cancel'),
  ('CS','order:create'),
  ('CS','order:deliver'),
  ('CS','order:read'),
  ('CS','order:update'),
  ('CS','part:read'),
  ('CS','quote:confirm'),
  ('CS','quote:create'),
  ('CS','quote:send'),
  ('CS','report:generate'),
  ('CS','report:read'),
  ('FIN','after_sales:read'),
  ('FIN','attachment:upload'),
  ('FIN','customer:read'),
  ('FIN','finance:refund'),
  ('FIN','order:read'),
  ('FIN','report:read'),
  ('MGR','after_sales:create'),
  ('MGR','after_sales:handle'),
  ('MGR','after_sales:read'),
  ('MGR','attachment:upload'),
  ('MGR','customer:read'),
  ('MGR','device:read'),
  ('MGR','device:write'),
  ('MGR','diagnosis:write'),
  ('MGR','order:cancel'),
  ('MGR','order:create'),
  ('MGR','order:deliver'),
  ('MGR','order:exception_close'),
  ('MGR','order:read'),
  ('MGR','order:rollback'),
  ('MGR','order:update'),
  ('MGR','order:waiver'),
  ('MGR','part:consume'),
  ('MGR','part:issue'),
  ('MGR','part:read'),
  ('MGR','part:return'),
  ('MGR','qc:inspect'),
  ('MGR','qc:return'),
  ('MGR','quote:approve'),
  ('MGR','quote:confirm'),
  ('MGR','quote:create'),
  ('MGR','quote:discount'),
  ('MGR','quote:send'),
  ('MGR','repair:write'),
  ('MGR','report:generate'),
  ('MGR','report:issue'),
  ('MGR','report:read'),
  ('QC','attachment:upload'),
  ('QC','device:read'),
  ('QC','order:read'),
  ('QC','part:read'),
  ('QC','qc:inspect'),
  ('QC','qc:return'),
  ('QC','report:issue'),
  ('QC','report:read'),
  ('TECH','attachment:upload'),
  ('TECH','customer:read'),
  ('TECH','device:read'),
  ('TECH','diagnosis:write'),
  ('TECH','order:read'),
  ('TECH','order:rollback'),
  ('TECH','part:consume'),
  ('TECH','part:read'),
  ('TECH','quote:create'),
  ('TECH','repair:write'),
  ('TECH','report:read'),
  ('WH','attachment:upload'),
  ('WH','order:read'),
  ('WH','part:issue'),
  ('WH','part:read'),
  ('WH','part:return');

-- ===========================================================================
-- 1. 菜单树与权限码集合（A1 / A2 / A3 / A4 + 结构约定）
-- ===========================================================================
SELECT '1.1_menu_perm_code_total' AS check_name, '32' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 32, 'PASS', 'FAIL') AS result
  FROM sys_menu
 WHERE perm_code IS NOT NULL;

SELECT '1.2_menu_perm_code_distinct' AS check_name, '32' AS expected,
       CAST(COUNT(DISTINCT perm_code) AS CHAR) AS actual,
       IF(COUNT(DISTINCT perm_code) = 32, 'PASS', 'FAIL') AS result
  FROM sys_menu
 WHERE perm_code IS NOT NULL;

-- ⚠️ MySQL 不允许同一条语句两次引用同一张 TEMPORARY 表（ERROR 1137 Can't reopen table），
--    故双向差集各用一条 SET 求值，再在 SELECT 里相加（判据本身不减弱）。
SET @v5_perm_db_not_contract := (
  SELECT COUNT(*) FROM sys_menu m
   WHERE m.perm_code IS NOT NULL
     AND NOT EXISTS (SELECT 1 FROM t_exp_perm e WHERE e.perm_code = m.perm_code)
);
SET @v5_perm_contract_not_db := (
  SELECT COUNT(*) FROM t_exp_perm e
   WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.perm_code = e.perm_code)
);

SELECT '1.3_menu_perm_code_vs_contract' AS check_name, '0' AS expected,
       CAST(@v5_perm_db_not_contract + @v5_perm_contract_not_db AS CHAR) AS actual,
       IF(@v5_perm_db_not_contract + @v5_perm_contract_not_db = 0, 'PASS', 'FAIL') AS result;

SELECT '1.4_self_codes_not_in_menu' AS check_name, '0' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 0, 'PASS', 'FAIL') AS result
  FROM sys_menu
 WHERE perm_code LIKE '%:self';

SELECT '1.5_menu_row_total' AS check_name, '37' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 37, 'PASS', 'FAIL') AS result
  FROM sys_menu;

-- 结构分布：5 目录 + 7 菜单(页面) + 25 按钮 = 37（§2.1 计数）
SELECT '1.6_menu_type_breakdown' AS check_name, '5/7/25' AS expected,
       CONCAT((SELECT COUNT(*) FROM sys_menu WHERE menu_type = 1), '/',
              (SELECT COUNT(*) FROM sys_menu WHERE menu_type = 2), '/',
              (SELECT COUNT(*) FROM sys_menu WHERE menu_type = 3)) AS actual,
       IF((SELECT COUNT(*) FROM sys_menu WHERE menu_type = 1) = 5
          AND (SELECT COUNT(*) FROM sys_menu WHERE menu_type = 2) = 7
          AND (SELECT COUNT(*) FROM sys_menu WHERE menu_type = 3) = 25, 'PASS', 'FAIL') AS result;

SELECT '1.7_orphan_parent' AS check_name, '0' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 0, 'PASS', 'FAIL') AS result
  FROM sys_menu c
 WHERE c.parent_id IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM sys_menu p WHERE p.id = c.parent_id);

-- 按钮是页面内动作，根级按钮是结构性错误（§2.2 末条）
SELECT '1.8_root_level_button' AS check_name, '0' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 0, 'PASS', 'FAIL') AS result
  FROM sys_menu
 WHERE menu_type = 3 AND parent_id IS NULL;

-- 目录只分组、不落路由，也不携带权限码
SELECT '1.9_dir_has_perm_code' AS check_name, '0' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 0, 'PASS', 'FAIL') AS result
  FROM sys_menu
 WHERE menu_type = 1 AND perm_code IS NOT NULL;

-- path 规则（§2.2）：目录 NULL / 菜单非 NULL / 按钮 NULL
SELECT '1.10_path_rule_violation' AS check_name, '0' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 0, 'PASS', 'FAIL') AS result
  FROM sys_menu
 WHERE (menu_type = 1 AND path IS NOT NULL)
    OR (menu_type = 2 AND path IS NULL)
    OR (menu_type = 3 AND path IS NOT NULL);

-- 唯一键必须仍在（A2 的后半句）：否则 perm_code 只靠数据自己保证不重复
SELECT '1.11_uk_sys_menu_perm_exists' AS check_name, '1' AS expected,
       CAST(COUNT(DISTINCT INDEX_NAME) AS CHAR) AS actual,
       IF(COUNT(DISTINCT INDEX_NAME) = 1, 'PASS', 'FAIL') AS result
  FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME = 'sys_menu'
   AND INDEX_NAME = 'uk_sys_menu_perm'
   AND NON_UNIQUE = 0;

-- ===========================================================================
-- 2. 授权对集合（A7：111 对 + 双向差集 0）
-- ===========================================================================
SELECT '2.1_grant_pair_total' AS check_name, '111' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 111, 'PASS', 'FAIL') AS result
  FROM sys_role_menu rm
  JOIN sys_role r ON r.id = rm.role_id
  JOIN sys_menu m ON m.id = rm.menu_id
 WHERE m.perm_code IS NOT NULL;

-- 期望有、库里没有（漏授权）
SELECT '2.2_grant_missing' AS check_name, '0' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 0, 'PASS', 'FAIL') AS result
  FROM t_exp_grant e
 WHERE NOT EXISTS (
   SELECT 1
     FROM sys_role_menu rm
     JOIN sys_role r ON r.id = rm.role_id
     JOIN sys_menu m ON m.id = rm.menu_id
    WHERE r.code = e.role_code AND m.perm_code = e.perm_code);

-- 库里有、期望没有（多授权；含指向目录行的授权）
SELECT '2.3_grant_extra' AS check_name, '0' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 0, 'PASS', 'FAIL') AS result
  FROM sys_role_menu rm
  JOIN sys_role r ON r.id = rm.role_id
  LEFT JOIN sys_menu m ON m.id = rm.menu_id
 WHERE r.code IN ('ADMIN','MGR','CS','TECH','QC','WH','FIN')
   AND NOT EXISTS (SELECT 1 FROM t_exp_grant e
                    WHERE e.role_code = r.code AND e.perm_code = m.perm_code);

-- 悬空授权：role_id / menu_id 指向不存在的行（无物理外键，只能靠这条兜）
SELECT '2.4_grant_dangling' AS check_name, '0' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 0, 'PASS', 'FAIL') AS result
  FROM sys_role_menu rm
 WHERE NOT EXISTS (SELECT 1 FROM sys_role r WHERE r.id = rm.role_id)
    OR NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.id = rm.menu_id);

-- A8 前半句：授权不得指向目录行（perm_code IS NULL）
SELECT '2.5_grant_to_directory' AS check_name, '0' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 0, 'PASS', 'FAIL') AS result
  FROM sys_role_menu rm
  JOIN sys_menu m ON m.id = rm.menu_id
 WHERE m.perm_code IS NULL;

-- A8 后半句：5 个目录各至少 1 个子行（不建成空壳目录）
SELECT CONCAT('2.6_dir_has_child:', d.dir_id) AS check_name, '>=1' AS expected,
       CAST((SELECT COUNT(*) FROM sys_menu c WHERE c.parent_id = d.dir_id) AS CHAR) AS actual,
       IF((SELECT COUNT(*) FROM sys_menu c WHERE c.parent_id = d.dir_id) >= 1, 'PASS', 'FAIL') AS result
  FROM (SELECT 100 AS dir_id UNION ALL
        SELECT 101 UNION ALL
        SELECT 102 UNION ALL
        SELECT 103 UNION ALL
        SELECT 104) d
 ORDER BY d.dir_id;

-- 逐角色授权数（§4.2 矩阵口径：ADMIN 32 / MGR 31 / CS 18 / TECH 11 / QC 8 / WH 5 / FIN 6）
SELECT CONCAT('2.7_role_grant_count:', e.role_code) AS check_name,
       CAST(e.exp_cnt AS CHAR) AS expected,
       CAST((SELECT COUNT(*)
               FROM sys_role_menu rm
               JOIN sys_role r ON r.id = rm.role_id
               JOIN sys_menu m ON m.id = rm.menu_id
              WHERE r.code = e.role_code AND m.perm_code IS NOT NULL) AS CHAR) AS actual,
       IF((SELECT COUNT(*)
             FROM sys_role_menu rm
             JOIN sys_role r ON r.id = rm.role_id
             JOIN sys_menu m ON m.id = rm.menu_id
            WHERE r.code = e.role_code AND m.perm_code IS NOT NULL) = e.exp_cnt, 'PASS', 'FAIL') AS result
  FROM (SELECT 'ADMIN' AS role_code, 32 AS exp_cnt UNION ALL
        SELECT 'CS',    18 UNION ALL
        SELECT 'FIN',    6 UNION ALL
        SELECT 'MGR',   31 UNION ALL
        SELECT 'QC',     8 UNION ALL
        SELECT 'TECH',  11 UNION ALL
        SELECT 'WH',     5) e
 ORDER BY e.role_code;

-- ===========================================================================
-- 3. 两处种子错配的回归正/反例（A5 / A6）+ 两个反向哨兵
-- ===========================================================================
SELECT '3.1_TECH_has_diagnosis_write' AS check_name, '1' AS expected,
       CAST((SELECT COUNT(*)
               FROM sys_role_menu rm
               JOIN sys_role r ON r.id = rm.role_id
               JOIN sys_menu m ON m.id = rm.menu_id
              WHERE r.code = 'TECH' AND m.perm_code = 'diagnosis:write') AS CHAR) AS actual,
       IF((SELECT COUNT(*)
             FROM sys_role_menu rm
             JOIN sys_role r ON r.id = rm.role_id
             JOIN sys_menu m ON m.id = rm.menu_id
            WHERE r.code = 'TECH' AND m.perm_code = 'diagnosis:write') = 1, 'PASS', 'FAIL') AS result;

SELECT '3.2_FIN_has_no_quote_confirm' AS check_name, '0' AS expected,
       CAST((SELECT COUNT(*)
               FROM sys_role_menu rm
               JOIN sys_role r ON r.id = rm.role_id
               JOIN sys_menu m ON m.id = rm.menu_id
              WHERE r.code = 'FIN' AND m.perm_code = 'quote:confirm') AS CHAR) AS actual,
       IF((SELECT COUNT(*)
             FROM sys_role_menu rm
             JOIN sys_role r ON r.id = rm.role_id
             JOIN sys_menu m ON m.id = rm.menu_id
            WHERE r.code = 'FIN' AND m.perm_code = 'quote:confirm') = 0, 'PASS', 'FAIL') AS result;

SELECT '3.3_TECH_has_no_quote_approve' AS check_name, '0' AS expected,
       CAST((SELECT COUNT(*)
               FROM sys_role_menu rm
               JOIN sys_role r ON r.id = rm.role_id
               JOIN sys_menu m ON m.id = rm.menu_id
              WHERE r.code = 'TECH' AND m.perm_code = 'quote:approve') AS CHAR) AS actual,
       IF((SELECT COUNT(*)
             FROM sys_role_menu rm
             JOIN sys_role r ON r.id = rm.role_id
               JOIN sys_menu m ON m.id = rm.menu_id
              WHERE r.code = 'TECH' AND m.perm_code = 'quote:approve') = 0, 'PASS', 'FAIL') AS result;

SELECT '3.4_FIN_has_no_quote_create' AS check_name, '0' AS expected,
       CAST((SELECT COUNT(*)
               FROM sys_role_menu rm
               JOIN sys_role r ON r.id = rm.role_id
               JOIN sys_menu m ON m.id = rm.menu_id
              WHERE r.code = 'FIN' AND m.perm_code = 'quote:create') AS CHAR) AS actual,
       IF((SELECT COUNT(*)
             FROM sys_role_menu rm
             JOIN sys_role r ON r.id = rm.role_id
               JOIN sys_menu m ON m.id = rm.menu_id
              WHERE r.code = 'FIN' AND m.perm_code = 'quote:create') = 0, 'PASS', 'FAIL') AS result;

-- ===========================================================================
-- 4. 角色主体（A0 前置：CUSTOMER 是令牌主体类型，不是 RBAC 角色）
-- ===========================================================================
SELECT '4.1_role_total' AS check_name, '7' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 7, 'PASS', 'FAIL') AS result
  FROM sys_role;

SELECT '4.2_no_CUSTOMER_role' AS check_name, '0' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 0, 'PASS', 'FAIL') AS result
  FROM sys_role
 WHERE code = 'CUSTOMER';

-- 每个启用角色都必须有授权（零授权角色 = 令牌里 perms[] 为空的死角色）
SELECT '4.3_role_without_grant' AS check_name, '0' AS expected,
       CAST(COUNT(*) AS CHAR) AS actual,
       IF(COUNT(*) = 0, 'PASS', 'FAIL') AS result
  FROM sys_role r
 WHERE r.status = 1
   AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id = r.id);

-- ===========================================================================
-- 清理临时表（会话级，正常不会残留；显式 DROP 便于在同一连接里复跑）
-- ===========================================================================
DROP TEMPORARY TABLE IF EXISTS t_exp_perm;
DROP TEMPORARY TABLE IF EXISTS t_exp_grant;
