-- ============================================================================
-- V14: P5 二轮 —— 对话持久化 + 路由/成本审计 + 建议采纳（T-P502 / T-P503 / T-P504）
--
-- 依据：docs/design/36-assistant-dual-model.md、ADR-0074、ADR-0075
--
-- 范围纪律：
--   · 只 **CREATE TABLE** 三张新表 + **ALTER model_call_log 增列** + RBAC 增量；
--   · 不改 V1~V13、不加外键（ADR-0017）、不建触发器（避免 DEFINER 依赖扩散）；
--   · 本轮起迁移账号需要 **ALTER**（仅本 schema）：V1~V13 从未用过，
--     权限扩围的理由、风险与复核方式见 docs/design/36 §7 与 ADR-0076；
--   · 对话表**不存 prompt 全文、不存检索候选集**：只存"给用户看的问答"与
--     后端已校验的结构化回答（含真实 chunkId 的引用卡），不复制知识库正文。
--
-- 逻辑删除（ADR-0038）：三张表都用 deleted_at 表达删除；对话/消息/采纳
-- 属于业务证据，本轮**不提供物理删除入口**，删除只由保留策略任务处理。
-- ============================================================================

SET NAMES utf8mb4;

-- 前置守卫：V13 的 model_call_log 与知识库表必须在（防止在空库上"成功"建出半个助手域）
SET @v14_pre_tables := (SELECT COUNT(*) FROM information_schema.TABLES
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME IN ('model_call_log', 'kb_document'));
CREATE TEMPORARY TABLE t_assert_v14_requires_v13 (ok TINYINT NOT NULL,
  CONSTRAINT ck_assert_v14_requires_v13 CHECK (ok = 1));
INSERT INTO t_assert_v14_requires_v13 (ok) VALUES (@v14_pre_tables = 2);
DROP TEMPORARY TABLE t_assert_v14_requires_v13;

-- ---------------------------------------------------------------------------
-- assistant_conversation —— 一次"与助手围绕某张工单的对话"
--
-- 归属三元组（order_id / owner_staff_id / branch_id）必须同时落库：
--   · order_id      —— 对话永远依附工单，禁止脱离工单的通用聊天（越权面最小化）；
--   · owner_staff_id—— 创建人，用于"我的对话"与审计主体；
--   · branch_id     —— 创建时的网点快照：人员调岗后仍能按当时网点审计。
-- 复用口径：不复制工单的设备/故障快照——那些从 repair_order 实时读取，避免双份真相。
-- ---------------------------------------------------------------------------
CREATE TABLE assistant_conversation (
  id              BIGINT       NOT NULL AUTO_INCREMENT                        COMMENT '主键',
  order_id        BIGINT       NOT NULL                                       COMMENT '关联工单（对话不脱离工单存在）',
  owner_staff_id  BIGINT       NOT NULL                                       COMMENT '创建人 sys_user.id',
  branch_id       BIGINT       NOT NULL                                       COMMENT '创建时网点快照（审计口径）',
  title           VARCHAR(120) NULL                                           COMMENT '对话标题（默认取首个问题摘要，可空）',
  status          TINYINT      NOT NULL DEFAULT 1                             COMMENT '1 进行中 / 2 已关闭',
  message_count   INT          NOT NULL DEFAULT 0                             COMMENT '消息条数（含用户与助手）',
  last_message_at DATETIME(3)  NULL                                           COMMENT '最后一条消息时间（列表排序键）',
  deleted_at      DATETIME(3)  NULL                                           COMMENT '逻辑删除时间（保留策略用，本轮无删除入口）',
  created_by      VARCHAR(64)  NOT NULL                                       COMMENT '创建人 username',
  created_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)          COMMENT '创建时间',
  updated_by      VARCHAR(64)  NOT NULL                                       COMMENT '更新人 username',
  updated_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  PRIMARY KEY (id),
  KEY idx_ac_order (order_id, last_message_at),
  KEY idx_ac_owner (owner_staff_id, last_message_at),
  KEY idx_ac_branch (branch_id, last_message_at),
  CONSTRAINT ck_ac_status CHECK (status IN (1, 2)),
  CONSTRAINT ck_ac_count CHECK (message_count >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='助手对话（依附工单）';

-- ---------------------------------------------------------------------------
-- assistant_message —— 对话中的一条消息（用户问题或助手回答）
--
-- sequence 是**对话内单调序号**，与 uk_am_conv_seq 一起保证并发追问不产生重复序号。
-- answer_json 只存后端已校验的结构化回答（含引用卡的真实 chunkId/documentId），
-- **不存**模型原始输出、不存 prompt、不存检索候选集：
--   · 原始输出未经验证，留档会让"模型可能编造的文本"变成证据；
--   · 引用卡若只存文档名，历史对话就失去了可追溯性（本表存 chunkId 正是为此）。
-- ---------------------------------------------------------------------------
CREATE TABLE assistant_message (
  id              BIGINT       NOT NULL AUTO_INCREMENT                        COMMENT '主键',
  conversation_id BIGINT       NOT NULL                                       COMMENT '所属对话',
  sequence        INT          NOT NULL                                       COMMENT '对话内序号（从 1 递增）',
  role            TINYINT      NOT NULL                                       COMMENT '1 用户 / 2 助手',
  content         MEDIUMTEXT   NOT NULL                                       COMMENT '用户问题（已脱敏）或助手摘要（纯文本）',
  answer_type     VARCHAR(32)  NULL                                           COMMENT '助手回答类型闭集（用户消息为 NULL）',
  provider        VARCHAR(32)  NULL                                           COMMENT '实际 Provider（助手消息；用户消息为 NULL）',
  model           VARCHAR(64)  NULL                                           COMMENT '实际模型（同上）',
  request_id      VARCHAR(64)  NULL                                           COMMENT '关联 model_call_log.request_id',
  answer_json     MEDIUMTEXT   NULL                                           COMMENT '结构化回答 + 引用卡 JSON（后端校验后写入）',
  citation_count  INT          NOT NULL DEFAULT 0                             COMMENT '有效引用数',
  deleted_at      DATETIME(3)  NULL                                           COMMENT '逻辑删除时间',
  created_by      VARCHAR(64)  NOT NULL                                       COMMENT '创建人 username',
  created_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)          COMMENT '创建时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_am_conv_seq (conversation_id, sequence),
  KEY idx_am_conv_created (conversation_id, created_at),
  CONSTRAINT ck_am_role CHECK (role IN (1, 2)),
  CONSTRAINT ck_am_seq CHECK (sequence > 0),
  CONSTRAINT ck_am_citations CHECK (citation_count >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='助手对话消息';

-- ---------------------------------------------------------------------------
-- assistant_adoption —— AI 建议 → 维修诊断草稿（人工审阅后采纳）
--
-- 关键纪律：
--   · 本表只表达"技师把某条建议转成了草稿"，**不触发任何业务动作**
--     （不改工单状态/质保/报价/库存/QC/退款/报告）；
--   · chunk_ids 是采纳当时的真实检索块 id，refs 是展示用 K 标签；
--     两者都留档，避免"只存模型文本而丢失证据"；
--   · uk_aa_source 保证同一建议重复点击只有一个草稿（幂等），
--     前端与后端都据此判断"已采纳"；
--   · 正式诊断提交仍走 `POST /orders/{id}/diagnoses`；本表只做追溯，
--     applied_revision_id 由诊断服务在同一事务里回填。
-- ---------------------------------------------------------------------------
CREATE TABLE assistant_adoption (
  id                 BIGINT       NOT NULL AUTO_INCREMENT                     COMMENT '主键',
  order_id           BIGINT       NOT NULL                                    COMMENT '关联工单',
  conversation_id    BIGINT       NOT NULL                                    COMMENT '来源对话',
  message_id         BIGINT       NOT NULL                                    COMMENT '来源助手消息',
  suggestion_kind    TINYINT      NOT NULL                                    COMMENT '1 检查步骤 / 2 维修建议',
  suggestion_index   INT          NOT NULL                                    COMMENT '建议在该节内的下标（从 0 起）',
  suggestion_text    VARCHAR(1000) NOT NULL                                   COMMENT '采纳时的建议原文（不可变快照）',
  draft_text         VARCHAR(1000) NOT NULL                                   COMMENT '可编辑草稿（初始等于建议原文）',
  refs               VARCHAR(200) NULL                                        COMMENT '展示用 K 标签，逗号分隔',
  chunk_ids          VARCHAR(200) NOT NULL                                    COMMENT '真实检索块 id，逗号分隔（证据链）',
  provider           VARCHAR(32)  NULL                                        COMMENT '生成该建议的 Provider',
  model              VARCHAR(64)  NULL                                        COMMENT '生成该建议的模型',
  request_id         VARCHAR(64)  NULL                                        COMMENT '生成该建议的请求标识',
  status             TINYINT      NOT NULL DEFAULT 1                          COMMENT '1 草稿 / 2 已用于诊断',
  adopted_by         BIGINT       NOT NULL                                    COMMENT '采纳人 sys_user.id',
  adopted_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '采纳时间',
  applied_revision_id BIGINT      NULL                                        COMMENT '回填：使用该草稿提交的诊断版本 id',
  applied_at         DATETIME(3)  NULL                                        COMMENT '回填：用于诊断的时间',
  deleted_at         DATETIME(3)  NULL                                        COMMENT '逻辑删除时间',
  created_by         VARCHAR(64)  NOT NULL                                    COMMENT '创建人 username',
  created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '创建时间',
  updated_by         VARCHAR(64)  NOT NULL                                    COMMENT '更新人 username',
  updated_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_aa_source (message_id, suggestion_kind, suggestion_index),
  KEY idx_aa_order (order_id, status),
  KEY idx_aa_adopter (adopted_by, adopted_at),
  CONSTRAINT ck_aa_kind CHECK (suggestion_kind IN (1, 2)),
  CONSTRAINT ck_aa_status CHECK (status IN (1, 2)),
  CONSTRAINT ck_aa_index CHECK (suggestion_index >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI 建议采纳草稿（不触发业务动作）';

-- ---------------------------------------------------------------------------
-- model_call_log 增列：路由审计 + 用量/成本（ADR-0074）
--
-- 为什么改表而不是新开一张"路由表"：一次调用 = 一行是 V13 已定的审计口径；
-- 拆表会让"这次调用到底走了哪个 Provider、是否降级"需要 join 才能回答，
-- 而审计最需要的是**单行自证**。
--
-- 全部新增列都有默认值/NULL，历史行语义明确：
--   requested_mode/routing_mode 默认 LOCAL_ONLY（V13 只有本地一条路）；
--   usage_estimated=0 表示"当时的 V13 行没有估算成本"（estimated_cost_micros 为 NULL）。
-- ---------------------------------------------------------------------------
ALTER TABLE model_call_log
  ADD COLUMN requested_mode       VARCHAR(16) NOT NULL DEFAULT 'LOCAL_ONLY' COMMENT '用户请求的路由模式（LOCAL_ONLY/CLOUD_ONLY/AUTO）',
  ADD COLUMN routing_mode         VARCHAR(16) NOT NULL DEFAULT 'LOCAL_ONLY' COMMENT '最终生效的路由模式',
  ADD COLUMN fallback_used        TINYINT     NOT NULL DEFAULT 0            COMMENT '是否发生降级（1=是）',
  ADD COLUMN fallback_reason      VARCHAR(32) NULL                          COMMENT '降级原因类别（LOCAL_TIMEOUT/LOCAL_OFFLINE/CLOUD_BUDGET/...）',
  ADD COLUMN cloud_authorized     TINYINT     NOT NULL DEFAULT 0            COMMENT '本次是否经管理员授权访问云端（1=是）',
  ADD COLUMN provider_attempts    INT         NOT NULL DEFAULT 0            COMMENT '实际 Provider 调用次数（含失败重试）',
  ADD COLUMN conversation_id      BIGINT      NULL                          COMMENT '关联对话（一次性分析为 NULL）',
  ADD COLUMN finish_reason        VARCHAR(32) NULL                          COMMENT '模型结束原因（stop/length/content_filter/...）',
  ADD COLUMN usage_estimated      TINYINT     NOT NULL DEFAULT 0            COMMENT 'token/成本是否估算（1=估算，非账单数字）',
  ADD COLUMN estimated_cost_micros BIGINT     NULL                          COMMENT '估算成本（货币 1e-6 单位；本地模型为 NULL）',
  ADD COLUMN cost_currency        CHAR(3)     NULL                          COMMENT '成本币种（如 CNY）',
  ADD COLUMN price_version        VARCHAR(32) NULL                          COMMENT '价格配置版本（成本可复算的依据）',
  ADD COLUMN streamed             TINYINT     NOT NULL DEFAULT 0            COMMENT '是否流式返回（1=是）',
  ADD KEY idx_mcl_conv (conversation_id),
  ADD KEY idx_mcl_provider_created (provider, created_at),
  ADD CONSTRAINT ck_mcl_routing CHECK (fallback_used IN (0, 1) AND cloud_authorized IN (0, 1)
                                        AND usage_estimated IN (0, 1) AND streamed IN (0, 1)),
  ADD CONSTRAINT ck_mcl_cost CHECK (estimated_cost_micros IS NULL OR estimated_cost_micros >= 0);

-- ---------------------------------------------------------------------------
-- RBAC：助手调用统计权限（契约 v2.9，权限码 38 → 39）
--   37 `assistant:admin`（按钮，挂 105 知识库目录）：调用量/成本/降级统计与限额查看
--   角色：仅 ADMIN（统计含全网点调用量与成本，不向业务角色开放）
-- ---------------------------------------------------------------------------
INSERT INTO sys_menu (id, parent_id, name, path, perm_code, menu_type, sort_no, status, created_by, updated_by)
VALUES
  (37,  105,  '助手调用统计', NULL, 'assistant:admin', 3, 4, 1, 'v14', 'v14')
ON DUPLICATE KEY UPDATE
  parent_id = VALUES(parent_id), name = VALUES(name), path = VALUES(path),
  menu_type = VALUES(menu_type), sort_no = VALUES(sort_no), status = VALUES(status),
  updated_by = 'v14';

INSERT INTO sys_role_menu (role_id, menu_id, created_by, updated_by)
SELECT r.id, m.id, 'v14', 'v14'
  FROM sys_role r
  JOIN sys_menu m ON m.perm_code = 'assistant:admin'
 WHERE r.code = 'ADMIN'
   AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id = r.id AND rm.menu_id = m.id);

-- ---------------------------------------------------------------------------
-- 后置断言（fail-loud）：表在、列在、权限行与授权数正确
-- ---------------------------------------------------------------------------
CREATE TEMPORARY TABLE t_assert_v14_post (name VARCHAR(64) NOT NULL, actual INT NOT NULL,
  expected INT NOT NULL, CONSTRAINT ck_assert_v14_post CHECK (actual = expected));
INSERT INTO t_assert_v14_post (name, actual, expected) VALUES
  ('assistant_conversation', (SELECT COUNT(*) FROM information_schema.TABLES
                              WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'assistant_conversation'), 1),
  ('assistant_message', (SELECT COUNT(*) FROM information_schema.TABLES
                         WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'assistant_message'), 1),
  ('assistant_adoption', (SELECT COUNT(*) FROM information_schema.TABLES
                          WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'assistant_adoption'), 1),
  ('model_call_log_routing_columns',
   (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'model_call_log'
      AND COLUMN_NAME IN ('requested_mode','routing_mode','fallback_used','fallback_reason',
                          'cloud_authorized','provider_attempts','conversation_id','finish_reason',
                          'usage_estimated','estimated_cost_micros','cost_currency','price_version',
                          'streamed')), 13),
  ('assistant_admin_menu', (SELECT COUNT(*) FROM sys_menu WHERE perm_code = 'assistant:admin'), 1),
  ('assistant_admin_grants', (SELECT COUNT(*) FROM sys_role_menu rm JOIN sys_menu m ON m.id = rm.menu_id
                              WHERE m.perm_code = 'assistant:admin'), 1),
  ('sys_menu_total', (SELECT COUNT(*) FROM sys_menu), 42),
  ('sys_role_menu_total', (SELECT COUNT(*) FROM sys_role_menu), 124);
DROP TEMPORARY TABLE t_assert_v14_post;
