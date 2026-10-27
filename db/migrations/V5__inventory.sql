-- ============================================================================
-- T-P102 V5: 库存两表（part_stock_txn 只追加流水 / part_usage 工单维度汇总）
-- 依据 docs/design/09-db-schema.md §3.16、§3.17、§4.5（txn_type 七值）、§4.6（reason_code 分段）
--
-- part_stock_txn 是「唯一数量变更来源」（ADR-0041）；part_usage 只是汇总视图，不重复记账。
-- 本文件无触发器、无 DELIMITER。
-- ============================================================================

SET NAMES utf8mb4;

SET @v5_pre_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v5_requires_v1_to_v4_15_tables (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v5_requires_v1_to_v4_15_tables CHECK (ok = 1));
INSERT INTO t_assert_v5_requires_v1_to_v4_15_tables (ok) VALUES (@v5_pre_tables >= 15);
DROP TEMPORARY TABLE t_assert_v5_requires_v1_to_v4_15_tables;

-- ---------------------------------------------------------------------------
-- §3.16 part_stock_txn —— 只追加库存流水（七值闭集 txn_type，qty 恒为正数绝对值）
-- uk_pst_biz_key 守护 P-I2（防重复扣减）；before/after 快照全部 12,2
-- ---------------------------------------------------------------------------
CREATE TABLE part_stock_txn (
  id              BIGINT        NOT NULL AUTO_INCREMENT                 COMMENT '主键',
  part_id         BIGINT        NOT NULL                                COMMENT '配件（逻辑关联）',
  branch_id       BIGINT        NOT NULL DEFAULT 1                      COMMENT '网点',
  order_id        BIGINT        NULL     DEFAULT NULL                   COMMENT '工单；txn_type=7(ADJUST) 时必须 NULL',
  txn_type        TINYINT       NOT NULL                                COMMENT '1 入库/2 预留/3 释放/4 消耗/5 退回/6 报废/7 盘点调整',
  qty             DECIMAL(12,2) NOT NULL                                COMMENT '正数绝对值，方向由 txn_type 决定',
  before_on_hand  DECIMAL(12,2) NOT NULL                                COMMENT '变更前在手量',
  after_on_hand   DECIMAL(12,2) NOT NULL                                COMMENT '变更后在手量',
  before_reserved DECIMAL(12,2) NOT NULL                                COMMENT '变更前预留量',
  after_reserved  DECIMAL(12,2) NOT NULL                                COMMENT '变更后预留量',
  reason_code     TINYINT       NULL     DEFAULT NULL                   COMMENT '原因闭集码（按 txn_type 分段，§4.6）',
  reason_note     VARCHAR(255)  NULL     DEFAULT NULL                   COMMENT '原因补充',
  biz_key         VARCHAR(128)  NOT NULL                                COMMENT 'orderId:partId:TYPE:requestId（P-I2）',
  approval_id     BIGINT        NULL     DEFAULT NULL                   COMMENT '审批记录（SCRAP/ADJUST 必填）',
  operator        VARCHAR(64)   NOT NULL                                COMMENT '操作人 username',
  operated_at     DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)   COMMENT '操作时间（流水写入时刻，默认值兜底）',
  created_by      VARCHAR(64)   NOT NULL                                COMMENT '创建人 username（= operator）',
  created_at      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)   COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by      VARCHAR(64)   NOT NULL                                COMMENT '更新人 username（恒等于 created_by）',
  updated_at      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)   COMMENT '更新时间（恒等于 created_at）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_pst_biz_key (biz_key),
  KEY idx_pst_order (order_id, txn_type),
  KEY idx_pst_part (part_id, id),
  KEY idx_pst_operated (operated_at),
  CONSTRAINT ck_pst_type CHECK (txn_type IN (1,2,3,4,5,6,7)),
  CONSTRAINT ck_pst_qty CHECK (qty > 0),
  CONSTRAINT ck_pst_order_required CHECK ((txn_type = 7 AND order_id IS NULL)
                                          OR (txn_type <> 7 AND order_id IS NOT NULL)),
  CONSTRAINT ck_pst_after_nonneg CHECK (after_on_hand >= 0
                                        AND after_reserved >= 0
                                        AND after_reserved <= after_on_hand),
  CONSTRAINT ck_pst_reason CHECK (txn_type NOT IN (3,5,6,7) OR reason_code IS NOT NULL),
  CONSTRAINT ck_pst_approval CHECK (txn_type NOT IN (6,7) OR approval_id IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='库存流水（只追加，唯一数量变更来源）';

-- ---------------------------------------------------------------------------
-- §3.17 part_usage —— 工单维度的配件预/耗/退汇总（与订单同寿）
-- ---------------------------------------------------------------------------
CREATE TABLE part_usage (
  id                  BIGINT        NOT NULL AUTO_INCREMENT               COMMENT '主键',
  order_id            BIGINT        NOT NULL                              COMMENT '工单（逻辑关联）',
  part_id             BIGINT        NOT NULL                              COMMENT '配件（逻辑关联）',
  branch_id           BIGINT        NOT NULL DEFAULT 1                    COMMENT '网点',
  reserved_qty        DECIMAL(12,2) NOT NULL DEFAULT 0.00                 COMMENT '累计预留',
  consumed_qty        DECIMAL(12,2) NOT NULL DEFAULT 0.00                 COMMENT '累计消耗',
  returned_qty        DECIMAL(12,2) NOT NULL DEFAULT 0.00                 COMMENT '累计退回',
  unit_price_snapshot DECIMAL(12,2) NOT NULL DEFAULT 0.00                 COMMENT '单价快照（成本核算，单价级 12,2）',
  created_by          VARCHAR(64)   NOT NULL                              COMMENT '创建人 username（应用层填）',
  created_at          DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by          VARCHAR(64)   NOT NULL                              COMMENT '更新人 username（应用层填）',
  updated_at          DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_pu_order_part (order_id, part_id),
  CONSTRAINT ck_pu_nonneg CHECK (reserved_qty >= 0 AND consumed_qty >= 0 AND returned_qty >= 0),
  CONSTRAINT ck_pu_balance CHECK (returned_qty <= consumed_qty)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工单维度配件汇总（不重复记账）';

-- ---------------------------------------------------------------------------
-- 自检：表数 17；CHECK 实际条数 8（ck_pst_* 6 + ck_pu_* 2）；2 个唯一键
--       + orphan 自检：流水里的 part_id 必须能在 part 找到（should_be_0）
-- ---------------------------------------------------------------------------
SELECT COUNT(*) AS should_be_17_tables
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME NOT IN ('flyway_schema_history');

SELECT COUNT(*) AS should_be_8_checks
  FROM information_schema.TABLE_CONSTRAINTS
 WHERE CONSTRAINT_SCHEMA = DATABASE()
   AND CONSTRAINT_TYPE = 'CHECK'
   AND TABLE_NAME IN ('part_stock_txn','part_usage');

SELECT COUNT(DISTINCT INDEX_NAME) AS should_be_2_unique_keys
  FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = DATABASE()
   AND NON_UNIQUE = 0
   AND INDEX_NAME IN ('uk_pst_biz_key','uk_pu_order_part');

-- orphan 自检（09 §6.3 V5 行）：should_be_0
SELECT COUNT(*) AS should_be_0_pst_orphan_part
  FROM part_stock_txn pst
  LEFT JOIN part p ON p.id = pst.part_id
 WHERE p.id IS NULL;

SET @v5_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v5_tables_should_be_17 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v5_tables_should_be_17 CHECK (ok = 1));
INSERT INTO t_assert_v5_tables_should_be_17 (ok) VALUES (@v5_tables = 17);
DROP TEMPORARY TABLE t_assert_v5_tables_should_be_17;
