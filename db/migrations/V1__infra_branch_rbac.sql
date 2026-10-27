-- ============================================================================
-- T-P102 V1: 基础设施六表（网点/账号/角色/菜单 + 用户角色、角色菜单映射）+ sys_user.active_flag 生成列
-- 依据 docs/design/09-db-schema.md §3.1~§3.6、§1.2（审计四字段）、§1.3（活跃唯一）、§1.9.3（枚举白名单）
--
-- 说明（09 §6.1）：本文件按设计「不可重跑」。CREATE TABLE / CREATE INDEX 一律不加 IF NOT EXISTS。
-- 重复执行必然报错 —— 报错是结构漂移的信号，不是要掩盖的噪音。
-- 本文件无触发器、无 DELIMITER（09 §6.2 硬规矩：同一文件不得出现第二对 DELIMITER）。
-- 审计时间列：created_at / updated_at 由**应用赋值**（MetaObjectHandler），DDL 只留
--             DEFAULT CURRENT_TIMESTAMP(3) 作手工 SQL 兜底；**updated_at 不加 ON UPDATE**（ADR-0042 ⑥）。
-- ============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- §3.1 branch —— 网点/组织维度 + 单据发号器
-- 不设 deleted_at：网点被历史订单引用，只能 status=0 停用，不能删除。
-- ---------------------------------------------------------------------------
CREATE TABLE branch (
  id          BIGINT       NOT NULL AUTO_INCREMENT                     COMMENT '主键',
  code        VARCHAR(32)  NOT NULL                                    COMMENT '网点编码，如 MAIN',
  name        VARCHAR(64)  NOT NULL                                    COMMENT '网点名称',
  parent_id   BIGINT       NULL     DEFAULT NULL                       COMMENT '上级网点 id（首版全 NULL）',
  status      TINYINT      NOT NULL DEFAULT 1                          COMMENT '1 启用 / 0 停用',
  seq_date    DATE         NULL     DEFAULT NULL                       COMMENT '发号器当前日期',
  seq_value   INT          NOT NULL DEFAULT 0                          COMMENT '当日已发号数',
  created_by  VARCHAR(64)  NOT NULL                                    COMMENT '创建人 username（应用层填）',
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by  VARCHAR(64)  NOT NULL                                    COMMENT '更新人 username（应用层填）',
  updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_branch_code (code),
  KEY idx_branch_parent (parent_id),
  CONSTRAINT ck_branch_status CHECK (status IN (0,1)),
  CONSTRAINT ck_branch_seq CHECK (seq_value >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='网点/组织维度 + 单据发号器';

-- ---------------------------------------------------------------------------
-- §3.2 sys_user —— 操作账号（技师/客服/质检/仓管）
-- 可软删；活跃唯一靠 STORED 生成列 active_flag（ADR-0038）。
-- password_hash 种子只写占位值 CHANGE_ME（09 §7）。
-- ---------------------------------------------------------------------------
CREATE TABLE sys_user (
  id            BIGINT       NOT NULL AUTO_INCREMENT                   COMMENT '主键',
  username      VARCHAR(64)  NOT NULL                                  COMMENT '登录名',
  password_hash VARCHAR(100) NOT NULL                                  COMMENT 'BCrypt 60 字符；种子为占位 CHANGE_ME',
  real_name     VARCHAR(64)  NULL     DEFAULT NULL                     COMMENT '真实姓名',
  phone         VARCHAR(20)  NULL     DEFAULT NULL                     COMMENT '手机号（出网脱敏）',
  branch_id     BIGINT       NOT NULL DEFAULT 1                        COMMENT '所属网点（数据范围维度）',
  status        TINYINT      NOT NULL DEFAULT 1                        COMMENT '1 启用 / 0 停用',
  deleted_at    DATETIME(3)  NULL     DEFAULT NULL                     COMMENT '软删时间；NULL = 未删除',
  active_flag   TINYINT      GENERATED ALWAYS AS (IF(deleted_at IS NULL,1,NULL)) STORED
                                                                       COMMENT '活跃唯一折叠列：未删=1 / 已删=NULL',
  created_by    VARCHAR(64)  NOT NULL                                  COMMENT '创建人 username（应用层填）',
  created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)     COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by    VARCHAR(64)  NOT NULL                                  COMMENT '更新人 username（应用层填）',
  updated_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)     COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_user_username (username, active_flag),
  KEY idx_sys_user_branch (branch_id),
  CONSTRAINT ck_sys_user_status CHECK (status IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='操作账号（技师/客服/质检/仓管）';

-- ---------------------------------------------------------------------------
-- §3.3 sys_role —— 角色（ADMIN/MGR/CS/TECH/QC/WH/FIN）
-- 无 deleted_at：角色停用即可。
-- ---------------------------------------------------------------------------
CREATE TABLE sys_role (
  id          BIGINT       NOT NULL AUTO_INCREMENT                     COMMENT '主键',
  code        VARCHAR(32)  NOT NULL                                    COMMENT '角色码 CS/TECH/QC/WH/MGR/FIN/ADMIN',
  name        VARCHAR(64)  NOT NULL                                    COMMENT '角色名',
  status      TINYINT      NOT NULL DEFAULT 1                          COMMENT '1 启用 / 0 停用',
  created_by  VARCHAR(64)  NOT NULL                                    COMMENT '创建人 username（应用层填）',
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by  VARCHAR(64)  NOT NULL                                    COMMENT '更新人 username（应用层填）',
  updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_role_code (code),
  CONSTRAINT ck_sys_role_status CHECK (status IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='角色';

-- ---------------------------------------------------------------------------
-- §3.4 sys_menu —— 菜单/权限点
-- uk_sys_menu_perm(perm_code)：NULL 互不相等，目录行可为 NULL 且多条合法。
-- ---------------------------------------------------------------------------
CREATE TABLE sys_menu (
  id          BIGINT       NOT NULL AUTO_INCREMENT                     COMMENT '主键',
  parent_id   BIGINT       NULL     DEFAULT NULL                       COMMENT '上级菜单',
  name        VARCHAR(64)  NOT NULL                                    COMMENT '显示名',
  path        VARCHAR(128) NULL     DEFAULT NULL                       COMMENT '前端路由 path',
  perm_code   VARCHAR(64)  NULL     DEFAULT NULL                       COMMENT '权限点，如 order:deliver',
  menu_type   TINYINT      NOT NULL DEFAULT 1                          COMMENT '1 目录 / 2 菜单 / 3 按钮',
  sort_no     INT          NOT NULL DEFAULT 0                          COMMENT '排序',
  status      TINYINT      NOT NULL DEFAULT 1                          COMMENT '1 启用 / 0 停用',
  created_by  VARCHAR(64)  NOT NULL                                    COMMENT '创建人 username（应用层填）',
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by  VARCHAR(64)  NOT NULL                                    COMMENT '更新人 username（应用层填）',
  updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_menu_perm (perm_code),
  KEY idx_sys_menu_parent (parent_id),
  CONSTRAINT ck_sys_menu_type CHECK (menu_type IN (1,2,3)),
  CONSTRAINT ck_sys_menu_status CHECK (status IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='菜单/权限点';

-- ---------------------------------------------------------------------------
-- §3.5 sys_user_role —— 用户↔角色（解除授权即物理 DELETE，无 deleted_at）
-- ---------------------------------------------------------------------------
CREATE TABLE sys_user_role (
  id          BIGINT       NOT NULL AUTO_INCREMENT                     COMMENT '主键',
  user_id     BIGINT       NOT NULL                                    COMMENT 'sys_user.id（逻辑关联）',
  role_id     BIGINT       NOT NULL                                    COMMENT 'sys_role.id（逻辑关联）',
  created_by  VARCHAR(64)  NOT NULL                                    COMMENT '创建人 username（应用层填）',
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by  VARCHAR(64)  NOT NULL                                    COMMENT '更新人 username（应用层填）',
  updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_user_role (user_id, role_id),
  KEY idx_sys_user_role_role (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户↔角色映射';

-- ---------------------------------------------------------------------------
-- §3.6 sys_role_menu —— 角色↔权限点（解除授权即物理 DELETE，无 deleted_at）
-- ---------------------------------------------------------------------------
CREATE TABLE sys_role_menu (
  id          BIGINT       NOT NULL AUTO_INCREMENT                     COMMENT '主键',
  role_id     BIGINT       NOT NULL                                    COMMENT 'sys_role.id（逻辑关联）',
  menu_id     BIGINT       NOT NULL                                    COMMENT 'sys_menu.id（逻辑关联）',
  created_by  VARCHAR(64)  NOT NULL                                    COMMENT '创建人 username（应用层填）',
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by  VARCHAR(64)  NOT NULL                                    COMMENT '更新人 username（应用层填）',
  updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_role_menu (role_id, menu_id),
  KEY idx_sys_role_menu_menu (menu_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='角色↔权限点映射';

-- ---------------------------------------------------------------------------
-- 自检（09 §6.6 第 3/4 条）：度量输出 + 越界时 fail-loud（临时表 + CHECK → ERROR 3819）
-- 数表必须排除 flyway_schema_history，否则数到 7 必挂（09 §8 第 28 行）。
-- ---------------------------------------------------------------------------
SELECT COUNT(*) AS should_be_6_tables
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME NOT IN ('flyway_schema_history');

SELECT COUNT(DISTINCT INDEX_NAME) AS should_be_5_unique_keys
  FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = DATABASE()
   AND NON_UNIQUE = 0
   AND INDEX_NAME IN ('uk_branch_code','uk_sys_user_username','uk_sys_role_code',
                      'uk_sys_user_role','uk_sys_role_menu');

SELECT COUNT(*) AS should_be_1_generated_column
  FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME = 'sys_user'
   AND COLUMN_NAME = 'active_flag'
   AND GENERATION_EXPRESSION <> '';

SELECT COUNT(*) AS should_be_6_checks
  FROM information_schema.TABLE_CONSTRAINTS
 WHERE CONSTRAINT_SCHEMA = DATABASE()
   AND CONSTRAINT_TYPE = 'CHECK'
   AND TABLE_NAME IN ('branch','sys_user','sys_role','sys_menu');

-- 断言（fail-loud）：V1 落地后表数必须恰为 6。
-- 条件不满足时由 CHECK 抛 ERROR 3819（Check constraint 'ck_assert_...' is violated），迁移立即失败。
-- 注：MySQL 8.0 不允许在存储程序之外写 IF…END IF（本机实测 ERROR 1064），故本仓的断言定式是
--     「临时表 + CHECK」：把条件变成一行数据，让约束去抛错。
--     不满足 → ERROR 3819 → Flyway 标记迁移失败（真 fail-loud，而不是「多返回几行」的假通过）。
--     TEMPORARY 表是会话级的，连接释放即消失，既不污染 24 张表的计数，也不需要清理。
SET @v1_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v1_tables_should_be_6 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v1_tables_should_be_6 CHECK (ok = 1));
INSERT INTO t_assert_v1_tables_should_be_6 (ok) VALUES (@v1_tables = 6);
DROP TEMPORARY TABLE t_assert_v1_tables_should_be_6;
