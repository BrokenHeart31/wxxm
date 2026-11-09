-- ============================================================================
-- V18: 全局单号计数器 + 员工行版本
--
-- 依据：
--   · `ADR-0084`（单号计数器必须全局唯一）：修 P6 四轮发现的"第二网点当天建单必失败"；
--   · `ADR-0085`（系统管理并发保护用独立 row_version，不复用 auth_version）。
--
-- 范围纪律：
--   · 只新增 1 张表（`order_seq`）+ 1 个列（`sys_user.row_version`）；
--   · **不改 V1~V17 任何一行**；不动既有 11 个触发器；不改任何业务表结构；
--   · `branch.seq_date` / `branch.seq_value` 保留但**不再使用**（不 DROP：V1 的列属于历史结构，
--     删列会让"回滚到 V17"失败；保留空置列的成本远低于破坏可回滚性）。
--
-- 为什么必须换计数器（缺陷复现）：
--   `repair_order.order_no` 有**全局**唯一键 `uk_ro_order_no`，而原实现按网点发号
--   （`UPDATE branch SET seq_value = ... WHERE id = :branchId`）。两个网点在同一天各自从 1 开始，
--   必然撞号 → 第二张单 `Duplicate entry ... for key 'uk_ro_order_no'` → HTTP 500。
--   这不是并发竞争，是**设计冲突**：单号空间全局唯一，计数器却是网点局部的。
--
-- 为什么用独立表而不是继续用 branch 行：
--   `branch.seq_value` 的语义是"该网点今天发到第几号"，与"全局第几号"根本不是一回事；
--   继续借用只会让下一个人再次误读。单独一张按天一行的小表，语义直白、行锁即互斥、
--   且不影响任何已有结构。
-- ============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 1) order_seq —— 单号计数器（每天一行；WX / WG / SH 共用，靠前缀区分）
-- ---------------------------------------------------------------------------
CREATE TABLE order_seq (
  seq_date   DATE        NOT NULL                                   COMMENT '业务日（按服务器日期，跨日自动从 1 开始）',
  seq_value  INT         NOT NULL                                   COMMENT '当日已发出的最大序号',
  created_by VARCHAR(64) NOT NULL                                   COMMENT '创建人（发号动作的操作者）',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)      COMMENT '创建时间',
  updated_by VARCHAR(64) NOT NULL                                   COMMENT '最后发号人',
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)      COMMENT '最后发号时间',
  PRIMARY KEY (seq_date),
  CONSTRAINT ck_order_seq_value CHECK (seq_value >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='全局单号计数器（WX/WG/SH 共用）';

-- 回填：把"今天已经用掉的号"接到全局计数器上，避免升级后第一张单撞历史号。
-- 只回填当天：计数器按天重置，历史日期的行没有意义（也不需要为它们建行）。
INSERT INTO order_seq (seq_date, seq_value, created_by, updated_by)
SELECT CURDATE(),
       GREATEST(COALESCE(MAX(t.n), 0), 1),
       'v18', 'v18'
  FROM (
        SELECT CAST(SUBSTRING(order_no, 11) AS UNSIGNED) AS n
          FROM repair_order
         WHERE order_no LIKE CONCAT('WX', DATE_FORMAT(CURDATE(), '%Y%m%d'), '%')
        UNION ALL
        SELECT CAST(SUBSTRING(report_no, 11) AS UNSIGNED) AS n
          FROM report_version
         WHERE report_no LIKE CONCAT('WG', DATE_FORMAT(CURDATE(), '%Y%m%d'), '%')
        UNION ALL
        SELECT CAST(SUBSTRING(case_no, 11) AS UNSIGNED) AS n
          FROM after_sales_case
         WHERE case_no LIKE CONCAT('SH', DATE_FORMAT(CURDATE(), '%Y%m%d'), '%')
       ) t
ON DUPLICATE KEY UPDATE seq_value = GREATEST(order_seq.seq_value, VALUES(seq_value));

-- ---------------------------------------------------------------------------
-- 2) sys_user.row_version —— 员工可变状态的行版本
--
--   与 `auth_version` 分工（ADR-0085）：
--     · auth_version = **授权代次**，只增不减，变更即让令牌失效（安全语义）；
--     · row_version  = **行版本**，用于 expectedVersion 乐观并发（一致性语义）。
--   两者刻意分开：把"检测到别人先改了"做成"把对方踢下线"是错误的降级；
--   反过来，用 row_version 代替 auth_version 则会让旧令牌继续有效。
-- ---------------------------------------------------------------------------
ALTER TABLE sys_user
  ADD COLUMN row_version BIGINT NOT NULL DEFAULT 0
    COMMENT '行版本：资料/角色/状态/口令变更时 +1，与 expectedVersion 比对，不符即 409';

-- ---------------------------------------------------------------------------
-- 3) 后置断言（fail-loud）
-- ---------------------------------------------------------------------------
CREATE TEMPORARY TABLE t_assert_v18_post (name VARCHAR(64) NOT NULL, actual INT NOT NULL,
  expected INT NOT NULL, CONSTRAINT ck_assert_v18_post CHECK (actual = expected));
INSERT INTO t_assert_v18_post (name, actual, expected) VALUES
  ('order_seq_table', (SELECT COUNT(*) FROM information_schema.TABLES
                        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'order_seq'), 1),
  ('order_seq_pk', (SELECT COUNT(*) FROM information_schema.STATISTICS
                     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'order_seq'
                       AND INDEX_NAME = 'PRIMARY' AND NON_UNIQUE = 0), 1),
  ('sys_user_row_version', (SELECT COUNT(*) FROM information_schema.COLUMNS
                             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_user'
                               AND COLUMN_NAME = 'row_version'), 1),
  ('today_seq_row', (SELECT COUNT(*) FROM order_seq WHERE seq_date = CURDATE()), 1),
  ('today_seq_positive', (SELECT IF((SELECT seq_value FROM order_seq WHERE seq_date = CURDATE()) >= 1, 1, 0)), 1);
DROP TEMPORARY TABLE t_assert_v18_post;
