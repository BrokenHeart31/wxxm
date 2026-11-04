-- ============================================================================
-- V12: 型号规范化列 + 重建任务租约/游标（P4 四轮 / R74·R76 修复）
--
-- 依据：docs/review/10-p4-round3-independent-audit.md（P1-03 / P1-04 / P1-05 / P1-06）
--
-- 范围纪律：
--   · 只 **ALTER 本次新增的两张知识库表**（kb_document / kb_index_run），不动 V1~V11；
--   · 不新增外键（ADR-0017）；
--   · 不回写原始展示型号：`device_model` / `brand` 仍是人工录入的原值，
--     规范化值单独成列，检索用它匹配（原始值继续用于展示与导出）。
--
-- 为什么必须落列而不是每次在 SQL 里现算：
--   1. 规范化要做 Unicode NFKC（全角→半角），MySQL 没有等价函数，
--      用 REPLACE 拼 62 个全角字母数字既不可维护也无法与 Java 侧保持一致；
--   2. 检索条件里对列做函数运算会导致无法使用索引，且两侧口径容易漂移。
--   因此：**写入时由应用算一次**（导入/重建），检索时直接等值比较。
--
-- 为什么 kb_index_run 要加三列：
--   · heartbeat_at     —— 租约心跳。只有"心跳还在"的任务才算在跑，
--                         崩溃后心跳停止，超过租约即可被安全判定为中断（不再靠 countRunning 猜）；
--   · last_document_id —— 全量重建的游标。scope=ALL 用 `id > last_document_id` 推进，
--                         501 篇以上也能走完，且中断后可从游标续做；
--   · lease_owner      —— 持有租约的实例标识（多实例部署时能看出是谁在跑）。
-- ============================================================================

SET NAMES utf8mb4;

-- 前置守卫：V10/V11 的两张表必须已在（防止在没跑过 V10/V11 的库上 ALTER 出半套列）
SET @v12_pre := (SELECT COUNT(*) FROM information_schema.TABLES
                  WHERE TABLE_SCHEMA = DATABASE()
                    AND TABLE_NAME IN ('kb_document', 'kb_index_run'));
CREATE TEMPORARY TABLE t_assert_v12_requires_v11 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v12_requires_v11 CHECK (ok = 1));
INSERT INTO t_assert_v12_requires_v11 (ok) VALUES (@v12_pre = 2);
DROP TEMPORARY TABLE t_assert_v12_requires_v11;

-- ---------------------------------------------------------------------------
-- 1) kb_document：规范化检索键
--
-- 口径（与 com.wxxm.service.knowledge.retrieval.DeviceModelNormalizer 一致）：
--   NFKC → 小写 → 去掉所有空白 → 统一分隔符为 '-' → 折叠重复 '-'。
-- 下面这条 UPDATE 只做到 MySQL 能表达的部分（小写 / 去空白 / 统一连字符）；
-- 全角字母数字的 NFKC 由应用在**导入与重建时**写入。历史行在下一次全量重建后即为精确值。
-- ---------------------------------------------------------------------------
ALTER TABLE kb_document
  ADD COLUMN brand_norm VARCHAR(128) NULL
    COMMENT '品牌规范化键（NFKC+小写+去空白+统一分隔符；检索用）' AFTER brand,
  ADD COLUMN device_model_norm VARCHAR(160) NULL
    COMMENT '型号规范化键（同上；检索用，不用于展示）' AFTER device_model;

UPDATE kb_document
   SET brand_norm = NULLIF(
         TRIM(BOTH '-' FROM
           REPLACE(REPLACE(REPLACE(REPLACE(LOWER(TRIM(brand)), ' ', ''), '　', ''),
                   '－', '-'), '—', '-')),
         ''),
       device_model_norm = NULLIF(
         TRIM(BOTH '-' FROM
           REPLACE(REPLACE(REPLACE(REPLACE(LOWER(TRIM(device_model)), ' ', ''), '　', ''),
                   '－', '-'), '—', '-')),
         '')
 WHERE deleted_at IS NULL;

-- 品牌/型号过滤虽然不依赖索引（候选按主键流式扫描），但状态页与列表页会按品牌过滤，
-- 这个复合索引让"某型号下有多少篇"这类查询不必回表。
ALTER TABLE kb_document
  ADD KEY idx_kb_doc_scope_norm (brand_norm, device_model_norm);

-- ---------------------------------------------------------------------------
-- 2) kb_index_run：租约 + 游标
-- ---------------------------------------------------------------------------
ALTER TABLE kb_index_run
  ADD COLUMN heartbeat_at DATETIME(3) NULL
    COMMENT '最近一次心跳（租约判定用；null=尚未开始）' AFTER status,
  ADD COLUMN last_document_id BIGINT NULL
    COMMENT '已处理到的文档 id 游标（scope=ALL 断点续做）' AFTER heartbeat_at,
  ADD COLUMN lease_owner VARCHAR(96) NULL
    COMMENT '持有租约的实例标识' AFTER last_document_id;

-- 运行中的任务只应有 1 条：用生成列 + 唯一键做**数据库级**兜底。
-- 应用层还有 GET_LOCK 做互斥；这里多一层，是为了防止"应用判断失误时仍然写出两个执行者"。
ALTER TABLE kb_index_run
  ADD COLUMN running_flag TINYINT GENERATED ALWAYS AS (IF(status = 0, 1, NULL)) STORED
    COMMENT '运行中标记（仅用于唯一键，ADR-0038 同款手法）' AFTER lease_owner,
  ADD UNIQUE KEY uk_kb_run_single (running_flag);

-- 后置断言（fail-loud）：列在、唯一键在
CREATE TEMPORARY TABLE t_assert_v12_post (name VARCHAR(64) NOT NULL, actual INT NOT NULL,
  expected INT NOT NULL, CONSTRAINT ck_assert_v12_post CHECK (actual = expected));
INSERT INTO t_assert_v12_post (name, actual, expected) VALUES
  ('kb_document_norm_cols', (SELECT COUNT(*) FROM information_schema.COLUMNS
                              WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'kb_document'
                                AND COLUMN_NAME IN ('brand_norm','device_model_norm')), 2),
  ('kb_index_run_lease_cols', (SELECT COUNT(*) FROM information_schema.COLUMNS
                                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'kb_index_run'
                                  AND COLUMN_NAME IN ('heartbeat_at','last_document_id','lease_owner','running_flag')), 4),
  ('kb_run_single_key', (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
                          WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'kb_index_run'
                            AND INDEX_NAME = 'uk_kb_run_single'), 1);
DROP TEMPORARY TABLE t_assert_v12_post;
