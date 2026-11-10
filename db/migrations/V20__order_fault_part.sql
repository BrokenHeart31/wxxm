-- ============================================================================
-- V20: 工单故障部件（3D 部件 ↔ 业务数据的关联点）
--
-- 依据：`ROUND-2` / 2.1 业务关联 —— "维修人员记录故障时，也可以直接选择 3D 部件作为故障位置"。
--
-- 为什么必须落库而不是只存在前端：
--   如果"故障部件"只是页面上的高亮，刷新即丢、换人不见、交付时无法复核，
--   那 3D 模型就仍然只是装饰。落库后它可以被：诊断引用、质检复核、交付报告引用、售后追溯。
--
-- 为什么用 `part_id` 字符串而不是外键到配件表：
--   3D 结构部件（屏幕总成 / 主板 / 电池…）与库存配件（part.code）不是同一套编码：
--   前者是设备结构语义，后者是可售物料。强行合并会导致"为了建一个部件而先建一条库存记录"。
--   本表只保存结构部件标识与当时的中文名（快照），避免模型目录改名后历史记录读不懂。
--
-- 范围纪律：只新增 1 张表，不改 V1~V19；不写任何业务数据。
-- ============================================================================

SET NAMES utf8mb4;

CREATE TABLE order_fault_part (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT            COMMENT '主键',
  order_id    BIGINT UNSIGNED NOT NULL                           COMMENT '工单 id',
  part_id     VARCHAR(64)     NOT NULL                           COMMENT '3D 结构部件标识（稳定 ID）',
  part_name   VARCHAR(64)     NOT NULL                           COMMENT '部件名快照（目录改名后历史仍可读）',
  device_kind VARCHAR(16)     NOT NULL                           COMMENT '设备形态：LAPTOP / PHONE / TABLET',
  note        VARCHAR(200)         NULL                          COMMENT '补充说明（现象/位置）',
  created_by  VARCHAR(64)     NOT NULL                           COMMENT '标记人',
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '标记时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_ofp_order_part (order_id, part_id),
  KEY idx_ofp_order (order_id),
  CONSTRAINT ck_ofp_kind CHECK (device_kind IN ('LAPTOP', 'PHONE', 'TABLET'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='工单故障部件（结构部件与业务记录的关联）';

CREATE TEMPORARY TABLE t_assert_v20_post (name VARCHAR(64) NOT NULL, actual INT NOT NULL,
  expected INT NOT NULL, CONSTRAINT ck_assert_v20_post CHECK (actual = expected));
INSERT INTO t_assert_v20_post (name, actual, expected) VALUES
  ('order_fault_part', (SELECT COUNT(*) FROM information_schema.TABLES
                         WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'order_fault_part'), 1),
  ('ofp_unique', (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'order_fault_part'
                     AND INDEX_NAME = 'uk_ofp_order_part'), 1);
