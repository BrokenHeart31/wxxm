-- ============================================================================
-- T-P111 V9: RBAC 权限点补齐与授权集合收敛（PURE DML —— 无 DDL / 无触发器 / 无 DELIMITER）
-- 依据 docs/design/10-rbac-v9-design.md §1（所有权）、§2.1（canonical 37 行）、
--      §3（三段式算法）、§4（A1–A9 断言）
--
-- 口径基线：注册表 35 个权限码 − 3 个 *:self（客户令牌 scope，不进 sys_menu）= 32 个权限行；
--           角色矩阵 = 111 个授权对（ADMIN 32 / MGR 31 / CS 18 / TECH 11 / QC 8 / WH 5 / FIN 6）。
--
-- 本文件拥有：sys_role（7）/ sys_menu（37 = 5 目录 + 32 权限行）/ sys_role_menu（111）。
-- sys_role 必须在这里落地（不能留在 R__）：① 全新库上 R__ 在 V9 **之后**运行，
-- V9 执行时 sys_role 还是空表 → 无 role_id 可引用；② 生产环境 locations 不含 db/seed，
-- 权限矩阵若留在 R__，生产将永远没有角色与权限点（RBAC 基础数据是结构等价物，不是演示数据）。
--
-- 步骤顺序**不可换**：
--   步骤 1  纠错（旧码定位：4 条改名 + quote:view 先删授权再删行）→ 全新库上全部 0 行命中
--   步骤 2  前置守卫（占用的 id 段必须**双向**干净：段内无外来码 + 契约码不在段外）
--           → 任一方向非 0 就 ERROR 3819 停止；然后 canonical 37 行主键 upsert
--   步骤 3  授权集合差收敛（删除仅限「实际 ∖ 期望」且经白名单二次约束；不是删光重建）
--   步骤 4  A1–A9 断言（临时表 + CHECK → ERROR 3819，fail-loud）
--
-- 铁律（本文件自检）：
--   · 无 `DELETE FROM sys_role_menu`（无 WHERE 全表删）、无 `TRUNCATE`、无 `PREPARE`、无 DDL。
--   · `CREATE TEMPORARY TABLE` 在 MySQL 8 **不隐式提交** → Flyway 的迁移事务仍能包住整个文件
--     （失败原子性见设计 §9-③，已由工程师用故意失败的 V9 副本实测：失败后 0 残留）。
--   · 111 个期望授权对**内联**在本文件（_logs/ 不入库，绝不能改引用外部文件/LOAD DATA）。
--   · 可重跑（设计 §3 步骤 5）：第二次执行时步骤 1 命中 0 行、步骤 2 全走 ON DUPLICATE KEY、
--     步骤 3 删 0 行 / 插 0 行、断言全过，sys_menu / sys_role_menu 行数与内容不变。
--
-- 附件三态语义（设计 §5 方案 A：零 DDL，本轮**不动** attachment DDL，仅在此固化语义）：
--   attachment.biz_id 是单个 NOT NULL 列，一行在任一时刻只有一个归属值：
--     biz_id = 0        → 暂存（已上传、未认领）
--     biz_id = order.id → 归属某工单
--     biz_id = revision.id → 归属某诊断版本
--   "同一附件不能同时属于订单池与某个诊断版本"由**列的单值性**保证，不需要任何约束；
--   认领靠单语句原子 CAS：UPDATE attachment SET biz_id=:to
--     WHERE id IN (...) AND biz_id=:from AND uploaded_by=:me AND biz_type=1
--   并发两个请求认领同一附件时至多 1 个 affected=1，另一个 affected=0 → 403。
--   DB **不保证**：biz_id 指向的行存在（无外键）、指向对象属于本单/本网点（多态列）、
--   状态转换方向（0 → order.id → revision.id 单向，无触发器可表达）、谁有权改（RBAC 在应用层）、
--   同一文件不重复入库（idx_att_sha 是普通索引不是 UNIQUE）。本轮不加任何列/约束。
-- ============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 步骤 0：临时表清理（临时表是会话级对象，唯一允许写 IF EXISTS 的对象）
-- ---------------------------------------------------------------------------
DROP TEMPORARY TABLE IF EXISTS t_v9_expected_grant;
DROP TEMPORARY TABLE IF EXISTS t_v9_actual_extra;
DROP TEMPORARY TABLE IF EXISTS t_v9_allowed_removal;

-- ---------------------------------------------------------------------------
-- 前置断言：V1 的三张 RBAC 表必须已存在（否则说明迁移链顺序被破坏）
-- ---------------------------------------------------------------------------
SET @v9_rbac_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME IN ('sys_role','sys_menu','sys_role_menu'));
CREATE TEMPORARY TABLE t_assert_v9_requires_v1_rbac_tables (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_requires_v1_rbac_tables CHECK (ok = 1));
INSERT INTO t_assert_v9_requires_v1_rbac_tables (ok) VALUES (@v9_rbac_tables = 3);
DROP TEMPORARY TABLE t_assert_v9_requires_v1_rbac_tables;

-- ===========================================================================
-- 步骤 1 · 先纠错（存量 13 行，全部靠**旧码**定位；全新库上全部 0 行命中）
-- ===========================================================================

-- 1.1 sys_role upsert：显式 id 1–7（映射表引用它们；名字以本文件为准，status 一律 1）
-- ⚠️ updated_at 的条件写法（解决设计 §2.2 与 §3 步骤 5 的一处自相矛盾）：
--    §2.2 要求 ODKU 写 `updated_at=CURRENT_TIMESTAMP(3)`，而 §3 步骤 5 要求「重跑后行数与**内容**不变」
--    —— 无条件写时间戳会让"内容"每次重跑都变。因此这里写成「**内容真有变化才前进**」：
--    比较列一律用 <=>（NULL 安全）与旧值对比，无变化时保留 updated_at。
--    两种语义同时成立：内容变化 → 审计时间前进；纯重跑 → 逐字节不变（幂等指纹 MD5 相同）。
INSERT INTO sys_role (id, code, name, status, created_by, updated_by) VALUES
  (1, 'ADMIN', '管理员',   1, 'v9', 'v9'),
  (2, 'MGR',   '网点经理', 1, 'v9', 'v9'),
  (3, 'CS',    '客服',     1, 'v9', 'v9'),
  (4, 'TECH',  '技师',     1, 'v9', 'v9'),
  (5, 'QC',    '质检',     1, 'v9', 'v9'),
  (6, 'WH',    '仓管',     1, 'v9', 'v9'),
  (7, 'FIN',   '财务',     1, 'v9', 'v9')
ON DUPLICATE KEY UPDATE
  updated_at = IF(name <=> VALUES(name) AND status <=> 1, updated_at, CURRENT_TIMESTAMP(3)),
  name = VALUES(name), status = 1, updated_by = 'v9';

-- 1.2 改名 4 条（**保留原 id**）：拆分的旧行改名为"基础码"，其余新码走步骤 2 插入，
--     因此不会再给"基础码"分配新 id（id 复用规则见设计 §2.1）
UPDATE sys_menu SET perm_code = 'order:read',       updated_by = 'v9', updated_at = CURRENT_TIMESTAMP(3)
 WHERE perm_code = 'order:list';
UPDATE sys_menu SET perm_code = 'qc:inspect',       updated_by = 'v9', updated_at = CURRENT_TIMESTAMP(3)
 WHERE perm_code = 'qc:pass';
UPDATE sys_menu SET perm_code = 'part:read',        updated_by = 'v9', updated_at = CURRENT_TIMESTAMP(3)
 WHERE perm_code = 'part:manage';
UPDATE sys_menu SET perm_code = 'after_sales:read', updated_by = 'v9', updated_at = CURRENT_TIMESTAMP(3)
 WHERE perm_code = 'after_sales:manage';

-- 1.3 废弃 1 条：quote:view（报价是工单详情页的子视图，不建独立目录）
--     **先清授权再删行**：sys_role_menu 无物理外键，但存在逻辑引用（ADR-0017）
DELETE rm FROM sys_role_menu rm
  JOIN sys_menu m ON m.id = rm.menu_id
 WHERE m.perm_code = 'quote:view';
DELETE FROM sys_menu WHERE perm_code = 'quote:view';

-- ===========================================================================
-- 步骤 2 · 再补缺 + 统一结构（canonical 主键 upsert）
-- ===========================================================================

-- 2.1 前置守卫（fail-loud，防"覆盖无关行"）：**必须双向**，两条同时 = 0 才放行 upsert；
--     任一非 0 → ERROR 3819 立即停止，**不是**静默覆盖（设计 §3 步骤 2.1、§9-⑤）。
--     为什么两条都要：只做 ② 挡不住「我的 id 上已有别人的码」——那种情况下 ODKU 会按 PK 命中
--     别人的行并把 name/path/perm_code 全改掉（静默覆盖）；只做 ① 挡不住「契约码落在我的 id 段
--     之外」——那种情况下 ODKU 会按 uk_sys_menu_perm 命中别人占着的同码行。
-- ① 方向一：我要占用的 id 段内，没有"外来码"
SET @v9_guard_foreign_code := (
  SELECT COUNT(*) FROM sys_menu
   WHERE id IN (1,2,3,4,5,6,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,
                26,27,28,29,30,31,32,33,100,101,102,103,104)
     AND perm_code IS NOT NULL
     AND perm_code NOT IN ('after_sales:create','after_sales:handle','after_sales:read','attachment:upload','customer:read','device:read','device:write','diagnosis:write','finance:refund','order:cancel','order:create','order:deliver','order:exception_close','order:read','order:rollback','order:update','order:waiver','part:consume','part:issue','part:read','part:return','qc:inspect','qc:return','quote:approve','quote:confirm','quote:create','quote:discount','quote:send','repair:write','report:generate','report:issue','report:read')
);
CREATE TEMPORARY TABLE t_assert_v9_guard_no_foreign_code (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_guard_no_foreign_code CHECK (ok = 1));
INSERT INTO t_assert_v9_guard_no_foreign_code (ok) VALUES (@v9_guard_foreign_code = 0);
DROP TEMPORARY TABLE t_assert_v9_guard_no_foreign_code;

-- ② 方向二：契约码不在我要占用的 id 段之外（否则下面的 ODKU 会命中别人的行）
SET @v9_guard_code_outside := (
  SELECT COUNT(*) FROM sys_menu
   WHERE perm_code IN ('after_sales:create','after_sales:handle','after_sales:read','attachment:upload','customer:read','device:read','device:write','diagnosis:write','finance:refund','order:cancel','order:create','order:deliver','order:exception_close','order:read','order:rollback','order:update','order:waiver','part:consume','part:issue','part:read','part:return','qc:inspect','qc:return','quote:approve','quote:confirm','quote:create','quote:discount','quote:send','repair:write','report:generate','report:issue','report:read')
     AND id NOT IN (1,2,3,4,5,6,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,
                    26,27,28,29,30,31,32,33,100,101,102,103,104)
);
CREATE TEMPORARY TABLE t_assert_v9_guard_no_code_outside_ids (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_guard_no_code_outside_ids CHECK (ok = 1));
INSERT INTO t_assert_v9_guard_no_code_outside_ids (ok) VALUES (@v9_guard_code_outside = 0);
DROP TEMPORARY TABLE t_assert_v9_guard_no_code_outside_ids;

-- 2.2 canonical 37 行（设计 §2.1 逐行给定 id；menu_type 1 目录 / 2 菜单 / 3 按钮）
--     目录行 perm_code = NULL：MySQL 多 NULL 互不相等，不参与 uk_sys_menu_perm → 只靠 PK 幂等。
INSERT INTO sys_menu (id, parent_id, name, path, perm_code, menu_type, sort_no, status, created_by, updated_by) VALUES
  (1,   100,  '工单列表',      '/orders',      'order:read',           2,  1, 1, 'v9', 'v9'),
  (2,   100,  '建单',          NULL,           'order:create',         3, 10, 1, 'v9', 'v9'),
  (3,   100,  '交付',          NULL,           'order:deliver',        3, 12, 1, 'v9', 'v9'),
  (4,   100,  '回退',          NULL,           'order:rollback',       3, 13, 1, 'v9', 'v9'),
  (5,   100,  '取消/拒修',     NULL,           'order:cancel',         3, 11, 1, 'v9', 'v9'),
  (6,   100,  '保修特批',      NULL,           'order:waiver',         3, 14, 1, 'v9', 'v9'),
  (8,   100,  '建报价',        NULL,           'quote:create',         3, 20, 1, 'v9', 'v9'),
  (9,   100,  '确认/拒绝报价', NULL,           'quote:confirm',        3, 22, 1, 'v9', 'v9'),
  (10,  102,  '待质检',        '/qc',          'qc:inspect',           2,  1, 1, 'v9', 'v9'),
  (11,  102,  '签发报告',      NULL,           'report:issue',         3, 12, 1, 'v9', 'v9'),
  (12,  101,  '配件与库存',    '/parts',       'part:read',            2,  1, 1, 'v9', 'v9'),
  (13,  103,  '售后事件',      '/after-sales', 'after_sales:read',     2,  1, 1, 'v9', 'v9'),
  (14,  100,  '改基础信息',    NULL,           'order:update',         3, 16, 1, 'v9', 'v9'),
  (15,  100,  '异常结案',      NULL,           'order:exception_close',3, 15, 1, 'v9', 'v9'),
  (16,  100,  '诊断',          NULL,           'diagnosis:write',      3, 17, 1, 'v9', 'v9'),
  (17,  100,  '维修记录',      NULL,           'repair:write',         3, 18, 1, 'v9', 'v9'),
  (18,  100,  '发送报价',      NULL,           'quote:send',           3, 21, 1, 'v9', 'v9'),
  (19,  100,  '填折扣',        NULL,           'quote:discount',       3, 23, 1, 'v9', 'v9'),
  (20,  100,  '审批折扣',      NULL,           'quote:approve',        3, 24, 1, 'v9', 'v9'),
  (21,  101,  '预留/发放',     NULL,           'part:issue',           3, 10, 1, 'v9', 'v9'),
  (22,  101,  '消耗',          NULL,           'part:consume',         3, 11, 1, 'v9', 'v9'),
  (23,  101,  '退回未用件',    NULL,           'part:return',          3, 12, 1, 'v9', 'v9'),
  (24,  102,  '质检退回',      NULL,           'qc:return',            3,  2, 1, 'v9', 'v9'),
  (25,  102,  '生成报告草稿',  NULL,           'report:generate',      3, 11, 1, 'v9', 'v9'),
  (26,  102,  '报告与下载',    '/reports',     'report:read',          2, 10, 1, 'v9', 'v9'),
  (27,  103,  '建售后事件',    NULL,           'after_sales:create',   3,  2, 1, 'v9', 'v9'),
  (28,  103,  '售后流转',      NULL,           'after_sales:handle',   3,  3, 1, 'v9', 'v9'),
  (29,  103,  '退款',          NULL,           'finance:refund',       3,  4, 1, 'v9', 'v9'),
  (30,  104,  '客户',          '/customers',   'customer:read',        2,  1, 1, 'v9', 'v9'),
  (31,  104,  '设备',          '/devices',     'device:read',          2,  2, 1, 'v9', 'v9'),
  (32,  104,  '改设备信息',    NULL,           'device:write',         3,  3, 1, 'v9', 'v9'),
  (33,  100,  '上传附件',      NULL,           'attachment:upload',    3, 90, 1, 'v9', 'v9'),
  (100, NULL, '工单',          NULL,           NULL,                   1, 10, 1, 'v9', 'v9'),
  (101, NULL, '配件',          NULL,           NULL,                   1, 20, 1, 'v9', 'v9'),
  (102, NULL, '质检与报告',    NULL,           NULL,                   1, 30, 1, 'v9', 'v9'),
  (103, NULL, '售后与财务',    NULL,           NULL,                   1, 40, 1, 'v9', 'v9'),
  (104, NULL, '主数据',        NULL,           NULL,                   1, 50, 1, 'v9', 'v9')
ON DUPLICATE KEY UPDATE
  -- updated_at 条件化（同 1.1 的说明）：内容无变化时保留原值，保证「纯重跑逐字节不变」
  updated_at = IF(parent_id <=> VALUES(parent_id)
                  AND name <=> VALUES(name)
                  AND path <=> VALUES(path)
                  AND perm_code <=> VALUES(perm_code)
                  AND menu_type <=> VALUES(menu_type)
                  AND sort_no <=> VALUES(sort_no)
                  AND status <=> 1,
                  updated_at, CURRENT_TIMESTAMP(3)),
  parent_id = VALUES(parent_id), name = VALUES(name), path = VALUES(path),
  perm_code = VALUES(perm_code), menu_type = VALUES(menu_type),
  sort_no = VALUES(sort_no), status = 1, updated_by = 'v9';

-- ===========================================================================
-- 步骤 3 · 授权集合差收敛（集合差 + 白名单，不是"删光重建"）
-- ===========================================================================

-- 3.1 期望集（111 对内联；_logs/ 不入库，禁止外部文件引用）
CREATE TEMPORARY TABLE t_v9_expected_grant (
  role_code VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL,
  perm_code VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL,
  PRIMARY KEY (role_code, perm_code)
) ENGINE = InnoDB;

INSERT INTO t_v9_expected_grant (role_code, perm_code) VALUES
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

-- 3.2 实际∖期望（**仅限 7 个种子角色**：未来新增角色不被静默清空）
--     m.perm_code IS NULL 的目录行授权也会落进 extra（它们同样该被收敛）
CREATE TEMPORARY TABLE t_v9_actual_extra (
  role_code VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL,
  perm_code VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL,
  KEY idx_v9_extra (role_code, perm_code)
) ENGINE = InnoDB;

INSERT INTO t_v9_actual_extra (role_code, perm_code)
SELECT r.code, m.perm_code
  FROM sys_role_menu rm
  JOIN sys_role r ON r.id = rm.role_id
  LEFT JOIN sys_menu m ON m.id = rm.menu_id
  LEFT JOIN t_v9_expected_grant e
         ON e.role_code = r.code AND e.perm_code = m.perm_code
 WHERE r.code IN ('ADMIN','MGR','CS','TECH','QC','WH','FIN')
   AND e.perm_code IS NULL;

-- 3.3 防护：删除白名单只允许 ① ('FIN','quote:confirm')（种子错配②的收敛）
--     ② 任一角色 + perm_code IS NULL（目录行授权 / 悬空 menu_id）。
--     白名单外出现待删行 → ERROR 3819（fail-loud，绝不静默删掉运维手工加的权限，见设计 §9-②）
CREATE TEMPORARY TABLE t_v9_allowed_removal (
  role_code VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL,
  perm_code VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL,
  reason    VARCHAR(255) NOT NULL,
  KEY idx_v9_allowed (role_code, perm_code)
) ENGINE = InnoDB;

INSERT INTO t_v9_allowed_removal (role_code, perm_code, reason) VALUES
  ('FIN', 'quote:confirm', '种子错配②：FIN 不持报价确认权（契约 §4.2）'),
  (NULL,  NULL,            '目录行授权 / 悬空 menu_id：目录只分组不承载权限，一律收敛');

SET @v9_unexpected_removal := (
  SELECT COUNT(*) FROM t_v9_actual_extra x
   WHERE NOT (x.perm_code IS NULL
              OR EXISTS (SELECT 1 FROM t_v9_allowed_removal a
                          WHERE a.role_code = x.role_code AND a.perm_code = x.perm_code))
);
CREATE TEMPORARY TABLE t_assert_v9_removal_whitelist (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_removal_whitelist CHECK (ok = 1));
INSERT INTO t_assert_v9_removal_whitelist (ok) VALUES (@v9_unexpected_removal = 0);
DROP TEMPORARY TABLE t_assert_v9_removal_whitelist;

-- 3.4 删除 extra（逐行定位 = 集合差，不是全表删；仍有效的授权保留原 id / created_at / created_by）
DELETE rm FROM sys_role_menu rm
  JOIN sys_role r ON r.id = rm.role_id
  LEFT JOIN sys_menu m ON m.id = rm.menu_id
  LEFT JOIN t_v9_expected_grant e
         ON e.role_code = r.code AND e.perm_code = m.perm_code
 WHERE r.code IN ('ADMIN','MGR','CS','TECH','QC','WH','FIN')
   AND e.perm_code IS NULL;

-- 3.5 插入缺失（只在缺的时候插，已有授权不动）
INSERT INTO sys_role_menu (role_id, menu_id, created_by, updated_by)
SELECT r.id, m.id, 'v9', 'v9'
  FROM t_v9_expected_grant e
  JOIN sys_role r ON r.code = e.role_code
  JOIN sys_menu m ON m.perm_code = e.perm_code
  LEFT JOIN sys_role_menu rm ON rm.role_id = r.id AND rm.menu_id = m.id
 WHERE rm.id IS NULL;

-- ===========================================================================
-- 步骤 4 · 末尾断言 A1–A9（临时表 + CHECK → ERROR 3819，fail-loud）
-- ===========================================================================

-- A1 权限码数 = 32
SET @v9_a1 := (SELECT COUNT(*) FROM sys_menu WHERE perm_code IS NOT NULL);
CREATE TEMPORARY TABLE t_assert_v9_a1_perm_codes_should_be_32 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_a1_perm_codes_should_be_32 CHECK (ok = 1));
INSERT INTO t_assert_v9_a1_perm_codes_should_be_32 (ok) VALUES (@v9_a1 = 32);
DROP TEMPORARY TABLE t_assert_v9_a1_perm_codes_should_be_32;

-- A2 无重复 + 唯一键仍在（uk_sys_menu_perm 存在于 information_schema.STATISTICS）
SET @v9_a2 := (
  (SELECT COUNT(DISTINCT perm_code) = 32 FROM sys_menu WHERE perm_code IS NOT NULL)
  AND (SELECT COUNT(*) FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_menu'
          AND INDEX_NAME = 'uk_sys_menu_perm' AND NON_UNIQUE = 0) >= 1
);
CREATE TEMPORARY TABLE t_assert_v9_a2_perm_codes_unique (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_a2_perm_codes_unique CHECK (ok = 1));
INSERT INTO t_assert_v9_a2_perm_codes_unique (ok) VALUES (@v9_a2 = 1);
DROP TEMPORARY TABLE t_assert_v9_a2_perm_codes_unique;

-- A3 无孤儿父节点 + 无根级按钮
SET @v9_a3 := (
  (SELECT COUNT(*) FROM sys_menu c
    WHERE c.parent_id IS NOT NULL
      AND NOT EXISTS (SELECT 1 FROM sys_menu p WHERE p.id = c.parent_id)) = 0
  AND (SELECT COUNT(*) FROM sys_menu WHERE menu_type = 3 AND parent_id IS NULL) = 0
);
CREATE TEMPORARY TABLE t_assert_v9_a3_tree_wellformed (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_a3_tree_wellformed CHECK (ok = 1));
INSERT INTO t_assert_v9_a3_tree_wellformed (ok) VALUES (@v9_a3 = 1);
DROP TEMPORARY TABLE t_assert_v9_a3_tree_wellformed;

-- A4 权限码集合 = 契约注册表（双向差集 = 0，防多码/少码/错拼写）
-- ⚠️ MySQL 不允许在同一条语句里两次引用同一张 TEMPORARY 表（ERROR 1137 Can't reopen table），
--    因此两个方向各用一条 SET 语句求值，再相加（不是把判据拆松）。
SET @v9_a4_db_not_exp := (
  SELECT COUNT(*) FROM sys_menu m
   WHERE m.perm_code IS NOT NULL
     AND NOT EXISTS (SELECT 1 FROM t_v9_expected_grant e WHERE e.perm_code = m.perm_code)
);
SET @v9_a4_exp_not_db := (
  SELECT COUNT(*) FROM t_v9_expected_grant e
   WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.perm_code = e.perm_code)
);
CREATE TEMPORARY TABLE t_assert_v9_a4_perm_codes_vs_contract (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_a4_perm_codes_vs_contract CHECK (ok = 1));
INSERT INTO t_assert_v9_a4_perm_codes_vs_contract (ok) VALUES (@v9_a4_db_not_exp + @v9_a4_exp_not_db = 0);
DROP TEMPORARY TABLE t_assert_v9_a4_perm_codes_vs_contract;

-- A5 TECH 持 diagnosis:write = 1（种子错配①的回归）
SET @v9_a5 := (SELECT COUNT(*)
                 FROM sys_role_menu rm
                 JOIN sys_role r ON r.id = rm.role_id
                 JOIN sys_menu m ON m.id = rm.menu_id
                WHERE r.code = 'TECH' AND m.perm_code = 'diagnosis:write');
CREATE TEMPORARY TABLE t_assert_v9_a5_tech_has_diagnosis_write (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_a5_tech_has_diagnosis_write CHECK (ok = 1));
INSERT INTO t_assert_v9_a5_tech_has_diagnosis_write (ok) VALUES (@v9_a5 = 1);
DROP TEMPORARY TABLE t_assert_v9_a5_tech_has_diagnosis_write;

-- A6 FIN 持 quote:confirm = 0（种子错配②的回归）
SET @v9_a6 := (SELECT COUNT(*)
                 FROM sys_role_menu rm
                 JOIN sys_role r ON r.id = rm.role_id
                 JOIN sys_menu m ON m.id = rm.menu_id
                WHERE r.code = 'FIN' AND m.perm_code = 'quote:confirm');
CREATE TEMPORARY TABLE t_assert_v9_a6_fin_has_no_quote_confirm (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_a6_fin_has_no_quote_confirm CHECK (ok = 1));
INSERT INTO t_assert_v9_a6_fin_has_no_quote_confirm (ok) VALUES (@v9_a6 = 0);
DROP TEMPORARY TABLE t_assert_v9_a6_fin_has_no_quote_confirm;

-- A7 授权总对 = 111 且与期望集双向差集 = 0
SET @v9_a7_total := (SELECT COUNT(*)
                       FROM sys_role_menu rm
                       JOIN sys_role r ON r.id = rm.role_id
                       JOIN sys_menu m ON m.id = rm.menu_id
                      WHERE m.perm_code IS NOT NULL);
SET @v9_a7_missing := (
  SELECT COUNT(*) FROM t_v9_expected_grant e
   WHERE NOT EXISTS (
     SELECT 1 FROM sys_role_menu rm
       JOIN sys_role r ON r.id = rm.role_id
       JOIN sys_menu m ON m.id = rm.menu_id
      WHERE r.code = e.role_code AND m.perm_code = e.perm_code)
);
SET @v9_a7_extra := (
  SELECT COUNT(*) FROM sys_role_menu rm
    JOIN sys_role r ON r.id = rm.role_id
    LEFT JOIN sys_menu m ON m.id = rm.menu_id
   WHERE r.code IN ('ADMIN','MGR','CS','TECH','QC','WH','FIN')
     AND NOT EXISTS (SELECT 1 FROM t_v9_expected_grant e
                      WHERE e.role_code = r.code AND e.perm_code = m.perm_code)
);
CREATE TEMPORARY TABLE t_assert_v9_a7_grants_should_be_111 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_a7_grants_should_be_111 CHECK (ok = 1));
INSERT INTO t_assert_v9_a7_grants_should_be_111 (ok)
VALUES (@v9_a7_total = 111 AND @v9_a7_missing = 0 AND @v9_a7_extra = 0);
DROP TEMPORARY TABLE t_assert_v9_a7_grants_should_be_111;

-- A8 授权不指向目录行 + 目录无空壳（5 个目录，每个 ≥1 子行）
SET @v9_a8 := (
  (SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_menu m ON m.id = rm.menu_id
    WHERE m.perm_code IS NULL) = 0
  AND (SELECT COUNT(*) FROM sys_menu WHERE menu_type = 1) = 5
  AND (SELECT COUNT(*) FROM sys_menu WHERE menu_type = 1
        AND NOT EXISTS (SELECT 1 FROM sys_menu c WHERE c.parent_id = sys_menu.id)) = 0
);
CREATE TEMPORARY TABLE t_assert_v9_a8_no_dir_grant_no_empty_dir (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_a8_no_dir_grant_no_empty_dir CHECK (ok = 1));
INSERT INTO t_assert_v9_a8_no_dir_grant_no_empty_dir (ok) VALUES (@v9_a8 = 1);
DROP TEMPORARY TABLE t_assert_v9_a8_no_dir_grant_no_empty_dir;

-- A9 步骤 2 前置守卫复算（双向：占用 id 段干净）
-- 同样受 ERROR 1137 限制：两个方向分两条 SET 语句求值（同 A4 的处理）
SET @v9_a9_foreign_in_segment := (
  SELECT COUNT(*) FROM sys_menu
   WHERE id IN (1,2,3,4,5,6,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,
                26,27,28,29,30,31,32,33,100,101,102,103,104)
     AND perm_code IS NOT NULL
     AND perm_code NOT IN (SELECT perm_code FROM t_v9_expected_grant)
);
SET @v9_a9_code_outside_segment := (
  SELECT COUNT(*) FROM sys_menu
   WHERE perm_code IN (SELECT perm_code FROM t_v9_expected_grant)
     AND id NOT IN (1,2,3,4,5,6,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,
                    26,27,28,29,30,31,32,33,100,101,102,103,104)
);
CREATE TEMPORARY TABLE t_assert_v9_a9_id_range_clean (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v9_a9_id_range_clean CHECK (ok = 1));
INSERT INTO t_assert_v9_a9_id_range_clean (ok)
VALUES (@v9_a9_foreign_in_segment + @v9_a9_code_outside_segment = 0);
DROP TEMPORARY TABLE t_assert_v9_a9_id_range_clean;

-- ---------------------------------------------------------------------------
-- 度量输出（落到 flyway 输出里，便于人工核对；判定以上面的断言为准）
-- ---------------------------------------------------------------------------
SELECT
  (SELECT COUNT(*) FROM sys_role)                                          AS should_be_7_roles,
  (SELECT COUNT(*) FROM sys_menu)                                          AS should_be_37_menus,
  (SELECT COUNT(*) FROM sys_menu WHERE menu_type = 1)                      AS should_be_5_dirs,
  (SELECT COUNT(*) FROM sys_menu WHERE perm_code IS NOT NULL)              AS should_be_32_perm_rows,
  (SELECT COUNT(*) FROM sys_role_menu)                                     AS should_be_111_grants,
  (SELECT COUNT(*) FROM sys_menu WHERE perm_code = 'quote:view')           AS should_be_0_quote_view;

-- ---------------------------------------------------------------------------
-- 步骤 0 的对称动作：清理临时表（会话级对象，连接释放即消失；显式 DROP 便于同连接复跑）
-- ---------------------------------------------------------------------------
DROP TEMPORARY TABLE IF EXISTS t_v9_expected_grant;
DROP TEMPORARY TABLE IF EXISTS t_v9_actual_extra;
DROP TEMPORARY TABLE IF EXISTS t_v9_allowed_removal;
