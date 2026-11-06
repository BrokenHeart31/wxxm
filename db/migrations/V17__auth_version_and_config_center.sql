-- ============================================================================
-- V17: 权限版本（在线改授权可失效）+ 配置中心（版本/历史/回滚）
--
-- 依据：P6 二轮任务书 §四（T-P615 在线权限调整）与 §五（T-P616 配置中心化）
-- 决策：ADR-0081（权限版本与强制重认证）、ADR-0082（配置中心边界）
--
-- 范围纪律：
--   · 只新增：2 列（sys_user / sys_role 的 auth_version）、2 张表（sys_config /
--     sys_config_history）、2 个只追加触发器、3 个权限点 + 3 行菜单 + 3 条 ADMIN 授权；
--   · **不改 V1~V16 任何一行**；不动既有 9 个触发器；不改任何业务表结构；
--   · 不新增 device 结构图相关表：设备图谱是**静态版本化前端资源 + 代码配置**，
--     第一版没有后台维护需求（任务书 6.4 明确"不要因为部件多就建表"）。
--
-- 为什么 auth_version 放在 sys_user 与 sys_role 两处（而不是全局单值）：
--   全局单值会让"改 A 角色"把全公司所有人踢下线；两处组合可以做到
--   ① 改某角色授权 → 只影响持有该角色的人；② 调某个员工角色/网点 → 只影响这一个人。
--   令牌里带 `u{userVer}r{roleVer}`，请求时与库内实时值比对（缓存 3s）。
--
-- 为什么 sys_config 不设 sensitive 列：
--   本表**按设计不允许存放任何密钥**（JWT 密钥、数据库口令、模型 API Key、对象存储 Secret）。
--   没有这一列，就不存在"某天有人往里写一条密钥"的入口；配置页的敏感项来自进程环境变量，
--   只展示"已配置/未配置"。
-- ============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 1) 权限版本列
--
--   auth_version 只增不减：任何一次"会改变该主体有效授权"的写操作都必须 +1。
--   语义是"授权的代次"，不是"修改次数"——回滚到旧权限集**也要**再 +1，
--   否则旧令牌会重新变得有效（这正是本机制要防的事）。
-- ---------------------------------------------------------------------------
ALTER TABLE sys_user
  ADD COLUMN auth_version BIGINT NOT NULL DEFAULT 0
    COMMENT '授权代次：角色/网点/状态/口令变更时 +1；与令牌 ver 比对，不符即 401';

ALTER TABLE sys_role
  ADD COLUMN auth_version BIGINT NOT NULL DEFAULT 0
    COMMENT '角色的授权代次：权限集变更时 +1；持有该角色的令牌随即失效';

-- ---------------------------------------------------------------------------
-- 2) sys_config —— 可在线管理的运行期配置
--
--   只允许"改了立刻生效、且不需要重启"的少量配置进入本表。
--   需要重启的（端口、数据源、multipart 上限）与环境凭据一律留在部署文件，
--   页面只读展示——不提供"改了不生效"的假编辑。
-- ---------------------------------------------------------------------------
CREATE TABLE sys_config (
  id               BIGINT       NOT NULL AUTO_INCREMENT                  COMMENT '主键',
  config_key       VARCHAR(100) NOT NULL                                 COMMENT '配置键（与 wxxm.* 属性同名，便于对照）',
  config_group     VARCHAR(32)  NOT NULL                                 COMMENT '分组：ASSISTANT / KNOWLEDGE / ORDER ...',
  label            VARCHAR(100) NOT NULL                                 COMMENT '中文名（页面展示）',
  description      VARCHAR(500) NULL     DEFAULT NULL                    COMMENT '说明与影响面',
  value_type       VARCHAR(16)  NOT NULL                                 COMMENT 'STRING / INT / BOOL / ENUM',
  config_value     VARCHAR(500) NOT NULL                                 COMMENT '当前值（一律字符串存储，读写时按 value_type 校验）',
  default_value    VARCHAR(500) NULL     DEFAULT NULL                    COMMENT '部署默认值（回滚到默认时使用）',
  enum_values      VARCHAR(255) NULL     DEFAULT NULL                    COMMENT 'ENUM 的闭集（逗号分隔）',
  min_value        BIGINT       NULL     DEFAULT NULL                    COMMENT 'INT 下界（含）',
  max_value        BIGINT       NULL     DEFAULT NULL                    COMMENT 'INT 上界（含）',
  restart_required TINYINT      NOT NULL DEFAULT 0                       COMMENT '1 = 改了要重启才生效（页面必须明示）',
  value_version    INT          NOT NULL DEFAULT 1                       COMMENT '值版本：每次成功修改 +1，用于并发保护与回滚定位',
  created_by       VARCHAR(64)  NOT NULL                                 COMMENT '创建人',
  created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)     COMMENT '创建时间',
  updated_by       VARCHAR(64)  NOT NULL                                 COMMENT '最后修改人',
  updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)     COMMENT '最后修改时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_config_key (config_key),
  KEY idx_sys_config_group (config_group, config_key),
  CONSTRAINT ck_sys_config_type CHECK (value_type IN ('STRING','INT','BOOL','ENUM')),
  CONSTRAINT ck_sys_config_bool CHECK (restart_required IN (0,1)),
  CONSTRAINT ck_sys_config_version CHECK (value_version >= 1),
  CONSTRAINT ck_sys_config_range CHECK (min_value IS NULL OR max_value IS NULL OR min_value <= max_value)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='运行期可管理配置（不含任何密钥）';

-- ---------------------------------------------------------------------------
-- 3) sys_config_history —— 只追加的配置变更流水（回滚的依据）
--
--   记 old/new 两侧值与版本，回滚本身也写一行 action=ROLLBACK。
--   UPDATE / DELETE 由触发器拒绝（与 sys_audit_log 同一套不可变口径）。
-- ---------------------------------------------------------------------------
CREATE TABLE sys_config_history (
  id           BIGINT       NOT NULL AUTO_INCREMENT                      COMMENT '主键',
  config_key   VARCHAR(100) NOT NULL                                     COMMENT '配置键',
  action       VARCHAR(16)  NOT NULL                                     COMMENT 'UPDATE / ROLLBACK / RESET',
  old_value    VARCHAR(500) NULL     DEFAULT NULL                        COMMENT '变更前值（首次为 NULL）',
  new_value    VARCHAR(500) NOT NULL                                     COMMENT '变更后值',
  old_version  INT          NULL     DEFAULT NULL                        COMMENT '变更前版本',
  new_version  INT          NOT NULL                                     COMMENT '变更后版本',
  changed_by   VARCHAR(64)  NOT NULL                                     COMMENT '操作人 username',
  changed_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)        COMMENT '变更时间',
  reason       VARCHAR(255) NULL     DEFAULT NULL                        COMMENT '变更原因（可选）',
  trace_id     VARCHAR(64)  NULL     DEFAULT NULL                        COMMENT '链路标识（与日志 traceId 同源）',
  PRIMARY KEY (id),
  KEY idx_sch_key_time (config_key, changed_at),
  KEY idx_sch_actor (changed_by, changed_at),
  CONSTRAINT ck_sch_action CHECK (action IN ('UPDATE','ROLLBACK','RESET'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='配置变更流水（只追加）';

DELIMITER $$
CREATE TRIGGER trg_sys_config_history_bu
BEFORE UPDATE ON sys_config_history
FOR EACH ROW
BEGIN
  SIGNAL SQLSTATE '45000'
    SET MESSAGE_TEXT = 'sys_config_history is append-only: UPDATE is not allowed';
END$$
DELIMITER ;

DELIMITER $$
CREATE TRIGGER trg_sys_config_history_bd
BEFORE DELETE ON sys_config_history
FOR EACH ROW
BEGIN
  SIGNAL SQLSTATE '45000'
    SET MESSAGE_TEXT = 'sys_config_history is append-only: DELETE is not allowed';
END$$
DELIMITER ;

-- ---------------------------------------------------------------------------
-- 4) 权限点：写权限与读权限分离（3 个）
--
--   sys:role:write   —— 在线改角色授权（高危：会改变一批人的有效权限）
--   sys:branch:write —— 网点创建/改名/停用
--   sys:config:write —— 改运行期配置（带审计与回滚）
--   本轮只授予 ADMIN；授予其它角色必须另立 ADR。
-- ---------------------------------------------------------------------------
INSERT INTO sys_menu (id, parent_id, name, path, perm_code, menu_type, sort_no, status, created_by, updated_by)
VALUES
  (44, 106, '角色授权维护', NULL, 'sys:role:write',   3, 6, 1, 'v17', 'v17'),
  (45, 106, '网点维护',     NULL, 'sys:branch:write', 3, 7, 1, 'v17', 'v17'),
  (46, 106, '配置维护',     NULL, 'sys:config:write', 3, 8, 1, 'v17', 'v17')
ON DUPLICATE KEY UPDATE
  parent_id = VALUES(parent_id), name = VALUES(name), menu_type = VALUES(menu_type),
  sort_no = VALUES(sort_no), status = VALUES(status), updated_by = 'v17';

INSERT INTO sys_role_menu (role_id, menu_id, created_by, updated_by)
SELECT r.id, m.id, 'v17', 'v17'
  FROM sys_role r
  JOIN sys_menu m ON m.perm_code IN ('sys:role:write','sys:branch:write','sys:config:write')
 WHERE r.code = 'ADMIN'
   AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id = r.id AND rm.menu_id = m.id);

-- ---------------------------------------------------------------------------
-- 5) 配置种子：5 条，全部 restart_required=0（改了立刻生效）
--
--   值必须与 application.yml 的部署默认值一致；不一致会让"部署默认"与"页面显示"两个真相源打架。
--   预算单位是 micros（1 CNY = 1_000_000），0 = 云端一律拒绝，与 CloudBudgetService 口径一致。
-- ---------------------------------------------------------------------------
INSERT INTO sys_config (config_key, config_group, label, description, value_type, config_value,
                        default_value, enum_values, min_value, max_value, restart_required,
                        value_version, created_by, updated_by)
VALUES
  ('assistant.routing.mode', 'ASSISTANT', '默认路由模式',
   '决定一次生成请求走本地还是云端：LOCAL_ONLY 只本地；CLOUD_ONLY 只云端（未授权/未配置会拒绝）；AUTO 按上下文与降级策略。改后 5 秒内对所有实例生效。',
   'ENUM', 'LOCAL_ONLY', 'LOCAL_ONLY', 'LOCAL_ONLY,CLOUD_ONLY,AUTO', NULL, NULL, 0, 1, 'v17', 'v17'),
  ('assistant.cloud.enabled', 'ASSISTANT', '云端通道总开关',
   '管理员授权开关。关闭时任何路由模式都不会访问云端（即使凭据已配置）。改后 5 秒内生效。',
   'BOOL', 'false', 'false', NULL, NULL, NULL, 0, 1, 'v17', 'v17'),
  ('assistant.limits.daily-cloud-budget-micros', 'ASSISTANT', '云端日预算（micros）',
   '每日云端花费上限，单位 micros（1 元 = 1,000,000）。0 表示不允许云端花费；负数不限额（不建议）。',
   'INT', '0', '0', NULL, -1, 1000000000000, 0, 1, 'v17', 'v17'),
  ('assistant.limits.monthly-cloud-budget-micros', 'ASSISTANT', '云端月预算（micros）',
   '每月云端花费上限，单位 micros。0 表示不允许云端花费；负数不限额（不建议）。',
   'INT', '0', '0', NULL, -1, 1000000000000, 0, 1, 'v17', 'v17'),
  ('assistant.limits.per-user-per-minute', 'ASSISTANT', '单用户每分钟请求上限',
   '同一账号每分钟可发起的助手请求数（进程内滑动窗口，多实例按实例生效）。',
   'INT', '10', '10', NULL, 1, 600, 0, 1, 'v17', 'v17')
ON DUPLICATE KEY UPDATE
  config_group = VALUES(config_group), label = VALUES(label), description = VALUES(description),
  value_type = VALUES(value_type), default_value = VALUES(default_value),
  enum_values = VALUES(enum_values), min_value = VALUES(min_value), max_value = VALUES(max_value),
  restart_required = VALUES(restart_required), updated_by = 'v17';

-- ---------------------------------------------------------------------------
-- 6) 后置断言（fail-loud）
-- ---------------------------------------------------------------------------
CREATE TEMPORARY TABLE t_assert_v17_post (name VARCHAR(64) NOT NULL, actual INT NOT NULL,
  expected INT NOT NULL, CONSTRAINT ck_assert_v17_post CHECK (actual = expected));
INSERT INTO t_assert_v17_post (name, actual, expected) VALUES
  ('auth_version_cols', (SELECT COUNT(*) FROM information_schema.COLUMNS
                          WHERE TABLE_SCHEMA = DATABASE()
                            AND ((TABLE_NAME = 'sys_user' AND COLUMN_NAME = 'auth_version')
                              OR (TABLE_NAME = 'sys_role' AND COLUMN_NAME = 'auth_version'))), 2),
  ('sys_config', (SELECT COUNT(*) FROM information_schema.TABLES
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('sys_config','sys_config_history')), 2),
  ('config_history_triggers', (SELECT COUNT(*) FROM information_schema.TRIGGERS
                                WHERE TRIGGER_SCHEMA = DATABASE()
                                  AND EVENT_OBJECT_TABLE = 'sys_config_history'), 2),
  ('sys_write_perms', (SELECT COUNT(*) FROM sys_menu
                        WHERE perm_code IN ('sys:role:write','sys:branch:write','sys:config:write')), 3),
  ('admin_write_grants', (SELECT COUNT(*) FROM sys_role_menu rm
                           JOIN sys_role r ON r.id = rm.role_id
                           JOIN sys_menu m ON m.id = rm.menu_id
                          WHERE r.code = 'ADMIN'
                            AND m.perm_code IN ('sys:role:write','sys:branch:write','sys:config:write')), 3),
  ('sys_menu_total', (SELECT COUNT(*) FROM sys_menu), 52),
  ('sys_role_menu_total', (SELECT COUNT(*) FROM sys_role_menu), 133),
  ('sys_config_rows', (SELECT COUNT(*) FROM sys_config), 5);
DROP TEMPORARY TABLE t_assert_v17_post;
