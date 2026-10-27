-- ============================================================================
-- T-P102 V2: 主数据四表（客户 / 设备 / 配件 / 配件余额）+ 3 个 active_flag 生成列
-- 依据 docs/design/09-db-schema.md §3.7~§3.10、§1.3（活跃唯一）、§1.9.1（金额精度）、§1.9.2（数量精度）
--
-- 生成列随 CREATE TABLE 一起建，不单独 ALTER（09 §6.3 V2 行）。
-- 逻辑依赖 branch.id=1（part_stock.branch_id DEFAULT 1），但无物理外键（ADR-0017）。
-- 本文件无触发器、无 DELIMITER。
-- ============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 断言（fail-loud）：前序 V1 的 6 张表必须已存在（09 §6.6 第 4 条）
-- ---------------------------------------------------------------------------
SET @v2_pre_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v2_requires_v1_6_tables (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v2_requires_v1_6_tables CHECK (ok = 1));
INSERT INTO t_assert_v2_requires_v1_6_tables (ok) VALUES (@v2_pre_tables >= 6);
DROP TEMPORARY TABLE t_assert_v2_requires_v1_6_tables;

-- ---------------------------------------------------------------------------
-- §3.7 customer —— 送修/付费方，可软删；手机号明文存、出网脱敏（不存 phone_hash）
-- ---------------------------------------------------------------------------
CREATE TABLE customer (
  id          BIGINT       NOT NULL AUTO_INCREMENT                     COMMENT '主键',
  name        VARCHAR(64)  NOT NULL                                    COMMENT '姓名/企业名',
  phone       VARCHAR(20)  NOT NULL                                    COMMENT '手机号（明文存，出网脱敏）',
  type        TINYINT      NOT NULL DEFAULT 1                          COMMENT '1 个人 / 2 企业',
  remark      VARCHAR(500) NULL     DEFAULT NULL                       COMMENT '备注',
  deleted_at  DATETIME(3)  NULL     DEFAULT NULL                       COMMENT '软删时间；NULL = 未删除',
  active_flag TINYINT      GENERATED ALWAYS AS (IF(deleted_at IS NULL,1,NULL)) STORED
                                                                       COMMENT '活跃唯一折叠列：未删=1 / 已删=NULL',
  created_by  VARCHAR(64)  NOT NULL                                    COMMENT '创建人 username（应用层填）',
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by  VARCHAR(64)  NOT NULL                                    COMMENT '更新人 username（应用层填）',
  updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_customer_phone (phone, active_flag),
  CONSTRAINT ck_customer_type CHECK (type IN (1,2))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='送修/付费方（客户）';

-- ---------------------------------------------------------------------------
-- §3.8 device —— 被维修设备；sn 活跃唯一是硬约束（07 §5.4.7）
-- ---------------------------------------------------------------------------
CREATE TABLE device (
  id               BIGINT      NOT NULL AUTO_INCREMENT                 COMMENT '主键',
  customer_id      BIGINT      NOT NULL                                COMMENT '归属客户（逻辑关联）',
  brand            VARCHAR(64) NOT NULL                                COMMENT '品牌',
  model            VARCHAR(64) NOT NULL                                COMMENT '型号',
  sn               VARCHAR(64) NOT NULL                                COMMENT '序列号（1~64）',
  purchase_date    DATE        NULL     DEFAULT NULL                   COMMENT '购买日期（质保判定输入）',
  purchase_channel VARCHAR(64) NULL     DEFAULT NULL                   COMMENT '购买渠道（质保判定输入）',
  warranty_months  INT         NULL     DEFAULT NULL                   COMMENT '出厂/渠道质保月数',
  deleted_at       DATETIME(3) NULL     DEFAULT NULL                   COMMENT '软删时间；NULL = 未删除',
  active_flag      TINYINT     GENERATED ALWAYS AS (IF(deleted_at IS NULL,1,NULL)) STORED
                                                                       COMMENT '活跃唯一折叠列：未删=1 / 已删=NULL',
  created_by       VARCHAR(64) NOT NULL                                COMMENT '创建人 username（应用层填）',
  created_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)   COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by       VARCHAR(64) NOT NULL                                COMMENT '更新人 username（应用层填）',
  updated_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)   COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_device_sn (sn, active_flag),
  KEY idx_device_customer (customer_id),
  CONSTRAINT ck_device_warranty CHECK (warranty_months IS NULL OR warranty_months >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='被维修设备';

-- ---------------------------------------------------------------------------
-- §3.9 part —— 配件主数据；不存数量（数量真相在 part_stock / part_stock_txn）
-- ---------------------------------------------------------------------------
CREATE TABLE part (
  id          BIGINT        NOT NULL AUTO_INCREMENT                    COMMENT '主键',
  code        VARCHAR(64)   NOT NULL                                   COMMENT '物料编码',
  name        VARCHAR(128)  NOT NULL                                   COMMENT '名称',
  unit        VARCHAR(16)   NOT NULL DEFAULT '件'                      COMMENT '单位',
  ref_price   DECIMAL(12,2) NOT NULL DEFAULT 0.00                      COMMENT '参考价（单价级 12,2）',
  status      TINYINT       NOT NULL DEFAULT 1                         COMMENT '1 启用 / 0 停用',
  deleted_at  DATETIME(3)   NULL     DEFAULT NULL                      COMMENT '软删时间；NULL = 未删除',
  active_flag TINYINT       GENERATED ALWAYS AS (IF(deleted_at IS NULL,1,NULL)) STORED
                                                                       COMMENT '活跃唯一折叠列：未删=1 / 已删=NULL',
  created_by  VARCHAR(64)   NOT NULL                                   COMMENT '创建人 username（应用层填）',
  created_at  DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)      COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by  VARCHAR(64)   NOT NULL                                   COMMENT '更新人 username（应用层填）',
  updated_at  DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)      COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_part_code (code, active_flag),
  CONSTRAINT ck_part_ref_price CHECK (ref_price >= 0 AND ref_price <= 999999.99),
  CONSTRAINT ck_part_status CHECK (status IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='配件主数据';

-- ---------------------------------------------------------------------------
-- §3.10 part_stock —— part×branch 余额（条件更新载体 + 乐观锁）
-- qty_* 全部 DECIMAL(12,2)（§1.9.2：与流水同精度，禁 INT/BIGINT 混入）
-- ---------------------------------------------------------------------------
CREATE TABLE part_stock (
  id           BIGINT        NOT NULL AUTO_INCREMENT                   COMMENT '主键',
  part_id      BIGINT        NOT NULL                                  COMMENT '配件（逻辑关联）',
  branch_id    BIGINT        NOT NULL DEFAULT 1                        COMMENT '网点（首版固定 1）',
  qty_on_hand  DECIMAL(12,2) NOT NULL DEFAULT 0.00                     COMMENT '在手量（数量级 12,2）',
  qty_reserved DECIMAL(12,2) NOT NULL DEFAULT 0.00                     COMMENT '预留量（数量级 12,2）',
  version      INT           NOT NULL DEFAULT 0                        COMMENT '乐观锁版本',
  created_by   VARCHAR(64)   NOT NULL                                  COMMENT '创建人 username（应用层填）',
  created_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)     COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by   VARCHAR(64)   NOT NULL                                  COMMENT '更新人 username（应用层填）',
  updated_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)     COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_part_stock (part_id, branch_id),
  CONSTRAINT ck_ps_nonneg CHECK (qty_on_hand >= 0 AND qty_reserved >= 0),
  CONSTRAINT ck_ps_balance CHECK (qty_reserved <= qty_on_hand)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='part×branch 库存余额';

-- ---------------------------------------------------------------------------
-- 自检（09 §6.6 第 3 条）：度量输出 + fail-loud 断言
-- ---------------------------------------------------------------------------
SELECT COUNT(*) AS should_be_10_tables
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME NOT IN ('flyway_schema_history');

SELECT COUNT(*) AS should_be_3_generated_columns
  FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME IN ('customer','device','part')
   AND COLUMN_NAME = 'active_flag'
   AND GENERATION_EXPRESSION <> '';

SELECT COUNT(*) AS should_be_1_uk_part_stock
  FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME = 'part_stock'
   AND INDEX_NAME = 'uk_part_stock'
   AND NON_UNIQUE = 0;

SELECT COUNT(*) AS should_be_6_checks
  FROM information_schema.TABLE_CONSTRAINTS
 WHERE CONSTRAINT_SCHEMA = DATABASE()
   AND CONSTRAINT_TYPE = 'CHECK'
   AND TABLE_NAME IN ('customer','device','part','part_stock');

SET @v2_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v2_tables_should_be_10 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v2_tables_should_be_10 CHECK (ok = 1));
INSERT INTO t_assert_v2_tables_should_be_10 (ok) VALUES (@v2_tables = 10);
DROP TEMPORARY TABLE t_assert_v2_tables_should_be_10;
