-- ============================================================================
-- T-P102 V7: 售后三表（attachment / approval_record / after_sales_case）+ active_case 生成列 + 1 个触发器
-- 依据 docs/design/09-db-schema.md §3.21~§3.23、§4.9（售后状态机）、§4.10/§4.11
--
-- ⚠️ 顺序（09 §6.3 V7 行）：先 attachment，再 approval_record，再 after_sales_case。
--    repair_order.signature_attachment_id 与 attachment.biz_id 互指，但不建外键（ADR-0017），
--    顺序只要求「读时已存在」。
-- ⚠️ DELIMITER 硬规矩：本文件全文只出现一对 DELIMITER $$ / DELIMITER ;。
-- ============================================================================

SET NAMES utf8mb4;

SET @v7_pre_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v7_requires_v1_to_v6_20_tables (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v7_requires_v1_to_v6_20_tables CHECK (ok = 1));
INSERT INTO t_assert_v7_requires_v1_to_v6_20_tables (ok) VALUES (@v7_pre_tables >= 20);
DROP TEMPORARY TABLE t_assert_v7_requires_v1_to_v6_20_tables;

-- ---------------------------------------------------------------------------
-- §3.23 attachment —— 附件元数据（文件在对象存储/本地盘，库内只存 storage_key）
-- (biz_type, biz_id) 是多态弱关联：无类型安全、无外键语义（09 §1.8 边界最大处）
-- ---------------------------------------------------------------------------
CREATE TABLE attachment (
  id           BIGINT       NOT NULL AUTO_INCREMENT                     COMMENT '主键',
  biz_type     TINYINT      NOT NULL                                    COMMENT '1 诊断证据/2 质检/3 交付签名/4 售后/5 客户证件',
  biz_id       BIGINT       NOT NULL                                    COMMENT '关联业务对象 id（多态弱关联）',
  file_name    VARCHAR(255) NOT NULL                                    COMMENT '原始文件名',
  content_type VARCHAR(128) NOT NULL                                    COMMENT 'MIME，如 image/jpeg',
  size_bytes   BIGINT       NOT NULL                                    COMMENT '字节数（≤10MB 由服务层校验）',
  sha256       CHAR(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL
                                                                        COMMENT '内容哈希（去重 + 完整性）',
  storage_key  VARCHAR(255) NOT NULL                                    COMMENT '存储键（不存 URL）',
  uploaded_by  VARCHAR(64)  NOT NULL                                    COMMENT '上传人 username',
  created_by   VARCHAR(64)  NOT NULL                                    COMMENT '创建人 username（应用层填）',
  created_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by   VARCHAR(64)  NOT NULL                                    COMMENT '更新人 username（应用层填）',
  updated_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  KEY idx_att_biz (biz_type, biz_id),
  KEY idx_att_sha (sha256),
  CONSTRAINT ck_att_type CHECK (biz_type IN (1,2,3,4,5)),
  CONSTRAINT ck_att_size CHECK (size_bytes > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='附件元数据';

-- ---------------------------------------------------------------------------
-- §3.22 approval_record —— 审批留痕（只追加，无 deleted_at）
-- biz_type 含 9（数据修正，仅 ADR-0037 的 DBA 纠错通道，无 HTTP 端点）
-- ---------------------------------------------------------------------------
CREATE TABLE approval_record (
  id           BIGINT       NOT NULL AUTO_INCREMENT                     COMMENT '主键',
  biz_type     TINYINT      NOT NULL                                    COMMENT '1 NFF/2 折扣/3 退款/4 特批/5 报废/6 盘点调整/9 数据修正',
  biz_id       BIGINT       NOT NULL                                    COMMENT '关联业务对象 id',
  requested_by VARCHAR(64)  NOT NULL                                    COMMENT '申请人 username',
  approver     VARCHAR(64)  NOT NULL                                    COMMENT '审批人 username（≠ 申请人，服务层校验）',
  decision     TINYINT      NOT NULL                                    COMMENT '1 通过/2 驳回',
  comment      VARCHAR(500) NULL     DEFAULT NULL                       COMMENT '审批意见',
  approved_at  DATETIME(3)  NOT NULL                                    COMMENT '审批时间（应用赋值）',
  created_by   VARCHAR(64)  NOT NULL                                    COMMENT '创建人 username（应用层填）',
  created_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by   VARCHAR(64)  NOT NULL                                    COMMENT '更新人 username（应用层填）',
  updated_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  KEY idx_apr_biz (biz_type, biz_id),
  KEY idx_apr_approver (approver, approved_at),
  CONSTRAINT ck_apr_type CHECK (biz_type IN (1,2,3,4,5,6,9)),
  CONSTRAINT ck_apr_decision CHECK (decision IN (1,2))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='审批留痕（只追加）';

-- ---------------------------------------------------------------------------
-- §3.21 after_sales_case —— 交付后返修/退款/投诉/质保争议（独立小状态机）
-- active_case：status IN (1,2,3) → 1，守护 A-I2（同单同类型活跃事件唯一）
-- refund_amount ≤ paid_amount 跨表，只能服务层校验（09 §5 标 ❌）
-- ---------------------------------------------------------------------------
CREATE TABLE after_sales_case (
  id            BIGINT        NOT NULL AUTO_INCREMENT                   COMMENT '主键',
  case_no       VARCHAR(32)   NOT NULL                                  COMMENT '事件号 SH{yyyyMMdd}{6位}',
  order_id      BIGINT        NOT NULL                                  COMMENT '原单（只读，A-I1）',
  type          TINYINT       NOT NULL                                  COMMENT '1 返修/2 退款/3 投诉/4 质保争议',
  status        TINYINT       NOT NULL DEFAULT 1                        COMMENT '1 待处理/2 处理中/3 待客户/4 已关闭/5 已拒绝',
  reason        VARCHAR(500)  NOT NULL                                  COMMENT '事件原因（必填）',
  refund_amount DECIMAL(14,2) NULL     DEFAULT NULL                     COMMENT '退款金额（收款级 14,2；type=2 必填）',
  approval_id   BIGINT        NULL     DEFAULT NULL                     COMMENT '退款/补偿审批',
  new_order_id  BIGINT        NULL     DEFAULT NULL                     COMMENT '返修生成的新单',
  opened_at     DATETIME(3)   NOT NULL                                  COMMENT '开启时间（应用赋值）',
  closed_at     DATETIME(3)   NULL     DEFAULT NULL                     COMMENT '关闭时间（应用赋值）',
  close_note    VARCHAR(500)  NULL     DEFAULT NULL                     COMMENT '关闭结论（CLOSE 必填）',
  active_case   TINYINT       GENERATED ALWAYS AS (IF(status IN (1,2,3),1,NULL)) STORED
                                                                        COMMENT '活跃唯一折叠列：OPEN/PROCESSING/WAIT_CUSTOMER=1，其余=NULL',
  created_by    VARCHAR(64)   NOT NULL                                  COMMENT '创建人 username（应用层填）',
  created_at    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)     COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by    VARCHAR(64)   NOT NULL                                  COMMENT '更新人 username（应用层填）',
  updated_at    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)     COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_asc_case_no (case_no),
  UNIQUE KEY uk_asc_active (order_id, type, active_case),
  KEY idx_asc_order (order_id, id DESC),
  KEY idx_asc_status (status, opened_at),
  CONSTRAINT ck_asc_type CHECK (type IN (1,2,3,4)),
  CONSTRAINT ck_asc_status CHECK (status IN (1,2,3,4,5)),
  CONSTRAINT ck_asc_refund CHECK ((type = 2 AND refund_amount IS NOT NULL)
                                  OR (type <> 2 AND refund_amount IS NULL)),
  CONSTRAINT ck_asc_refund_nonneg CHECK (refund_amount IS NULL OR refund_amount >= 0),
  CONSTRAINT ck_asc_closed CHECK (status <> 4 OR (closed_at IS NOT NULL AND close_note IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='交付后售后事件';

-- ---------------------------------------------------------------------------
-- 触发器（09 §3.21，A-I5）—— 全文唯一一对 DELIMITER
--
-- 判据口径与 V4/V6 一致：**排除唯一允许的活跃态**，不列举禁止态。
-- 活跃态 = {1 待处理, 2 处理中, 3 待客户}（与生成列 active_case 的 IF(status IN (1,2,3),…) 同一集合）；
-- 其余（4 已关闭 / 5 已拒绝，以及将来新增的任何终态）一律冻结 —— 只写 IN (4,5) 会让
-- 「将来新增第 6 个终态」时静默漏掉守卫，这正是 V4/V6 本轮补过的坑。
-- 显式逐列比对（含 status 自身）—— 已关闭不可改，只能新事件。
-- active_case 是生成列，由 status 派生，不单独比对。
-- ---------------------------------------------------------------------------
DELIMITER $$
CREATE TRIGGER trg_after_sales_case_bu
BEFORE UPDATE ON after_sales_case
FOR EACH ROW
BEGIN
  IF OLD.status NOT IN (1,2,3)
     AND (    NOT (NEW.case_no       <=> OLD.case_no)
           OR NOT (NEW.order_id      <=> OLD.order_id)
           OR NOT (NEW.type          <=> OLD.type)
           OR NOT (NEW.status        <=> OLD.status)
           OR NOT (NEW.reason        <=> OLD.reason)
           OR NOT (NEW.refund_amount <=> OLD.refund_amount)
           OR NOT (NEW.approval_id   <=> OLD.approval_id)
           OR NOT (NEW.new_order_id  <=> OLD.new_order_id)
           OR NOT (NEW.opened_at     <=> OLD.opened_at)
           OR NOT (NEW.closed_at     <=> OLD.closed_at)
           OR NOT (NEW.close_note    <=> OLD.close_note) )
  THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'after_sales_case is CLOSED/REJECTED: content immutable, open a new case';
  END IF;
END$$
DELIMITER ;

-- ---------------------------------------------------------------------------
-- 自检：表数 23；1 个触发器；uk_asc_active 存在；CHECK 实际条数 9
--       （ck_att_* 2 + ck_apr_* 2 + ck_asc_* 5）
-- ---------------------------------------------------------------------------
SELECT COUNT(*) AS should_be_23_tables
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME NOT IN ('flyway_schema_history');

SELECT COUNT(*) AS should_be_1_trigger
  FROM information_schema.TRIGGERS
 WHERE TRIGGER_SCHEMA = DATABASE()
   AND TRIGGER_NAME = 'trg_after_sales_case_bu';

SELECT COUNT(*) AS should_be_1_uk_asc_active
  FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME = 'after_sales_case'
   AND INDEX_NAME = 'uk_asc_active'
   AND NON_UNIQUE = 0;

SELECT COUNT(*) AS should_be_9_checks
  FROM information_schema.TABLE_CONSTRAINTS
 WHERE CONSTRAINT_SCHEMA = DATABASE()
   AND CONSTRAINT_TYPE = 'CHECK'
   AND TABLE_NAME IN ('attachment','approval_record','after_sales_case');

SET @v7_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v7_tables_should_be_23 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v7_tables_should_be_23 CHECK (ok = 1));
INSERT INTO t_assert_v7_tables_should_be_23 (ok) VALUES (@v7_tables = 23);
DROP TEMPORARY TABLE t_assert_v7_tables_should_be_23;
