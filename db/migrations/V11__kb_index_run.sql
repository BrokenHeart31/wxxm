-- ============================================================================
-- T-P403 二轮 V11: 知识索引重建任务表（kb_index_run）
-- 依据 docs/design/33-embedding-migration.md §2、ADR-0071
--
-- 范围纪律：
--   · 只 **CREATE TABLE**，**不改** V1~V10、不改 kb_document / kb_chunk 结构；
--     因此不需要 ALTER/DROP 权限，迁移账号的受控扩权流程不触发（R66 未发生）。
--   · 不加外键（ADR-0017）。
--   · 不放向量、不放文档正文：本表只记"谁在什么时候用哪个模型重建了多少篇"，是审计与断点依据。
--
-- 为什么需要这张表：
--   换 embedding 模型时，`kb_document.embedding_model` 是"每篇文档"的状态，没有"这一次重建"
--   的整体记录。没有它就无法回答：这次切换覆盖了多少篇、失败几篇、失败原因是什么、
--   重建是否被中断（进程崩溃后 status=0 的悬空任务）。这些正是"不允许把半成品标记为正常"
--   所要求的可追溯性。
-- ============================================================================

SET NAMES utf8mb4;

-- 前置守卫：V10 的两张知识库表必须已在（防止在没跑过 V10 的库上建出"孤儿任务表"）
SET @v11_pre_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME IN ('kb_document', 'kb_chunk'));
CREATE TEMPORARY TABLE t_assert_v11_requires_v10 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v11_requires_v10 CHECK (ok = 1));
INSERT INTO t_assert_v11_requires_v10 (ok) VALUES (@v11_pre_tables = 2);
DROP TEMPORARY TABLE t_assert_v11_requires_v10;

-- ---------------------------------------------------------------------------
-- kb_index_run —— 一次索引重建任务（同步单篇重建不写本表，只有批量重建写）
--
-- status: 0进行中 / 1全部成功 / 2部分失败 / 3失败或中断
-- 中断判定：进程重启后仍为 0 且 finished_at IS NULL 的行，在下次启动重建时被标记为 3，
-- 并写明"上次进程中断"——不假装它成功了。
-- ---------------------------------------------------------------------------
CREATE TABLE kb_index_run (
  id              BIGINT       NOT NULL AUTO_INCREMENT                        COMMENT '主键',
  model_id        VARCHAR(64)  NOT NULL                                       COMMENT '本次使用的 embedding 模型标识',
  model_revision  VARCHAR(80)  NULL                                           COMMENT '模型构建标识（Ollama digest；取不到为 NULL）',
  dimension       SMALLINT     NOT NULL                                       COMMENT '向量维度',
  scope           VARCHAR(32)  NOT NULL                                       COMMENT 'ALL/BRAND/DOC_TYPE/STALE（只重建模型不一致或失败的）',
  scope_value     VARCHAR(128) NULL                                           COMMENT 'scope 的参数（品牌或类型码）',
  force_rebuild   TINYINT      NOT NULL DEFAULT 0                             COMMENT '1=忽略模型一致性强制重建',
  total_docs      INT          NOT NULL DEFAULT 0                             COMMENT '计划重建文档数',
  succeeded_docs  INT          NOT NULL DEFAULT 0                             COMMENT '成功篇数',
  failed_docs     INT          NOT NULL DEFAULT 0                             COMMENT '失败篇数',
  skipped_docs    INT          NOT NULL DEFAULT 0                             COMMENT '跳过篇数（已是最新模型且未强制）',
  chunks_indexed  INT          NOT NULL DEFAULT 0                             COMMENT '累计写入的可检索片段数',
  status          TINYINT      NOT NULL DEFAULT 0                             COMMENT '0进行中/1全成功/2部分失败/3失败或中断',
  error           VARCHAR(500) NULL                                           COMMENT '整体失败原因（截断 500）',
  started_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)          COMMENT '开始时间',
  finished_at     DATETIME(3)  NULL                                           COMMENT '结束时间',
  created_by      VARCHAR(64)  NOT NULL                                       COMMENT '发起人',
  PRIMARY KEY (id),
  KEY idx_kb_run_status (status, started_at),
  KEY idx_kb_run_started (started_at),
  CONSTRAINT ck_kb_run_status CHECK (status BETWEEN 0 AND 4),
  CONSTRAINT ck_kb_run_counts CHECK (total_docs >= 0 AND succeeded_docs >= 0
                                     AND failed_docs >= 0 AND skipped_docs >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识索引重建任务';

-- 只读断言：建表后必须存在（既有的 7 个触发器不受影响，这里不新增触发器）
SET @v11_post_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                          WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'kb_index_run');
CREATE TEMPORARY TABLE t_assert_v11_created (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v11_created CHECK (ok = 1));
INSERT INTO t_assert_v11_created (ok) VALUES (@v11_post_tables = 1);
DROP TEMPORARY TABLE t_assert_v11_created;
