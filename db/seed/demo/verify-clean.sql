-- T-P207 清理后基线查询（输出与 verify-clean-expected.tsv 比对）
SELECT 'customers', COUNT(*) FROM customer WHERE remark LIKE 'DEMO:DM-SEED%';
SELECT 'devices', COUNT(*) FROM device WHERE sn LIKE 'DM-SN-%';
SELECT 'orders', COUNT(*) FROM repair_order WHERE order_no LIKE 'DM2026%';
SELECT 'quotes', COUNT(*) FROM quote_version
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');
SELECT 'quote_items', COUNT(*) FROM quote_item
 WHERE quote_version_id IN (SELECT id FROM quote_version
                             WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%'));
SELECT 'quote_item_orphans', COUNT(*)
  FROM quote_item qi LEFT JOIN quote_version qv ON qv.id = qi.quote_version_id
 WHERE qv.id IS NULL;
SELECT 'reports', COUNT(*) FROM report_version
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');
SELECT 'stock_txns', COUNT(*) FROM part_stock_txn WHERE biz_key LIKE '%:DMSEED%';
SELECT 'part_usage', COUNT(*) FROM part_usage
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');
SELECT 'logs', COUNT(*) FROM order_status_log
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');
SELECT 'stock', part_id, qty_on_hand, qty_reserved FROM part_stock
 WHERE branch_id = 1 AND part_id IN (1,2,3) ORDER BY part_id;
