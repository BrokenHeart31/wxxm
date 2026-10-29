-- ============================================================================
-- T-P207 可重复演示数据（由 generate_demo_data.py 生成，勿手改）
-- 目标库：wxxm_test；运行身份：wxxm_demo@localhost（逐表授权）
-- 幂等：全部为 INSERT ... SELECT ... WHERE NOT EXISTS；二跑 0 行写入。
-- 范围：客户/设备/工单/诊断/报价/质检/报告草稿/配件流水；使用种子件 1~3。
-- 禁止：UPDATE 工单状态、DELETE 非演示行、TRUNCATE、DDL。
-- ============================================================================

SET NAMES utf8mb4;

START TRANSACTION;

INSERT INTO customer (id, name, phone, type, remark, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8000001, '张伟', '15500000001', 1, 'DEMO:DM-SEED 屏幕碎裂，需更换总成', NULL, 'cs01', 'cs01', '2026-10-18 08:00:00.000', '2026-10-18 08:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM customer WHERE phone = '15500000001');
INSERT INTO customer (id, name, phone, type, remark, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8000002, '李娜', '15500000002', 1, 'DEMO:DM-SEED 电池鼓包，续航异常', NULL, 'cs01', 'cs01', '2026-10-18 08:00:00.000', '2026-10-18 08:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM customer WHERE phone = '15500000002');
INSERT INTO customer (id, name, phone, type, remark, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8000003, '王强', '15500000003', 1, 'DEMO:DM-SEED 进水后无法开机', NULL, 'cs01', 'cs01', '2026-10-18 08:00:00.000', '2026-10-18 08:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM customer WHERE phone = '15500000003');
INSERT INTO customer (id, name, phone, type, remark, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8000004, '陈静', '15500000004', 1, 'DEMO:DM-SEED 屏幕闪烁并出现竖线', NULL, 'cs01', 'cs01', '2026-10-18 08:00:00.000', '2026-10-18 08:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM customer WHERE phone = '15500000004');
INSERT INTO customer (id, name, phone, type, remark, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8000005, '刘洋', '15500000005', 1, 'DEMO:DM-SEED 键盘部分按键失效', NULL, 'cs01', 'cs01', '2026-10-18 08:00:00.000', '2026-10-18 08:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM customer WHERE phone = '15500000005');
INSERT INTO customer (id, name, phone, type, remark, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8000006, '赵敏', '15500000006', 1, 'DEMO:DM-SEED 电池续航骤降', NULL, 'cs01', 'cs01', '2026-10-18 08:00:00.000', '2026-10-18 08:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM customer WHERE phone = '15500000006');
INSERT INTO customer (id, name, phone, type, remark, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8000007, '孙浩', '15500000007', 1, 'DEMO:DM-SEED 充电口接触不良', NULL, 'cs01', 'cs01', '2026-10-18 08:00:00.000', '2026-10-18 08:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM customer WHERE phone = '15500000007');
INSERT INTO customer (id, name, phone, type, remark, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8000008, '周雨', '15500000008', 1, 'DEMO:DM-SEED 主板进液，客户拒绝维修', NULL, 'cs01', 'cs01', '2026-10-18 08:00:00.000', '2026-10-18 08:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM customer WHERE phone = '15500000008');
INSERT INTO device (id, customer_id, brand, model, sn, purchase_date, purchase_channel, warranty_months, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8100001, 8000001, 'Apple', 'iPhone 15 Pro', 'DM-SN-0001', '2025-03-12', '京东自营', 12, NULL, 'cs01', 'cs01', '2026-10-18 08:05:00.000', '2026-10-18 08:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM device WHERE sn = 'DM-SN-0001');
INSERT INTO device (id, customer_id, brand, model, sn, purchase_date, purchase_channel, warranty_months, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8100002, 8000002, 'HUAWEI', 'Mate 60 Pro', 'DM-SN-0002', '2025-11-01', '天猫旗舰店', 12, NULL, 'cs01', 'cs01', '2026-10-18 08:05:00.000', '2026-10-18 08:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM device WHERE sn = 'DM-SN-0002');
INSERT INTO device (id, customer_id, brand, model, sn, purchase_date, purchase_channel, warranty_months, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8100003, 8000003, 'Xiaomi', 'Xiaomi 14', 'DM-SN-0003', '2024-06-18', '线下门店', 12, NULL, 'cs01', 'cs01', '2026-10-18 08:05:00.000', '2026-10-18 08:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM device WHERE sn = 'DM-SN-0003');
INSERT INTO device (id, customer_id, brand, model, sn, purchase_date, purchase_channel, warranty_months, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8100004, 8000004, 'Apple', 'iPad Air 11', 'DM-SN-0004', '2026-01-05', 'Apple 官网', 24, NULL, 'cs01', 'cs01', '2026-10-18 08:05:00.000', '2026-10-18 08:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM device WHERE sn = 'DM-SN-0004');
INSERT INTO device (id, customer_id, brand, model, sn, purchase_date, purchase_channel, warranty_months, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8100005, 8000005, 'Apple', 'MacBook Pro 14', 'DM-SN-0005', '2023-09-20', '直营店', 24, NULL, 'cs01', 'cs01', '2026-10-18 08:05:00.000', '2026-10-18 08:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM device WHERE sn = 'DM-SN-0005');
INSERT INTO device (id, customer_id, brand, model, sn, purchase_date, purchase_channel, warranty_months, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8100006, 8000006, 'DELL', 'XPS 13 Plus', 'DM-SN-0006', '2024-12-11', '企业采购', 12, NULL, 'cs01', 'cs01', '2026-10-18 08:05:00.000', '2026-10-18 08:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM device WHERE sn = 'DM-SN-0006');
INSERT INTO device (id, customer_id, brand, model, sn, purchase_date, purchase_channel, warranty_months, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8100007, 8000007, 'Apple', 'iPhone 13', 'DM-SN-0007', '2023-02-14', '京东自营', 12, NULL, 'cs01', 'cs01', '2026-10-18 08:05:00.000', '2026-10-18 08:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM device WHERE sn = 'DM-SN-0007');
INSERT INTO device (id, customer_id, brand, model, sn, purchase_date, purchase_channel, warranty_months, deleted_at, created_by, updated_by, created_at, updated_at)
SELECT 8100008, 8000008, 'OPPO', 'Find X7 Ultra', 'DM-SN-0008', '2024-08-08', '线下门店', 12, NULL, 'cs01', 'cs01', '2026-10-18 08:05:00.000', '2026-10-18 08:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM device WHERE sn = 'DM-SN-0008');
INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, symptom, root_cause, suggested_action, parts_plan_json, qc_required, material_change, change_summary, supersedes_id, created_by, updated_by, created_at, updated_at)
SELECT 8300002, 8200002, 1, 'BATTERY', 1, '电池鼓包、机身发烫', '电池电芯老化，内阻升高', '更换电池组并做充放电循环测试', '{"parts":[{"partId":2,"qty":1}]}', 1, 0, NULL, NULL, 'tech01', 'tech01', '2026-10-20 10:20:00.000', '2026-10-20 14:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM diagnosis_revision WHERE order_id = 8200002 AND revision_no = 1);
INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, symptom, root_cause, suggested_action, parts_plan_json, qc_required, material_change, change_summary, supersedes_id, created_by, updated_by, created_at, updated_at)
SELECT 8300003, 8200003, 1, 'LIQUID', 1, '进水后无法开机', '主板电源管理区域轻微氧化，未短路', '超声波清洗主板并更换受潮排线', '{"parts":[{"partId":1,"qty":1}]}', 1, 0, NULL, NULL, 'tech01', 'tech01', '2026-10-21 09:00:00.000', '2026-10-21 16:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM diagnosis_revision WHERE order_id = 8200003 AND revision_no = 1);
INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, symptom, root_cause, suggested_action, parts_plan_json, qc_required, material_change, change_summary, supersedes_id, created_by, updated_by, created_at, updated_at)
SELECT 8300004, 8200004, 1, 'DISPLAY', 1, '屏幕闪烁并出现竖线', '显示排线接触不良，屏幕模组本身正常', '更换屏幕总成并复测触控', '{"parts":[{"partId":1,"qty":1}]}', 1, 0, NULL, NULL, 'tech01', 'tech01', '2026-10-21 14:30:00.000', '2026-10-22 10:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM diagnosis_revision WHERE order_id = 8200004 AND revision_no = 1);
INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, symptom, root_cause, suggested_action, parts_plan_json, qc_required, material_change, change_summary, supersedes_id, created_by, updated_by, created_at, updated_at)
SELECT 8300005, 8200005, 1, 'KEYBOARD', 1, '部分按键失效', '键盘排线折损', '更换键盘排线并清理接口', NULL, 1, 0, NULL, NULL, 'tech01', 'tech01', '2026-10-22 08:40:00.000', '2026-10-23 11:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM diagnosis_revision WHERE order_id = 8200005 AND revision_no = 1);
INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, symptom, root_cause, suggested_action, parts_plan_json, qc_required, material_change, change_summary, supersedes_id, created_by, updated_by, created_at, updated_at)
SELECT 8300006, 8200006, 1, 'BATTERY', 1, '续航骤降', '电池循环次数过高，健康度 61%', '更换电池组', '{"parts":[{"partId":2,"qty":1}]}', 1, 0, NULL, NULL, 'tech01', 'tech01', '2026-10-22 11:05:00.000', '2026-10-24 09:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM diagnosis_revision WHERE order_id = 8200006 AND revision_no = 1);
INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, symptom, root_cause, suggested_action, parts_plan_json, qc_required, material_change, change_summary, supersedes_id, created_by, updated_by, created_at, updated_at)
SELECT 8300007, 8200007, 1, 'PORT', 1, '充电口接触不良', '尾插排线氧化、针脚磨损', '更换尾插排线并清理接口', '{"parts":[{"partId":3,"qty":1}]}', 1, 0, NULL, NULL, 'tech01', 'tech01', '2026-10-18 09:10:00.000', '2026-10-20 16:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM diagnosis_revision WHERE order_id = 8200007 AND revision_no = 1);
INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, symptom, root_cause, suggested_action, parts_plan_json, qc_required, material_change, change_summary, supersedes_id, created_by, updated_by, created_at, updated_at)
SELECT 8300008, 8200008, 1, 'MAINBOARD', 3, '主板进液', '主板多处腐蚀，维修成本高于设备残值', '建议报废或更换主板，客户拒绝维修', NULL, 1, 0, NULL, NULL, 'tech01', 'tech01', '2026-10-19 15:20:00.000', '2026-10-19 17:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM diagnosis_revision WHERE order_id = 8200008 AND revision_no = 1);
INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, symptom, root_cause, suggested_action, parts_plan_json, qc_required, material_change, change_summary, supersedes_id, created_by, updated_by, created_at, updated_at)
SELECT 8300009, 8200009, 1, 'CAMERA', 1, '拍照异响、对焦失败', '摄像头模组防抖组件磨损', '更换后置摄像头模组', NULL, 1, 0, NULL, NULL, 'tech01', 'tech01', '2026-10-21 11:10:00.000', '2026-10-21 15:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM diagnosis_revision WHERE order_id = 8200009 AND revision_no = 1);
INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, symptom, root_cause, suggested_action, parts_plan_json, qc_required, material_change, change_summary, supersedes_id, created_by, updated_by, created_at, updated_at)
SELECT 8300010, 8200010, 1, 'NFF', 2, '间歇性重启', '未复现故障，压力测试与日志分析均正常', '建议客户继续观察，保留复检通道', NULL, 0, 0, NULL, NULL, 'tech01', 'tech01', '2026-10-23 09:30:00.000', '2026-10-23 15:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM diagnosis_revision WHERE order_id = 8200010 AND revision_no = 1);
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross, tax_rate, discount_pct, discount_amount, approval_id, snapshot_json, snapshot_hash, supersedes_version_id, void_reason, void_note, sent_at, confirmed_by, confirmed_at, created_by, updated_by, created_at, updated_at)
SELECT 8400003, 8200003, 1, 2, '1019.00', '132.47', '1151.47', '0.1300', '0.00', '0.00', NULL, '{"amountGross":"1151.47","amountNet":"1019.00","customerId":8000003,"deviceId":8100003,"deviceSn":"DM-SN-0003","diagnosisRevisionId":8300003,"diagnosisRevisionNo":1,"discountAmount":"0.00","discountPct":"0.00","generatedAt":"2026-10-21 16:20:00.000","generatedBy":"cs01","items":[{"amount":"120.00","itemType":1,"lineNo":1,"name":"进水检修工时","qty":"1.00","unit":"小时","unitPrice":"120.00"},{"amount":"899.00","itemType":2,"lineNo":2,"name":"屏幕总成","partId":1,"qty":"1.00","unit":"件","unitPrice":"899.00"}],"orderId":8200003,"orderNo":"DM20261021000003","specVersion":"1","taxAmount":"132.47","taxRate":"0.1300","versionNo":1,"warrantyStatus":2}', 'fe4781a88256fc2d8685b18d1327cd1dc12095fda41577f4420a2dcc97b331a6', NULL, NULL, NULL, '2026-10-21 16:20:00.000', NULL, NULL, 'cs01', 'cs01', '2026-10-21 09:00:00.000', '2026-10-21 16:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_version WHERE order_id = 8200003 AND version_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410031, 8400003, 1, 1, NULL, '进水检修工时', '小时', '120.00', '1.00', '120.00', 'cs01', 'cs01', '2026-10-21 09:00:00.000', '2026-10-21 16:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400003 AND line_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410032, 8400003, 2, 2, 1, '屏幕总成', '件', '899.00', '1.00', '899.00', 'cs01', 'cs01', '2026-10-21 09:00:00.000', '2026-10-21 16:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400003 AND line_no = 2);
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross, tax_rate, discount_pct, discount_amount, approval_id, snapshot_json, snapshot_hash, supersedes_version_id, void_reason, void_note, sent_at, confirmed_by, confirmed_at, created_by, updated_by, created_at, updated_at)
SELECT 8400004, 8200004, 1, 3, '999.00', '129.87', '1128.87', '0.1300', '0.00', '0.00', NULL, '{"amountGross":"1128.87","amountNet":"999.00","customerId":8000004,"deviceId":8100004,"deviceSn":"DM-SN-0004","diagnosisRevisionId":8300004,"diagnosisRevisionNo":1,"discountAmount":"0.00","discountPct":"0.00","generatedAt":"2026-10-21 18:00:00.000","generatedBy":"cs01","items":[{"amount":"100.00","itemType":1,"lineNo":1,"name":"屏幕更换工时","qty":"1.00","unit":"小时","unitPrice":"100.00"},{"amount":"899.00","itemType":2,"lineNo":2,"name":"屏幕总成","partId":1,"qty":"1.00","unit":"件","unitPrice":"899.00"}],"orderId":8200004,"orderNo":"DM20261021000004","specVersion":"1","taxAmount":"129.87","taxRate":"0.1300","versionNo":1,"warrantyStatus":1}', '945f1691cd74e8626b2c5618259358ef1f9c4dae4e546b55a60245ae80e09206', NULL, NULL, NULL, '2026-10-21 18:00:00.000', 'cs01', '2026-10-22 10:10:00.000', 'cs01', 'cs01', '2026-10-21 14:30:00.000', '2026-10-22 10:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_version WHERE order_id = 8200004 AND version_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410041, 8400004, 1, 1, NULL, '屏幕更换工时', '小时', '100.00', '1.00', '100.00', 'cs01', 'cs01', '2026-10-21 14:30:00.000', '2026-10-22 10:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400004 AND line_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410042, 8400004, 2, 2, 1, '屏幕总成', '件', '899.00', '1.00', '899.00', 'cs01', 'cs01', '2026-10-21 14:30:00.000', '2026-10-22 10:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400004 AND line_no = 2);
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross, tax_rate, discount_pct, discount_amount, approval_id, snapshot_json, snapshot_hash, supersedes_version_id, void_reason, void_note, sent_at, confirmed_by, confirmed_at, created_by, updated_by, created_at, updated_at)
SELECT 8400005, 8200005, 1, 3, '379.00', '49.27', '428.27', '0.1300', '0.00', '0.00', NULL, '{"amountGross":"428.27","amountNet":"379.00","customerId":8000005,"deviceId":8100005,"deviceSn":"DM-SN-0005","diagnosisRevisionId":8300005,"diagnosisRevisionNo":1,"discountAmount":"0.00","discountPct":"0.00","generatedAt":"2026-10-22 10:30:00.000","generatedBy":"cs01","items":[{"amount":"80.00","itemType":1,"lineNo":1,"name":"键盘检修工时","qty":"1.00","unit":"小时","unitPrice":"80.00"},{"amount":"299.00","itemType":2,"lineNo":2,"name":"电池","partId":2,"qty":"1.00","unit":"件","unitPrice":"299.00"}],"orderId":8200005,"orderNo":"DM20261022000005","specVersion":"1","taxAmount":"49.27","taxRate":"0.1300","versionNo":1,"warrantyStatus":2}', '48f3d2a182db867a8f71573d388f59d39d775880e04a85bac81a3c6b2b75334a', NULL, NULL, NULL, '2026-10-22 10:30:00.000', 'cs01', '2026-10-22 15:00:00.000', 'cs01', 'cs01', '2026-10-22 08:40:00.000', '2026-10-23 11:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_version WHERE order_id = 8200005 AND version_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410051, 8400005, 1, 1, NULL, '键盘检修工时', '小时', '80.00', '1.00', '80.00', 'cs01', 'cs01', '2026-10-22 08:40:00.000', '2026-10-23 11:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400005 AND line_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410052, 8400005, 2, 2, 2, '电池', '件', '299.00', '1.00', '299.00', 'cs01', 'cs01', '2026-10-22 08:40:00.000', '2026-10-23 11:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400005 AND line_no = 2);
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross, tax_rate, discount_pct, discount_amount, approval_id, snapshot_json, snapshot_hash, supersedes_version_id, void_reason, void_note, sent_at, confirmed_by, confirmed_at, created_by, updated_by, created_at, updated_at)
SELECT 8400006, 8200006, 1, 3, '419.00', '54.47', '473.47', '0.1300', '0.00', '0.00', NULL, '{"amountGross":"473.47","amountNet":"419.00","customerId":8000006,"deviceId":8100006,"deviceSn":"DM-SN-0006","diagnosisRevisionId":8300006,"diagnosisRevisionNo":1,"discountAmount":"0.00","discountPct":"0.00","generatedAt":"2026-10-22 14:00:00.000","generatedBy":"cs01","items":[{"amount":"120.00","itemType":1,"lineNo":1,"name":"电池更换工时","qty":"1.00","unit":"小时","unitPrice":"120.00"},{"amount":"299.00","itemType":2,"lineNo":2,"name":"电池","partId":2,"qty":"1.00","unit":"件","unitPrice":"299.00"}],"orderId":8200006,"orderNo":"DM20261022000006","specVersion":"1","taxAmount":"54.47","taxRate":"0.1300","versionNo":1,"warrantyStatus":1}', 'b4c5ce5dc5341daf760f58e92443ad1a4cad7ee9fa724ee735468c602b850791', NULL, NULL, NULL, '2026-10-22 14:00:00.000', 'cs01', '2026-10-22 17:20:00.000', 'cs01', 'cs01', '2026-10-22 11:05:00.000', '2026-10-24 09:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_version WHERE order_id = 8200006 AND version_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410061, 8400006, 1, 1, NULL, '电池更换工时', '小时', '120.00', '1.00', '120.00', 'cs01', 'cs01', '2026-10-22 11:05:00.000', '2026-10-24 09:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400006 AND line_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410062, 8400006, 2, 2, 2, '电池', '件', '299.00', '1.00', '299.00', 'cs01', 'cs01', '2026-10-22 11:05:00.000', '2026-10-24 09:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400006 AND line_no = 2);
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross, tax_rate, discount_pct, discount_amount, approval_id, snapshot_json, snapshot_hash, supersedes_version_id, void_reason, void_note, sent_at, confirmed_by, confirmed_at, created_by, updated_by, created_at, updated_at)
SELECT 8400007, 8200007, 1, 3, '209.00', '27.17', '236.17', '0.1300', '0.00', '0.00', NULL, '{"amountGross":"236.17","amountNet":"209.00","customerId":8000007,"deviceId":8100007,"deviceSn":"DM-SN-0007","diagnosisRevisionId":8300007,"diagnosisRevisionNo":1,"discountAmount":"0.00","discountPct":"0.00","generatedAt":"2026-10-18 11:30:00.000","generatedBy":"cs01","items":[{"amount":"80.00","itemType":1,"lineNo":1,"name":"尾插更换工时","qty":"1.00","unit":"小时","unitPrice":"80.00"},{"amount":"129.00","itemType":2,"lineNo":2,"name":"尾插排线","partId":3,"qty":"1.00","unit":"件","unitPrice":"129.00"}],"orderId":8200007,"orderNo":"DM20261018000007","specVersion":"1","taxAmount":"27.17","taxRate":"0.1300","versionNo":1,"warrantyStatus":2}', 'ea776de99ee0dcc8d1494fab62f864f6db82f2cd9f0a9a32a45a3cfbd879fb18', NULL, NULL, NULL, '2026-10-18 11:30:00.000', 'cs01', '2026-10-18 14:10:00.000', 'cs01', 'cs01', '2026-10-18 09:10:00.000', '2026-10-20 16:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_version WHERE order_id = 8200007 AND version_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410071, 8400007, 1, 1, NULL, '尾插更换工时', '小时', '80.00', '1.00', '80.00', 'cs01', 'cs01', '2026-10-18 09:10:00.000', '2026-10-20 16:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400007 AND line_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410072, 8400007, 2, 2, 3, '尾插排线', '件', '129.00', '1.00', '129.00', 'cs01', 'cs01', '2026-10-18 09:10:00.000', '2026-10-20 16:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400007 AND line_no = 2);
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross, tax_rate, discount_pct, discount_amount, approval_id, snapshot_json, snapshot_hash, supersedes_version_id, void_reason, void_note, sent_at, confirmed_by, confirmed_at, created_by, updated_by, created_at, updated_at)
SELECT 8400008, 8200008, 1, 5, '949.00', '123.37', '1072.37', '0.1300', '0.00', '0.00', NULL, '{"amountGross":"1072.37","amountNet":"949.00","customerId":8000008,"deviceId":8100008,"deviceSn":"DM-SN-0008","diagnosisRevisionId":8300008,"diagnosisRevisionNo":1,"discountAmount":"0.00","discountPct":"0.00","generatedAt":"2026-10-19 16:40:00.000","generatedBy":"cs01","items":[{"amount":"50.00","itemType":1,"lineNo":1,"name":"主板检测工时","qty":"1.00","unit":"小时","unitPrice":"50.00"},{"amount":"899.00","itemType":2,"lineNo":2,"name":"屏幕总成","partId":1,"qty":"1.00","unit":"件","unitPrice":"899.00"}],"orderId":8200008,"orderNo":"DM20261019000008","specVersion":"1","taxAmount":"123.37","taxRate":"0.1300","versionNo":1,"warrantyStatus":2}', '413ba042b2a4feeb404062086e9d8a5252d803dcb9acfdce178f585959078570', NULL, 3, NULL, '2026-10-19 16:40:00.000', NULL, NULL, 'cs01', 'cs01', '2026-10-19 15:20:00.000', '2026-10-19 17:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_version WHERE order_id = 8200008 AND version_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410081, 8400008, 1, 1, NULL, '主板检测工时', '小时', '50.00', '1.00', '50.00', 'cs01', 'cs01', '2026-10-19 15:20:00.000', '2026-10-19 17:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400008 AND line_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410082, 8400008, 2, 2, 1, '屏幕总成', '件', '899.00', '1.00', '899.00', 'cs01', 'cs01', '2026-10-19 15:20:00.000', '2026-10-19 17:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400008 AND line_no = 2);
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross, tax_rate, discount_pct, discount_amount, approval_id, snapshot_json, snapshot_hash, supersedes_version_id, void_reason, void_note, sent_at, confirmed_by, confirmed_at, created_by, updated_by, created_at, updated_at)
SELECT 8400009, 8200009, 1, 4, '359.00', '46.67', '405.67', '0.1300', '0.00', '0.00', NULL, '{"amountGross":"405.67","amountNet":"359.00","customerId":8000003,"deviceId":8100003,"deviceSn":"DM-SN-0003","diagnosisRevisionId":8300009,"diagnosisRevisionNo":1,"discountAmount":"0.00","discountPct":"0.00","generatedAt":"2026-10-21 13:30:00.000","generatedBy":"cs01","items":[{"amount":"60.00","itemType":1,"lineNo":1,"name":"摄像头检测工时","qty":"1.00","unit":"小时","unitPrice":"60.00"},{"amount":"299.00","itemType":2,"lineNo":2,"name":"电池","partId":2,"qty":"1.00","unit":"件","unitPrice":"299.00"}],"orderId":8200009,"orderNo":"DM20261021000009","specVersion":"1","taxAmount":"46.67","taxRate":"0.1300","versionNo":1,"warrantyStatus":2}', '6aec89301972b16f5da748d39345660945e157925074193b2ca746ae74ab8cd8', NULL, NULL, NULL, '2026-10-21 13:30:00.000', NULL, NULL, 'cs01', 'cs01', '2026-10-21 11:10:00.000', '2026-10-21 15:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_version WHERE order_id = 8200009 AND version_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410091, 8400009, 1, 1, NULL, '摄像头检测工时', '小时', '60.00', '1.00', '60.00', 'cs01', 'cs01', '2026-10-21 11:10:00.000', '2026-10-21 15:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400009 AND line_no = 1);
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, unit_price, qty, amount, created_by, updated_by, created_at, updated_at)
SELECT 8410092, 8400009, 2, 2, 2, '电池', '件', '299.00', '1.00', '299.00', 'cs01', 'cs01', '2026-10-21 11:10:00.000', '2026-10-21 15:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM quote_item WHERE quote_version_id = 8400009 AND line_no = 2);
INSERT INTO qc_check (id, order_id, round_no, result, inspector, checked_at, remark, created_by, updated_by, created_at, updated_at)
SELECT 8500006, 8200006, 1, 1, 'qc01', '2026-10-24 09:10:00.000', '四类必检项全部合格', 'qc01', 'qc01', '2026-10-24 09:10:00.000', '2026-10-24 09:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM qc_check WHERE order_id = 8200006 AND round_no = 1);
INSERT INTO qc_item (id, qc_check_id, check_code, check_name, expected, actual, conclusion, remark, created_by, updated_by, created_at, updated_at)
SELECT 85000061, 8500006, 'APPEARANCE', '外观检查', '无划痕、无变形', '正常', 1, NULL, 'qc01', 'qc01', '2026-10-24 09:10:00.000', '2026-10-24 09:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM qc_item WHERE qc_check_id = 8500006 AND check_code = 'APPEARANCE');
INSERT INTO qc_item (id, qc_check_id, check_code, check_name, expected, actual, conclusion, remark, created_by, updated_by, created_at, updated_at)
SELECT 85000062, 8500006, 'FUNCTION', '功能检查', '按键/接口功能正常', '正常', 1, NULL, 'qc01', 'qc01', '2026-10-24 09:10:00.000', '2026-10-24 09:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM qc_item WHERE qc_check_id = 8500006 AND check_code = 'FUNCTION');
INSERT INTO qc_item (id, qc_check_id, check_code, check_name, expected, actual, conclusion, remark, created_by, updated_by, created_at, updated_at)
SELECT 85000063, 8500006, 'BATTERY', '电池检查', '健康度 ≥ 80%', '93%', 1, NULL, 'qc01', 'qc01', '2026-10-24 09:10:00.000', '2026-10-24 09:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM qc_item WHERE qc_check_id = 8500006 AND check_code = 'BATTERY');
INSERT INTO qc_item (id, qc_check_id, check_code, check_name, expected, actual, conclusion, remark, created_by, updated_by, created_at, updated_at)
SELECT 85000064, 8500006, 'SCREEN', '屏幕检查', '无坏点、无漏液', '正常', 1, NULL, 'qc01', 'qc01', '2026-10-24 09:10:00.000', '2026-10-24 09:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM qc_item WHERE qc_check_id = 8500006 AND check_code = 'SCREEN');
INSERT INTO qc_check (id, order_id, round_no, result, inspector, checked_at, remark, created_by, updated_by, created_at, updated_at)
SELECT 8500007, 8200007, 1, 1, 'qc01', '2026-10-20 15:40:00.000', '四类必检项全部合格', 'qc01', 'qc01', '2026-10-20 15:40:00.000', '2026-10-20 15:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM qc_check WHERE order_id = 8200007 AND round_no = 1);
INSERT INTO qc_item (id, qc_check_id, check_code, check_name, expected, actual, conclusion, remark, created_by, updated_by, created_at, updated_at)
SELECT 85000071, 8500007, 'APPEARANCE', '外观检查', '无划痕、无变形', '正常', 1, NULL, 'qc01', 'qc01', '2026-10-20 15:40:00.000', '2026-10-20 15:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM qc_item WHERE qc_check_id = 8500007 AND check_code = 'APPEARANCE');
INSERT INTO qc_item (id, qc_check_id, check_code, check_name, expected, actual, conclusion, remark, created_by, updated_by, created_at, updated_at)
SELECT 85000072, 8500007, 'FUNCTION', '功能检查', '按键/接口功能正常', '正常', 1, NULL, 'qc01', 'qc01', '2026-10-20 15:40:00.000', '2026-10-20 15:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM qc_item WHERE qc_check_id = 8500007 AND check_code = 'FUNCTION');
INSERT INTO qc_item (id, qc_check_id, check_code, check_name, expected, actual, conclusion, remark, created_by, updated_by, created_at, updated_at)
SELECT 85000073, 8500007, 'BATTERY', '电池检查', '健康度 ≥ 80%', '93%', 1, NULL, 'qc01', 'qc01', '2026-10-20 15:40:00.000', '2026-10-20 15:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM qc_item WHERE qc_check_id = 8500007 AND check_code = 'BATTERY');
INSERT INTO qc_item (id, qc_check_id, check_code, check_name, expected, actual, conclusion, remark, created_by, updated_by, created_at, updated_at)
SELECT 85000074, 8500007, 'SCREEN', '屏幕检查', '无坏点、无漏液', '正常', 1, NULL, 'qc01', 'qc01', '2026-10-20 15:40:00.000', '2026-10-20 15:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM qc_item WHERE qc_check_id = 8500007 AND check_code = 'SCREEN');
INSERT INTO report_version (id, report_no, order_id, version_no, status, diagnosis_revision_id, quote_version_id, qc_check_id, template_code, template_version, snapshot_json, content_hash, supersedes_version_id, generated_by, generated_at, issued_by, issued_at, void_reason, created_by, updated_by, created_at, updated_at)
SELECT 8600007, 'WG20261020000001', 8200007, 1, 1, 8300007, 8400007, 8500007, 'NORMAL', 'v1', '{"customerId":8000007,"delivery":{"deliveredAt":"2026-10-20 16:30:00.000","inspectionFee":"50.00","paidAmount":"236.17","receiverName":"孙浩","warrantyEndAt":"2027-01-20","warrantyMonths":3},"deviceBrand":"Apple","deviceId":8100007,"deviceModel":"iPhone 13","deviceSn":"DM-SN-0007","diagnosis":{"faultType":"PORT","result":"REPAIRABLE","revisionId":8300007,"revisionNo":1,"rootCause":"尾插排线氧化、针脚磨损","suggestedAction":"更换尾插排线并清理接口","symptom":"充电口接触不良"},"generatedAt":"2026-10-20 17:05:00.000","generatedBy":"qc01","orderId":8200007,"orderNo":"DM20261018000007","parts":[{"name":"尾插排线","partId":3,"qty":"1.00","unit":"件","unitPrice":"129.00"}],"qc":{"checkId":8500007,"items":[{"actual":"正常","checkCode":"APPEARANCE","checkName":"外观检查","conclusion":"PASS","expected":"无划痕、无变形"},{"actual":"正常","checkCode":"FUNCTION","checkName":"功能检查","conclusion":"PASS","expected":"按键/接口功能正常"},{"actual":"93%","checkCode":"BATTERY","checkName":"电池检查","conclusion":"PASS","expected":"健康度 ≥ 80%"},{"actual":"正常","checkCode":"SCREEN","checkName":"屏幕检查","conclusion":"PASS","expected":"无坏点、无漏液"}],"result":"PASSED","roundNo":1},"quote":{"amountGross":"236.17","amountNet":"209.00","taxAmount":"27.17","versionId":8400007,"versionNo":1},"repairNote":"更换尾插排线，清理接口氧化层，充电与数据传输测试通过。","reportNo":"WG20261020000001","specVersion":"1","templateCode":"NORMAL","templateVersion":"v1","versionNo":1}', '92f63ea9700db175c78702dad84bfc0ca12b048a34da282b537bf5cd716afa5f', NULL, 'qc01', '2026-10-20 17:05:00.000', NULL, NULL, NULL, 'qc01', 'qc01', '2026-10-20 17:05:00.000', '2026-10-20 17:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM report_version WHERE report_no = 'WG20261020000001');
INSERT INTO approval_record (id, biz_type, biz_id, requested_by, approver, decision, comment, approved_at, created_by, updated_by, created_at, updated_at)
SELECT 8700010, 1, 8200010, 'tech01', 'manager', 1, '检测无故障，客户同意 NFF 结案', '2026-10-23 15:00:00.000', 'manager', 'manager', '2026-10-23 15:00:00.000', '2026-10-23 15:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM approval_record WHERE biz_type = 1 AND biz_id = 8200010 AND decision = 1);
INSERT INTO attachment (id, biz_type, biz_id, file_name, content_type, size_bytes, sha256, storage_key, uploaded_by, created_by, updated_by, created_at, updated_at)
SELECT 8800007, 3, 8200007, 'signature-dm-0007.png', 'image/png', 20480, 'a5901602b997e23f3298c2cf7c0b9f92b507caf2a45fcb03cde265beeefe7000', 'demo/2026/10/8800007.png', 'cs01', 'cs01', 'cs01', '2026-10-20 16:29:00.000', '2026-10-20 16:29:00.000'
WHERE NOT EXISTS (SELECT 1 FROM attachment WHERE id = 8800007);
INSERT INTO attachment (id, biz_type, biz_id, file_name, content_type, size_bytes, sha256, storage_key, uploaded_by, created_by, updated_by, created_at, updated_at)
SELECT 8800010, 1, 8300010, 'nff-evidence-dm-0010.jpg', 'image/jpeg', 40960, 'c92e8c5004b8a7d2b2f043c45ad82123cd5e108d07100f65c6fe1492250b5d6d', 'demo/2026/10/8800010.jpg', 'tech01', 'tech01', 'tech01', '2026-10-23 11:20:00.000', '2026-10-23 11:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM attachment WHERE id = 8800010);
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc, current_diagnosis_revision_id, current_quote_version_id, current_report_version_id, warranty_status, warranty_rule_code, warranty_basis, warranty_decided_by, warranty_decided_at, warranty_original_value, warranty_months, warranty_end_at, quote_status, nff, repair_note, inspection_fee, paid_amount, receiver_name, receiver_phone, signature_attachment_id, delivered_at, cancel_reason_code, version, created_by, updated_by, created_at, updated_at)
SELECT 8200001, 'DM20261020000001', 8000001, 8100001, 1, 10, '屏幕右上角碎裂，触控间歇失灵，外屏玻璃有裂纹。', NULL, NULL, NULL, 2, 'W-03', '购买凭证与保修月数齐备，按购机日期 + 保修月数判定', 'cs01', '2026-10-20 09:15:00.000', 2, NULL, NULL, 0, 0, NULL, '0.00', NULL, NULL, NULL, NULL, NULL, NULL, 0, 'cs01', 'cs01', '2026-10-20 09:15:00.000', '2026-10-20 09:15:00.000'
WHERE NOT EXISTS (SELECT 1 FROM repair_order WHERE order_no = 'DM20261020000001');
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc, current_diagnosis_revision_id, current_quote_version_id, current_report_version_id, warranty_status, warranty_rule_code, warranty_basis, warranty_decided_by, warranty_decided_at, warranty_original_value, warranty_months, warranty_end_at, quote_status, nff, repair_note, inspection_fee, paid_amount, receiver_name, receiver_phone, signature_attachment_id, delivered_at, cancel_reason_code, version, created_by, updated_by, created_at, updated_at)
SELECT 8200002, 'DM20261020000002', 8000002, 8100002, 1, 20, '电池鼓包，机身发烫，充满电后两小时耗尽。', 8300002, NULL, NULL, 1, 'W-01', '购买凭证与保修月数齐备，按购机日期 + 保修月数判定', 'cs01', '2026-10-20 10:20:00.000', 1, NULL, NULL, 0, 0, NULL, '0.00', NULL, NULL, NULL, NULL, NULL, NULL, 1, 'cs01', 'cs01', '2026-10-20 10:20:00.000', '2026-10-20 14:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM repair_order WHERE order_no = 'DM20261020000002');
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc, current_diagnosis_revision_id, current_quote_version_id, current_report_version_id, warranty_status, warranty_rule_code, warranty_basis, warranty_decided_by, warranty_decided_at, warranty_original_value, warranty_months, warranty_end_at, quote_status, nff, repair_note, inspection_fee, paid_amount, receiver_name, receiver_phone, signature_attachment_id, delivered_at, cancel_reason_code, version, created_by, updated_by, created_at, updated_at)
SELECT 8200003, 'DM20261021000003', 8000003, 8100003, 1, 30, '进水后无法开机，充电无反应，客户希望先检测再决定是否维修。', 8300003, 8400003, NULL, 2, 'W-03', '购买凭证与保修月数齐备，按购机日期 + 保修月数判定', 'cs01', '2026-10-21 09:00:00.000', 2, NULL, NULL, 2, 0, NULL, '0.00', NULL, NULL, NULL, NULL, NULL, NULL, 2, 'cs01', 'cs01', '2026-10-21 09:00:00.000', '2026-10-21 16:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM repair_order WHERE order_no = 'DM20261021000003');
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc, current_diagnosis_revision_id, current_quote_version_id, current_report_version_id, warranty_status, warranty_rule_code, warranty_basis, warranty_decided_by, warranty_decided_at, warranty_original_value, warranty_months, warranty_end_at, quote_status, nff, repair_note, inspection_fee, paid_amount, receiver_name, receiver_phone, signature_attachment_id, delivered_at, cancel_reason_code, version, created_by, updated_by, created_at, updated_at)
SELECT 8200004, 'DM20261021000004', 8000004, 8100004, 1, 40, '屏幕闪烁并出现竖线，外屏无破损，疑似排线或显示模组故障。', 8300004, 8400004, NULL, 1, 'W-01', '购买凭证与保修月数齐备，按购机日期 + 保修月数判定', 'cs01', '2026-10-21 14:30:00.000', 1, NULL, NULL, 3, 0, NULL, '0.00', NULL, NULL, NULL, NULL, NULL, NULL, 3, 'cs01', 'cs01', '2026-10-21 14:30:00.000', '2026-10-22 10:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM repair_order WHERE order_no = 'DM20261021000004');
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc, current_diagnosis_revision_id, current_quote_version_id, current_report_version_id, warranty_status, warranty_rule_code, warranty_basis, warranty_decided_by, warranty_decided_at, warranty_original_value, warranty_months, warranty_end_at, quote_status, nff, repair_note, inspection_fee, paid_amount, receiver_name, receiver_phone, signature_attachment_id, delivered_at, cancel_reason_code, version, created_by, updated_by, created_at, updated_at)
SELECT 8200005, 'DM20261022000005', 8000005, 8100005, 1, 50, '键盘部分按键失效，外接键盘正常，怀疑键盘排线或主板接口问题。', 8300005, 8400005, NULL, 2, 'W-03', '购买凭证与保修月数齐备，按购机日期 + 保修月数判定', 'cs01', '2026-10-22 08:40:00.000', 2, NULL, NULL, 3, 0, '更换键盘排线并清理接口，按键与背光测试正常。', '0.00', NULL, NULL, NULL, NULL, NULL, NULL, 4, 'cs01', 'cs01', '2026-10-22 08:40:00.000', '2026-10-23 11:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM repair_order WHERE order_no = 'DM20261022000005');
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc, current_diagnosis_revision_id, current_quote_version_id, current_report_version_id, warranty_status, warranty_rule_code, warranty_basis, warranty_decided_by, warranty_decided_at, warranty_original_value, warranty_months, warranty_end_at, quote_status, nff, repair_note, inspection_fee, paid_amount, receiver_name, receiver_phone, signature_attachment_id, delivered_at, cancel_reason_code, version, created_by, updated_by, created_at, updated_at)
SELECT 8200006, 'DM20261022000006', 8000006, 8100006, 1, 60, '电池续航骤降，满电仅能使用约一小时，电池健康度显示 61%。', 8300006, 8400006, NULL, 1, 'W-01', '购买凭证与保修月数齐备，按购机日期 + 保修月数判定', 'cs01', '2026-10-22 11:05:00.000', 1, NULL, NULL, 3, 0, '更换电池组，充放电循环与温控测试通过。', '0.00', NULL, NULL, NULL, NULL, NULL, NULL, 5, 'cs01', 'cs01', '2026-10-22 11:05:00.000', '2026-10-24 09:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM repair_order WHERE order_no = 'DM20261022000006');
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc, current_diagnosis_revision_id, current_quote_version_id, current_report_version_id, warranty_status, warranty_rule_code, warranty_basis, warranty_decided_by, warranty_decided_at, warranty_original_value, warranty_months, warranty_end_at, quote_status, nff, repair_note, inspection_fee, paid_amount, receiver_name, receiver_phone, signature_attachment_id, delivered_at, cancel_reason_code, version, created_by, updated_by, created_at, updated_at)
SELECT 8200007, 'DM20261018000007', 8000007, 8100007, 1, 70, '充电口接触不良，充电时断时续，数据线轻微晃动即断开。', 8300007, 8400007, 8600007, 2, 'W-03', '购买凭证与保修月数齐备，按购机日期 + 保修月数判定', 'cs01', '2026-10-18 09:10:00.000', 2, 3, '2027-01-20', 3, 0, '更换尾插排线，清理接口氧化层，充电与数据传输测试通过。', '0.00', '236.17', '孙浩', '15500000007', 8800007, '2026-10-20 16:30:00.000', NULL, 6, 'cs01', 'cs01', '2026-10-18 09:10:00.000', '2026-10-20 16:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM repair_order WHERE order_no = 'DM20261018000007');
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc, current_diagnosis_revision_id, current_quote_version_id, current_report_version_id, warranty_status, warranty_rule_code, warranty_basis, warranty_decided_by, warranty_decided_at, warranty_original_value, warranty_months, warranty_end_at, quote_status, nff, repair_note, inspection_fee, paid_amount, receiver_name, receiver_phone, signature_attachment_id, delivered_at, cancel_reason_code, version, created_by, updated_by, created_at, updated_at)
SELECT 8200008, 'DM20261019000008', 8000008, 8100008, 1, 80, '主板进液，客户拒绝维修，要求支付检测费后取回设备。', 8300008, 8400008, NULL, 2, 'W-03', '购买凭证与保修月数齐备，按购机日期 + 保修月数判定', 'cs01', '2026-10-19 15:20:00.000', 2, NULL, NULL, 0, 0, NULL, '50.00', NULL, NULL, NULL, NULL, NULL, 3, 3, 'cs01', 'cs01', '2026-10-19 15:20:00.000', '2026-10-19 17:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM repair_order WHERE order_no = 'DM20261019000008');
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc, current_diagnosis_revision_id, current_quote_version_id, current_report_version_id, warranty_status, warranty_rule_code, warranty_basis, warranty_decided_by, warranty_decided_at, warranty_original_value, warranty_months, warranty_end_at, quote_status, nff, repair_note, inspection_fee, paid_amount, receiver_name, receiver_phone, signature_attachment_id, delivered_at, cancel_reason_code, version, created_by, updated_by, created_at, updated_at)
SELECT 8200009, 'DM20261021000009', 8000003, 8100003, 1, 30, '摄像头拍照有异响，对焦偶尔失败，客户已拒绝本次报价。', 8300009, 8400009, NULL, 2, 'W-03', '购买凭证与保修月数齐备，按购机日期 + 保修月数判定', 'cs01', '2026-10-21 11:10:00.000', 2, NULL, NULL, 4, 0, NULL, '0.00', NULL, NULL, NULL, NULL, NULL, NULL, 2, 'cs01', 'cs01', '2026-10-21 11:10:00.000', '2026-10-21 15:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM repair_order WHERE order_no = 'DM20261021000009');
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc, current_diagnosis_revision_id, current_quote_version_id, current_report_version_id, warranty_status, warranty_rule_code, warranty_basis, warranty_decided_by, warranty_decided_at, warranty_original_value, warranty_months, warranty_end_at, quote_status, nff, repair_note, inspection_fee, paid_amount, receiver_name, receiver_phone, signature_attachment_id, delivered_at, cancel_reason_code, version, created_by, updated_by, created_at, updated_at)
SELECT 8200010, 'DM20261023000010', 8000005, 8100005, 1, 60, '客户反馈间歇性重启，送检后连续 48 小时压力测试未复现。', 8300010, NULL, NULL, 2, 'W-03', '购买凭证与保修月数齐备，按购机日期 + 保修月数判定', 'cs01', '2026-10-23 09:30:00.000', 2, NULL, NULL, 0, 1, NULL, '0.00', NULL, NULL, NULL, NULL, NULL, NULL, 3, 'cs01', 'cs01', '2026-10-23 09:30:00.000', '2026-10-23 15:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM repair_order WHERE order_no = 'DM20261023000010');
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200001, 1, 'ORDER_CREATE', NULL, 10, NULL, NULL, 'cs01', '2026-10-20 09:15:00.000', 'DMREQ820000101', 'cs01', 'cs01', '2026-10-20 09:15:00.000', '2026-10-20 09:15:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200001 AND action = 'ORDER_CREATE' AND to_status = 10);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200002, 1, 'ORDER_CREATE', NULL, 10, NULL, NULL, 'cs01', '2026-10-20 10:20:00.000', 'DMREQ820000201', 'cs01', 'cs01', '2026-10-20 10:20:00.000', '2026-10-20 10:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200002 AND action = 'ORDER_CREATE' AND to_status = 10);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200002, 1, 'START_DIAGNOSIS', 10, 20, NULL, NULL, 'tech01', '2026-10-20 14:05:00.000', 'DMREQ820000202', 'tech01', 'tech01', '2026-10-20 14:05:00.000', '2026-10-20 14:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200002 AND action = 'START_DIAGNOSIS' AND to_status = 20);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200003, 1, 'ORDER_CREATE', NULL, 10, NULL, NULL, 'cs01', '2026-10-21 09:00:00.000', 'DMREQ820000301', 'cs01', 'cs01', '2026-10-21 09:00:00.000', '2026-10-21 09:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200003 AND action = 'ORDER_CREATE' AND to_status = 10);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200003, 1, 'START_DIAGNOSIS', 10, 20, NULL, NULL, 'tech01', '2026-10-21 11:30:00.000', 'DMREQ820000302', 'tech01', 'tech01', '2026-10-21 11:30:00.000', '2026-10-21 11:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200003 AND action = 'START_DIAGNOSIS' AND to_status = 20);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200003, 1, 'SUBMIT_DIAGNOSIS', 20, 30, NULL, NULL, 'tech01', '2026-10-21 16:00:00.000', 'DMREQ820000303', 'tech01', 'tech01', '2026-10-21 16:00:00.000', '2026-10-21 16:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200003 AND action = 'SUBMIT_DIAGNOSIS' AND to_status = 30);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200004, 1, 'ORDER_CREATE', NULL, 10, NULL, NULL, 'cs01', '2026-10-21 14:30:00.000', 'DMREQ820000401', 'cs01', 'cs01', '2026-10-21 14:30:00.000', '2026-10-21 14:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200004 AND action = 'ORDER_CREATE' AND to_status = 10);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200004, 1, 'START_DIAGNOSIS', 10, 20, NULL, NULL, 'tech01', '2026-10-21 15:10:00.000', 'DMREQ820000402', 'tech01', 'tech01', '2026-10-21 15:10:00.000', '2026-10-21 15:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200004 AND action = 'START_DIAGNOSIS' AND to_status = 20);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200004, 1, 'SUBMIT_DIAGNOSIS', 20, 30, NULL, NULL, 'tech01', '2026-10-21 17:20:00.000', 'DMREQ820000403', 'tech01', 'tech01', '2026-10-21 17:20:00.000', '2026-10-21 17:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200004 AND action = 'SUBMIT_DIAGNOSIS' AND to_status = 30);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200004, 1, 'CONFIRM_QUOTE', 30, 40, NULL, NULL, 'cs01', '2026-10-22 10:10:00.000', 'DMREQ820000404', 'cs01', 'cs01', '2026-10-22 10:10:00.000', '2026-10-22 10:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200004 AND action = 'CONFIRM_QUOTE' AND to_status = 40);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200005, 1, 'ORDER_CREATE', NULL, 10, NULL, NULL, 'cs01', '2026-10-22 08:40:00.000', 'DMREQ820000501', 'cs01', 'cs01', '2026-10-22 08:40:00.000', '2026-10-22 08:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200005 AND action = 'ORDER_CREATE' AND to_status = 10);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200005, 1, 'START_DIAGNOSIS', 10, 20, NULL, NULL, 'tech01', '2026-10-22 09:20:00.000', 'DMREQ820000502', 'tech01', 'tech01', '2026-10-22 09:20:00.000', '2026-10-22 09:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200005 AND action = 'START_DIAGNOSIS' AND to_status = 20);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200005, 1, 'SUBMIT_DIAGNOSIS', 20, 30, NULL, NULL, 'tech01', '2026-10-22 10:10:00.000', 'DMREQ820000503', 'tech01', 'tech01', '2026-10-22 10:10:00.000', '2026-10-22 10:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200005 AND action = 'SUBMIT_DIAGNOSIS' AND to_status = 30);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200005, 1, 'CONFIRM_QUOTE', 30, 40, NULL, NULL, 'cs01', '2026-10-22 15:00:00.000', 'DMREQ820000504', 'cs01', 'cs01', '2026-10-22 15:00:00.000', '2026-10-22 15:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200005 AND action = 'CONFIRM_QUOTE' AND to_status = 40);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200005, 1, 'COMPLETE_REPAIR', 40, 50, NULL, NULL, 'tech01', '2026-10-23 11:40:00.000', 'DMREQ820000505', 'tech01', 'tech01', '2026-10-23 11:40:00.000', '2026-10-23 11:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200005 AND action = 'COMPLETE_REPAIR' AND to_status = 50);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200006, 1, 'ORDER_CREATE', NULL, 10, NULL, NULL, 'cs01', '2026-10-22 11:05:00.000', 'DMREQ820000601', 'cs01', 'cs01', '2026-10-22 11:05:00.000', '2026-10-22 11:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200006 AND action = 'ORDER_CREATE' AND to_status = 10);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200006, 1, 'START_DIAGNOSIS', 10, 20, NULL, NULL, 'tech01', '2026-10-22 11:40:00.000', 'DMREQ820000602', 'tech01', 'tech01', '2026-10-22 11:40:00.000', '2026-10-22 11:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200006 AND action = 'START_DIAGNOSIS' AND to_status = 20);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200006, 1, 'SUBMIT_DIAGNOSIS', 20, 30, NULL, NULL, 'tech01', '2026-10-22 13:20:00.000', 'DMREQ820000603', 'tech01', 'tech01', '2026-10-22 13:20:00.000', '2026-10-22 13:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200006 AND action = 'SUBMIT_DIAGNOSIS' AND to_status = 30);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200006, 1, 'CONFIRM_QUOTE', 30, 40, NULL, NULL, 'cs01', '2026-10-22 17:20:00.000', 'DMREQ820000604', 'cs01', 'cs01', '2026-10-22 17:20:00.000', '2026-10-22 17:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200006 AND action = 'CONFIRM_QUOTE' AND to_status = 40);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200006, 1, 'COMPLETE_REPAIR', 40, 50, NULL, NULL, 'tech01', '2026-10-23 18:10:00.000', 'DMREQ820000605', 'tech01', 'tech01', '2026-10-23 18:10:00.000', '2026-10-23 18:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200006 AND action = 'COMPLETE_REPAIR' AND to_status = 50);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200006, 1, 'PASS_QC', 50, 60, NULL, NULL, 'qc01', '2026-10-24 09:30:00.000', 'DMREQ820000606', 'qc01', 'qc01', '2026-10-24 09:30:00.000', '2026-10-24 09:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200006 AND action = 'PASS_QC' AND to_status = 60);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200007, 1, 'ORDER_CREATE', NULL, 10, NULL, NULL, 'cs01', '2026-10-18 09:10:00.000', 'DMREQ820000701', 'cs01', 'cs01', '2026-10-18 09:10:00.000', '2026-10-18 09:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200007 AND action = 'ORDER_CREATE' AND to_status = 10);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200007, 1, 'START_DIAGNOSIS', 10, 20, NULL, NULL, 'tech01', '2026-10-18 09:50:00.000', 'DMREQ820000702', 'tech01', 'tech01', '2026-10-18 09:50:00.000', '2026-10-18 09:50:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200007 AND action = 'START_DIAGNOSIS' AND to_status = 20);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200007, 1, 'SUBMIT_DIAGNOSIS', 20, 30, NULL, NULL, 'tech01', '2026-10-18 11:00:00.000', 'DMREQ820000703', 'tech01', 'tech01', '2026-10-18 11:00:00.000', '2026-10-18 11:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200007 AND action = 'SUBMIT_DIAGNOSIS' AND to_status = 30);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200007, 1, 'CONFIRM_QUOTE', 30, 40, NULL, NULL, 'cs01', '2026-10-18 14:10:00.000', 'DMREQ820000704', 'cs01', 'cs01', '2026-10-18 14:10:00.000', '2026-10-18 14:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200007 AND action = 'CONFIRM_QUOTE' AND to_status = 40);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200007, 1, 'COMPLETE_REPAIR', 40, 50, NULL, NULL, 'tech01', '2026-10-20 11:20:00.000', 'DMREQ820000705', 'tech01', 'tech01', '2026-10-20 11:20:00.000', '2026-10-20 11:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200007 AND action = 'COMPLETE_REPAIR' AND to_status = 50);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200007, 1, 'PASS_QC', 50, 60, NULL, NULL, 'qc01', '2026-10-20 15:40:00.000', 'DMREQ820000706', 'qc01', 'qc01', '2026-10-20 15:40:00.000', '2026-10-20 15:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200007 AND action = 'PASS_QC' AND to_status = 60);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200007, 1, 'DELIVER', 60, 70, NULL, NULL, 'cs01', '2026-10-20 16:30:00.000', 'DMREQ820000707', 'cs01', 'cs01', '2026-10-20 16:30:00.000', '2026-10-20 16:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200007 AND action = 'DELIVER' AND to_status = 70);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200008, 1, 'ORDER_CREATE', NULL, 10, NULL, NULL, 'cs01', '2026-10-19 15:20:00.000', 'DMREQ820000801', 'cs01', 'cs01', '2026-10-19 15:20:00.000', '2026-10-19 15:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200008 AND action = 'ORDER_CREATE' AND to_status = 10);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200008, 1, 'START_DIAGNOSIS', 10, 20, NULL, NULL, 'tech01', '2026-10-19 15:50:00.000', 'DMREQ820000802', 'tech01', 'tech01', '2026-10-19 15:50:00.000', '2026-10-19 15:50:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200008 AND action = 'START_DIAGNOSIS' AND to_status = 20);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200008, 1, 'SUBMIT_DIAGNOSIS', 20, 30, NULL, NULL, 'tech01', '2026-10-19 16:30:00.000', 'DMREQ820000803', 'tech01', 'tech01', '2026-10-19 16:30:00.000', '2026-10-19 16:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200008 AND action = 'SUBMIT_DIAGNOSIS' AND to_status = 30);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200008, 4, 'REFUSE_REPAIR', 30, 80, '客户拒绝维修，已支付检测费', NULL, 'cs01', '2026-10-19 17:05:00.000', 'DMREQ820000804', 'cs01', 'cs01', '2026-10-19 17:05:00.000', '2026-10-19 17:05:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200008 AND action = 'REFUSE_REPAIR' AND to_status = 80);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200009, 1, 'ORDER_CREATE', NULL, 10, NULL, NULL, 'cs01', '2026-10-21 11:10:00.000', 'DMREQ820000901', 'cs01', 'cs01', '2026-10-21 11:10:00.000', '2026-10-21 11:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200009 AND action = 'ORDER_CREATE' AND to_status = 10);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200009, 1, 'START_DIAGNOSIS', 10, 20, NULL, NULL, 'tech01', '2026-10-21 11:40:00.000', 'DMREQ820000902', 'tech01', 'tech01', '2026-10-21 11:40:00.000', '2026-10-21 11:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200009 AND action = 'START_DIAGNOSIS' AND to_status = 20);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200009, 1, 'SUBMIT_DIAGNOSIS', 20, 30, NULL, NULL, 'tech01', '2026-10-21 12:30:00.000', 'DMREQ820000903', 'tech01', 'tech01', '2026-10-21 12:30:00.000', '2026-10-21 12:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200009 AND action = 'SUBMIT_DIAGNOSIS' AND to_status = 30);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200010, 1, 'ORDER_CREATE', NULL, 10, NULL, NULL, 'cs01', '2026-10-23 09:30:00.000', 'DMREQ820001001', 'cs01', 'cs01', '2026-10-23 09:30:00.000', '2026-10-23 09:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200010 AND action = 'ORDER_CREATE' AND to_status = 10);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200010, 1, 'START_DIAGNOSIS', 10, 20, NULL, NULL, 'tech01', '2026-10-23 10:00:00.000', 'DMREQ820001002', 'tech01', 'tech01', '2026-10-23 10:00:00.000', '2026-10-23 10:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200010 AND action = 'START_DIAGNOSIS' AND to_status = 20);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200010, 1, 'SUBMIT_DIAGNOSIS', 20, 30, NULL, NULL, 'tech01', '2026-10-23 11:30:00.000', 'DMREQ820001003', 'tech01', 'tech01', '2026-10-23 11:30:00.000', '2026-10-23 11:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200010 AND action = 'SUBMIT_DIAGNOSIS' AND to_status = 30);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200010, 4, 'NFF_CLOSE', 30, 60, 'NFF_CLOSE: 压力测试未复现故障，经主管审批结案', NULL, 'manager', '2026-10-23 15:10:00.000', 'DMREQ820001004', 'manager', 'manager', '2026-10-23 15:10:00.000', '2026-10-23 15:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200010 AND action = 'NFF_CLOSE' AND to_status = 60);
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200003, 6, 'QUOTE_SEND', 30, 30, NULL, '{"quoteStatus":{"from":1,"to":2}}', 'cs01', '2026-10-21 16:20:00.000', 'DMREQ820000304', 'cs01', 'cs01', '2026-10-21 16:20:00.000', '2026-10-21 16:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200003 AND action = 'QUOTE_SEND');
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200009, 6, 'QUOTE_SEND', 30, 30, NULL, '{"quoteStatus":{"from":1,"to":2}}', 'cs01', '2026-10-21 13:30:00.000', 'DMREQ820000904', 'cs01', 'cs01', '2026-10-21 13:30:00.000', '2026-10-21 13:30:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200009 AND action = 'QUOTE_SEND');
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason, field_diff, operator, operated_at, request_id, created_by, updated_by, created_at, updated_at)
SELECT 8200009, 6, 'QUOTE_REJECT', 30, 30, NULL, '{"quoteStatus":{"from":2,"to":4}}', 'cs01', '2026-10-21 15:00:00.000', 'DMREQ820000905', 'cs01', 'cs01', '2026-10-21 15:00:00.000', '2026-10-21 15:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM order_status_log WHERE order_id = 8200009 AND action = 'QUOTE_REJECT');
INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand, before_reserved, after_reserved, reason_code, reason_note, biz_key, operator, operated_at, created_by, updated_by, created_at, updated_at)
SELECT 1, 1, 8200004, 2, '1.00', '10.00', '10.00', '0.00', '1.00', NULL, NULL, '8200004:1:2:DMSEED0001', 'cs01', '2026-10-22 10:10:00.000', 'cs01', 'cs01', '2026-10-22 10:10:00.000', '2026-10-22 10:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM part_stock_txn WHERE biz_key = '8200004:1:2:DMSEED0001');
INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand, before_reserved, after_reserved, reason_code, reason_note, biz_key, operator, operated_at, created_by, updated_by, created_at, updated_at)
SELECT 1, 1, 8200009, 2, '1.00', '10.00', '10.00', '1.00', '2.00', NULL, NULL, '8200009:1:2:DMSEED0002', 'cs01', '2026-10-21 12:40:00.000', 'cs01', 'cs01', '2026-10-21 12:40:00.000', '2026-10-21 12:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM part_stock_txn WHERE biz_key = '8200009:1:2:DMSEED0002');
INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand, before_reserved, after_reserved, reason_code, reason_note, biz_key, operator, operated_at, created_by, updated_by, created_at, updated_at)
SELECT 1, 1, 8200009, 3, '1.00', '10.00', '10.00', '2.00', '1.00', 1, NULL, '8200009:1:3:DMSEED0003', 'cs01', '2026-10-21 15:00:00.000', 'cs01', 'cs01', '2026-10-21 15:00:00.000', '2026-10-21 15:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM part_stock_txn WHERE biz_key = '8200009:1:3:DMSEED0003');
INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand, before_reserved, after_reserved, reason_code, reason_note, biz_key, operator, operated_at, created_by, updated_by, created_at, updated_at)
SELECT 2, 1, 8200005, 2, '1.00', '10.00', '10.00', '0.00', '1.00', NULL, NULL, '8200005:2:2:DMSEED0004', 'cs01', '2026-10-22 15:00:00.000', 'cs01', 'cs01', '2026-10-22 15:00:00.000', '2026-10-22 15:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM part_stock_txn WHERE biz_key = '8200005:2:2:DMSEED0004');
INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand, before_reserved, after_reserved, reason_code, reason_note, biz_key, operator, operated_at, created_by, updated_by, created_at, updated_at)
SELECT 2, 1, 8200005, 4, '1.00', '10.00', '9.00', '1.00', '0.00', NULL, NULL, '8200005:2:4:DMSEED0005', 'cs01', '2026-10-23 11:40:00.000', 'cs01', 'cs01', '2026-10-23 11:40:00.000', '2026-10-23 11:40:00.000'
WHERE NOT EXISTS (SELECT 1 FROM part_stock_txn WHERE biz_key = '8200005:2:4:DMSEED0005');
INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand, before_reserved, after_reserved, reason_code, reason_note, biz_key, operator, operated_at, created_by, updated_by, created_at, updated_at)
SELECT 3, 1, 8200007, 2, '1.00', '10.00', '10.00', '0.00', '1.00', NULL, NULL, '8200007:3:2:DMSEED0006', 'cs01', '2026-10-18 14:10:00.000', 'cs01', 'cs01', '2026-10-18 14:10:00.000', '2026-10-18 14:10:00.000'
WHERE NOT EXISTS (SELECT 1 FROM part_stock_txn WHERE biz_key = '8200007:3:2:DMSEED0006');
INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand, before_reserved, after_reserved, reason_code, reason_note, biz_key, operator, operated_at, created_by, updated_by, created_at, updated_at)
SELECT 3, 1, 8200007, 4, '1.00', '10.00', '9.00', '1.00', '0.00', NULL, NULL, '8200007:3:4:DMSEED0007', 'cs01', '2026-10-20 11:20:00.000', 'cs01', 'cs01', '2026-10-20 11:20:00.000', '2026-10-20 11:20:00.000'
WHERE NOT EXISTS (SELECT 1 FROM part_stock_txn WHERE biz_key = '8200007:3:4:DMSEED0007');
INSERT INTO part_usage (order_id, part_id, branch_id, reserved_qty, consumed_qty, returned_qty, unit_price_snapshot, created_by, updated_by, created_at, updated_at)
SELECT 8200004, 1, 1, '1.00', '0.00', '0.00', '899.00', 'cs01', 'cs01', '2026-10-20 12:00:00.000', '2026-10-20 12:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM part_usage WHERE order_id = 8200004 AND part_id = 1);
INSERT INTO part_usage (order_id, part_id, branch_id, reserved_qty, consumed_qty, returned_qty, unit_price_snapshot, created_by, updated_by, created_at, updated_at)
SELECT 8200009, 1, 1, '1.00', '0.00', '0.00', '899.00', 'cs01', 'cs01', '2026-10-20 12:00:00.000', '2026-10-20 12:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM part_usage WHERE order_id = 8200009 AND part_id = 1);
INSERT INTO part_usage (order_id, part_id, branch_id, reserved_qty, consumed_qty, returned_qty, unit_price_snapshot, created_by, updated_by, created_at, updated_at)
SELECT 8200005, 2, 1, '1.00', '1.00', '0.00', '299.00', 'cs01', 'cs01', '2026-10-20 12:00:00.000', '2026-10-20 12:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM part_usage WHERE order_id = 8200005 AND part_id = 2);
INSERT INTO part_usage (order_id, part_id, branch_id, reserved_qty, consumed_qty, returned_qty, unit_price_snapshot, created_by, updated_by, created_at, updated_at)
SELECT 8200007, 3, 1, '1.00', '1.00', '0.00', '129.00', 'cs01', 'cs01', '2026-10-20 12:00:00.000', '2026-10-20 12:00:00.000'
WHERE NOT EXISTS (SELECT 1 FROM part_usage WHERE order_id = 8200007 AND part_id = 3);

-- 余额推进：仅当当前仍是种子基线时执行（避免覆盖他人的库存写入）
UPDATE part_stock SET qty_on_hand = 10.00, qty_reserved = 1.00, version = version + 3,
       updated_by = 'cs01', updated_at = '2026-10-22 10:10:00.000'
 WHERE part_id = 1 AND branch_id = 1 AND qty_on_hand = 10.00 AND qty_reserved = 0.00;
UPDATE part_stock SET qty_on_hand = 9.00, qty_reserved = 0.00, version = version + 2,
       updated_by = 'cs01', updated_at = '2026-10-23 11:40:00.000'
 WHERE part_id = 2 AND branch_id = 1 AND qty_on_hand = 10.00 AND qty_reserved = 0.00;
UPDATE part_stock SET qty_on_hand = 9.00, qty_reserved = 0.00, version = version + 2,
       updated_by = 'cs01', updated_at = '2026-10-20 11:20:00.000'
 WHERE part_id = 3 AND branch_id = 1 AND qty_on_hand = 10.00 AND qty_reserved = 0.00;

COMMIT;
