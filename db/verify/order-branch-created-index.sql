-- Read-only V20/V21 plan comparison. Set @branch_id and @created_from for the
-- same representative scope on both versions before sourcing this file.
SELECT DATABASE() AS audited_schema, @@port AS audited_port;

SET @branch_id = COALESCE(@branch_id, 1);
SET @created_from = COALESCE(@created_from, CURRENT_DATE());

SELECT index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS key_columns,
       MIN(non_unique) AS non_unique, MIN(is_visible) AS is_visible
  FROM information_schema.statistics
 WHERE table_schema = DATABASE() AND table_name = 'repair_order'
 GROUP BY index_name
 ORDER BY index_name;

EXPLAIN ANALYZE
SELECT ro.id AS order_id, ro.order_no, ro.status,
       c.name AS customer_name, c.phone AS customer_phone,
       d.brand AS device_brand, d.model AS device_model, d.sn AS device_sn,
       ro.branch_id, ro.created_at, ro.delivered_at, ro.warranty_status
  FROM repair_order ro
  JOIN customer c ON c.id = ro.customer_id
  JOIN device d ON d.id = ro.device_id
 WHERE ro.branch_id = @branch_id AND ro.created_at >= @created_from
 ORDER BY ro.created_at DESC, ro.id DESC
 LIMIT 20;

EXPLAIN ANALYZE
SELECT COUNT(*)
  FROM repair_order
 WHERE branch_id = @branch_id AND created_at >= @created_from;
