-- T-P207 演示数据验收查询（输出与 verify-expected.tsv 逐行比对）
-- 只读；全部以业务键 DM2026* 限定范围，不依赖自增 id 区间。
SELECT 'customers', COUNT(*) FROM customer WHERE phone LIKE '1550000000%';
SELECT 'devices', COUNT(*) FROM device WHERE sn LIKE 'DM-SN-%';
SELECT 'orders', COUNT(*) FROM repair_order WHERE order_no LIKE 'DM2026%';
SELECT 'status', status, COUNT(*) FROM repair_order WHERE order_no LIKE 'DM2026%'
 GROUP BY status ORDER BY 2;
SELECT 'diagnoses', COUNT(*) FROM diagnosis_revision
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');
SELECT 'quotes', COUNT(*) FROM quote_version
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');
SELECT 'quote_items', COUNT(*) FROM quote_item
 WHERE quote_version_id IN (SELECT id FROM quote_version
                             WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%'));
SELECT 'qc_checks', COUNT(*) FROM qc_check
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');
SELECT 'qc_items', COUNT(*) FROM qc_item
 WHERE qc_check_id IN (SELECT id FROM qc_check
                        WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%'));
SELECT 'reports_draft', COUNT(*) FROM report_version
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%') AND status = 1;
SELECT 'approvals', COUNT(*) FROM approval_record WHERE id = 8700010;
SELECT 'attachments', COUNT(*) FROM attachment WHERE id IN (8800007, 8800010);
SELECT 'stock_txns', COUNT(*) FROM part_stock_txn WHERE biz_key LIKE '%:DMSEED%';
SELECT 'part_usage', COUNT(*) FROM part_usage
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');
SELECT 'logs', COUNT(*) FROM order_status_log
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');
SELECT 'stock', p.part_id, p.qty_on_hand, p.qty_reserved FROM part_stock p
 WHERE p.branch_id = 1 AND p.part_id IN (1,2,3) ORDER BY p.part_id;
SELECT 'outstanding', o.order_no, t.part_id, t.outstanding
  FROM (SELECT order_id, part_id,
               SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END) AS outstanding
          FROM part_stock_txn
         WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%')
         GROUP BY order_id, part_id
        HAVING outstanding > 0) t
  JOIN repair_order o ON o.id = t.order_id
 ORDER BY o.order_no, t.part_id;
SELECT 'report_hash_len', LENGTH(content_hash) FROM report_version WHERE report_no = 'WG20261020000001';
SELECT 'quote_hash_len', MIN(LENGTH(snapshot_hash)), MAX(LENGTH(snapshot_hash)) FROM quote_version
 WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%');
SELECT 'last_log_matches_status', COUNT(*) FROM repair_order o
 WHERE o.order_no LIKE 'DM2026%'
   AND o.status <> (SELECT l.to_status FROM order_status_log l
                     WHERE l.order_id = o.id ORDER BY l.operated_at DESC, l.id DESC LIMIT 1);
