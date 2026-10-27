-- ============================================================================
-- T-P102 V3: 工单核心两表（repair_order 聚合根 + order_status_log 只追加流水）
-- 依据 docs/design/09-db-schema.md §3.11、§3.12、§1.9.1（金额分级）、§1.9.3（枚举白名单）
--
-- 全部 CHECK 写在 CREATE TABLE 内（09 §6.6 第 1 条，不用 ALTER TABLE ADD CONSTRAINT）。
-- ck_ro_delivered / ck_ro_warranty_end 要求服务层用「一条 UPDATE」完成 DELIVER（09 §9 第 1 条）。
-- 本文件无触发器、无 DELIMITER。
-- 注：order_status_log 无唯一键 —— 原 UNIQUE(order_id, request_id) 已删除（08 §10 S2），
--     幂等职责单点收敛到 idempotency_record（ADR-0040）。
-- ============================================================================

SET NAMES utf8mb4;

SET @v3_pre_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v3_requires_v1_v2_10_tables (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v3_requires_v1_v2_10_tables CHECK (ok = 1));
INSERT INTO t_assert_v3_requires_v1_v2_10_tables (ok) VALUES (@v3_pre_tables >= 10);
DROP TEMPORARY TABLE t_assert_v3_requires_v1_v2_10_tables;

-- ---------------------------------------------------------------------------
-- §3.11 repair_order —— 报修单聚合根 + 八态状态机（10/20/30/40/50/60/70/80）
-- 金额：inspection_fee / paid_amount 为收款级 DECIMAL(14,2)（ADR-0042 ④）
-- ---------------------------------------------------------------------------
CREATE TABLE repair_order (
  id                            BIGINT        NOT NULL AUTO_INCREMENT                COMMENT '主键',
  order_no                      VARCHAR(32)   NOT NULL                               COMMENT '业务单号 WX{yyyyMMdd}{6位}',
  customer_id                   BIGINT        NOT NULL                               COMMENT '客户（逻辑关联）',
  device_id                     BIGINT        NOT NULL                               COMMENT '设备（逻辑关联）',
  branch_id                     BIGINT        NOT NULL DEFAULT 1                     COMMENT '数据权限维度',
  status                        TINYINT       NOT NULL DEFAULT 10                    COMMENT '10/20/30/40/50/60/70/80',
  fault_desc                    VARCHAR(1000) NOT NULL                               COMMENT '客户描述故障',
  current_diagnosis_revision_id BIGINT        NULL     DEFAULT NULL                  COMMENT '生效诊断版本',
  current_quote_version_id      BIGINT        NULL     DEFAULT NULL                  COMMENT '客户看到的那版报价',
  current_report_version_id     BIGINT        NULL     DEFAULT NULL                  COMMENT '最新报告版本',
  warranty_status               TINYINT       NOT NULL DEFAULT 0                     COMMENT '0 待判定/1 在保/2 超保/3 特批',
  warranty_rule_code            VARCHAR(32)   NULL     DEFAULT NULL                  COMMENT '命中规则码（可解释）',
  warranty_basis                VARCHAR(500)  NULL     DEFAULT NULL                  COMMENT '判定依据',
  warranty_decided_by           VARCHAR(64)   NULL     DEFAULT NULL                  COMMENT '人工裁决人',
  warranty_decided_at           DATETIME(3)   NULL     DEFAULT NULL                  COMMENT '裁决时间',
  warranty_original_value       TINYINT       NULL     DEFAULT NULL                  COMMENT '裁决前原值（不覆盖）',
  warranty_months               INT           NULL     DEFAULT NULL                  COMMENT '本单质保月数（DELIVER 时落定）',
  warranty_end_at               DATE          NULL     DEFAULT NULL                  COMMENT '质保到期日（DELIVER 时算定）',
  quote_status                  TINYINT       NOT NULL DEFAULT 0                     COMMENT '0 无需/1 草稿/2 已发送/3 已确认/4 已拒绝/5 已作废',
  nff                           TINYINT       NOT NULL DEFAULT 0                     COMMENT 'NFF 标记 0/1',
  blocked_reason                VARCHAR(32)   NULL     DEFAULT NULL                  COMMENT 'WAIT_CUSTOMER/WAIT_PART（不改状态）',
  blocked_since                 DATETIME(3)   NULL     DEFAULT NULL                  COMMENT '阻塞起始',
  repair_note                   VARCHAR(1000) NULL     DEFAULT NULL                  COMMENT '维修说明（COMPLETE_REPAIR payload）',
  inspection_fee                DECIMAL(14,2) NOT NULL DEFAULT 0.00                  COMMENT '检测费（收款级 14,2）',
  paid_amount                   DECIMAL(14,2) NULL     DEFAULT NULL                  COMMENT '实收总额（收款级 14,2，交付时点事实）',
  receiver_name                 VARCHAR(64)   NULL     DEFAULT NULL                  COMMENT '签收人',
  receiver_phone                VARCHAR(20)   NULL     DEFAULT NULL                  COMMENT '签收电话',
  signature_attachment_id       BIGINT        NULL     DEFAULT NULL                  COMMENT '签名图 attachment.id',
  delivered_at                  DATETIME(3)   NULL     DEFAULT NULL                  COMMENT '交付时间（质保起算）',
  related_order_id              BIGINT        NULL     DEFAULT NULL                  COMMENT '关联原单（返修/重复报修）',
  source_case_id                BIGINT        NULL     DEFAULT NULL                  COMMENT '来源售后事件（返修新单）',
  cancel_reason_code            TINYINT       NULL     DEFAULT NULL                  COMMENT '取消原因闭集码 1~5',
  version                       INT           NOT NULL DEFAULT 0                     COMMENT '乐观锁版本',
  created_by                    VARCHAR(64)   NOT NULL                               COMMENT '创建人 username（应用层填）',
  created_at                    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)  COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by                    VARCHAR(64)   NOT NULL                               COMMENT '更新人 username（应用层填）',
  updated_at                    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)  COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_ro_order_no (order_no),
  KEY idx_ro_status_branch (status, branch_id),
  KEY idx_ro_customer (customer_id),
  KEY idx_ro_device (device_id),
  KEY idx_ro_created (created_at),
  KEY idx_ro_related (related_order_id),
  KEY idx_ro_warranty_end (warranty_end_at),
  KEY idx_ro_cancel (cancel_reason_code, created_at),
  CONSTRAINT ck_ro_status CHECK (status IN (10,20,30,40,50,60,70,80)),
  CONSTRAINT ck_ro_warranty_status CHECK (warranty_status IN (0,1,2,3)),
  CONSTRAINT ck_ro_quote_status CHECK (quote_status IN (0,1,2,3,4,5)),
  CONSTRAINT ck_ro_nff CHECK (nff IN (0,1)),
  CONSTRAINT ck_ro_amount CHECK (inspection_fee >= 0 AND (paid_amount IS NULL OR paid_amount >= 0)),
  CONSTRAINT ck_ro_cancel CHECK (cancel_reason_code IS NULL OR cancel_reason_code IN (1,2,3,4,5)),
  CONSTRAINT ck_ro_warranty_end CHECK (status <> 70 OR warranty_end_at IS NOT NULL),
  CONSTRAINT ck_ro_delivered CHECK (status <> 70
                                    OR (delivered_at IS NOT NULL
                                        AND receiver_name IS NOT NULL
                                        AND receiver_phone IS NOT NULL
                                        AND paid_amount IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='报修单聚合根';

-- ---------------------------------------------------------------------------
-- §3.12 order_status_log —— 只追加状态/字段流水（审计事实）
-- updated_by/at 恒等于 created_by/at：服务层禁止 UPDATE/DELETE，不加触发器（09 §3.12）
-- ---------------------------------------------------------------------------
CREATE TABLE order_status_log (
  id          BIGINT       NOT NULL AUTO_INCREMENT                     COMMENT '主键',
  order_id    BIGINT       NOT NULL                                    COMMENT '归属工单（逻辑关联）',
  event_type  TINYINT      NOT NULL                                    COMMENT '1 正向/2 退回/3 回退/4 异常/5 售后/6 字段变更',
  action      VARCHAR(32)  NULL     DEFAULT NULL                       COMMENT '动作码，如 QC_RETURN/FIELD_UPDATE',
  from_status TINYINT      NULL     DEFAULT NULL                       COMMENT '变更前状态（建单流水为 NULL）',
  to_status   TINYINT      NULL     DEFAULT NULL                       COMMENT '变更后状态（event_type=6 与 from 相同）',
  reason      VARCHAR(500) NULL     DEFAULT NULL                       COMMENT '原因（回退/异常/取消必填，服务层校验）',
  field_diff  JSON         NULL     DEFAULT NULL                       COMMENT 'event_type=6 的字段级 diff',
  operator    VARCHAR(64)  NOT NULL                                    COMMENT '操作人 username',
  operated_at DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '操作时间（流水写入时刻，默认值兜底）',
  request_id  VARCHAR(64)  NULL     DEFAULT NULL                       COMMENT '请求关联标识（审计用，不做幂等载体）',
  created_by  VARCHAR(64)  NOT NULL                                    COMMENT '创建人 username（= operator）',
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by  VARCHAR(64)  NOT NULL                                    COMMENT '更新人 username（恒等于 created_by）',
  updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '更新时间（恒等于 created_at）',
  PRIMARY KEY (id),
  KEY idx_osl_order (order_id, id),
  KEY idx_osl_req (order_id, request_id),
  KEY idx_osl_created (created_at),
  CONSTRAINT ck_osl_event_type CHECK (event_type IN (1,2,3,4,5,6))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工单状态/字段变更流水（只追加）';

-- ---------------------------------------------------------------------------
-- 自检：表数 12；CHECK 实际条数 = 8（ck_ro_*）+ 1（ck_osl_*）= 9
-- ---------------------------------------------------------------------------
SELECT COUNT(*) AS should_be_12_tables
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME NOT IN ('flyway_schema_history');

SELECT COUNT(*) AS should_be_9_checks
  FROM information_schema.TABLE_CONSTRAINTS
 WHERE CONSTRAINT_SCHEMA = DATABASE()
   AND CONSTRAINT_TYPE = 'CHECK'
   AND TABLE_NAME IN ('repair_order','order_status_log');

SELECT COUNT(*) AS should_be_1_uk_ro_order_no
  FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME = 'repair_order'
   AND INDEX_NAME = 'uk_ro_order_no'
   AND NON_UNIQUE = 0;

SET @v3_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v3_tables_should_be_12 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v3_tables_should_be_12 CHECK (ok = 1));
INSERT INTO t_assert_v3_tables_should_be_12 (ok) VALUES (@v3_tables = 12);
DROP TEMPORARY TABLE t_assert_v3_tables_should_be_12;
