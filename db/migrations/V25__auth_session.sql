-- 员工会话独立撤销与刷新轮换（ADR-0097）
CREATE TABLE sys_auth_session (
  id BIGINT NOT NULL AUTO_INCREMENT,
  sid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  user_id BIGINT NOT NULL COMMENT 'sys_user.id（逻辑关联）',
  refresh_jti CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  expires_at DATETIME(3) NOT NULL,
  revoked_at DATETIME(3) NULL,
  created_by VARCHAR(64) NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_by VARCHAR(64) NOT NULL,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_auth_session_sid (sid),
  KEY idx_auth_session_user (user_id, revoked_at),
  KEY idx_auth_session_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='员工登录会话；不存令牌原文';

SELECT COUNT(*) AS should_be_1 FROM information_schema.tables
 WHERE table_schema = DATABASE() AND table_name = 'sys_auth_session';
