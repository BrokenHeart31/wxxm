-- ============================================================================
-- T-P102 V6: 质检与报告三表（qc_check / qc_item / report_version）+ 3 个触发器
-- 依据 docs/design/09-db-schema.md §3.18~§3.20、§4.7（质检两套）、§4.8（报告状态）
--
-- ⚠️ 同文件内顺序（09 §6.3 V6 行）：qc_check → qc_item → report_version → 然后才建
--    trg_qc_check_bu（它要跨表读 qc_item）。
-- ⚠️ DELIMITER 硬规矩：本文件全文只出现一对 DELIMITER $$ / DELIMITER ;。
-- ============================================================================

SET NAMES utf8mb4;

SET @v6_pre_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v6_requires_v1_to_v5_17_tables (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v6_requires_v1_to_v5_17_tables CHECK (ok = 1));
INSERT INTO t_assert_v6_requires_v1_to_v5_17_tables (ok) VALUES (@v6_pre_tables >= 17);
DROP TEMPORARY TABLE t_assert_v6_requires_v1_to_v5_17_tables;

-- ---------------------------------------------------------------------------
-- §3.18 qc_check —— 质检轮次头；result 是派生值（0 进行中/1 通过/2 不通过）
-- ---------------------------------------------------------------------------
CREATE TABLE qc_check (
  id         BIGINT       NOT NULL AUTO_INCREMENT                       COMMENT '主键',
  order_id   BIGINT       NOT NULL                                      COMMENT '工单（逻辑关联）',
  round_no   INT          NOT NULL                                      COMMENT '轮次（1 起）',
  result     TINYINT      NOT NULL DEFAULT 0                            COMMENT '派生值：0 进行中/1 通过/2 不通过',
  inspector  VARCHAR(64)  NULL     DEFAULT NULL                         COMMENT '质检员 username',
  checked_at DATETIME(3)  NULL     DEFAULT NULL                         COMMENT '质检完成时间（应用赋值）',
  remark     VARCHAR(500) NULL     DEFAULT NULL                         COMMENT '备注',
  created_by VARCHAR(64)  NOT NULL                                      COMMENT '创建人 username（应用层填）',
  created_at DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)         COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by VARCHAR(64)  NOT NULL                                      COMMENT '更新人 username（应用层填）',
  updated_at DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)         COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_qc_order_round (order_id, round_no),
  KEY idx_qc_order (order_id, id DESC),
  CONSTRAINT ck_qc_result CHECK (result IN (0,1,2)),
  CONSTRAINT ck_qc_round CHECK (round_no >= 1),
  CONSTRAINT ck_qc_checked CHECK (result = 0 OR (inspector IS NOT NULL AND checked_at IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='质检轮次头';

-- ---------------------------------------------------------------------------
-- §3.19 qc_item —— 质检检查项；「未录入」= 行不存在，不造第 4 个枚举值
-- ---------------------------------------------------------------------------
CREATE TABLE qc_item (
  id          BIGINT       NOT NULL AUTO_INCREMENT                      COMMENT '主键',
  qc_check_id BIGINT       NOT NULL                                     COMMENT '归属轮次（逻辑关联）',
  check_code  VARCHAR(32)  NOT NULL                                     COMMENT '检查项闭集码',
  check_name  VARCHAR(128) NOT NULL                                     COMMENT '检查项名称',
  expected    VARCHAR(255) NULL     DEFAULT NULL                        COMMENT '标准值',
  actual      VARCHAR(255) NULL     DEFAULT NULL                        COMMENT '实测值',
  conclusion  TINYINT      NOT NULL                                     COMMENT '1 合格/2 不合格/3 待判定',
  remark      VARCHAR(500) NULL     DEFAULT NULL                        COMMENT '备注（不合格时必填）',
  created_by  VARCHAR(64)  NOT NULL                                     COMMENT '创建人 username（应用层填）',
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)        COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by  VARCHAR(64)  NOT NULL                                     COMMENT '更新人 username（应用层填）',
  updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)        COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_qci_check_code (qc_check_id, check_code),
  KEY idx_qci_check (qc_check_id),
  CONSTRAINT ck_qci_conclusion CHECK (conclusion IN (1,2,3)),
  CONSTRAINT ck_qci_fail_remark CHECK (conclusion <> 2 OR remark IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='质检检查项';

-- ---------------------------------------------------------------------------
-- §3.20 report_version —— 不可变快照（R-I1/R-I2）
-- report_no 版本级唯一（08 §12）；三列可追溯（diagnosis_revision/quote_version/qc_check）
-- snapshot_json / content_hash 是快照本体与规范化哈希（§1.7）
-- ---------------------------------------------------------------------------
CREATE TABLE report_version (
  id                    BIGINT       NOT NULL AUTO_INCREMENT                  COMMENT '主键',
  report_no             VARCHAR(32)  NOT NULL                                 COMMENT '报告号 WG{yyyyMMdd}{6位}（版本级唯一）',
  order_id              BIGINT       NOT NULL                                 COMMENT '工单（逻辑关联）',
  version_no            INT          NOT NULL                                 COMMENT '版本（1 起）',
  status                TINYINT      NOT NULL DEFAULT 1                       COMMENT '1 草稿/2 已签发/3 已作废',
  diagnosis_revision_id BIGINT       NULL     DEFAULT NULL                    COMMENT '快照所依据的诊断版本（可 join）',
  quote_version_id      BIGINT       NULL     DEFAULT NULL                    COMMENT '已确认报价版本；NFF 单为 NULL',
  qc_check_id           BIGINT       NULL     DEFAULT NULL                    COMMENT '质检轮次；NFF 单为 NULL',
  template_code         VARCHAR(32)  NOT NULL                                 COMMENT '模板码 NORMAL/NFF',
  template_version      VARCHAR(32)  NOT NULL                                 COMMENT '模板版本',
  snapshot_json         JSON         NOT NULL                                 COMMENT '完整快照（§1.7 与 07 §4.5 R-I2）',
  content_hash          CHAR(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL
                                                                             COMMENT 'SHA-256 小写 hex（§1.7 规范化后）',
  supersedes_version_id BIGINT       NULL     DEFAULT NULL                    COMMENT '被更正的前一版本',
  generated_by          VARCHAR(64)  NOT NULL                                 COMMENT '生成人 username',
  generated_at          DATETIME(3)  NOT NULL                                 COMMENT '生成时间（应用赋值）',
  issued_by             VARCHAR(64)  NULL     DEFAULT NULL                    COMMENT '签发人 username',
  issued_at             DATETIME(3)  NULL     DEFAULT NULL                    COMMENT '签发时间（应用赋值）',
  void_reason           VARCHAR(255) NULL     DEFAULT NULL                    COMMENT '作废原因',
  created_by            VARCHAR(64)  NOT NULL                                 COMMENT '创建人 username（应用层填）',
  created_at            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)    COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by            VARCHAR(64)  NOT NULL                                 COMMENT '更新人 username（应用层填）',
  updated_at            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)    COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_rv_report_no (report_no),
  UNIQUE KEY uk_rv_order_ver (order_id, version_no),
  KEY idx_rv_dr (diagnosis_revision_id),
  KEY idx_rv_qv (quote_version_id),
  KEY idx_rv_qc (qc_check_id),
  CONSTRAINT ck_rv_status CHECK (status IN (1,2,3)),
  CONSTRAINT ck_rv_issued CHECK (status <> 2 OR (issued_by IS NOT NULL AND issued_at IS NOT NULL)),
  CONSTRAINT ck_rv_void CHECK (status <> 3 OR void_reason IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='报告不可变快照';

-- ---------------------------------------------------------------------------
-- 触发器（09 §3.18 / §3.20 / §9 第 3 条）—— 全文唯一一对 DELIMITER
--
-- 判据口径：**排除唯一允许态**（`<> 1`），而不是列举禁止态（见 V4 顶部说明与 09 §3.20）。
--   A 内容冻结：OLD.status <> 1 → 只有 DRAFT(1) 的内容可改
--   B 状态回退：NEW.status = 1 AND OLD.status <> 1 → 拒绝（2→1、3→1 都挡住）
--     仍**允许**：2→3（作废，需同时写 void_reason，ck_rv_void 兜底）
--   C 物理删除：OLD.status <> 1 → 已签发/已作废的报告不可删（草稿可删）
-- trg_qc_check_bu：NEW.result=1 且存在 conclusion=3 → 拒绝（把待判定当通过）
-- ---------------------------------------------------------------------------
DELIMITER $$
CREATE TRIGGER trg_qc_check_bu
BEFORE UPDATE ON qc_check
FOR EACH ROW
BEGIN
  DECLARE v_pending INT DEFAULT 0;
  IF NEW.result = 1 THEN
    SELECT COUNT(*) INTO v_pending
      FROM qc_item
     WHERE qc_check_id = OLD.id
       AND conclusion = 3;
    IF v_pending > 0 THEN
      SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'qc_check.result cannot be PASS(1) while any qc_item.conclusion = 3 (pending)';
    END IF;
  END IF;
END$$

CREATE TRIGGER trg_report_version_bu
BEFORE UPDATE ON report_version
FOR EACH ROW
BEGIN
  -- A. 内容冻结：不是草稿 → 内容列一律不可改
  IF OLD.status <> 1
     AND (    NOT (NEW.snapshot_json         <=> OLD.snapshot_json)
           OR NOT (NEW.content_hash          <=> OLD.content_hash)
           OR NOT (NEW.report_no             <=> OLD.report_no)
           OR NEW.version_no                 <>  OLD.version_no
           OR NOT (NEW.template_code         <=> OLD.template_code)
           OR NOT (NEW.template_version      <=> OLD.template_version)
           OR NOT (NEW.diagnosis_revision_id <=> OLD.diagnosis_revision_id)
           OR NOT (NEW.quote_version_id      <=> OLD.quote_version_id)
           OR NOT (NEW.qc_check_id           <=> OLD.qc_check_id)
           OR NOT (NEW.generated_by          <=> OLD.generated_by)
           OR NOT (NEW.generated_at          <=> OLD.generated_at) )
  THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'IMMUTABLE: report content is frozen once issued';
  END IF;
  -- B. 禁止回到草稿
  IF NEW.status = 1 AND OLD.status <> 1 THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'ILLEGAL: revert to draft is not allowed';
  END IF;
END$$

CREATE TRIGGER trg_report_version_bd
BEFORE DELETE ON report_version
FOR EACH ROW
BEGIN
  IF OLD.status <> 1 THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'IMMUTABLE: issued report cannot be deleted';
  END IF;
END$$
DELIMITER ;

-- ---------------------------------------------------------------------------
-- 自检：表数 20；3 个触发器；CHECK 实际条数 8（ck_qc_* 3 + ck_qci_* 2 + ck_rv_* 3）
--       + 报告快照三列 orphan 自检（三条都要 should_be_0，09 §3.20）
-- ---------------------------------------------------------------------------
SELECT COUNT(*) AS should_be_20_tables
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME NOT IN ('flyway_schema_history');

SELECT COUNT(*) AS should_be_3_triggers
  FROM information_schema.TRIGGERS
 WHERE TRIGGER_SCHEMA = DATABASE()
   AND TRIGGER_NAME IN ('trg_qc_check_bu','trg_report_version_bu','trg_report_version_bd');

SELECT COUNT(*) AS should_be_8_checks
  FROM information_schema.TABLE_CONSTRAINTS
 WHERE CONSTRAINT_SCHEMA = DATABASE()
   AND CONSTRAINT_TYPE = 'CHECK'
   AND TABLE_NAME IN ('qc_check','qc_item','report_version');

SELECT COUNT(*) AS should_be_0_rv_orphan_diagnosis
  FROM report_version rv
  LEFT JOIN diagnosis_revision dr ON dr.id = rv.diagnosis_revision_id
 WHERE rv.diagnosis_revision_id IS NOT NULL
   AND (dr.id IS NULL OR dr.order_id <> rv.order_id);

SELECT COUNT(*) AS should_be_0_rv_orphan_quote
  FROM report_version rv
  LEFT JOIN quote_version qv ON qv.id = rv.quote_version_id
 WHERE rv.quote_version_id IS NOT NULL
   AND (qv.id IS NULL OR qv.order_id <> rv.order_id);

SELECT COUNT(*) AS should_be_0_rv_orphan_qc
  FROM report_version rv
  LEFT JOIN qc_check qc ON qc.id = rv.qc_check_id
 WHERE rv.qc_check_id IS NOT NULL
   AND (qc.id IS NULL OR qc.order_id <> rv.order_id);

SET @v6_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v6_tables_should_be_20 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v6_tables_should_be_20 CHECK (ok = 1));
INSERT INTO t_assert_v6_tables_should_be_20 (ok) VALUES (@v6_tables = 20);
DROP TEMPORARY TABLE t_assert_v6_tables_should_be_20;
