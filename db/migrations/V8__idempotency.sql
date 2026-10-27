-- ============================================================================
-- T-P102 V8: 幂等凭据表（idempotency_record）+ 全库表数终检 24
-- 依据 docs/design/09-db-schema.md §3.24、§4.13、ADR-0040
--
-- 不设 deleted_at：物理删除（软删会让 (scope, idem_key) 永久占位，同键再也无法重用）。
-- 本文件无触发器、无 DELIMITER。
-- 清理靠应用 @Scheduled（不建 MySQL EVENT，event_scheduler 本地 OFF 不可复现）。
-- ============================================================================

SET NAMES utf8mb4;

SET @v8_pre_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v8_requires_v1_to_v7_23_tables (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v8_requires_v1_to_v7_23_tables CHECK (ok = 1));
INSERT INTO t_assert_v8_requires_v1_to_v7_23_tables (ok) VALUES (@v8_pre_tables >= 23);
DROP TEMPORARY TABLE t_assert_v8_requires_v1_to_v7_23_tables;

-- ---------------------------------------------------------------------------
-- §3.24 idempotency_record —— 请求幂等凭据（可回放首次响应）
-- uk_idem_scope_key(scope, idem_key) 是幂等的唯一载体（ADR-0040）
-- ---------------------------------------------------------------------------
CREATE TABLE idempotency_record (
  id            BIGINT       NOT NULL AUTO_INCREMENT                    COMMENT '主键',
  scope         VARCHAR(64)  NOT NULL                                   COMMENT '接口域，如 order:action',
  idem_key      VARCHAR(64)  NOT NULL                                   COMMENT '客户端 Idempotency-Key',
  request_hash  CHAR(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL
                                                                        COMMENT 'SHA-256(method\\npath\\n规范化 body)',
  status        TINYINT      NOT NULL DEFAULT 1                         COMMENT '1 PROCESSING/2 SUCCEEDED/3 FAILED',
  response_code INT          NULL     DEFAULT NULL                      COMMENT '首次响应的业务 code',
  response_body JSON         NULL     DEFAULT NULL                      COMMENT '首次响应的 data（用于回放）',
  resource_type VARCHAR(32)  NULL     DEFAULT NULL                      COMMENT '如 repair_order',
  resource_id   BIGINT       NULL     DEFAULT NULL                      COMMENT '首次创建的资源 id',
  locked_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)      COMMENT '进入 PROCESSING 的时间',
  expires_at    DATETIME(3)  NOT NULL                                   COMMENT 'locked_at + 24h 去重窗口',
  created_by    VARCHAR(64)  NOT NULL                                   COMMENT '创建人 username（应用层填）',
  created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)      COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by    VARCHAR(64)  NOT NULL                                   COMMENT '更新人 username（应用层填）',
  updated_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)      COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_idem_scope_key (scope, idem_key),
  KEY idx_idem_expires (expires_at),
  KEY idx_idem_resource (resource_type, resource_id),
  CONSTRAINT ck_idem_status CHECK (status IN (1,2,3)),
  CONSTRAINT ck_idem_succeeded CHECK (status <> 2 OR (response_code IS NOT NULL AND response_body IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='请求幂等凭据';

-- ---------------------------------------------------------------------------
-- 终检（09 §6.3 V8 行 / §8 第 28 行）：全库表数必须恰为 24 —— 必须排除 flyway_schema_history，
-- 否则数到 25 必挂。同时核对 uk_idem_scope_key 与 7 个触发器全部到位。
-- ---------------------------------------------------------------------------
SELECT COUNT(*) AS should_be_24_tables
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME NOT IN ('flyway_schema_history');

SELECT COUNT(*) AS should_be_1_uk_idem_scope_key
  FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME = 'idempotency_record'
   AND INDEX_NAME = 'uk_idem_scope_key'
   AND NON_UNIQUE = 0;

SELECT COUNT(*) AS should_be_7_triggers
  FROM information_schema.TRIGGERS
 WHERE TRIGGER_SCHEMA = DATABASE();

SELECT COUNT(*) AS should_be_2_checks
  FROM information_schema.TABLE_CONSTRAINTS
 WHERE CONSTRAINT_SCHEMA = DATABASE()
   AND CONSTRAINT_TYPE = 'CHECK'
   AND TABLE_NAME = 'idempotency_record';

SET @v8_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v8_tables_should_be_24 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v8_tables_should_be_24 CHECK (ok = 1));
INSERT INTO t_assert_v8_tables_should_be_24 (ok) VALUES (@v8_tables = 24);
DROP TEMPORARY TABLE t_assert_v8_tables_should_be_24;

SET @v8_triggers := (SELECT COUNT(*) FROM information_schema.TRIGGERS
                      WHERE TRIGGER_SCHEMA = DATABASE());
CREATE TEMPORARY TABLE t_assert_v8_triggers_should_be_7 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v8_triggers_should_be_7 CHECK (ok = 1));
INSERT INTO t_assert_v8_triggers_should_be_7 (ok) VALUES (@v8_triggers = 7);
DROP TEMPORARY TABLE t_assert_v8_triggers_should_be_7;
