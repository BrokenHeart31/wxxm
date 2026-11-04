-- ============================================================================
-- V13: 生成式维修助手（P5 一轮 / T-P503 / ADR-0073 / docs/design/35-repair-assistant.md §8）
--
-- 范围纪律：
--   · 只 **CREATE TABLE**（model_call_log）+ **RBAC 增量**（assistant:use），
--     不改 V1~V12、不加外键（ADR-0017）、不需要 ALTER/DROP（迁移账号 8 项权限内）；
--   · 不建 assistant_conversation / assistant_message：第一轮不持久化对话历史
--     （ADR-0073 §6：保存完整对话需先过正式产品设计与权限模型审查，未获批前不做）。
--
-- model_call_log 的边界（与 kb_index_run 同型）：
--   · 只追加，不更新（一次调用 = 一行；没有 updated_* 列，因为它永远不会被改）；
--   · **无 prompt 正文、无 PII**：工单与知识片段都在 prompt 里，落库即等于把
--     客户信息与知识库内容复制进日志表——两者都禁止；
--   · 未调用模型的拒答行（model_called=0）也记录：拒答本身是可审计的业务结果。
-- ============================================================================

SET NAMES utf8mb4;

-- 前置守卫：V10/V11 的知识库表必须在（助手消费检索结果，空库建助手表没有意义）
SET @v13_pre_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME IN ('kb_document', 'kb_chunk'));
CREATE TEMPORARY TABLE t_assert_v13_requires_kb (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v13_requires_kb CHECK (ok = 1));
INSERT INTO t_assert_v13_requires_kb (ok) VALUES (@v13_pre_tables = 2);
DROP TEMPORARY TABLE t_assert_v13_requires_kb;

-- ---------------------------------------------------------------------------
-- model_call_log —— 生成模型调用追踪（每次助手请求一行）
--
-- result_category: ANSWERED / PARTIALLY_ANSWERED / INSUFFICIENT_EVIDENCE /
--                  NO_RELEVANT_KNOWLEDGE / GENERATION_FAILED
-- failure_category: MODEL_OFFLINE / MODEL_TIMEOUT / MODEL_NOT_FOUND /
--                   BAD_RESPONSE / STRUCTURE_INVALID / CONTEXT_OVERFLOW
-- purpose: ORDER_ASSIST（本轮唯一用途；第二轮路由/其他场景再扩闭集）
-- ---------------------------------------------------------------------------
CREATE TABLE model_call_log (
  id                      BIGINT       NOT NULL AUTO_INCREMENT                        COMMENT '主键',
  request_id              VARCHAR(64)  NOT NULL                                       COMMENT '请求标识（traceId 或 UUID，脱敏口径）',
  order_id                BIGINT       NULL                                           COMMENT '关联工单（ORDER_ASSIST 必填）',
  user_id                 BIGINT       NULL                                           COMMENT '发起人 sys_user.id（审计主体，非 PII 外发）',
  provider                VARCHAR(32)  NOT NULL                                       COMMENT 'ollama / fake',
  model                   VARCHAR(64)  NOT NULL                                       COMMENT '模型 tag（如 qwen3:4b-instruct）',
  model_revision          VARCHAR(80)  NULL                                           COMMENT '模型构建标识（digest；null=版本未知）',
  purpose                 VARCHAR(32)  NOT NULL                                       COMMENT '调用用途（当前闭集：ORDER_ASSIST）',
  model_called            TINYINT      NOT NULL DEFAULT 1                             COMMENT '是否真的调了模型（0=第一层拒答未调用）',
  retrieval_candidates    INT          NOT NULL DEFAULT 0                             COMMENT '本次检索候选片段数',
  context_chunks          INT          NOT NULL DEFAULT 0                             COMMENT '实际进入上下文的片段数',
  context_chars           INT          NOT NULL DEFAULT 0                             COMMENT '上下文总字符数（token≈chars/1.5）',
  citation_count          INT          NOT NULL DEFAULT 0                             COMMENT '有效引用数（通过候选集校验）',
  rejected_citation_count INT          NOT NULL DEFAULT 0                             COMMENT '被剔除的引用数（伪造标签/失效）',
  elapsed_ms              BIGINT       NOT NULL DEFAULT 0                             COMMENT '本次请求总耗时（含检索）',
  prompt_tokens           INT          NULL                                           COMMENT '输入 token（provider 不报告为 NULL，不估算冒充）',
  completion_tokens       INT          NULL                                           COMMENT '输出 token（同上）',
  result_category         VARCHAR(32)  NOT NULL                                       COMMENT '回答类型闭集（见文件头）',
  failure_category        VARCHAR(32)  NULL                                           COMMENT '失败类别闭集（成功行为 NULL）',
  error_brief             VARCHAR(300) NULL                                           COMMENT '失败摘要（脱敏截断 300 字；不含 prompt）',
  created_at              DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)           COMMENT '发生时间',
  PRIMARY KEY (id),
  KEY idx_mcl_order (order_id, created_at),
  KEY idx_mcl_created (created_at),
  KEY idx_mcl_result (result_category),
  CONSTRAINT ck_mcl_called CHECK (model_called IN (0, 1)),
  CONSTRAINT ck_mcl_counts CHECK (retrieval_candidates >= 0 AND context_chunks >= 0
                                   AND context_chars >= 0 AND citation_count >= 0
                                   AND rejected_citation_count >= 0 AND elapsed_ms >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='生成模型调用追踪（只追加）';

-- ---------------------------------------------------------------------------
-- RBAC：智能维修助手权限行（契约 v2.8，权限码 37 → 38）
--   36 `assistant:use`（按钮，挂 105 知识库目录）：工单内生成式分析入口
--   角色：ADMIN/MGR/CS/TECH/QC（与 kb:read 同集；WH/FIN 不授——越权反例要真实存在）
--   幂等：ON DUPLICATE KEY / NOT EXISTS（与 V10 同款手法）
-- ---------------------------------------------------------------------------
INSERT INTO sys_menu (id, parent_id, name, path, perm_code, menu_type, sort_no, status, created_by, updated_by)
VALUES
  (36,  105,  '智能维修助手', NULL, 'assistant:use', 3, 3, 1, 'v13', 'v13')
ON DUPLICATE KEY UPDATE
  parent_id = VALUES(parent_id), name = VALUES(name), path = VALUES(path),
  menu_type = VALUES(menu_type), sort_no = VALUES(sort_no), status = VALUES(status),
  updated_by = 'v13';

INSERT INTO sys_role_menu (role_id, menu_id, created_by, updated_by)
SELECT r.id, m.id, 'v13', 'v13'
  FROM sys_role r
  JOIN sys_menu m ON m.perm_code = 'assistant:use'
 WHERE r.code IN ('ADMIN', 'MGR', 'CS', 'TECH', 'QC')
   AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id = r.id AND rm.menu_id = m.id);

-- 后置断言（fail-loud）：表在、菜单 1 行、授权 5 对
CREATE TEMPORARY TABLE t_assert_v13_post (name VARCHAR(64) NOT NULL, actual INT NOT NULL,
  expected INT NOT NULL, CONSTRAINT ck_assert_v13_post CHECK (actual = expected));
INSERT INTO t_assert_v13_post (name, actual, expected) VALUES
  ('model_call_log', (SELECT COUNT(*) FROM information_schema.TABLES
                      WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'model_call_log'), 1),
  ('assistant_menu_rows', (SELECT COUNT(*) FROM sys_menu WHERE perm_code = 'assistant:use'), 1),
  ('assistant_role_grants', (SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_menu m ON m.id = rm.menu_id
                             WHERE m.perm_code = 'assistant:use'), 5);
DROP TEMPORARY TABLE t_assert_v13_post;
