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
-- 行数契约（09 §7 / 设计 10 §1 所有权）：本文件**拥有** branch 1 / sys_user 5 /
--   sys_user_role 5 / part 3 / part_stock 3。
--   `sys_role`(=7) / `sys_menu`(=42) / `sys_role_menu`(=124)
--   **由 `V9__rbac_reconcile.sql`（37/111）+ `V10__knowledge_base.sql`（+3/+7）+ `V13`（+1/+5）+ `V14`（+1/+1）拥有**：本文件对这三项**只读断言**，
--   禁止任何 INSERT / UPDATE / DELETE（T-P111 起，见 db/README §1 所有权表）。
--   为什么 RBAC 基础数据不能留在这里：生产环境的 locations 不含 db/seed，
--   若权限矩阵留在 R__，生产将永远没有角色与权限点（RBAC 是结构等价物，不是演示数据）；
--   且全新库上 R__ 在 V9 **之后**运行，V9 执行时 sys_role 还是空表。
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
-- sys_role / sys_menu / sys_role_menu —— **本文件不造**（Owner = V9，见文件头）
--   本段只保留说明；任何在此写入 RBAC 数据的改动都会被 05-rbac.sql 与 01 的 09b 打回。
-- ---------------------------------------------------------------------------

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
-- sys_menu（42 行）：**本文件不造**（Owner = V9/V10/V13/V14，见文件头）
-- ---------------------------------------------------------------------------

-- ---------------------------------------------------------------------------
-- sys_user_role：5 行（一用户一角色）；uk_sys_user_role(user_id, role_id) 由 INSERT IGNORE 兜住
-- 依赖：role_id 1–5 由 V9 的 sys_role upsert 提供（版本化迁移先于可重复迁移执行）
-- ---------------------------------------------------------------------------
INSERT IGNORE INTO sys_user_role (user_id, role_id, created_by, updated_by) VALUES
  (1, 1, 'seed', 'seed'),   -- admin   → ADMIN
  (2, 2, 'seed', 'seed'),   -- manager → MGR
  (3, 3, 'seed', 'seed'),   -- cs01    → CS
  (4, 4, 'seed', 'seed'),   -- tech01  → TECH
  (5, 5, 'seed', 'seed');   -- qc01    → QC

-- ---------------------------------------------------------------------------
-- sys_role_menu（124 对）：**本文件不造**（Owner = V9/V10/V13/V14，见文件头）
--   旧种子的 23 行由 V9 步骤 3「集合差 + 白名单」收敛为契约的 111 对；
--   其中两处种子错配（TECH 缺 diagnosis:write、FIN 多 quote:confirm）由 V9 一并纠正。
-- ---------------------------------------------------------------------------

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
-- 说明：sys_role / sys_menu / sys_role_menu 三项是**只读断言**（Owner = V9），
--       本文件既不写它们，也不能在断言失败时"补数"——补数属于 V9 的职责。
-- ---------------------------------------------------------------------------
SELECT
  (SELECT COUNT(*) FROM branch)        AS should_be_1_branch,
  (SELECT COUNT(*) FROM sys_role)       AS should_be_7_roles_owned_by_v9,
  (SELECT COUNT(*) FROM sys_user)       AS should_be_5_users,
  (SELECT COUNT(*) FROM sys_menu)       AS should_be_42_menus_v9_v10_v13_v14,
  (SELECT COUNT(*) FROM sys_user_role)  AS should_be_5_user_roles,
  (SELECT COUNT(*) FROM sys_role_menu)  AS should_be_124_role_menus_v9_v10_v13_v14,
  (SELECT COUNT(*) FROM part)           AS should_be_3_parts,
  (SELECT COUNT(*) FROM part_stock)     AS should_be_3_part_stocks,
  (SELECT COUNT(*) FROM customer)       AS should_be_0_customers,
  (SELECT COUNT(*) FROM device)         AS should_be_0_devices,
  (SELECT COUNT(*) FROM repair_order)   AS should_be_0_orders,
  (SELECT COUNT(*) FROM part_stock_txn) AS should_be_0_stock_txns;

-- 断言（fail-loud）：种子行数必须与契约一致（09 §7 / 设计 10 §1）
-- 可重放性：重复迁移必须能在**已有业务数据**的库上重跑（P4 V10 改本文件时踩到）。
-- 参考数据（branch/role/user/part/part_stock）与 RBAC 计数始终严格断言；
-- "业务表必须为空"只对**全新库**成立，已有数据的库跳过这三项，否则一次种子改动就会
-- 让所有演示库的迁移失败（这与"种子可反复执行"的承诺矛盾）。
SET @v_seed_pristine := ((SELECT COUNT(*) FROM repair_order) = 0
                     AND (SELECT COUNT(*) FROM customer) = 0
                     AND (SELECT COUNT(*) FROM device) = 0);

SET @v_seed_ok := (
  (SELECT COUNT(*) = 1  FROM branch)
  AND (SELECT COUNT(*) = 7  FROM sys_role)
  AND (SELECT COUNT(*) = 5  FROM sys_user)
  -- 菜单/授权总数按**当前最新版本**断言（R__ 在版本化迁移之后执行，断言必须反映终态）：
  --   sys_menu 52 = V9 37 + V10 3（目录 105 + kb 两码）+ V13 1（assistant:use）
  --                 + V14 1（assistant:admin）+ V16 7（目录 106 + 6 个 sys 码）+ V17 3（三个 sys 写码）
  --   sys_role_menu 133 = V9 111 + V10 7 + V13 5（assistant:use 五角色）+ V14 1（assistant:admin → ADMIN）
  --                       + V16 6（ADMIN 的 6 个 sys 码）+ V17 3（ADMIN 的三个 sys 写码）
  -- 历史教训：V16 只改了迁移、没同步本断言，全新库首次迁移会在 R__ 处失败（克隆库因 R__ 校验和未变而漏过）。
  AND (SELECT COUNT(*) = 52 FROM sys_menu)
  AND (SELECT COUNT(*) = 5  FROM sys_user_role)
  AND (SELECT COUNT(*) = 133 FROM sys_role_menu)
  AND (SELECT COUNT(*) = 3  FROM part)
  AND (SELECT COUNT(*) = 3  FROM part_stock)
  AND (IF(@v_seed_pristine,
          (SELECT COUNT(*) = 0 FROM customer)
          AND (SELECT COUNT(*) = 0 FROM device)
          AND (SELECT COUNT(*) = 0 FROM repair_order)
          AND (SELECT COUNT(*) = 0 FROM part_stock_txn),
          TRUE))
);
CREATE TEMPORARY TABLE t_assert_r_seed_row_counts (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_r_seed_row_counts CHECK (ok = 1));
INSERT INTO t_assert_r_seed_row_counts (ok) VALUES (@v_seed_ok = 1);
DROP TEMPORARY TABLE t_assert_r_seed_row_counts;
