SET NAMES utf8mb4;
START TRANSACTION;

INSERT INTO part (code, name, unit, ref_price, status, device_kind, category,
                  compatible_brand, compatible_model, created_by, updated_by)
SELECT seed.code, seed.name, '件', seed.price, 1, seed.kind, seed.category,
       CASE WHEN seed.model IS NOT NULL THEN 'DemoWorks' END, seed.model, 'demo-parts', 'demo-parts'
FROM (
    SELECT 'DEMO-LAPTOP-FAN' AS code, '电脑散热风扇（演示）' AS name, 85.00 AS price,
           'LAPTOP' AS kind, '散热模组' AS category, 'RepairBook 14' AS model
    UNION ALL SELECT 'DEMO-LAPTOP-KEYBOARD', '电脑键盘（演示）', 180.00, 'LAPTOP', '键盘', 'RepairBook 14'
    UNION ALL SELECT 'DEMO-LAPTOP-DISPLAY', '电脑显示屏（演示）', 550.00, 'LAPTOP', '显示组件', 'RepairBook 14'
    UNION ALL SELECT 'DEMO-LAPTOP-POWER', '电脑电源接口（演示）', 55.00, 'LAPTOP', '电源接口', NULL
    UNION ALL SELECT 'DEMO-PHONE-DISPLAY', '手机屏幕总成（演示）', 320.00, 'PHONE', '显示组件', 'Pocket 6'
    UNION ALL SELECT 'DEMO-PHONE-BATTERY', '手机电池（演示）', 120.00, 'PHONE', '电池', 'Pocket 6'
    UNION ALL SELECT 'DEMO-PHONE-CHARGE', '手机充电尾插（演示）', 68.00, 'PHONE', '充电接口', 'Pocket 6'
    UNION ALL SELECT 'DEMO-PHONE-SPEAKER', '手机扬声器（演示）', 60.00, 'PHONE', '扬声器', NULL
    UNION ALL SELECT 'DEMO-TABLET-TOUCH', '平板触控屏（演示）', 230.00, 'TABLET', '触控组件', 'Slate 11'
    UNION ALL SELECT 'DEMO-TABLET-DISPLAY', '平板显示组件（演示）', 460.00, 'TABLET', '显示组件', 'Slate 11'
    UNION ALL SELECT 'DEMO-TABLET-BATTERY', '平板电池（演示）', 185.00, 'TABLET', '电池', 'Slate 11'
    UNION ALL SELECT 'DEMO-TABLET-CHARGE', '平板充电接口（演示）', 80.00, 'TABLET', '充电接口', NULL
) seed
WHERE NOT EXISTS (SELECT 1 FROM part WHERE part.code = seed.code);

INSERT INTO part_stock (part_id, branch_id, qty_on_hand, qty_reserved, version, created_by, updated_by)
SELECT p.id, 1, 10.00, 0.00, 0, 'demo-parts', 'demo-parts'
FROM part p
WHERE p.created_by = 'demo-parts' AND p.deleted_at IS NULL AND p.status = 1
  AND NOT EXISTS (SELECT 1 FROM part_stock s WHERE s.part_id = p.id AND s.branch_id = 1);

COMMIT;
