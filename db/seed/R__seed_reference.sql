-- ============================================================================
-- R__seed_reference.sql  —— 参考数据种子（Repeatable migration：checksum 一变就真的重跑）
-- 依据 docs/design/09-db-schema.md §7
--
-- 铁律（AGENTS §9 / ADR-0016）：
--   ① 只造参考数据与账号骨架，不造任何业务单据（客户/设备/工单/报价/质检/报告/售后/流水一律不种）；
--   ② 零真实凭据 —— password_hash 只写明显无效的占位串 'CHANGE_ME'，
--      任何情况下不得写入可用的 BCrypt 密文；
--   ③ 本文件「可反复执行」是真的重跑（与 Vn 不可重跑不同），
--      因此全部使用 INSERT … ON DUPLICATE KEY UPDATE / INSERT IGNORE，重跑后行数不变。
--
-- 行数契约（09 §7）：branch 1 / sys_role 7 / sys_user 5 / sys_menu 13 / sys_user_role 5 /
--                    sys_role_menu 23 / part 3 / part_stock 3
-- 生产环境不加载本文件（locations 去掉 filesystem:db/seed，09 §6.4）。
-- ============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- branch：id=1 是硬约定（大量表的 branch_id DEFAULT 1 依赖它，09 §7）
-- ---------------------------------------------------------------------------
INSERT INTO branch (id, code, name, parent_id, status, seq_date, seq_value, created_by, updated_by)
VALUES (1, 'MAIN', '总店', NULL, 1, NULL, 0, 'seed', 'seed')
ON DUPLICATE KEY UPDATE code = code;

-- ---------------------------------------------------------------------------
-- sys_role：7 行（ADMIN/MGR/CS/TECH/QC/WH/FIN）；显式 id 供映射表引用
-- ---------------------------------------------------------------------------
INSERT INTO sys_role (id, code, name, status, created_by, updated_by) VALUES
  (1, 'ADMIN', '管理员',   1, 'seed', 'seed'),
  (2, 'MGR',   '网点经理', 1, 'seed', 'seed'),
  (3, 'CS',    '客服',     1, 'seed', 'seed'),
  (4, 'TECH',  '技师',     1, 'seed', 'seed'),
  (5, 'QC',    '质检',     1, 'seed', 'seed'),
  (6, 'WH',    '仓管',     1, 'seed', 'seed'),
  (7, 'FIN',   '财务',     1, 'seed', 'seed')
ON DUPLICATE KEY UPDATE code = code;

-- ---------------------------------------------------------------------------
-- sys_user：5 行账号骨架（假名 + 假手机号 + 无效口令占位）
-- password_hash='CHANGE_ME' 不是合法 BCrypt 串，登录必然失败 —— 这是刻意的（ADR-0016）
-- ---------------------------------------------------------------------------
INSERT INTO sys_user (id, username, password_hash, real_name, phone, branch_id, status, deleted_at,
                      created_by, updated_by) VALUES
  (1, 'admin',   'CHANGE_ME', '演示管理员', '13800000001', 1, 1, NULL, 'seed', 'seed'),
  (2, 'manager', 'CHANGE_ME', '演示经理',   '13800000002', 1, 1, NULL, 'seed', 'seed'),
  (3, 'cs01',    'CHANGE_ME', '演示客服',   '13800000003', 1, 1, NULL, 'seed', 'seed'),
  (4, 'tech01',  'CHANGE_ME', '演示技师',   '13800000004', 1, 1, NULL, 'seed', 'seed'),
  (5, 'qc01',    'CHANGE_ME', '演示质检',   '13800000005', 1, 1, NULL, 'seed', 'seed')
ON DUPLICATE KEY UPDATE username = username;

-- ---------------------------------------------------------------------------
-- sys_menu：13 行（覆盖 order:* / quote:* / qc:* / part:* / report:* / after_sales:* 权限点）
-- menu_type：1 目录 / 2 菜单 / 3 按钮
-- ---------------------------------------------------------------------------
INSERT INTO sys_menu (id, parent_id, name, path, perm_code, menu_type, sort_no, status, created_by, updated_by) VALUES
  (1,  NULL, '工单管理',   '/orders',      'order:list',          2, 10, 1, 'seed', 'seed'),
  (2,  1,    '建单',       NULL,           'order:create',        3,  1, 1, 'seed', 'seed'),
  (3,  1,    '交付',       NULL,           'order:deliver',       3,  2, 1, 'seed', 'seed'),
  (4,  1,    '回退',       NULL,           'order:rollback',      3,  3, 1, 'seed', 'seed'),
  (5,  1,    '取消',       NULL,           'order:cancel',        3,  4, 1, 'seed', 'seed'),
  (6,  1,    '保修特批',   NULL,           'order:waiver',        3,  5, 1, 'seed', 'seed'),
  (7,  NULL, '报价管理',   '/quotes',      'quote:view',          2, 20, 1, 'seed', 'seed'),
  (8,  7,    '建报价',     NULL,           'quote:create',        3,  1, 1, 'seed', 'seed'),
  (9,  7,    '确认报价',   NULL,           'quote:confirm',       3,  2, 1, 'seed', 'seed'),
  (10, NULL, '质检',       '/qc',          'qc:pass',             2, 30, 1, 'seed', 'seed'),
  (11, NULL, '报告',       '/reports',     'report:issue',        2, 40, 1, 'seed', 'seed'),
  (12, NULL, '配件',       '/parts',       'part:manage',         2, 50, 1, 'seed', 'seed'),
  (13, NULL, '售后',       '/after-sales', 'after_sales:manage',  2, 60, 1, 'seed', 'seed')
ON DUPLICATE KEY UPDATE perm_code = perm_code;

-- ---------------------------------------------------------------------------
-- sys_user_role：5 行（一用户一角色）；uk_sys_user_role(user_id, role_id) 由 INSERT IGNORE 兜住
-- ---------------------------------------------------------------------------
INSERT IGNORE INTO sys_user_role (user_id, role_id, created_by, updated_by) VALUES
  (1, 1, 'seed', 'seed'),   -- admin   → ADMIN
  (2, 2, 'seed', 'seed'),   -- manager → MGR
  (3, 3, 'seed', 'seed'),   -- cs01    → CS
  (4, 4, 'seed', 'seed'),   -- tech01  → TECH
  (5, 5, 'seed', 'seed');   -- qc01    → QC

-- ---------------------------------------------------------------------------
-- sys_role_menu：23 行（按角色映射权限点）；uk_sys_role_menu(role_id, menu_id) 由 INSERT IGNORE 兜住
-- ---------------------------------------------------------------------------
INSERT IGNORE INTO sys_role_menu (role_id, menu_id, created_by, updated_by) VALUES
  -- ADMIN 全量 13 项
  (1, 1,  'seed', 'seed'), (1, 2,  'seed', 'seed'), (1, 3,  'seed', 'seed'),
  (1, 4,  'seed', 'seed'), (1, 5,  'seed', 'seed'), (1, 6,  'seed', 'seed'),
  (1, 7,  'seed', 'seed'), (1, 8,  'seed', 'seed'), (1, 9,  'seed', 'seed'),
  (1, 10, 'seed', 'seed'), (1, 11, 'seed', 'seed'), (1, 12, 'seed', 'seed'),
  (1, 13, 'seed', 'seed'),
  -- CS 客服：工单查看/建单 + 报价查看
  (3, 1,  'seed', 'seed'), (3, 2,  'seed', 'seed'), (3, 7,  'seed', 'seed'), (3, 8,  'seed', 'seed'),
  -- TECH 技师：工单查看
  (4, 1,  'seed', 'seed'),
  -- QC 质检：质检 + 报告
  (5, 10, 'seed', 'seed'), (5, 11, 'seed', 'seed'),
  -- WH 仓管：配件
  (6, 12, 'seed', 'seed'),
  -- MGR 经理：回退
  (2, 4,  'seed', 'seed'),
  -- FIN 财务：确认报价
  (7, 9,  'seed', 'seed');

-- ---------------------------------------------------------------------------
-- part：3 行示意配件（ref_price 为示意价，非真实采购价）；显式 id 供 part_stock 引用
-- ---------------------------------------------------------------------------
INSERT INTO part (id, code, name, unit, ref_price, status, deleted_at, created_by, updated_by) VALUES
  (1, 'SCREEN-001',  '屏幕总成',   '件', 899.00, 1, NULL, 'seed', 'seed'),
  (2, 'BATTERY-001', '电池',       '件', 299.00, 1, NULL, 'seed', 'seed'),
  (3, 'PORT-001',    '尾插排线',   '件', 129.00, 1, NULL, 'seed', 'seed')
ON DUPLICATE KEY UPDATE code = code;

-- ---------------------------------------------------------------------------
-- part_stock：3 行，part×branch（branch_id=1），初始 qty_on_hand=10、qty_reserved=0
-- 只造余额骨架，不造任何流水（part_stock_txn 不种子化，09 §7）
-- ---------------------------------------------------------------------------
INSERT INTO part_stock (id, part_id, branch_id, qty_on_hand, qty_reserved, version, created_by, updated_by) VALUES
  (1, 1, 1, 10.00, 0.00, 0, 'seed', 'seed'),
  (2, 2, 1, 10.00, 0.00, 0, 'seed', 'seed'),
  (3, 3, 1, 10.00, 0.00, 0, 'seed', 'seed')
ON DUPLICATE KEY UPDATE part_id = part_id;

-- ---------------------------------------------------------------------------
-- 种子行数自检（重跑后行数必须不变；也是「种子没造业务单据」的证据）
-- ---------------------------------------------------------------------------
SELECT
  (SELECT COUNT(*) FROM branch)        AS should_be_1_branch,
  (SELECT COUNT(*) FROM sys_role)       AS should_be_7_roles,
  (SELECT COUNT(*) FROM sys_user)       AS should_be_5_users,
  (SELECT COUNT(*) FROM sys_menu)       AS should_be_13_menus,
  (SELECT COUNT(*) FROM sys_user_role)  AS should_be_5_user_roles,
  (SELECT COUNT(*) FROM sys_role_menu)  AS should_be_23_role_menus,
  (SELECT COUNT(*) FROM part)           AS should_be_3_parts,
  (SELECT COUNT(*) FROM part_stock)     AS should_be_3_part_stocks,
  (SELECT COUNT(*) FROM customer)       AS should_be_0_customers,
  (SELECT COUNT(*) FROM device)         AS should_be_0_devices,
  (SELECT COUNT(*) FROM repair_order)   AS should_be_0_orders,
  (SELECT COUNT(*) FROM part_stock_txn) AS should_be_0_stock_txns;

-- 断言（fail-loud）：种子行数必须与契约一致（09 §7）
SET @v_seed_ok := (
  (SELECT COUNT(*) = 1  FROM branch)
  AND (SELECT COUNT(*) = 7  FROM sys_role)
  AND (SELECT COUNT(*) = 5  FROM sys_user)
  AND (SELECT COUNT(*) = 13 FROM sys_menu)
  AND (SELECT COUNT(*) = 5  FROM sys_user_role)
  AND (SELECT COUNT(*) = 23 FROM sys_role_menu)
  AND (SELECT COUNT(*) = 3  FROM part)
  AND (SELECT COUNT(*) = 3  FROM part_stock)
  AND (SELECT COUNT(*) = 0  FROM customer)
  AND (SELECT COUNT(*) = 0  FROM repair_order)
  AND (SELECT COUNT(*) = 0  FROM part_stock_txn)
);
CREATE TEMPORARY TABLE t_assert_r_seed_row_counts (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_r_seed_row_counts CHECK (ok = 1));
INSERT INTO t_assert_r_seed_row_counts (ok) VALUES (@v_seed_ok = 1);
DROP TEMPORARY TABLE t_assert_r_seed_row_counts;
