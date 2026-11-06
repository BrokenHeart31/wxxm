-- ============================================================================
-- V16: 系统管理中心 —— 审计落库 + 登录痕迹 + 系统管理权限点
--
-- 依据：P6 第一轮任务书（系统管理中心与七角色账户体系）、ADR-0080（系统管理权限模型）
--
-- 范围纪律：
--   · 只新增：1 张表（sys_audit_log）、2 列（sys_user 登录痕迹）、6 个权限点 + 对应菜单/授权；
--   · **不改 V1~V15**，不动既有 7 个触发器，不改任何业务表结构；
--   · 审计表只追加：用 2 个 BEFORE UPDATE/DELETE 触发器冻结（与 V4/V6/V7 同一套不可变口径）；
--   · 不存口令、Token、API Key、完整 Prompt、客户敏感字段（由应用层 AuditSanitizer 保证，见 ADR-0080）。
--
-- 为什么需要 sys_audit_log（而不是继续只写日志文件）：
--   4.5 节要求管理员能按"操作人 / 角色 / 时间 / 类型 / 目标 / 结果 / TraceId / 网点"检索。
--   日志文件无法支撑带筛选的分页查询，也无法证明"记录未被篡改"。
--   既有 `wxxm.audit` 日志保留（双写），本表只承载"可查询的那一份"。
-- ============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 1) sys_user：最后登录痕迹（4.1 "查看账号状态和最后登录信息"）
-- ---------------------------------------------------------------------------
ALTER TABLE sys_user
  ADD COLUMN last_login_at DATETIME(3) NULL COMMENT '最近一次登录成功时间',
  ADD COLUMN last_login_ip VARCHAR(64) NULL COMMENT '最近一次登录来源 IP（仅审计用途）';

-- ---------------------------------------------------------------------------
-- 2) sys_audit_log：可查询的操作审计（只追加）
--
--   · actor 一律服务端判定（username / STAFF:<id> / system），从不采信客户端；
--   · actor_roles 记录"动作发生时的角色快照"，角色后来变更不影响历史事实；
--   · detail_json 只放白名单字段（AuditSanitizer），不含口令 / Token / 密钥 / 客户明细；
--   · trace_id 与日志中的 traceId 同源，便于把页面记录与文件日志对齐。
-- ---------------------------------------------------------------------------
CREATE TABLE sys_audit_log (
  id           BIGINT       NOT NULL AUTO_INCREMENT                     COMMENT '主键',
  occurred_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3)       COMMENT '发生时间',
  actor        VARCHAR(64)  NOT NULL                                    COMMENT '操作人（username / STAFF:<id> / system）',
  actor_roles  VARCHAR(120) NULL     DEFAULT NULL                       COMMENT '动作发生时的角色快照（逗号分隔）',
  action       VARCHAR(64)  NOT NULL                                    COMMENT '动作码，如 sys.user.create',
  target_type  VARCHAR(32)  NULL     DEFAULT NULL                       COMMENT '目标类型：USER/ROLE/BRANCH/CONFIG/SESSION',
  target_id    VARCHAR(64)  NULL     DEFAULT NULL                       COMMENT '目标标识（用户名 / 角色码 / 网点 id）',
  branch_id    BIGINT       NULL     DEFAULT NULL                       COMMENT '动作发生的网点上下文',
  result       VARCHAR(16)  NOT NULL DEFAULT 'OK'                       COMMENT 'OK / DENIED / FAILED',
  trace_id     VARCHAR(64)  NULL     DEFAULT NULL                       COMMENT '链路标识（与日志 traceId 同源）',
  ip           VARCHAR(64)  NULL     DEFAULT NULL                       COMMENT '来源 IP',
  detail_json  JSON         NULL     DEFAULT NULL                       COMMENT '附加字段（白名单、已脱敏）',
  PRIMARY KEY (id),
  KEY idx_sal_time (occurred_at),
  KEY idx_sal_actor (actor, occurred_at),
  KEY idx_sal_action (action, occurred_at),
  KEY idx_sal_target (target_type, target_id),
  CONSTRAINT ck_sal_result CHECK (result IN ('OK','DENIED','FAILED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='系统操作审计（只追加）';

-- 只追加：任何 UPDATE / DELETE 一律拒绝（含 DBA 误操作，需先显式 DROP TRIGGER）
DELIMITER $$
CREATE TRIGGER trg_sys_audit_log_bu
BEFORE UPDATE ON sys_audit_log
FOR EACH ROW
BEGIN
  SIGNAL SQLSTATE '45000'
    SET MESSAGE_TEXT = 'sys_audit_log is append-only: UPDATE is not allowed';
END$$
DELIMITER ;

DELIMITER $$
CREATE TRIGGER trg_sys_audit_log_bd
BEFORE DELETE ON sys_audit_log
FOR EACH ROW
BEGIN
  SIGNAL SQLSTATE '45000'
    SET MESSAGE_TEXT = 'sys_audit_log is append-only: DELETE is not allowed';
END$$
DELIMITER ;

-- ---------------------------------------------------------------------------
-- 3) 系统管理权限点（6 个）
--
--   拆分口径：读 / 写分离，审计与配置单独成码 —— 便于将来把"只读运营"角色
--   （如 MGR 看本网点审计）单独授权，而**不必**授予账户写权限。
--   本轮只授予 ADMIN；其它角色的授予必须走 ADR 评审（高危权限）。
-- ---------------------------------------------------------------------------
INSERT INTO sys_menu (id, parent_id, name, path, perm_code, menu_type, sort_no, status, created_by, updated_by)
VALUES
  (106, NULL,  '系统管理',     NULL,                 NULL,              1, 90, 1, 'v16', 'v16'),
  (38,  106,  '员工账户',     '/system/users',      'sys:user:read',   2,  1, 1, 'v16', 'v16'),
  (39,  106,  '账户维护',     NULL,                 'sys:user:write',  3,  2, 1, 'v16', 'v16'),
  (40,  106,  '角色与权限',   '/system/roles',      'sys:role:read',   2,  2, 1, 'v16', 'v16'),
  (41,  106,  '网点管理',     '/system/branches',   'sys:branch:read', 2,  3, 1, 'v16', 'v16'),
  (42,  106,  '操作审计',     '/system/audit',      'sys:audit:read',  2,  4, 1, 'v16', 'v16'),
  (43,  106,  '系统配置',     '/system/config',     'sys:config:read', 2,  5, 1, 'v16', 'v16')
ON DUPLICATE KEY UPDATE
  parent_id = VALUES(parent_id), name = VALUES(name), path = VALUES(path),
  menu_type = VALUES(menu_type), sort_no = VALUES(sort_no), status = VALUES(status),
  updated_by = 'v16';

INSERT INTO sys_role_menu (role_id, menu_id, created_by, updated_by)
SELECT r.id, m.id, 'v16', 'v16'
  FROM sys_role r
  JOIN sys_menu m ON m.perm_code IN ('sys:user:read','sys:user:write','sys:role:read',
                                     'sys:branch:read','sys:audit:read','sys:config:read')
 WHERE r.code = 'ADMIN'
   AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id = r.id AND rm.menu_id = m.id);

-- ---------------------------------------------------------------------------
-- 4) 后置断言（fail-loud）
-- ---------------------------------------------------------------------------
CREATE TEMPORARY TABLE t_assert_v16_post (name VARCHAR(64) NOT NULL, actual INT NOT NULL,
  expected INT NOT NULL, CONSTRAINT ck_assert_v16_post CHECK (actual = expected));
INSERT INTO t_assert_v16_post (name, actual, expected) VALUES
  ('sys_audit_log', (SELECT COUNT(*) FROM information_schema.TABLES
                      WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_audit_log'), 1),
  ('sys_user_login_cols', (SELECT COUNT(*) FROM information_schema.COLUMNS
                            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_user'
                              AND COLUMN_NAME IN ('last_login_at','last_login_ip')), 2),
  ('audit_triggers', (SELECT COUNT(*) FROM information_schema.TRIGGERS
                       WHERE TRIGGER_SCHEMA = DATABASE() AND EVENT_OBJECT_TABLE = 'sys_audit_log'), 2),
  ('sys_perm_codes', (SELECT COUNT(*) FROM sys_menu
                       WHERE perm_code IN ('sys:user:read','sys:user:write','sys:role:read',
                                           'sys:branch:read','sys:audit:read','sys:config:read')), 6),
  ('admin_sys_grants', (SELECT COUNT(*) FROM sys_role_menu rm
                         JOIN sys_role r ON r.id = rm.role_id
                         JOIN sys_menu m ON m.id = rm.menu_id
                        WHERE r.code = 'ADMIN'
                          AND m.perm_code LIKE 'sys:%'), 6),
  ('sys_menu_total', (SELECT COUNT(*) FROM sys_menu), 49),
  ('sys_role_menu_total', (SELECT COUNT(*) FROM sys_role_menu), 130);
DROP TEMPORARY TABLE t_assert_v16_post;
