-- =============================================================================
-- duplicate-active-orders.sql · 同一设备多张活动工单审计（ADR-0090 / R115）
-- -----------------------------------------------------------------------------
-- 用途：在启用校验、或未来上"生成列 + 唯一索引"之前，先看清楚历史数据里到底有几处冲突。
-- 只读脚本：不 UPDATE、不 DELETE。
--
-- 运行（示例）：
--   mysql -h127.0.0.1 -u<user> -p <db> < db/verify/duplicate-active-orders.sql
--
-- 活动工单口径：status NOT IN (70, 80)（70 已交付 / 80 已取消 为终态）。
-- =============================================================================

-- ① 汇总：有多少台设备存在多张活动工单
SELECT 'SUMMARY' AS section,
       COUNT(*) AS conflict_devices,
       SUM(cnt) AS active_orders_in_conflict
FROM (
  SELECT device_id, COUNT(*) AS cnt
  FROM repair_order
  WHERE status NOT IN (70, 80)
  GROUP BY device_id
  HAVING cnt > 1
) t;

-- ② 明细：逐台列出冲突设备与其活动工单（含状态、客户、设备、创建时间）
SELECT 'DETAIL' AS section,
       o.device_id,
       o.id           AS order_id,
       o.order_no,
       o.status       AS status_code,
       o.customer_id,
       d.sn           AS device_sn,
       d.brand,
       d.model,
       o.created_at,
       o.created_by
FROM repair_order o
JOIN device d ON d.id = o.device_id
WHERE o.status NOT IN (70, 80)
  AND o.device_id IN (
    SELECT device_id FROM (
      SELECT device_id, COUNT(*) AS cnt
      FROM repair_order
      WHERE status NOT IN (70, 80)
      GROUP BY device_id
      HAVING cnt > 1
    ) x
  )
ORDER BY o.device_id, o.id;

-- ③ 影响面：冲突设备上是否存在配件预留 / 已确认报价（撤单前必须先看这张表）
SELECT 'IMPACT' AS section,
       o.device_id,
       o.id                                   AS order_id,
       o.order_no,
       o.status                               AS status_code,
       o.quote_status,
       (SELECT COUNT(*) FROM part_usage pu WHERE pu.order_id = o.id)  AS part_usage_rows,
       (SELECT COUNT(*) FROM quote_version qv WHERE qv.order_id = o.id) AS quote_versions
FROM repair_order o
WHERE o.status NOT IN (70, 80)
  AND o.device_id IN (
    SELECT device_id FROM (
      SELECT device_id, COUNT(*) AS cnt
      FROM repair_order
      WHERE status NOT IN (70, 80)
      GROUP BY device_id
      HAVING cnt > 1
    ) y
  )
ORDER BY o.device_id, o.id;

-- ④ 同 SN 但被登记成多台设备（设备身份层的问题，与活动工单不同源）
SELECT 'SN_DUP' AS section, UPPER(TRIM(sn)) AS sn_norm, COUNT(*) AS device_rows,
       GROUP_CONCAT(id ORDER BY id) AS device_ids
FROM device
WHERE deleted_at IS NULL
GROUP BY sn_norm
HAVING device_rows > 1;

-- 说明：
--   ② 的每一行都要人工判定：是"重复录入"还是"确实同时送修两台"。
--   前者走正式撤单（CANCEL_DIAGNOSING / REFUSE_REPAIR，取消原因码 2「重复报修」），
--   后者应修正 device 档案；两种情况都必须留 order_status_log，禁止直接 UPDATE status。
