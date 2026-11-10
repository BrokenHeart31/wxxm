-- ============================================================================
-- V19: AI Provider 在线配置 + 服务端加密密钥存储
--
-- 依据：`ROUND-2` 三（双模型切换）+ `ADR-0088`（密钥只写不读、加密落库）。
--
-- 要解决的问题：
--   1. 用户需要在助手窗口里**真实切换**本地模型 / DeepSeek API，因此云端 Provider
--      必须能在运行期配置，而不是只能靠启动参数；
--   2. DeepSeek 需要 API Key。Key 不能进前端、不能进日志、不能进 localStorage，
--      也不能在配置页被"读回来"——否则一次管理员账号失陷就升级为全部凭据失陷。
--
-- 为什么新增表而不是复用 sys_config：
--   `sys_config` 的定位是"改了立刻生效的**非敏感**运行参数"，其服务层对
--   password/secret/token/apikey 等键名做了硬拒绝（`ConfigCenterService.SECRET_HINTS`）。
--   把密钥塞进同一张表会让那条硬拒绝失效，等于自己拆掉已有的安全边界。
--
-- 为什么密钥单独一张表：
--   `ai_provider` 会被普通查询读（配置页、状态卡片）；把密文放在同一行，
--   任何一次"SELECT *"都可能把密文带进日志或审计快照。分表后，
--   只有 `SecretVault` 会碰 `sys_secret`，读取路径唯一。
--
-- 范围纪律：
--   · 只新增 2 张表，**不改 V1~V18 任何一行**，不动既有触发器；
--   · 不写入任何真实凭据（本文件可入库、可评审）；种子行只建"未配置"的空壳；
--   · 预算与限额**不在此表**：沿用 `sys_config` 里已有的
--     `assistant.limits.*` 键（同一件事只有一个真相源）。
-- ============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 1) sys_secret —— 只写不读的密钥保险箱
--
-- `cipher_text` 格式：`v1:` + Base64(IV(12B) || 密文 || GCM tag(16B))
--   · 算法 AES-256-GCM，AAD = secret_name（防止把 A 密钥的密文贴到 B 名下仍能解开）；
--   · 主密钥来自 `WXXM_SECRET_MASTER_KEY`（Base64 32 字节）或本机密钥文件，
--     **永不入库**；
--   · `key_hint` 只存掩码（如 `sk-…3f9a`），用于让管理员确认"填的是哪一把"，
--     不构成可用的凭据片段。
-- ---------------------------------------------------------------------------
CREATE TABLE sys_secret (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT           COMMENT '主键',
  secret_name VARCHAR(64)     NOT NULL                          COMMENT '密钥名（如 ai.deepseek.api-key）',
  cipher_text VARCHAR(1024)   NOT NULL                          COMMENT 'v1:Base64(IV||CT||TAG)',
  key_hint    VARCHAR(32)         NULL                          COMMENT '掩码提示（不可用于调用）',
  created_by  VARCHAR(64)     NOT NULL                          COMMENT '创建人',
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  updated_by  VARCHAR(64)     NOT NULL                          COMMENT '最后修改人',
  updated_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_ss_name (secret_name),
  CONSTRAINT ck_ss_name CHECK (CHAR_LENGTH(secret_name) >= 3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='服务端加密密钥（只写不读；明文永不出库）';

-- ---------------------------------------------------------------------------
-- 2) ai_provider —— 可在线修改的推理 Provider 配置
--
-- 只放"改了立刻生效"的字段：地址、模型、启用开关、密钥引用。
-- 超时/上下文窗口/结构化输出档位仍来自 `AssistantProperties`（部署级参数，
-- 改它们要重启，不适合放进"点一下就好"的页面）。
--
-- `provider_kind` 决定它出现在切换控件的哪一侧：
--   LOCAL = 本机 Ollama（不出网）；CLOUD = OpenAI 兼容云服务（数据出网，需脱敏+授权+预算）。
-- ---------------------------------------------------------------------------
CREATE TABLE ai_provider (
  id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT        COMMENT '主键',
  provider_code  VARCHAR(32)     NOT NULL                       COMMENT '稳定标识（ollama / deepseek）',
  provider_kind  VARCHAR(8)      NOT NULL                       COMMENT 'LOCAL / CLOUD',
  display_name   VARCHAR(64)     NOT NULL                       COMMENT '界面显示名',
  base_url       VARCHAR(255)    NOT NULL                       COMMENT '服务根地址',
  model          VARCHAR(128)    NOT NULL                       COMMENT '当前默认模型',
  model_options  VARCHAR(512)        NULL                       COMMENT '候选模型（逗号分隔；可由"刷新模型"回填）',
  structured_output VARCHAR(16)  NOT NULL DEFAULT 'none'         COMMENT '结构化输出档位：json_schema / json_object / none',
  enabled        TINYINT         NOT NULL DEFAULT 0             COMMENT '是否对用户开放（0 否 / 1 是）',
  secret_name    VARCHAR(64)         NULL                       COMMENT 'API Key 在 sys_secret 中的名字；本地 Provider 为 NULL',
  row_version    INT             NOT NULL DEFAULT 0             COMMENT '乐观锁版本（每次写 +1）',
  created_by     VARCHAR(64)     NOT NULL                       COMMENT '创建人',
  created_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  updated_by     VARCHAR(64)     NOT NULL                       COMMENT '最后修改人',
  updated_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_ap_code (provider_code),
  CONSTRAINT ck_ap_kind CHECK (provider_kind IN ('LOCAL', 'CLOUD')),
  CONSTRAINT ck_ap_enabled CHECK (enabled IN (0, 1)),
  CONSTRAINT ck_ap_structured CHECK (structured_output IN ('json_schema', 'json_object', 'none'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='AI Provider 在线配置（不含密钥本体）';

-- 种子：两条空壳行，云端 `enabled=0`。
-- 模型名以 DeepSeek 官方《模型 & 价格》页为准（2026-11 核对）：
--   可用模型只有 `deepseek-flash`（默认，支持 JSON 输出）与 `deepseek-v4-pro`；
--   旧名 `deepseek-chat` / `deepseek-reasoner` 已于 2026-07-24 下线，**不得**再写进种子。
--   DeepSeek 的 JSON 输出只保证"是 JSON 对象"，不保证严格 schema → 档位取 `json_object`，
--   结构校验仍由上层做（与服务端既有口径一致：Provider 不解析业务 JSON）。
INSERT INTO ai_provider (provider_code, provider_kind, display_name, base_url, model, model_options, structured_output, enabled, secret_name, created_by, updated_by)
VALUES
  ('ollama',   'LOCAL', '本地模型 · Ollama', 'http://127.0.0.1:11434', 'qwen3:4b-instruct', NULL,
   'none', 1, NULL, 'system', 'system'),
  ('deepseek', 'CLOUD', 'DeepSeek API',      'https://api.deepseek.com', 'deepseek-flash',
   'deepseek-flash,deepseek-v4-pro', 'json_object', 0, 'ai.deepseek.api-key', 'system', 'system');

-- ---------------------------------------------------------------------------
-- 3) RBAC：AI 配置读写（2 个权限点，只授予 ADMIN）
--
-- 权限点落在 `sys_menu`（`perm_code` + `menu_type=3` = 仅权限、无独立路由），
-- 与 V16 完全同构；id 47/48 在本迁移之前未被占用。
-- 不新建角色、不改已有角色的权限集合。
-- ---------------------------------------------------------------------------
INSERT INTO sys_menu (id, parent_id, name, path, perm_code, menu_type, sort_no, status, created_by, updated_by)
VALUES
  (47, 106, 'AI 配置查看', NULL, 'sys:ai:read',  3, 6, 1, 'v19', 'v19'),
  (48, 106, 'AI 配置修改', NULL, 'sys:ai:write', 3, 7, 1, 'v19', 'v19')
ON DUPLICATE KEY UPDATE
  parent_id = VALUES(parent_id), name = VALUES(name), perm_code = VALUES(perm_code),
  menu_type = VALUES(menu_type), sort_no = VALUES(sort_no), status = VALUES(status),
  updated_by = 'v19';

INSERT INTO sys_role_menu (role_id, menu_id, created_by, updated_by)
SELECT r.id, m.id, 'v19', 'v19'
  FROM sys_role r
  JOIN sys_menu m ON m.perm_code IN ('sys:ai:read', 'sys:ai:write')
 WHERE r.code = 'ADMIN'
   AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id = r.id AND rm.menu_id = m.id);

-- ---------------------------------------------------------------------------
-- 4) 后置断言（fail-loud）
-- ---------------------------------------------------------------------------
CREATE TEMPORARY TABLE t_assert_v19_post (name VARCHAR(64) NOT NULL, actual INT NOT NULL,
  expected INT NOT NULL, CONSTRAINT ck_assert_v19_post CHECK (actual = expected));
INSERT INTO t_assert_v19_post (name, actual, expected) VALUES
  ('sys_secret', (SELECT COUNT(*) FROM information_schema.TABLES
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_secret'), 1),
  ('ai_provider', (SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_provider'), 1),
  ('ai_provider_rows', (SELECT COUNT(*) FROM ai_provider), 2),
  ('ai_provider_deepseek_model', (SELECT COUNT(*) FROM ai_provider
                                   WHERE provider_code = 'deepseek' AND model = 'deepseek-flash'), 1),
  ('ai_perm_codes', (SELECT COUNT(*) FROM sys_menu
                      WHERE perm_code IN ('sys:ai:read', 'sys:ai:write')), 2),
  ('ai_perm_admin', (SELECT COUNT(*) FROM sys_role_menu rm
                       JOIN sys_role r ON r.id = rm.role_id
                       JOIN sys_menu m ON m.id = rm.menu_id
                      WHERE r.code = 'ADMIN' AND m.perm_code IN ('sys:ai:read', 'sys:ai:write')), 2);

