-- ============================================================================
-- V15: P5 四轮 —— 云端预算原子预留 + 出站脱敏审计 / 多次尝试审计
--
-- 依据：docs/test/2026-11-05-p5-round3-audit.md（P0-1 / P0-2 / P1-1）、ADR-0077、ADR-0078
--
-- 范围纪律：
--   · 只新增 2 张表 + 给 model_call_log 增 5 列；**不改 V1~V14**；
--   · 不加外键（ADR-0017）、不建触发器（避免 DEFINER 扩散）；
--   · 预算账本只存"金额/计数"，不存任何客户信息；
--   · 脱敏审计列只存**类别**与策略版本，**绝不存脱敏前的值**。
--
-- 为什么需要两张表（而不是继续 SUM(model_call_log)）：
--   旧实现"读汇总 → 判定 → 出站 → 事后写日志"存在固有竞态：N 个并发请求都读到
--   同一份余额，于是都通过。要消除竞态，必须有一个**可被行锁串行化**的账本行，
--   以及一条"先占额度、后出站、按实际结算"的预留记录。
-- ============================================================================

SET NAMES utf8mb4;

-- 前置守卫：V14 的对话三表与 model_call_log 必须在（防止在旧库上建出半个账本）
SET @v15_pre_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME IN ('model_call_log', 'assistant_conversation',
                                              'assistant_message', 'assistant_adoption'));
CREATE TEMPORARY TABLE t_assert_v15_requires_v14 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v15_requires_v14 CHECK (ok = 1));
INSERT INTO t_assert_v15_requires_v14 (ok) VALUES (@v15_pre_tables = 4);
DROP TEMPORARY TABLE t_assert_v15_requires_v14;

-- ---------------------------------------------------------------------------
-- assistant_budget_account —— 云端预算账本（按日 / 按月各一行）
--
-- account_key 形如 'CLOUD:D:2026-11-05' / 'CLOUD:M:2026-11'：
--   · 预留时对这两行做 SELECT ... FOR UPDATE，把"检查 + 占用"变成同一个原子操作；
--   · used_micros    = 已结算花费（调用结束后按真实/估算 usage 落账）；
--   · reserved_micros= 在途预留（已占额度、尚未结算）；额度判定用 used + reserved。
--
-- 这样多实例、多线程共用同一 MySQL 时也只有一条正确路径；不再依赖 JVM 锁。
-- ---------------------------------------------------------------------------
CREATE TABLE assistant_budget_account (
  account_key      VARCHAR(32)  NOT NULL                                   COMMENT '账本键（日/月）',
  used_micros      BIGINT       NOT NULL DEFAULT 0                          COMMENT '已结算花费（micros）',
  reserved_micros  BIGINT       NOT NULL DEFAULT 0                          COMMENT '在途预留（micros）',
  updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  PRIMARY KEY (account_key),
  CONSTRAINT ck_aba_nonneg CHECK (used_micros >= 0 AND reserved_micros >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='云端预算账本（行锁串行化）';

-- ---------------------------------------------------------------------------
-- assistant_budget_reservation —— 单次云端调用的额度预留
--
-- 生命周期：1 预留 → 2 已结算 / 3 已释放
--   · 每次**真实 Provider 调用**一条（含降级与结构化重试），与 model_call_log 的尝试一一对应；
--   · expires_at 用于回收"进程崩溃/线程被杀"留下的孤儿预留（懒清扫，不依赖定时任务）；
--   · 结算与释放都用 `WHERE status = 1` 条件更新，保证幂等。
-- ---------------------------------------------------------------------------
CREATE TABLE assistant_budget_reservation (
  id               BIGINT       NOT NULL AUTO_INCREMENT                     COMMENT '主键',
  reservation_no   VARCHAR(64)  NOT NULL                                    COMMENT '预留编号（UUID）',
  request_id       VARCHAR(64)  NOT NULL                                    COMMENT '业务请求标识（与 model_call_log.parent_request_id 对应）',
  attempt_no       INT          NOT NULL DEFAULT 1                          COMMENT '本次业务请求内的第几次真实调用',
  provider         VARCHAR(32)  NOT NULL                                    COMMENT 'Provider 标识',
  model            VARCHAR(64)  NOT NULL                                    COMMENT '模型标识',
  day_key          VARCHAR(32)  NOT NULL                                    COMMENT '预留时锁定的日账本键',
  month_key        VARCHAR(32)  NOT NULL                                    COMMENT '预留时锁定的月账本键',
  reserved_micros  BIGINT       NOT NULL                                    COMMENT '预留金额（micros，保守上限）',
  settled_micros   BIGINT       NULL                                        COMMENT '结算金额（micros；真实或估算）',
  usage_estimated  TINYINT      NULL                                        COMMENT '结算是否基于估算 usage（1=估算）',
  price_version    VARCHAR(32)  NOT NULL                                    COMMENT '价格版本（复算依据）',
  currency         CHAR(3)      NOT NULL                                    COMMENT '币种',
  status           TINYINT      NOT NULL DEFAULT 1                          COMMENT '1 预留 / 2 已结算 / 3 已释放',
  expires_at       DATETIME(3)  NOT NULL                                    COMMENT '过期时间（孤儿预留回收）',
  created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '创建时间',
  updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_abr_no (reservation_no),
  KEY idx_abr_request (request_id, attempt_no),
  KEY idx_abr_open (status, expires_at),
  CONSTRAINT ck_abr_status CHECK (status IN (1, 2, 3)),
  CONSTRAINT ck_abr_amount CHECK (reserved_micros >= 0 AND (settled_micros IS NULL OR settled_micros >= 0)),
  CONSTRAINT ck_abr_attempt CHECK (attempt_no >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='云端预算预留（原子占额 + 结算）';

-- ---------------------------------------------------------------------------
-- model_call_log 增列：出站脱敏审计 + 多次尝试审计
--
--   attempt_no          本次业务请求内的第几次真实调用（1..n；单次调用恒为 1）
--   parent_request_id   同一次业务请求的父标识（多次尝试共享；= request_id）
--   pii_strategy        脱敏策略版本（如 pii-v1）
--   pii_categories      命中的敏感类别（只记类别，不记值）
--   cloud_safe          该次出站文本是否通过脱敏判定（1=是；本地调用为 NULL）
-- ---------------------------------------------------------------------------
ALTER TABLE model_call_log
  ADD COLUMN attempt_no        INT         NOT NULL DEFAULT 1            COMMENT '本次业务请求内的第几次真实调用',
  ADD COLUMN parent_request_id VARCHAR(64) NULL                          COMMENT '父请求标识（多次尝试共享）',
  ADD COLUMN pii_strategy      VARCHAR(32) NULL                          COMMENT '出站脱敏策略版本',
  ADD COLUMN pii_categories    VARCHAR(120) NULL                         COMMENT '出站脱敏命中类别（只记类别不记值）',
  ADD COLUMN cloud_safe        TINYINT     NULL                          COMMENT '出站文本是否通过脱敏判定（本地为 NULL）',
  ADD KEY idx_mcl_parent (parent_request_id, attempt_no),
  ADD CONSTRAINT ck_mcl_attempt CHECK (attempt_no >= 1 AND (cloud_safe IS NULL OR cloud_safe IN (0, 1)));

-- ---------------------------------------------------------------------------
-- 后置断言（fail-loud）
-- ---------------------------------------------------------------------------
CREATE TEMPORARY TABLE t_assert_v15_post (name VARCHAR(64) NOT NULL, actual INT NOT NULL,
  expected INT NOT NULL, CONSTRAINT ck_assert_v15_post CHECK (actual = expected));
INSERT INTO t_assert_v15_post (name, actual, expected) VALUES
  ('assistant_budget_account', (SELECT COUNT(*) FROM information_schema.TABLES
                                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'assistant_budget_account'), 1),
  ('assistant_budget_reservation', (SELECT COUNT(*) FROM information_schema.TABLES
                                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'assistant_budget_reservation'), 1),
  ('model_call_log_v15_columns',
   (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'model_call_log'
      AND COLUMN_NAME IN ('attempt_no','parent_request_id','pii_strategy','pii_categories','cloud_safe')), 5),
  ('sys_menu_total', (SELECT COUNT(*) FROM sys_menu), 42),
  ('sys_role_menu_total', (SELECT COUNT(*) FROM sys_role_menu), 124);
DROP TEMPORARY TABLE t_assert_v15_post;
