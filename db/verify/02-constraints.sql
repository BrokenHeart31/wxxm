-- =============================================================================
-- 02-constraints.sql —— CHECK / UNIQUE / 活跃唯一 的「双向」约束验收
-- 依据 docs/design/09-db-schema.md §1.3（活跃唯一四步）、§5（不变量 → DB 实现映射）
--
-- 运行方式（必须带 --force，否则 mysql 客户端遇第一个错误就中断）：
--   MYSQL_PWD=$DB_PASSWORD "<mysql>" -h 127.0.0.1 -P 3306 -uroot \
--     --default-character-set=utf8mb4 --force wxxm_test < db/verify/02-constraints.sql
--   或直接： bash db/verify/run-verify.sh
--
-- 判读规则（run-verify.sh 自动比对）：
--   · 每个「应当失败」的用例前有注释标明预期错误码；实际输出里必须出现对应
--     「ERROR 3819」（CHECK 违反）或「ERROR 1062」（唯一键冲突）。
--   · 每个「应当成功」的用例后紧跟 `SELECT 'OKnn'` —— 缺失即说明该 DML 被误拒。
--   · 文件末尾的 EXPECT 行给出各计数契约，由 run-verify.sh 与本文件实际输出比对。
--
-- ⚠️ 只测「失败侧」会写出永远通过的空测试；本文件每类约束都同时覆盖成功侧。
-- ⚠️ 夹具 id 一律落在 9000+，脚本首尾各清一次，跑完不留行。
-- =============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 0. 前置清理（保证可重复执行；只删 9000+ 夹具）
-- ---------------------------------------------------------------------------
DELETE FROM part_stock_txn  WHERE id >= 9000;
DELETE FROM part_usage      WHERE id >= 9000;
DELETE FROM quote_item      WHERE id >= 9000;
DELETE FROM quote_version   WHERE id >= 9000;
DELETE FROM diagnosis_revision WHERE id >= 9000;
DELETE FROM order_status_log WHERE id >= 9000;
DELETE FROM report_version  WHERE id >= 9000;
DELETE FROM qc_item         WHERE id >= 9000;
DELETE FROM qc_check        WHERE id >= 9000;
DELETE FROM after_sales_case WHERE id >= 9000;
DELETE FROM approval_record WHERE id >= 9000;
DELETE FROM attachment      WHERE id >= 9000;
DELETE FROM idempotency_record WHERE id >= 9000;
DELETE FROM part_stock      WHERE id >= 9000;
DELETE FROM part            WHERE id >= 9000;
DELETE FROM device          WHERE id >= 9000;
DELETE FROM customer        WHERE id >= 9000;
DELETE FROM repair_order    WHERE id >= 9000;

-- ===========================================================================
-- 1. repair_order：状态闭集 + 交付完整性（09 §9 第 1 条：DELIVER 必须一条 UPDATE）
-- ===========================================================================
-- 应当成功：建一张 S10 工单（无外键，customer_id/device_id 只需填得上）
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc, created_by, updated_by)
VALUES (9001, 'WXVERIFY9001', 9001, 9001, 1, 10, 'verify fixture', 'verify', 'verify');
SELECT 'OK01' AS marker;

-- 应当失败 → ERROR 3819：status 不在 (10,20,30,40,50,60,70,80)
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc, created_by, updated_by)
VALUES (9002, 'WXVERIFY9002', 9001, 9001, 1, 15, 'illegal status', 'verify', 'verify');

-- 应当失败 → ERROR 3819：拆两步交付（只改 status=70，不写签收/收款/质保到期日）
UPDATE repair_order SET status = 70 WHERE id = 9001;

-- 应当成功：一条 UPDATE 同时写 status + 四个交付字段 + warranty_end_at
UPDATE repair_order
   SET status = 70,
       delivered_at = NOW(3),
       receiver_name = '张三',
       receiver_phone = '13900000000',
       paid_amount = 113.00,
       warranty_end_at = '2027-10-27'
 WHERE id = 9001;
SELECT 'OK02' AS marker;

-- ===========================================================================
-- 2. quote_version：Q-I1 活跃唯一 / 金额一致性 / 作废留原因
-- ===========================================================================
-- 应当成功：order 9001 的第 1 版 DRAFT
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                           tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                           created_by, updated_by)
VALUES (9001, 9001, 1, 1, 100.00, 13.00, 113.00, 0.1300, 0.00, 0.00,
        JSON_OBJECT('lines', 1), REPEAT('a', 64), 'verify', 'verify');
SELECT 'OK03' AS marker;

-- 应当失败 → ERROR 1062：同订单第 2 个 DRAFT（uk_qv_active 守护 Q-I1）
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                           tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                           created_by, updated_by)
VALUES (9002, 9001, 2, 1, 100.00, 13.00, 113.00, 0.1300, 0.00, 0.00,
        JSON_OBJECT('lines', 1), REPEAT('a', 64), 'verify', 'verify');

-- 应当成功：同订单一个 CONFIRMED(active_flag=NULL) 与一个 DRAFT 可以共存（Q-I1 反向证明）
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                           tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                           confirmed_by, confirmed_at, created_by, updated_by)
VALUES (9003, 9001, 3, 3, 100.00, 13.00, 113.00, 0.1300, 0.00, 0.00,
        JSON_OBJECT('lines', 1), REPEAT('b', 64), 'cs01', NOW(3), 'verify', 'verify');
SELECT 'OK04' AS marker;

-- 应当失败 → ERROR 3819：amount_gross <> amount_net + tax_amount（ck_qv_gross）
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                           tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                           created_by, updated_by)
VALUES (9004, 9001, 4, 4, 100.00, 13.00, 113.01, 0.1300, 0.00, 0.00,
        JSON_OBJECT('lines', 1), REPEAT('c', 64), 'verify', 'verify');

-- 应当失败 → ERROR 3819：amount_net 为负（ck_qv_amount）
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                           tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                           created_by, updated_by)
VALUES (9005, 9001, 5, 4, -0.01, 0.00, -0.01, 0.1300, 0.00, 0.00,
        JSON_OBJECT('lines', 1), REPEAT('d', 64), 'verify', 'verify');

-- 应当失败 → ERROR 3819：status=5(VOID) 但 void_reason 为 NULL（ck_qv_void）
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                           tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                           created_by, updated_by)
VALUES (9006, 9001, 6, 5, 0.00, 0.00, 0.00, 0.0000, 0.00, 0.00,
        JSON_OBJECT('lines', 0), REPEAT('e', 64), 'verify', 'verify');

-- ===========================================================================
-- 3. quote_item：item_type/part_id/qty/行金额 约束
-- ===========================================================================
-- 应当成功：DRAFT(9001) 下的配件行
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot,
                        unit_snapshot, unit_price, qty, amount, created_by, updated_by)
VALUES (9001, 9001, 1, 2, 1, '屏幕总成', '件', 899.00, 1.00, 899.00, 'verify', 'verify');
SELECT 'OK05' AS marker;

-- 应当失败 → ERROR 3819：配件行(2) 必须给 part_id（ck_qi_part）
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot,
                        unit_snapshot, unit_price, qty, amount, created_by, updated_by)
VALUES (9002, 9001, 2, 2, NULL, '配件行缺 part_id', '件', 10.00, 1.00, 10.00, 'verify', 'verify');

-- 应当失败 → ERROR 3819：qty 必须 > 0（ck_qi_qty）
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot,
                        unit_snapshot, unit_price, qty, amount, created_by, updated_by)
VALUES (9003, 9001, 3, 1, NULL, '工时', '小时', 10.00, 0.00, 0.00, 'verify', 'verify');

-- 应当失败 → ERROR 1062：同版本同 line_no（uk_qi_version_line）
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot,
                        unit_snapshot, unit_price, qty, amount, created_by, updated_by)
VALUES (9004, 9001, 1, 1, NULL, '重复行号', '小时', 10.00, 1.00, 10.00, 'verify', 'verify');

-- ===========================================================================
-- 4. diagnosis_revision：NFF 必须声明无需质检 + 版本号唯一
-- ===========================================================================
-- 应当成功：可修 + 需质检
INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, suggested_action,
                                qc_required, material_change, created_by, updated_by)
VALUES (9001, 9001, 1, 'SCREEN', 1, '更换屏幕总成', 1, 0, 'tech01', 'tech01');
SELECT 'OK06' AS marker;

-- 应当失败 → ERROR 3819：result=2(NFF) 却要求质检（ck_dr_nff_qc）
INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, suggested_action,
                                qc_required, material_change, created_by, updated_by)
VALUES (9002, 9001, 2, 'NFF', 2, 'NFF 需 qc_required=0', 1, 0, 'tech01', 'tech01');

-- 应当失败 → ERROR 1062：同工单同 revision_no（uk_dr_order_rev，D-I1）
INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, suggested_action,
                                qc_required, material_change, created_by, updated_by)
VALUES (9003, 9001, 1, 'SCREEN', 1, '重复版本号', 1, 0, 'tech01', 'tech01');

-- ===========================================================================
-- 5. part_stock：P-I3 库存非负（余额约束）
-- ===========================================================================
-- 应当失败 → ERROR 3819：qty_reserved > qty_on_hand（ck_ps_balance）
INSERT INTO part_stock (id, part_id, branch_id, qty_on_hand, qty_reserved, version, created_by, updated_by)
VALUES (9001, 9001, 1, 1.00, 2.00, 0, 'verify', 'verify');

-- 应当成功：合法余额
INSERT INTO part_stock (id, part_id, branch_id, qty_on_hand, qty_reserved, version, created_by, updated_by)
VALUES (9002, 9001, 1, 5.00, 0.00, 0, 'verify', 'verify');
SELECT 'OK07' AS marker;

-- ===========================================================================
-- 6. part_stock_txn：七值闭集 / qty 正数 / ADJUST 无工单 / SCRAP+ADJUST 审批 / 原因码 / P-I2
-- ===========================================================================
-- 应当成功：IN 入库流水
INSERT INTO part_stock_txn (id, part_id, branch_id, order_id, txn_type, qty,
                            before_on_hand, after_on_hand, before_reserved, after_reserved,
                            biz_key, operator, created_by, updated_by)
VALUES (9001, 9001, 1, 9001, 1, 5.00, 0.00, 5.00, 0.00, 0.00,
        'V:9001:9001:IN:REQ1', 'wh01', 'wh01', 'wh01');
SELECT 'OK08' AS marker;

-- 应当失败 → ERROR 3819：qty 为负（ck_pst_qty，ADR-0041 禁止用负 qty 表达方向）
INSERT INTO part_stock_txn (id, part_id, branch_id, order_id, txn_type, qty,
                            before_on_hand, after_on_hand, before_reserved, after_reserved,
                            biz_key, operator, created_by, updated_by)
VALUES (9002, 9001, 1, 9001, 1, -5.00, 0.00, 5.00, 0.00, 0.00,
        'V:9001:9001:IN:NEG', 'wh01', 'wh01', 'wh01');

-- 应当失败 → ERROR 3819：ADJUST(7) 必须 order_id IS NULL（ck_pst_order_required）
INSERT INTO part_stock_txn (id, part_id, branch_id, order_id, txn_type, qty,
                            before_on_hand, after_on_hand, before_reserved, after_reserved,
                            reason_code, approval_id, biz_key, operator, created_by, updated_by)
VALUES (9003, 9001, 1, 9001, 7, 1.00, 0.00, 1.00, 0.00, 0.00,
        1, 9001, 'V:9001:9001:ADJ', 'wh01', 'wh01', 'wh01');

-- 应当失败 → ERROR 3819：SCRAP(6) 必须给 approval_id（ck_pst_approval）
INSERT INTO part_stock_txn (id, part_id, branch_id, order_id, txn_type, qty,
                            before_on_hand, after_on_hand, before_reserved, after_reserved,
                            reason_code, biz_key, operator, created_by, updated_by)
VALUES (9004, 9001, 1, 9001, 6, 1.00, 5.00, 4.00, 0.00, 0.00,
        1, 'V:9001:9001:SCRAP', 'wh01', 'wh01', 'wh01');

-- 应当失败 → ERROR 3819：RELEASE(3) 必须给 reason_code（ck_pst_reason）
INSERT INTO part_stock_txn (id, part_id, branch_id, order_id, txn_type, qty,
                            before_on_hand, after_on_hand, before_reserved, after_reserved,
                            biz_key, operator, created_by, updated_by)
VALUES (9005, 9001, 1, 9001, 3, 1.00, 5.00, 5.00, 1.00, 0.00,
        'V:9001:9001:REL', 'wh01', 'wh01', 'wh01');

-- 应当失败 → ERROR 1062：同 biz_key 重复插入（uk_pst_biz_key，P-I2 防重复扣减）
INSERT INTO part_stock_txn (id, part_id, branch_id, order_id, txn_type, qty,
                            before_on_hand, after_on_hand, before_reserved, after_reserved,
                            biz_key, operator, created_by, updated_by)
VALUES (9006, 9001, 1, 9001, 1, 5.00, 0.00, 5.00, 0.00, 0.00,
        'V:9001:9001:IN:REQ1', 'wh01', 'wh01', 'wh01');

-- ===========================================================================
-- 7. qc_check / qc_item：不合格必须有备注
-- ===========================================================================
-- 应当成功：质检轮次头（进行中）
INSERT INTO qc_check (id, order_id, round_no, result, created_by, updated_by)
VALUES (9001, 9001, 1, 0, 'qc01', 'qc01');
SELECT 'OK09' AS marker;

-- 应当失败 → ERROR 3819：conclusion=2(不合格) 但 remark 为 NULL（ck_qci_fail_remark）
INSERT INTO qc_item (id, qc_check_id, check_code, check_name, conclusion, remark, created_by, updated_by)
VALUES (9001, 9001, 'SCRATCH', '外观划痕', 2, NULL, 'qc01', 'qc01');

-- 应当成功：合格项不需要备注
INSERT INTO qc_item (id, qc_check_id, check_code, check_name, conclusion, created_by, updated_by)
VALUES (9002, 9001, 'SCREEN_ON', '屏幕点亮', 1, 'qc01', 'qc01');
SELECT 'OK10' AS marker;

-- ===========================================================================
-- 8. report_version：签发必须留痕 + 报告号版本级唯一
-- ===========================================================================
-- 应当成功：草稿版
INSERT INTO report_version (id, report_no, order_id, version_no, status, template_code,
                            template_version, snapshot_json, content_hash, generated_by, generated_at,
                            created_by, updated_by)
VALUES (9001, 'WGVERIFY9001', 9001, 1, 1, 'NORMAL', 'v1', JSON_OBJECT('a', 1),
        REPEAT('1', 64), 'tech01', NOW(3), 'tech01', 'tech01');
SELECT 'OK11' AS marker;

-- 应当失败 → ERROR 3819：status=2(ISSUED) 但缺 issued_by/issued_at（ck_rv_issued）
INSERT INTO report_version (id, report_no, order_id, version_no, status, template_code,
                            template_version, snapshot_json, content_hash, generated_by, generated_at,
                            created_by, updated_by)
VALUES (9002, 'WGVERIFY9002', 9001, 2, 2, 'NORMAL', 'v1', JSON_OBJECT('a', 1),
        REPEAT('2', 64), 'tech01', NOW(3), 'tech01', 'tech01');

-- 应当失败 → ERROR 1062：重复 report_no（uk_rv_report_no，版本级唯一）
INSERT INTO report_version (id, report_no, order_id, version_no, status, template_code,
                            template_version, snapshot_json, content_hash, generated_by, generated_at,
                            created_by, updated_by)
VALUES (9003, 'WGVERIFY9001', 9001, 2, 1, 'NORMAL', 'v1', JSON_OBJECT('a', 2),
        REPEAT('3', 64), 'tech01', NOW(3), 'tech01', 'tech01');

-- ===========================================================================
-- 9. after_sales_case：A-I2 活跃唯一 / 退款必填金额
-- ===========================================================================
-- 应当成功：投诉事件 OPEN
INSERT INTO after_sales_case (id, case_no, order_id, type, status, reason, opened_at, created_by, updated_by)
VALUES (9001, 'SHVERIFY9001', 9001, 3, 1, '客户投诉响应慢', NOW(3), 'cs01', 'cs01');
SELECT 'OK12' AS marker;

-- 应当失败 → ERROR 3819：type=2(REFUND) 但 refund_amount 为 NULL（ck_asc_refund）
INSERT INTO after_sales_case (id, case_no, order_id, type, status, reason, opened_at, created_by, updated_by)
VALUES (9002, 'SHVERIFY9002', 9001, 2, 1, '退款但没金额', NOW(3), 'cs01', 'cs01');

-- 应当失败 → ERROR 1062：同原单同类型第 2 条活跃事件（uk_asc_active，A-I2）
INSERT INTO after_sales_case (id, case_no, order_id, type, status, reason, opened_at, created_by, updated_by)
VALUES (9003, 'SHVERIFY9003', 9001, 3, 2, '重复活跃投诉', NOW(3), 'cs01', 'cs01');

-- 应当成功：同原单同类型的「已关闭」事件不占活跃位（active_case=NULL）
INSERT INTO after_sales_case (id, case_no, order_id, type, status, reason, opened_at, closed_at,
                              close_note, created_by, updated_by)
VALUES (9004, 'SHVERIFY9004', 9001, 3, 4, '历史投诉', NOW(3), NOW(3), '已关闭', 'cs01', 'cs01');
SELECT 'OK13' AS marker;

-- ===========================================================================
-- 10. 其余表的小枚举/区间约束
-- ===========================================================================
-- 应当失败 → ERROR 3819：attachment.size_bytes 必须 > 0（ck_att_size）
INSERT INTO attachment (id, biz_type, biz_id, file_name, content_type, size_bytes, sha256,
                        storage_key, uploaded_by, created_by, updated_by)
VALUES (9001, 1, 9001, 'a.jpg', 'image/jpeg', 0, REPEAT('a', 64), 'k/9001', 'tech01', 'tech01', 'tech01');

-- 应当失败 → ERROR 3819：approval_record.biz_type 不在 (1,2,3,4,5,6,9)（ck_apr_type）
INSERT INTO approval_record (id, biz_type, biz_id, requested_by, approver, decision, approved_at,
                             created_by, updated_by)
VALUES (9001, 7, 9001, 'cs01', 'mgr01', 1, NOW(3), 'cs01', 'cs01');

-- 应当失败 → ERROR 3819：customer.type 不在 (1,2)（ck_customer_type）
INSERT INTO customer (id, name, phone, type, created_by, updated_by)
VALUES (9001, '类型非法', '19900009099', 3, 'cs01', 'cs01');

-- 应当失败 → ERROR 3819：device.warranty_months 为负（ck_device_warranty）
INSERT INTO device (id, customer_id, brand, model, sn, warranty_months, created_by, updated_by)
VALUES (9001, 9001, 'Brand', 'Model', 'SNVERIFY9001', -1, 'cs01', 'cs01');

-- 应当失败 → ERROR 3819：part.ref_price 超上限 999999.99（ck_part_ref_price）
INSERT INTO part (id, code, name, unit, ref_price, status, created_by, updated_by)
VALUES (9001, 'VERIFY-PRICE', '价格越界件', '件', 1000000.00, 1, 'wh01', 'wh01');

-- 应当失败 → ERROR 3819：idempotency_record.status=2 但无 response_code/body（ck_idem_succeeded）
INSERT INTO idempotency_record (id, scope, idem_key, request_hash, status, expires_at,
                                created_by, updated_by)
VALUES (9001, 'order:action', 'k-9001', REPEAT('a', 64), 2, NOW(3), 'sys', 'sys');

-- 应当成功：合法的 PROCESSING 幂等占位
INSERT INTO idempotency_record (id, scope, idem_key, request_hash, status, expires_at,
                                created_by, updated_by)
VALUES (9002, 'order:action', 'k-9002', REPEAT('b', 64), 1, NOW(3), 'sys', 'sys');
SELECT 'OK14' AS marker;

-- 应当失败 → ERROR 1062：同 (scope, idem_key) 重复（uk_idem_scope_key）
INSERT INTO idempotency_record (id, scope, idem_key, request_hash, status, expires_at,
                                created_by, updated_by)
VALUES (9003, 'order:action', 'k-9002', REPEAT('c', 64), 1, NOW(3), 'sys', 'sys');

-- ===========================================================================
-- 11. 活跃唯一四步（09 §1.3）—— 必须成对执行，尤其第 ③ 步
--     只做「插两条活跃行报 1062」会漏掉「二次删除撞键」的假绿
-- ===========================================================================
-- ① 插 3 条同 phone 的客户 —— 第 2、3 条会因「同一活跃业务键」被拒，故逐条「先删后插」
--    这里严格按 §1.3 的语义执行：3 条同 phone 必须都能存在，只能是「短生命周期」场景。
--    实现：插 1 条 → 软删 → 插第 2 条 → 软删 → 插第 3 条（每一步都应成功）
INSERT INTO customer (id, name, phone, type, created_by, updated_by)
VALUES (9101, '客户甲', '19900009101', 1, 'cs01', 'cs01');
UPDATE customer SET deleted_at = NOW(3), updated_by = 'cs01' WHERE id = 9101;
INSERT INTO customer (id, name, phone, type, created_by, updated_by)
VALUES (9102, '客户乙', '19900009101', 1, 'cs01', 'cs01');
UPDATE customer SET deleted_at = NOW(3), updated_by = 'cs01' WHERE id = 9102;
INSERT INTO customer (id, name, phone, type, created_by, updated_by)
VALUES (9103, '客户丙', '19900009101', 1, 'cs01', 'cs01');
SELECT 'OK15' AS marker;   -- 三条同 phone 的软删历史可以共存

-- ② 再插 1 条同 phone 且未删除 —— 必须成功
UPDATE customer SET deleted_at = NOW(3), updated_by = 'cs01' WHERE id = 9103;
INSERT INTO customer (id, name, phone, type, created_by, updated_by)
VALUES (9104, '客户丁', '19900009101', 1, 'cs01', 'cs01');
SELECT 'OK16' AS marker;

-- ③ 再插第 2 条同 phone 且未删除 —— 必须 ERROR 1062（这一步是「约束真的生效」的唯一证据）
INSERT INTO customer (id, name, phone, type, created_by, updated_by)
VALUES (9105, '客户戊', '19900009101', 1, 'cs01', 'cs01');

-- ===========================================================================
-- 12. 尾部清理（跑完不留行；同时是「本文件自身可重复执行」的保证）
-- ===========================================================================
DELETE FROM part_stock_txn  WHERE id >= 9000;
DELETE FROM part_usage      WHERE id >= 9000;
DELETE FROM quote_item      WHERE id >= 9000;
DELETE FROM quote_version   WHERE id >= 9000;
DELETE FROM diagnosis_revision WHERE id >= 9000;
DELETE FROM order_status_log WHERE id >= 9000;
DELETE FROM report_version  WHERE id >= 9000;
DELETE FROM qc_item         WHERE id >= 9000;
DELETE FROM qc_check        WHERE id >= 9000;
DELETE FROM after_sales_case WHERE id >= 9000;
DELETE FROM approval_record WHERE id >= 9000;
DELETE FROM attachment      WHERE id >= 9000;
DELETE FROM idempotency_record WHERE id >= 9000;
DELETE FROM part_stock      WHERE id >= 9000;
DELETE FROM part            WHERE id >= 9000;
DELETE FROM device          WHERE id >= 9000;
DELETE FROM customer        WHERE id >= 9000;
DELETE FROM repair_order    WHERE id >= 9000;

-- EXPECT: OK=16 ERROR3819=22 ERROR1062=8
