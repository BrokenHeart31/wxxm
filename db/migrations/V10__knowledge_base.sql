-- ============================================================================
-- T-P401~T-P403 V10: 知识库基础表（kb_document / kb_chunk）+ 知识库权限行
-- 依据 docs/design/32-knowledge-base.md §2（数据模型）、§3（索引与检索）、ADR-0070
--
-- 范围纪律：
--   · 本文件只新增表与 RBAC 数据，**不改** V1~V9、不改 attachment、不加外键（ADR-0017）；
--   · 不引入 VECTOR 列（本机 MySQL 8.0.44 实测不支持，见设计 04 §3 与 ADR-0070）；
--     向量以 BLOB（float32 小端）存 kb_chunk，相似度在应用层算（R1 档）。
--   · 纯 CREATE + DML，所需迁移权限在既有 8 项内（SELECT/INSERT/UPDATE/DELETE/CREATE/
--     INDEX/CREATE TEMPORARY TABLES/TRIGGER），**不需要** ALTER/DROP（R66 不触发）。
--
-- 逻辑删除口径（ADR-0038）：deleted_at 不进唯一键，用 active_flag 生成列参与唯一约束。
-- ============================================================================

SET NAMES utf8mb4;

-- 前置守卫：V1~V9 的 24 张业务表必须已在（防止在空库上"成功"建出半个知识库）
SET @v10_pre_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME IN (
                             'branch','sys_user','sys_role','sys_menu','sys_role_menu','sys_user_role',
                             'customer','device','repair_order','order_status_log','diagnosis_revision',
                             'quote_version','quote_item','part','part_stock','part_stock_txn','part_usage',
                             'qc_check','qc_item','report_version','attachment','approval_record',
                             'after_sales_case','idempotency_record'));
CREATE TEMPORARY TABLE t_assert_v10_requires_24_tables (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v10_requires_24_tables CHECK (ok = 1));
INSERT INTO t_assert_v10_requires_24_tables (ok) VALUES (@v10_pre_tables = 24);
DROP TEMPORARY TABLE t_assert_v10_requires_24_tables;

-- ---------------------------------------------------------------------------
-- kb_document —— 知识文档（一份文件 = 一行；版本不同则多行）
--
-- 为什么不用 attachment 表承载：attachment.biz_type 是 1~5 的闭集（ck_att_type），
-- 知识文档不属于任何业务单据；扩闭集会改动 P2 冻结表。这里复用**存储与扫描**能力，
-- 但不复用业务行（见设计 32 §2.1）。
-- ---------------------------------------------------------------------------
CREATE TABLE kb_document (
  id              BIGINT       NOT NULL AUTO_INCREMENT                        COMMENT '主键',
  title           VARCHAR(255) NOT NULL                                       COMMENT '文档名称',
  doc_type        TINYINT      NOT NULL                                       COMMENT '1手册/2案例/3SOP/4故障码/5质检规范/6政策',
  brand           VARCHAR(64)  NULL                                           COMMENT '品牌（NULL=通用）',
  device_model    VARCHAR(128) NULL                                           COMMENT '适用型号（NULL=通用）',
  doc_version     VARCHAR(32)  NOT NULL DEFAULT 'v1'                          COMMENT '文档版本',
  source          VARCHAR(255) NULL                                           COMMENT '来源说明（版权/出处）',
  file_name       VARCHAR(255) NOT NULL                                       COMMENT '原始文件名（消毒后）',
  mime_type       VARCHAR(64)  NOT NULL                                       COMMENT '服务端嗅探的 MIME',
  size_bytes      BIGINT       NOT NULL                                       COMMENT '字节数（≤10MB 服务层校验）',
  file_hash       CHAR(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '文件 SHA-256（去重键之一）',
  storage_key     VARCHAR(255) NOT NULL                                       COMMENT '存储键（kb/yyyyMMdd/{sha}{ext}，不出网）',
  status          TINYINT      NOT NULL DEFAULT 0                             COMMENT '0待索引/1索引中/2已索引/3失败/4停用',
  parse_error     VARCHAR(500) NULL                                           COMMENT '失败原因（脱敏后，最多 500 字）',
  chunk_count     INT          NOT NULL DEFAULT 0                             COMMENT '有效子块数（不含父块）',
  embedding_model VARCHAR(64)  NULL                                           COMMENT '索引所用 embedding 模型标识',
  embedding_dim   SMALLINT     NULL                                           COMMENT '向量维度',
  parsed_at       DATETIME(3)  NULL                                           COMMENT '最近解析时间',
  indexed_at      DATETIME(3)  NULL                                           COMMENT '最近索引成功时间',
  enabled         TINYINT      NOT NULL DEFAULT 1                             COMMENT '1可用/0停用（停用后检索不可见）',
  created_by      VARCHAR(64)  NOT NULL                                       COMMENT '创建人',
  created_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)          COMMENT '创建时间',
  updated_by      VARCHAR(64)  NOT NULL                                       COMMENT '更新人',
  updated_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)          COMMENT '更新时间',
  deleted_at      DATETIME(3)  NULL                                           COMMENT '逻辑删除时间',
  active_flag     TINYINT      GENERATED ALWAYS AS (IF(deleted_at IS NULL, 1, NULL)) STORED
                                                                              COMMENT '活跃标记（ADR-0038，仅供唯一键）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_kb_doc_hash_version (file_hash, doc_version, active_flag),
  KEY idx_kb_doc_status (status, enabled),
  KEY idx_kb_doc_scope (brand, device_model),
  KEY idx_kb_doc_type (doc_type),
  KEY idx_kb_doc_title (title),
  CONSTRAINT ck_kb_doc_type CHECK (doc_type BETWEEN 1 AND 6),
  CONSTRAINT ck_kb_doc_status CHECK (status BETWEEN 0 AND 4),
  CONSTRAINT ck_kb_doc_size CHECK (size_bytes > 0),
  CONSTRAINT ck_kb_doc_chunks CHECK (chunk_count >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识文档（RAG 源）';

-- ---------------------------------------------------------------------------
-- kb_chunk —— 知识片段（父子块 + 向量）
--
-- block_type=3 的是"章节父块"（只有标题与章节路径，不参与检索、不写向量）；
-- block_type=1/2 的是可检索子块（正文/表格），parent_id 指向父块。
-- 向量：BLOB = float32 小端数组；embedding_norm 预先算好，余弦 = dot/(|a||b|)。
-- ---------------------------------------------------------------------------
CREATE TABLE kb_chunk (
  id              BIGINT       NOT NULL AUTO_INCREMENT                        COMMENT '主键',
  document_id     BIGINT       NOT NULL                                       COMMENT '所属文档（无外键，ADR-0017）',
  parent_id       BIGINT       NULL                                           COMMENT '父块 id（章节父块）',
  chunk_no        INT          NOT NULL                                       COMMENT '文档内顺序（父块也占号）',
  block_type      TINYINT      NOT NULL DEFAULT 1                             COMMENT '1正文/2表格/3章节父块',
  heading         VARCHAR(255) NULL                                           COMMENT '最近标题',
  section_path    VARCHAR(512) NULL                                           COMMENT '章节路径（如 第3章 > 3.2 屏幕）',
  content         MEDIUMTEXT   NOT NULL                                       COMMENT '片段正文',
  content_hash    CHAR(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '片段内容哈希',
  char_start      INT          NOT NULL DEFAULT 0                             COMMENT '在清洗后全文中的起始偏移',
  char_end        INT          NOT NULL DEFAULT 0                             COMMENT '结束偏移（不含）',
  page_no         INT          NULL                                           COMMENT '页码（PDF 可得；其它格式为 NULL）',
  token_estimate  INT          NOT NULL DEFAULT 0                             COMMENT '估算 token 数（字符启发式）',
  embedding_model VARCHAR(64)  NULL                                           COMMENT '生成该向量的模型',
  embedding_dim   SMALLINT     NULL                                           COMMENT '维度',
  embedding       BLOB         NULL                                           COMMENT 'float32 小端向量（未索引为 NULL）',
  embedding_norm  DOUBLE       NULL                                           COMMENT '向量 L2 范数',
  created_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)          COMMENT '创建时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_kb_chunk_doc_no (document_id, chunk_no),
  KEY idx_kb_chunk_doc (document_id),
  KEY idx_kb_chunk_parent (parent_id),
  CONSTRAINT ck_kb_chunk_type CHECK (block_type IN (1,2,3)),
  CONSTRAINT ck_kb_chunk_range CHECK (char_end >= char_start)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识片段（含向量）';

-- ---------------------------------------------------------------------------
-- RBAC：知识库权限行（契约 v2.5，权限码 35 → 37）
--   105 目录「知识库」/ 34 `kb:read`（菜单 /knowledge）/ 35 `kb:manage`（按钮）
--   角色：kb:read = ADMIN/MGR/CS/TECH/QC；kb:manage = ADMIN/MGR
--   （FIN/WH 不授 kb:read —— 越权用例需要真实的反例，见设计 32 §7）
-- ---------------------------------------------------------------------------
INSERT INTO sys_menu (id, parent_id, name, path, perm_code, menu_type, sort_no, status, created_by, updated_by)
VALUES
  (105, NULL, '知识库',   NULL,         NULL,        1, 60, 1, 'v10', 'v10'),
  (34,  105,  '知识检索', '/knowledge', 'kb:read',   2,  1, 1, 'v10', 'v10'),
  (35,  105,  '知识管理', NULL,         'kb:manage', 3,  2, 1, 'v10', 'v10')
ON DUPLICATE KEY UPDATE
  parent_id = VALUES(parent_id), name = VALUES(name), path = VALUES(path),
  menu_type = VALUES(menu_type), sort_no = VALUES(sort_no), status = VALUES(status),
  updated_by = 'v10';

INSERT INTO sys_role_menu (role_id, menu_id, created_by, updated_by)
SELECT r.id, m.id, 'v10', 'v10'
  FROM sys_role r
  JOIN sys_menu m ON m.perm_code IN ('kb:read', 'kb:manage')
 WHERE ((r.code IN ('ADMIN','MGR'))
     OR (r.code IN ('CS','TECH','QC') AND m.perm_code = 'kb:read'))
   AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id = r.id AND rm.menu_id = m.id);

-- 后置断言（fail-loud）：表在、菜单 3 行、授权 7 对
CREATE TEMPORARY TABLE t_assert_v10_post (name VARCHAR(64) NOT NULL, actual INT NOT NULL,
  expected INT NOT NULL, CONSTRAINT ck_assert_v10_post CHECK (actual = expected));
INSERT INTO t_assert_v10_post (name, actual, expected) VALUES
  ('kb_tables', (SELECT COUNT(*) FROM information_schema.TABLES
                  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('kb_document','kb_chunk')), 2),
  ('kb_menu_rows', (SELECT COUNT(*) FROM sys_menu WHERE perm_code IN ('kb:read','kb:manage')), 2),
  ('kb_role_grants', (SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_menu m ON m.id = rm.menu_id
                       WHERE m.perm_code IN ('kb:read','kb:manage')), 7);
DROP TEMPORARY TABLE t_assert_v10_post;
