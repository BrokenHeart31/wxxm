-- ============================================================================
-- T-P102 V4: 诊断与报价三表（diagnosis_revision / quote_version / quote_item）
--            + quote_version.active_flag 生成列 + 3 个不可变触发器
-- 依据 docs/design/09-db-schema.md §3.13~§3.15、§1.7（快照规范化）、§1.9.1/§1.9.3
--
-- ⚠️ DELIMITER 硬规矩（09 §6.2，已实测）：本文件全文只出现一对 DELIMITER $$ / DELIMITER ;，
--    3 个触发器放在同一块内，每个以 $$ 结尾。不得出现第二对 DELIMITER。
-- 顺序：3 个 CREATE TABLE → 1 对 DELIMITER 包 3 个触发器（09 §6.3 V4 行）。
-- ============================================================================

SET NAMES utf8mb4;

SET @v4_pre_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v4_requires_v1_v2_v3_12_tables (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v4_requires_v1_v2_v3_12_tables CHECK (ok = 1));
INSERT INTO t_assert_v4_requires_v1_v2_v3_12_tables (ok) VALUES (@v4_pre_tables >= 12);
DROP TEMPORARY TABLE t_assert_v4_requires_v1_v2_v3_12_tables;

-- ---------------------------------------------------------------------------
-- §3.13 diagnosis_revision —— 诊断版本（只插入，D-I1/D-I2）
-- material_change 由纯函数计算（08 §6），非人工勾选。
-- ---------------------------------------------------------------------------
CREATE TABLE diagnosis_revision (
  id               BIGINT       NOT NULL AUTO_INCREMENT                COMMENT '主键',
  order_id         BIGINT       NOT NULL                               COMMENT '归属工单（逻辑关联）',
  revision_no      INT          NOT NULL                               COMMENT '版本号，从 1 递增',
  fault_type       VARCHAR(32)  NOT NULL                               COMMENT '故障类型（实质性字段）',
  result           TINYINT      NOT NULL                               COMMENT '1 可修/2 NFF/3 不可修（实质性）',
  symptom          VARCHAR(1000) NULL    DEFAULT NULL                  COMMENT '现象',
  root_cause       VARCHAR(1000) NULL    DEFAULT NULL                  COMMENT '根因',
  suggested_action VARCHAR(500) NOT NULL                               COMMENT '建议处置（实质性）',
  parts_plan_json  JSON         NULL     DEFAULT NULL                  COMMENT '计划更换件（实质性，比对前先规范化）',
  qc_required      TINYINT      NOT NULL DEFAULT 1                     COMMENT '是否需要质检（NFF 时必须 0）',
  material_change  TINYINT      NOT NULL DEFAULT 0                     COMMENT '是否实质变更（纯函数计算）',
  change_summary   VARCHAR(500) NULL     DEFAULT NULL                  COMMENT '修订说明（人工填写）',
  supersedes_id    BIGINT       NULL     DEFAULT NULL                  COMMENT '上一版本 id',
  created_by       VARCHAR(64)  NOT NULL                               COMMENT '创建人 username = 技师',
  created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)  COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by       VARCHAR(64)  NOT NULL                               COMMENT '更新人 username（应用层填）',
  updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)  COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_dr_order_rev (order_id, revision_no),
  KEY idx_dr_order (order_id, id DESC),
  CONSTRAINT ck_dr_result CHECK (result IN (1,2,3)),
  CONSTRAINT ck_dr_revision_no CHECK (revision_no >= 1),
  CONSTRAINT ck_dr_material CHECK (material_change IN (0,1)),
  CONSTRAINT ck_dr_qc_required CHECK (qc_required IN (0,1)),
  CONSTRAINT ck_dr_nff_qc CHECK (result <> 2 OR qc_required = 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='诊断版本（只插入）';

-- ---------------------------------------------------------------------------
-- §3.14 quote_version —— 报价版本（直挂工单，无 quote_id 父表；ADR-0039）
-- 金额：net/tax/gross/discount_amount 为汇总级 DECIMAL(14,2)；tax_rate 5,4；discount_pct 5,2
-- active_flag：status IN (1,2) → 1，守护 Q-I1（同订单最多 1 个 DRAFT/SENT）
-- ---------------------------------------------------------------------------
CREATE TABLE quote_version (
  id                    BIGINT        NOT NULL AUTO_INCREMENT                  COMMENT '主键',
  order_id              BIGINT        NOT NULL                                 COMMENT '直挂工单（逻辑关联）',
  version_no            INT           NOT NULL                                 COMMENT '版本号，递增',
  status                TINYINT       NOT NULL DEFAULT 1                       COMMENT '1 草稿/2 已发送/3 已确认/4 已拒绝/5 已作废/6 被取代',
  amount_net            DECIMAL(14,2) NOT NULL DEFAULT 0.00                    COMMENT '折后净额（汇总级 14,2）',
  tax_amount            DECIMAL(14,2) NOT NULL DEFAULT 0.00                    COMMENT '税额（汇总级 14,2）',
  amount_gross          DECIMAL(14,2) NOT NULL DEFAULT 0.00                    COMMENT '总额（汇总级 14,2）',
  tax_rate              DECIMAL(5,4)  NOT NULL DEFAULT 0.0000                  COMMENT '税率，如 0.1300',
  discount_pct          DECIMAL(5,2)  NOT NULL DEFAULT 0.00                    COMMENT '折扣百分比（与 discount_amount 二选一）',
  discount_amount       DECIMAL(14,2) NOT NULL DEFAULT 0.00                    COMMENT '折扣金额（汇总级 14,2）',
  approval_id           BIGINT        NULL     DEFAULT NULL                    COMMENT '折扣超阈值时的审批记录',
  snapshot_json         JSON          NOT NULL                                 COMMENT '提交时的完整快照（§1.7 规范化）',
  snapshot_hash         CHAR(64)      CHARACTER SET ascii COLLATE ascii_bin NOT NULL
                                                                              COMMENT 'SHA-256 小写 hex（§1.7）',
  supersedes_version_id BIGINT        NULL     DEFAULT NULL                    COMMENT '上一版本',
  void_reason           TINYINT       NULL     DEFAULT NULL                    COMMENT '1 客户拒绝/2 诊断实质变更/3 订单取消/4 人工作废/5 被新版本取代',
  void_note             VARCHAR(255)  NULL     DEFAULT NULL                    COMMENT '作废说明',
  sent_at               DATETIME(3)   NULL     DEFAULT NULL                    COMMENT '发送时间（应用赋值）',
  confirmed_by          VARCHAR(64)   NULL     DEFAULT NULL                    COMMENT '客户确认留痕（操作人）',
  confirmed_at          DATETIME(3)   NULL     DEFAULT NULL                    COMMENT '确认时间（应用赋值）',
  active_flag           TINYINT       GENERATED ALWAYS AS (IF(status IN (1,2),1,NULL)) STORED
                                                                              COMMENT '活跃唯一折叠列：DRAFT/SENT=1，其余=NULL',
  created_by            VARCHAR(64)   NOT NULL                                 COMMENT '创建人 username（应用层填）',
  created_at            DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)    COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by            VARCHAR(64)   NOT NULL                                 COMMENT '更新人 username（应用层填）',
  updated_at            DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)    COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_qv_order_ver (order_id, version_no),
  UNIQUE KEY uk_qv_active (order_id, active_flag),
  KEY idx_qv_order (order_id, id),
  CONSTRAINT ck_qv_status CHECK (status IN (1,2,3,4,5,6)),
  CONSTRAINT ck_qv_amount CHECK (amount_net >= 0 AND tax_amount >= 0 AND amount_gross >= 0 AND discount_amount >= 0),
  CONSTRAINT ck_qv_gross CHECK (amount_gross = amount_net + tax_amount),
  CONSTRAINT ck_qv_rate CHECK (tax_rate >= 0 AND tax_rate <= 1),
  CONSTRAINT ck_qv_discount_pct CHECK (discount_pct >= 0 AND discount_pct <= 100),
  CONSTRAINT ck_qv_void CHECK (status <> 5 OR void_reason IS NOT NULL),
  CONSTRAINT ck_qv_confirmed CHECK (status <> 3 OR (confirmed_at IS NOT NULL AND confirmed_by IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='报价版本（只插入）';

-- ---------------------------------------------------------------------------
-- §3.15 quote_item —— 报价明细行（仅 DRAFT 版本可改，由触发器守护）
-- 金额：unit_price / qty / amount 均为行级 DECIMAL(12,2)
-- 行数 ≤ 100 只能在服务层校验（CHECK 无法跨行），是汇总 14,2 不溢出的前提。
-- ---------------------------------------------------------------------------
CREATE TABLE quote_item (
  id               BIGINT        NOT NULL AUTO_INCREMENT                COMMENT '主键',
  quote_version_id BIGINT        NOT NULL                               COMMENT '归属版本（逻辑关联）',
  line_no          INT           NOT NULL                               COMMENT '行号（1 起，连续）',
  item_type        TINYINT       NOT NULL                               COMMENT '1 工时/2 配件/3 其他',
  part_id          BIGINT        NULL     DEFAULT NULL                  COMMENT '配件行必填',
  name_snapshot    VARCHAR(128)  NOT NULL                               COMMENT '名称快照（防主数据变更影响历史）',
  unit_snapshot    VARCHAR(16)   NOT NULL                               COMMENT '单位快照',
  unit_price       DECIMAL(12,2) NOT NULL                               COMMENT '单价（行级 12,2）',
  qty              DECIMAL(12,2) NOT NULL                               COMMENT '数量（正数，行级 12,2）',
  amount           DECIMAL(12,2) NOT NULL                               COMMENT '行金额 HALF_UP(unit_price × qty, 2)',
  created_by       VARCHAR(64)   NOT NULL                               COMMENT '创建人 username（应用层填）',
  created_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)  COMMENT '创建时间（应用赋值，默认值兜底）',
  updated_by       VARCHAR(64)   NOT NULL                               COMMENT '更新人 username（应用层填）',
  updated_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3)  COMMENT '更新时间（应用赋值，默认值兜底）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_qi_version_line (quote_version_id, line_no),
  KEY idx_qi_version (quote_version_id),
  KEY idx_qi_part (part_id),
  CONSTRAINT ck_qi_type CHECK (item_type IN (1,2,3)),
  CONSTRAINT ck_qi_part CHECK (item_type <> 2 OR part_id IS NOT NULL),
  CONSTRAINT ck_qi_price CHECK (unit_price >= 0 AND unit_price <= 999999.99),
  CONSTRAINT ck_qi_qty CHECK (qty > 0 AND qty <= 9999.99),
  CONSTRAINT ck_qi_amount CHECK (amount >= 0 AND amount <= 9999999999.99)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='报价明细行';

-- ---------------------------------------------------------------------------
-- 触发器（09 §3.14 / §3.15 / §9 第 3 条）—— 全文唯一一对 DELIMITER
--
-- 判据口径（本轮定稿：**排除唯一允许态**，不**列举禁止态**）
--   枚举式判据本轮已漏过两次：09 原伪代码漏了 SENT(2)（客户已看到的价格可被原地改），
--   第一版补丁又漏了 2→1 / 3→1（改回草稿即可绕过不可变）。`<> 1` 天然完备。
--
--   A 内容冻结：OLD.status <> 1 → 只有 DRAFT 的内容可改（SENT 也不行）
--   B 状态回退：NEW.status = 1 AND OLD.status <> 1 → 一律拒绝
--     仍**允许**的一次性终态转换：3→6（被取代）、2→4（客户拒绝）、2/3→5（作废）
--   trg_quote_item_bu/bd：同样用「非 DRAFT 即冻结」（v_st <> 1）
--
-- 边界说明（如实记录，**不要**在文档里暗示触发器能兜住它）：
--   trg_quote_item_bu/bd 用 `IF v_st <> 1`。当父 quote_version 行**不存在**时 v_st 为 NULL，
--   `NULL <> 1` 结果为 NULL → **触发器不触发**。这是 MySQL 三值逻辑的必然结果，不是 bug。
--   即：孤儿 quote_item（父行缺失）的"可变性"**触发器拦不住**，只能由
--   「服务层 exists 校验（4103）+ 迁移末尾 orphan 自检」兜住（§1.8）。
-- ---------------------------------------------------------------------------
DELIMITER $$
CREATE TRIGGER trg_quote_version_bu
BEFORE UPDATE ON quote_version
FOR EACH ROW
BEGIN
  -- A. 内容冻结：唯一允许改内容的态只有 DRAFT(1)
  --    一律用 `NOT (NEW.x <=> OLD.x)` 而非 `NEW.x <> OLD.x`：前者对 NULL 也成立（NULL<=>NULL=1），
  --    将来任一列改为可空时不会因三值逻辑静默漏判。
  IF OLD.status <> 1
     AND (    NOT (NEW.amount_net      <=> OLD.amount_net)
           OR NOT (NEW.tax_amount      <=> OLD.tax_amount)
           OR NOT (NEW.amount_gross    <=> OLD.amount_gross)
           OR NOT (NEW.tax_rate        <=> OLD.tax_rate)
           OR NOT (NEW.discount_pct    <=> OLD.discount_pct)
           OR NOT (NEW.discount_amount <=> OLD.discount_amount)
           OR NOT (NEW.snapshot_json   <=> OLD.snapshot_json)
           OR NOT (NEW.snapshot_hash   <=> OLD.snapshot_hash)
           OR NOT (NEW.version_no      <=> OLD.version_no)
           OR NOT (NEW.order_id        <=> OLD.order_id) )
  THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'IMMUTABLE: quote content is frozen once sent';
  END IF;
  -- B. 禁止回到草稿：2/3/4/5/6 → 1 全部拒绝（一条判据覆盖全部非草稿态）
  IF NEW.status = 1 AND OLD.status <> 1 THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'ILLEGAL: revert to draft is not allowed';
  END IF;
END$$

CREATE TRIGGER trg_quote_item_bu
BEFORE UPDATE ON quote_item
FOR EACH ROW
BEGIN
  DECLARE v_st TINYINT DEFAULT NULL;
  SELECT status INTO v_st FROM quote_version WHERE id = OLD.quote_version_id;
  IF v_st <> 1 THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'quote_item frozen: parent quote_version is not DRAFT';
  END IF;
END$$

CREATE TRIGGER trg_quote_item_bd
BEFORE DELETE ON quote_item
FOR EACH ROW
BEGIN
  DECLARE v_st_del TINYINT DEFAULT NULL;
  SELECT status INTO v_st_del FROM quote_version WHERE id = OLD.quote_version_id;
  IF v_st_del <> 1 THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'quote_item frozen: parent quote_version is not DRAFT (delete rejected)';
  END IF;
END$$
DELIMITER ;

-- ---------------------------------------------------------------------------
-- 自检：表数 15；3 个触发器；uk_qv_order_ver / uk_qv_active 存在；CHECK 实际条数 17
--       （ck_dr_* 5 + ck_qv_* 7 + ck_qi_* 5）
-- ---------------------------------------------------------------------------
SELECT COUNT(*) AS should_be_15_tables
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME NOT IN ('flyway_schema_history');

SELECT COUNT(*) AS should_be_3_triggers
  FROM information_schema.TRIGGERS
 WHERE TRIGGER_SCHEMA = DATABASE()
   AND TRIGGER_NAME IN ('trg_quote_version_bu','trg_quote_item_bu','trg_quote_item_bd');

SELECT COUNT(*) AS should_be_2_quote_unique_keys
  FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME = 'quote_version'
   AND INDEX_NAME IN ('uk_qv_order_ver','uk_qv_active')
   AND NON_UNIQUE = 0;

SELECT COUNT(*) AS should_be_17_checks
  FROM information_schema.TABLE_CONSTRAINTS
 WHERE CONSTRAINT_SCHEMA = DATABASE()
   AND CONSTRAINT_TYPE = 'CHECK'
   AND TABLE_NAME IN ('diagnosis_revision','quote_version','quote_item');

SET @v4_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME NOT IN ('flyway_schema_history'));
CREATE TEMPORARY TABLE t_assert_v4_tables_should_be_15 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v4_tables_should_be_15 CHECK (ok = 1));
INSERT INTO t_assert_v4_tables_should_be_15 (ok) VALUES (@v4_tables = 15);
DROP TEMPORARY TABLE t_assert_v4_tables_should_be_15;
