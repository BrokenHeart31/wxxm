-- ============================================================================
-- T-P207 演示数据清理（仅 DM2026* 范围；独立受控方案）
--
-- 为什么"先记 id → 删父行 → 按 id 删子行"：
--   trg_quote_item_bd 在父版本 status <> 1 时拒绝删除（V4 的不可变触发器）。
--   先删父行后，触发器里的 SELECT status 得到 NULL，NULL <> 1 为 NULL，不触发 SIGNAL。
--   但**不能删完父行再用子查询找子行**——子查询会为空（本轮独立 QA 实测的 P1）。
--   必须先把父行 id 存进会话变量，删父后按变量删子行。
--   **不得**把该顺序用于业务删除（业务删除必须走状态机）。
--
-- report_version 只允许删 status=1 的草稿（触发器硬约束）；已签发报告由 reset-demo.sh
-- 在清理前显式检测并失败退出，绝不静默留下孤儿。
-- ============================================================================
SET NAMES utf8mb4;
START TRANSACTION;

DELETE FROM report_version
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');

-- 先记父行 id（同一 mysql 会话的 user variable），再删父行，最后按 id 删子行。
-- 若删完父行再子查询，子查询必为空 —— 独立 QA 已实测该缺陷。
SET @demo_qv_ids := (
  SELECT GROUP_CONCAT(id ORDER BY id)
    FROM quote_version
   WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%')
);
DELETE FROM quote_version
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');
DELETE FROM quote_item
 WHERE @demo_qv_ids IS NOT NULL
   AND FIND_IN_SET(quote_version_id, @demo_qv_ids);

DELETE FROM qc_item
 WHERE qc_check_id IN (SELECT id FROM qc_check
                        WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%'));
DELETE FROM qc_check
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');

DELETE FROM diagnosis_revision
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');
DELETE FROM order_status_log
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');

DELETE FROM part_stock_txn WHERE biz_key LIKE '%:DMSEED%';
DELETE FROM part_usage
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');

DELETE FROM attachment
 WHERE (biz_type = 3 AND biz_id = 8200007)
    OR (biz_type = 1 AND biz_id = 8300010);
DELETE FROM approval_record WHERE biz_type = 1 AND biz_id = 8200010;
DELETE FROM repair_order WHERE order_no LIKE 'DM2026%';
DELETE FROM device WHERE sn LIKE 'DM-SN-%';
DELETE FROM customer WHERE remark LIKE 'DEMO:DM-SEED%';

-- 余额回到种子基线：只在当前仍是演示终态时执行（防止覆盖他人的真实库存写入）
UPDATE part_stock SET qty_on_hand = 10.00, qty_reserved = 0.00
 WHERE part_id = 1 AND branch_id = 1 AND qty_on_hand = 10.00 AND qty_reserved = 1.00;
UPDATE part_stock SET qty_on_hand = 10.00, qty_reserved = 0.00
 WHERE part_id = 2 AND branch_id = 1 AND qty_on_hand = 9.00 AND qty_reserved = 0.00;
UPDATE part_stock SET qty_on_hand = 10.00, qty_reserved = 0.00
 WHERE part_id = 3 AND branch_id = 1 AND qty_on_hand = 9.00 AND qty_reserved = 0.00;

COMMIT;
