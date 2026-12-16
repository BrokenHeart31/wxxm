-- 到货属于网点，无需为入库创建维修单。保留历史入库的原工单关联。
ALTER TABLE part_stock_txn
    DROP CHECK ck_pst_order_required,
    ADD CONSTRAINT ck_pst_order_link CHECK (
        txn_type = 1 OR (txn_type = 7 AND order_id IS NULL)
        OR (txn_type BETWEEN 2 AND 6 AND order_id IS NOT NULL)
    );
SELECT COUNT(*) AS should_be_1 FROM information_schema.table_constraints
 WHERE table_schema = DATABASE() AND table_name = 'part_stock_txn'
   AND constraint_name = 'ck_pst_order_link' AND enforced = 'YES';
