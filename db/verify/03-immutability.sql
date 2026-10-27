-- =============================================================================
-- 03-immutability.sql —— 不可变性验收（触发器 / R-I1 / Q-I2 / A-I5 / 质检待判定）
-- 依据 docs/design/09-db-schema.md §3.14、§3.15、§3.18、§3.20、§3.21 + 本轮定稿判据
--
-- 运行方式（必须带 --force：本文件的主体就是「故意让它报错」）：
--   MYSQL_PWD=$DB_PASSWORD "<mysql>" -h 127.0.0.1 -P 3306 -uroot \
--     --default-character-set=utf8mb4 --force wxxm_test < db/verify/03-immutability.sql
--
-- 判读：每条用例都覆盖「应成功」与「应失败」两侧 —— 只测失败侧会写出永远通过的空测试。
--   · 应失败 → 必须出现 ERROR 1644（SIGNAL SQLSTATE '45000'）
--   · 应成功 → 必须出现对应 OKnn 标记
--
-- 判据定稿（「排除唯一允许态」，不「列举禁止态」）：
--   内容冻结 = OLD.status <> 1（只有 DRAFT 可改）；
--   状态回退 = NEW.status = 1 AND OLD.status <> 1 一律拒绝。
--   仍允许：quote 3→6（被取代）、2→4（拒绝）、2/3→5（作废）；report 2→3（作废）。
--
-- 清理方式：**整个文件跑在一个事务里，末尾 ROLLBACK**。
--   原因：已签发/已作废的行既不能改内容、也不能删，更不能改回草稿（守卫已补齐），
--   所以「用 DELETE 收尾」这条路已经不存在了 —— 事务回滚是唯一干净、可重复的做法，
--   且连接意外中断时 MySQL 会自动回滚，不会留脏数据。
-- =============================================================================

SET NAMES utf8mb4;

START TRANSACTION;

-- ===========================================================================
-- 1. 夹具：五种状态的报价版本 + 两条明细
-- ===========================================================================
INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                           tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                           confirmed_by, confirmed_at, created_by, updated_by)
VALUES (9301, 9301, 1, 3, 100.00, 13.00, 113.00, 0.1300, 0.00, 0.00,
        JSON_OBJECT('k', 'confirmed'), REPEAT('1', 64), 'cs01', NOW(3), 'verify', 'verify');

INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                           tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                           void_reason, created_by, updated_by)
VALUES (9302, 9302, 1, 5, 100.00, 13.00, 113.00, 0.1300, 0.00, 0.00,
        JSON_OBJECT('k', 'void'), REPEAT('2', 64), 1, 'verify', 'verify');

INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                           tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                           created_by, updated_by)
VALUES (9303, 9303, 1, 6, 100.00, 13.00, 113.00, 0.1300, 0.00, 0.00,
        JSON_OBJECT('k', 'superseded'), REPEAT('3', 64), 'verify', 'verify');

INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                           tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                           sent_at, created_by, updated_by)
VALUES (9304, 9304, 1, 2, 100.00, 13.00, 113.00, 0.1300, 0.00, 0.00,
        JSON_OBJECT('k', 'sent'), REPEAT('4', 64), NOW(3), 'verify', 'verify');

INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                           tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                           created_by, updated_by)
VALUES (9305, 9305, 1, 1, 100.00, 13.00, 113.00, 0.1300, 0.00, 0.00,
        JSON_OBJECT('k', 'draft'), REPEAT('5', 64), 'verify', 'verify');

-- 明细：9301 属于 SENT(9304)，9302 属于 DRAFT(9305)
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot,
                        unit_snapshot, unit_price, qty, amount, created_by, updated_by)
VALUES (9301, 9304, 1, 2, 1, '屏幕总成', '件', 100.00, 1.00, 100.00, 'verify', 'verify');
INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot,
                        unit_snapshot, unit_price, qty, amount, created_by, updated_by)
VALUES (9302, 9305, 1, 1, NULL, '拆机工时', '小时', 50.00, 1.00, 50.00, 'verify', 'verify');

-- 夹具：报告 ISSUED / VOID / DRAFT
INSERT INTO report_version (id, report_no, order_id, version_no, status, template_code, template_version,
                            snapshot_json, content_hash, generated_by, generated_at,
                            issued_by, issued_at, created_by, updated_by)
VALUES (9301, 'WGVERIFY9301', 9301, 1, 2, 'NORMAL', 'v1', JSON_OBJECT('r', 'issued'),
        REPEAT('6', 64), 'tech01', NOW(3), 'mgr01', NOW(3), 'tech01', 'tech01');

INSERT INTO report_version (id, report_no, order_id, version_no, status, template_code, template_version,
                            snapshot_json, content_hash, generated_by, generated_at,
                            void_reason, created_by, updated_by)
VALUES (9302, 'WGVERIFY9302', 9302, 1, 3, 'NORMAL', 'v1', JSON_OBJECT('r', 'void'),
        REPEAT('7', 64), 'tech01', NOW(3), '作废：客户信息错误', 'tech01', 'tech01');

INSERT INTO report_version (id, report_no, order_id, version_no, status, template_code, template_version,
                            snapshot_json, content_hash, generated_by, generated_at,
                            created_by, updated_by)
VALUES (9303, 'WGVERIFY9303', 9303, 1, 1, 'NORMAL', 'v1', JSON_OBJECT('r', 'draft'),
        REPEAT('8', 64), 'tech01', NOW(3), 'tech01', 'tech01');

-- 夹具：质检轮次（9301 有待判定项 conclusion=3；9302 全部合格）
INSERT INTO qc_check (id, order_id, round_no, result, created_by, updated_by)
VALUES (9301, 9301, 1, 0, 'qc01', 'qc01');
INSERT INTO qc_item (id, qc_check_id, check_code, check_name, conclusion, created_by, updated_by)
VALUES (9301, 9301, 'PENDING_ITEM', '待判定项', 3, 'qc01', 'qc01');
INSERT INTO qc_check (id, order_id, round_no, result, created_by, updated_by)
VALUES (9302, 9302, 1, 0, 'qc01', 'qc01');
INSERT INTO qc_item (id, qc_check_id, check_code, check_name, conclusion, created_by, updated_by)
VALUES (9302, 9302, 'OK_ITEM', '合格项', 1, 'qc01', 'qc01');

-- 夹具：售后事件（9301 CLOSED；9302 PROCESSING）
INSERT INTO after_sales_case (id, case_no, order_id, type, status, reason, opened_at, closed_at,
                              close_note, created_by, updated_by)
VALUES (9301, 'SHVERIFY9301', 9301, 3, 4, '已关闭投诉', NOW(3), NOW(3), '已关闭', 'cs01', 'cs01');
INSERT INTO after_sales_case (id, case_no, order_id, type, status, reason, opened_at, created_by, updated_by)
VALUES (9302, 'SHVERIFY9302', 9302, 3, 2, '处理中投诉', NOW(3), 'cs01', 'cs01');

SELECT 'FIXTURES_READY' AS marker;

-- ===========================================================================
-- 2. quote_version：非草稿 → 内容冻结（**SENT 也必须冻结**）
-- ===========================================================================
-- 应当失败 → ERROR 1644 IMMUTABLE（CONFIRMED 后改金额）
UPDATE quote_version SET amount_net = 90.00, amount_gross = 103.00 WHERE id = 9301;

-- 应当失败 → ERROR 1644 IMMUTABLE（VOID 后改快照）
UPDATE quote_version SET snapshot_json = JSON_OBJECT('k', 'tampered') WHERE id = 9302;

-- 应当失败 → ERROR 1644 IMMUTABLE（SUPERSEDED 后改哈希）
UPDATE quote_version SET snapshot_hash = REPEAT('9', 64) WHERE id = 9303;

-- 应当失败 → ERROR 1644 IMMUTABLE（**SENT 后原地改价 —— 本轮补上的最隐蔽的洞**）
UPDATE quote_version SET amount_net = 90.00, amount_gross = 103.00 WHERE id = 9304;

-- ===========================================================================
-- 3. quote_version：禁止回到草稿（2/3/5 → 1）
-- ===========================================================================
-- 应当失败 → ERROR 1644 ILLEGAL（**SENT 2→1，本轮补的洞**）
UPDATE quote_version SET status = 1 WHERE id = 9304;

-- 应当失败 → ERROR 1644 ILLEGAL（CONFIRMED 3→1）
UPDATE quote_version SET status = 1 WHERE id = 9301;

-- 应当失败 → ERROR 1644 ILLEGAL（VOID 5→1）
UPDATE quote_version SET status = 1 WHERE id = 9302;

-- 应当成功：3→6（被取代）是合法的一次性终态转换，不属于「改内容」也不属于「回草稿」
UPDATE quote_version SET status = 6 WHERE id = 9301;
SELECT 'OK01' AS marker;

-- 应当成功：DRAFT 里的内容本来就可以改
UPDATE quote_version SET snapshot_json = JSON_OBJECT('k', 'draft-v2'),
                         amount_net = 90.00, amount_gross = 103.00
 WHERE id = 9305;
SELECT 'OK02' AS marker;

-- ===========================================================================
-- 4. quote_item：非 DRAFT 父版本 → 明细冻结（改与删都拒绝）
-- ===========================================================================
-- 应当失败 → ERROR 1644（父版本是 SENT(2)，明细冻结）
UPDATE quote_item SET amount = 1.00, qty = 0.01 WHERE id = 9301;

-- 应当失败 → ERROR 1644（父版本是 SENT，禁止删除明细）
DELETE FROM quote_item WHERE id = 9301;

-- 应当成功：父版本是 DRAFT(1)，可改
UPDATE quote_item SET amount = 60.00, qty = 1.20 WHERE id = 9302;
SELECT 'OK03' AS marker;

-- 应当成功：父版本是 DRAFT，可删除
DELETE FROM quote_item WHERE id = 9302;
SELECT 'OK04' AS marker;

-- ===========================================================================
-- 5. report_version：非草稿 → 内容冻结 / 不可回草稿 / 不可物理删除
-- ===========================================================================
-- 应当失败 → ERROR 1644 IMMUTABLE（ISSUED 后改快照）
UPDATE report_version SET snapshot_json = JSON_OBJECT('r', 'tampered') WHERE id = 9301;

-- 应当失败 → ERROR 1644 IMMUTABLE（VOID 后改 content_hash —— 作废不是绕开不可变的后门）
UPDATE report_version SET content_hash = REPEAT('0', 64) WHERE id = 9302;

-- 应当失败 → ERROR 1644 ILLEGAL（ISSUED 2→1）
UPDATE report_version SET status = 1 WHERE id = 9301;

-- 应当失败 → ERROR 1644 ILLEGAL（VOID 3→1）
UPDATE report_version SET status = 1 WHERE id = 9302;

-- 应当失败 → ERROR 1644 IMMUTABLE（已作废报告禁止物理删除）
DELETE FROM report_version WHERE id = 9302;

-- 应当成功：2→3 作废（同时补 void_reason，由 ck_rv_void 兜底）
UPDATE report_version SET status = 3, void_reason = '客户信息填写错误，重新签发'
 WHERE id = 9301;
SELECT 'OK05' AS marker;

-- 应当成功：草稿态可改快照
UPDATE report_version SET snapshot_json = JSON_OBJECT('r', 'draft-v2') WHERE id = 9303;
SELECT 'OK06' AS marker;

-- 应当成功：草稿从未签发，可以物理删除（bd 触发器判据是 OLD.status <> 1）
DELETE FROM report_version WHERE id = 9303;
SELECT 'OK07' AS marker;

-- ===========================================================================
-- 6. qc_check：存在 conclusion=3 时 result 不得为 1（把待判定当通过）
-- ===========================================================================
-- 应当失败 → ERROR 1644（有待判定项时置 result=1；补全 inspector/checked_at 以排除 ck_qc_checked 干扰）
UPDATE qc_check SET result = 1, inspector = 'qc01', checked_at = NOW(3) WHERE id = 9301;

-- 应当成功：全部 conclusion=1 时置 result=1
UPDATE qc_check SET result = 1, inspector = 'qc01', checked_at = NOW(3) WHERE id = 9302;
SELECT 'OK08' AS marker;

-- ===========================================================================
-- 7. after_sales_case：已关闭/已拒绝不可改（A-I5）
-- ===========================================================================
-- 应当失败 → ERROR 1644（CLOSED 后改 reason）
UPDATE after_sales_case SET reason = '偷偷改原因' WHERE id = 9301;

-- 应当成功：处理中事件可改原因
UPDATE after_sales_case SET reason = '补充：客户已回访' WHERE id = 9302;
SELECT 'OK09' AS marker;

-- ===========================================================================
-- 8. 回滚：本文件所有夹具与改动一起消失（可重复执行，且不依赖任何「后门」）
-- ===========================================================================
ROLLBACK;

-- 复核（必须在 ROLLBACK 之后）：六张夹具表必须回到 0 行
SELECT '90_rollback_left_nothing' AS check_name, '0' AS expected,
       CAST((SELECT COUNT(*) FROM quote_version)
          + (SELECT COUNT(*) FROM quote_item)
          + (SELECT COUNT(*) FROM report_version)
          + (SELECT COUNT(*) FROM qc_check)
          + (SELECT COUNT(*) FROM qc_item)
          + (SELECT COUNT(*) FROM after_sales_case) AS CHAR) AS actual,
       IF((SELECT COUNT(*) FROM quote_version)
          + (SELECT COUNT(*) FROM quote_item)
          + (SELECT COUNT(*) FROM report_version)
          + (SELECT COUNT(*) FROM qc_check)
          + (SELECT COUNT(*) FROM qc_item)
          + (SELECT COUNT(*) FROM after_sales_case) = 0, 'PASS', 'FAIL') AS result;

-- EXPECT: OK=9 ERROR1644=16
