#!/usr/bin/env bash
# =============================================================================
# 06-part-return.sh —— 配件退回量追溯验收（T-P111 / 设计 10 §6.2）
#
# 判据来源（**不得**为让用例变绿而改判据）：
#   · ADR-0041：`2 RESERVE`(+预留) / `3 RELEASE`(−预留) / `4 CONSUME`(−在手−预留) /
#               `5 RETURN`(**只 +在手，不动预留**) / `6 SCRAP` / `7 ADJUST`
#   · api-spec `endpoints-order.md`：`COMPLETE_REPAIR` 前置与 `N5` 的未结预留口径 =
#       SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END)
#     **不含 5**：退回不结算预留；剩余预留只能由 `POST /parts/releases` 释放。
#     若把 5 结算进来，聚合会与 `part_stock.qty_reserved` 脱节 →
#     `N5` 放行而预留仍锁在库里 → 库存永久锁死（组 5 就是这条的回归）。
#
# 六组（都是"只能靠真库证明"的东西）：
#   组 1  ck_pu_balance 兜底：直写 returned_qty > consumed_qty → ERROR 3819
#   组 2  条件 UPDATE：判据压进 WHERE，用尽后再执行 affected=0
#   组 3  重复 requestId：同 biz_key 插两次 → 第二次 ERROR 1062
#   组 4  台账聚合：2:(+2) 3:(−1) 4:(−1) → 0；再 2:(+2) → 2.00
#   组 5  RETURN 不结算预留：契约式=2.00=qty_reserved；含 5 的式子=0.00（反例）
#   组 6  并发退回：两连接同抢 consumed−returned=1 → 恰 1 个 affected=1
#
# 运行： bash db/verify/06-part-return.sh
# 退出码：0 = 全 PASS；1 = 有 FAIL；2 = 前置条件不满足
# 夹具：order_id 9900–9999、biz_key 前缀 'VERIFY:'；每组自建，末尾必清
# =============================================================================
set -uo pipefail   # 不用 -e：本脚本要"预期失败"的语句，错误必须被捕获

TARGET_DB='wxxm_test'
MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-3306}"
DB_USER="${DB_USER:-root}"
DB_NAME="${DB_NAME:-wxxm_test}"

: "${DB_PASSWORD:?环境变量 DB_PASSWORD 未设置。请先 export DB_PASSWORD=...}"

PASS_CNT=0
FAIL_CNT=0
pass() { PASS_CNT=$((PASS_CNT + 1)); echo "[PASS] $*"; }
fail() { FAIL_CNT=$((FAIL_CNT + 1)); echo "[FAIL] $*"; }

sql() {  # sql "<SQL>"  → stdout+stderr 合并；调用方自行解析
  MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" \
    -h "${DB_HOST}" -P "${DB_PORT}" -u "${DB_USER}" \
    --default-character-set=utf8mb4 -N -B "${DB_NAME}" -e "$1" 2>&1 | tr -d '\r'
}
val() { sql "$1" | tail -1; }

# 每组进入前清自己的订单域：不依赖"上一轮是否正常退出"，残留一律先删掉。
reset_order() {
  sql "DELETE FROM part_stock_txn WHERE order_id = $1;" >/dev/null 2>&1
  sql "DELETE FROM part_usage WHERE order_id = $1;"     >/dev/null 2>&1
}

cleanup() {
  sql "DELETE FROM part_stock_txn WHERE biz_key LIKE 'VERIFY:%';"                 >/dev/null 2>&1
  sql "DELETE FROM part_usage WHERE order_id BETWEEN 9900 AND 9999;"              >/dev/null 2>&1
  sql "DELETE FROM part_stock WHERE part_id = 9900;"                              >/dev/null 2>&1
  sql "DELETE FROM part WHERE id = 9900;"                                         >/dev/null 2>&1
}

# ⚠️ **不要用 `trap ... EXIT`**：bash 的 EXIT trap 会被 `$(...)` 子 shell 继承并执行，
#    于是每一次 `val`/`sql` 取值都会触发一次 cleanup，把刚建好的夹具删掉 →
#    症状是"组 1 读不到行、组 3 第一次 INSERT 就 1062、组 4 聚合时有时无"（本轮实测踩过，
#    并因此误判为"并发进程互相清夹具"）。只在收到信号时清，正常路径由首尾显式 cleanup 负责。
trap cleanup INT TERM

echo "=============================================================="
echo " 06-part-return.sh   目标 ${DB_HOST}:${DB_PORT}/${DB_NAME}   password=***"
echo "=============================================================="

# --- 前置条件 ---
if [ "${DB_NAME}" != "${TARGET_DB}" ]; then
  echo "[ABORT] 只允许 ${TARGET_DB}，当前 '${DB_NAME}'。" >&2; exit 2
fi
if [ "$(val 'SELECT DATABASE()')" != "${TARGET_DB}" ]; then
  echo "[ABORT] SELECT DATABASE() 不是 ${TARGET_DB}。" >&2; exit 2
fi
for t in part_usage part_stock part_stock_txn part; do
  c="$(val "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='${t}'")"
  [ "${c}" = "1" ] || { echo "[ABORT] 表 ${t} 不存在，请先 migrate.sh" >&2; exit 2; }
done
# 夹具配件 9900：**不碰种子行**（QA D-8：改种子 part 3 的 qty_reserved/version 会污染基线，
# 且并发或硬杀时 cleanup 来不及复位）。自建自清，与种子完全隔离。
cleanup
sql "INSERT INTO part (id, code, name, unit, ref_price, status, deleted_at, created_by, updated_by)
     VALUES (9900, 'VERIFY-PART', '验收夹具件', '件', 1.00, 1, NULL, 'verify', 'verify');" >/dev/null
sql "INSERT INTO part_stock (id, part_id, branch_id, qty_on_hand, qty_reserved, version, created_by, updated_by)
     VALUES (9900, 9900, 1, 10.00, 0.00, 0, 'verify', 'verify');" >/dev/null
[ "$(val 'SELECT COUNT(*) FROM part_stock WHERE part_id = 9900')" = "1" ] || {
  echo "[ABORT] 夹具配件 9900 建立失败" >&2; exit 2; }

# =============================================================================
# 组 1 · ck_pu_balance 兜底
# =============================================================================
echo; echo "--- 组 1：ck_pu_balance（绕过条件 UPDATE 直写超额退回）---"
reset_order 9901
sql "INSERT INTO part_usage (order_id, part_id, branch_id, reserved_qty, consumed_qty, returned_qty,
                             unit_price_snapshot, created_by, updated_by)
     VALUES (9901, 9900, 1, 0.00, 2.00, 1.00, 0.00, 'verify', 'verify');" >/dev/null
G1_OUT="$(sql "UPDATE part_usage SET returned_qty = 3.00, updated_by = 'verify'
                WHERE order_id = 9901 AND part_id = 9900")"
if grep -q 'ERROR 3819' <<<"${G1_OUT}"; then
  pass "组 1 超额直写被 ck_pu_balance 挡住（ERROR 3819）"
else
  fail "组 1 预期 ERROR 3819，实际：$(tr '\n' ' ' <<<"${G1_OUT}")"
fi
G1_AFTER="$(val 'SELECT returned_qty FROM part_usage WHERE order_id = 9901 AND part_id = 9900')"
if [ "${G1_AFTER}" = "1.00" ]; then
  pass "组 1 被拒后数据未变（returned_qty 仍 1.00）"
else
  fail "组 1 被拒后数据被改动：returned_qty=${G1_AFTER}（期望 1.00）"
fi

# =============================================================================
# 组 2 · 条件 UPDATE（同一连接内读回，避免跨进程旧快照）
# =============================================================================
echo; echo "--- 组 2：条件 UPDATE（判据压进 WHERE）---"
G2_SQL="UPDATE part_usage SET returned_qty = returned_qty + 1.00, updated_by = 'verify'
         WHERE order_id = 9901 AND part_id = 9900 AND consumed_qty - returned_qty >= 1.00;
        SET @rc := ROW_COUNT();
        SELECT @rc;
        SELECT returned_qty FROM part_usage WHERE order_id = 9901 AND part_id = 9900;"
G2A_OUT="$(sql "${G2_SQL}")"
G2A_RC="$(grep -E '^[0-9]+$' <<<"${G2A_OUT}" | head -1)"
G2A_AFTER="$(grep -E '^[0-9]+\.[0-9]+$' <<<"${G2A_OUT}" | tail -1)"
G2B_OUT="$(sql "${G2_SQL}")"
G2B_RC="$(grep -E '^[0-9]+$' <<<"${G2B_OUT}" | head -1)"
G2B_AFTER="$(grep -E '^[0-9]+\.[0-9]+$' <<<"${G2B_OUT}" | tail -1)"
if [ "${G2A_RC}" = "1" ] && [ "${G2A_AFTER}" = "2.00" ] && [ "${G2B_RC}" = "0" ] && [ "${G2B_AFTER}" = "2.00" ]; then
  pass "组 2 条件更新：第一次 affected=1（→2.00），第二次 affected=0（保持 2.00）"
else
  fail "组 2 条件更新：第一次 ${G2A_RC}/${G2A_AFTER}；第二次 ${G2B_RC}/${G2B_AFTER}（期望 1/2.00 与 0/2.00）"
fi

# =============================================================================
# 组 3 · 重复 requestId（uk_pst_biz_key）
# =============================================================================
echo; echo "--- 组 3：重复 requestId（同 biz_key 插两次）---"
reset_order 9902
G3_INS="INSERT INTO part_stock_txn
  (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand,
   before_reserved, after_reserved, reason_code, biz_key, operator, created_by, updated_by)
  VALUES (9900, 1, 9902, 5, 1.00, 10.00, 11.00, 0.00, 0.00, 1, 'VERIFY:9902:9900:5:REQ1', 'verify', 'verify', 'verify')"
sql "${G3_INS}" >/dev/null
G3_RC_A=$?
G3_OUT_B="$(sql "${G3_INS}")"
G3_RC_B=$?
G3_CNT="$(val "SELECT COUNT(*) FROM part_stock_txn WHERE biz_key = 'VERIFY:9902:9900:5:REQ1'")"
if [ "${G3_RC_A}" -eq 0 ] && [ "${G3_RC_B}" -ne 0 ] && grep -q 'ERROR 1062' <<<"${G3_OUT_B}" && [ "${G3_CNT}" = "1" ]; then
  pass "组 3 重复退回被挡：第二次 ERROR 1062，该 biz_key 仅 1 行"
else
  fail "组 3 重复退回：rc_A=${G3_RC_A} rc_B=${G3_RC_B} 行数=${G3_CNT} 输出=$(tr '\n' ' ' <<<"${G3_OUT_B}")"
fi

# =============================================================================
# 组 4 · 台账聚合口径（RELEASE 不进 part_usage，只能用流水）
# =============================================================================
echo; echo "--- 组 4：台账聚合（2:(+2) 3:(−1) 4:(−1) → 0）---"
reset_order 9903
sql "INSERT INTO part_stock_txn
  (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand,
   before_reserved, after_reserved, reason_code, biz_key, operator, created_by, updated_by)
  VALUES (9900,1,9903,2,2.00,10.00,10.00,0.00,2.00,NULL,'VERIFY:9903:9900:2:R4A','verify','verify','verify'),
         (9900,1,9903,3,1.00,10.00,10.00,2.00,1.00,1,   'VERIFY:9903:9900:3:R4B','verify','verify','verify'),
         (9900,1,9903,4,1.00,10.00, 9.00,1.00,1.00,NULL,'VERIFY:9903:9900:4:R4C','verify','verify','verify');" >/dev/null
G4A_ROWS="$(sql "SELECT part_id FROM part_stock_txn WHERE order_id = 9903
                  GROUP BY part_id
                  HAVING SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END) > 0" | wc -l | tr -d ' ')"
if [ "${G4A_ROWS}" = "0" ]; then
  pass "组 4 聚合：2/3/4 结算后 outstanding=0（无残留行）"
else
  fail "组 4 聚合：期望 0 行，实际 ${G4A_ROWS} 行"
fi
# 反证（这是 V9-3 关闭 `released_qty` 的核心理由）：列式捷径 `reserved − consumed` 必错。
# 本例：累计预留 5、累计消耗 3（中间释放过 1），真实未结 0，而捷径得 2.00。
sql "INSERT INTO part_usage (order_id, part_id, branch_id, reserved_qty, consumed_qty, returned_qty,
                             unit_price_snapshot, created_by, updated_by)
     VALUES (9903, 9900, 1, 5.00, 3.00, 0.00, 0.00, 'verify', 'verify');" >/dev/null
G4_SHORTCUT="$(val 'SELECT reserved_qty - consumed_qty FROM part_usage WHERE order_id = 9903 AND part_id = 9900')"
G4_LEDGER0="$(val "SELECT SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END)
                    FROM part_stock_txn WHERE order_id = 9903 AND part_id = 9900")"
if [ "${G4_SHORTCUT}" = "2.00" ] && [ "${G4_LEDGER0}" = "0.00" ]; then
  pass "组 4 反证：列式捷径 reserved−consumed=${G4_SHORTCUT} ≠ 台账 ${G4_LEDGER0} → 判未结只能用流水（故 V9-3 关闭）"
else
  fail "组 4 反证：捷径=${G4_SHORTCUT}（期望 2.00）台账=${G4_LEDGER0}（期望 0.00）"
fi
sql "INSERT INTO part_stock_txn
  (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand,
   before_reserved, after_reserved, reason_code, biz_key, operator, created_by, updated_by)
  VALUES (9900,1,9903,2,2.00,9.00,9.00,1.00,3.00,NULL,'VERIFY:9903:9900:2:R4D','verify','verify','verify');" >/dev/null
G4B_VAL="$(val "SELECT SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END)
                  FROM part_stock_txn WHERE order_id = 9903 AND part_id = 9900")"
if [ "${G4B_VAL}" = "2.00" ]; then
  pass "组 4 聚合：再预留 2 未结 → outstanding=2.00"
else
  fail "组 4 聚合：期望 2.00，实际 ${G4B_VAL}"
fi

# =============================================================================
# 组 5 · RETURN 不结算预留（回归：谁把 WHEN 5 加回来，这里必红）
# =============================================================================
echo; echo "--- 组 5：RETURN(5) 不结算预留（契约式 = qty_reserved = 2.00）---"
reset_order 9904
sql "INSERT INTO part_stock_txn
  (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand,
   before_reserved, after_reserved, reason_code, biz_key, operator, created_by, updated_by)
  VALUES (9900,1,9904,2,5.00,10.00,10.00,0.00,5.00,NULL,'VERIFY:9904:9900:2:R5A','verify','verify','verify'),
         (9900,1,9904,4,3.00,10.00, 7.00,5.00,2.00,NULL,'VERIFY:9904:9900:4:R5B','verify','verify','verify'),
         (9900,1,9904,5,2.00, 7.00, 9.00,2.00,2.00,1,   'VERIFY:9904:9900:5:R5C','verify','verify','verify');" >/dev/null
# 真驱动余额：RETURN 只加在手（7→9），预留保持 2（ADR-0041）
sql "UPDATE part_stock SET qty_on_hand = 9.00, qty_reserved = 2.00, updated_by = 'verify'
      WHERE part_id = 9900 AND branch_id = 1;" >/dev/null
G5_OK="$(val "SELECT SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END)
                FROM part_stock_txn WHERE order_id = 9904 AND part_id = 9900")"
G5_BAD="$(val "SELECT SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty WHEN 5 THEN -qty ELSE 0 END)
                 FROM part_stock_txn WHERE order_id = 9904 AND part_id = 9900")"
G5_RESERVED="$(val "SELECT qty_reserved FROM part_stock WHERE part_id = 9900 AND branch_id = 1")"
if [ "${G5_OK}" = "2.00" ] && [ "${G5_RESERVED}" = "2.00" ]; then
  pass "组 5 契约式：预留 5 / 消耗 3 / 退回 2 → outstanding=${G5_OK} = qty_reserved=${G5_RESERVED}"
else
  fail "组 5 契约式：outstanding=${G5_OK}（期望 2.00）qty_reserved=${G5_RESERVED}（期望 2.00）"
fi
if [ "${G5_BAD}" = "0.00" ]; then
  pass "组 5 反例：把 RETURN(5) 结算进来得 ${G5_BAD} ≠ qty_reserved ${G5_RESERVED} → WHEN 5 是错的（会放行 N5 却锁死 2 件预留）"
else
  fail "组 5 反例：含 WHEN 5 的式子应得 0.00，实际 ${G5_BAD}"
fi

# =============================================================================
# 组 6 · 并发退回（两连接同抢 consumed−returned=1）
# =============================================================================
echo; echo "--- 组 6：并发退回（恰 1 个成功）---"
reset_order 9905
sql "INSERT INTO part_usage (order_id, part_id, branch_id, reserved_qty, consumed_qty, returned_qty,
                             unit_price_snapshot, created_by, updated_by)
     VALUES (9905, 9900, 1, 0.00, 1.00, 0.00, 0.00, 'verify', 'verify');" >/dev/null
G6_SQL="START TRANSACTION;
UPDATE part_usage SET returned_qty = returned_qty + 1.00, updated_by = 'verify'
 WHERE order_id = 9905 AND part_id = 9900 AND consumed_qty - returned_qty >= 1.00;
SET @rc := ROW_COUNT();
SELECT SLEEP(0.3);
SELECT @rc;
COMMIT;"
TMP_A="${TMPDIR:-/tmp}/wxxm_ret_a.$$"
TMP_B="${TMPDIR:-/tmp}/wxxm_ret_b.$$"
( MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" -h "${DB_HOST}" -P "${DB_PORT}" -u "${DB_USER}" \
    --default-character-set=utf8mb4 -N -B "${DB_NAME}" -e "${G6_SQL}" >"${TMP_A}" 2>&1 ) &
PID_A=$!
( MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" -h "${DB_HOST}" -P "${DB_PORT}" -u "${DB_USER}" \
    --default-character-set=utf8mb4 -N -B "${DB_NAME}" -e "${G6_SQL}" >"${TMP_B}" 2>&1 ) &
PID_B=$!
wait "${PID_A}" 2>/dev/null; wait "${PID_B}" 2>/dev/null
G6_RC_A="$(grep -E '^[0-9]+$' "${TMP_A}" | tail -1)"
G6_RC_B="$(grep -E '^[0-9]+$' "${TMP_B}" | tail -1)"
rm -f "${TMP_A}" "${TMP_B}" 2>/dev/null
# 终态有界轮询（Windows/MSYS 上 COMMIT 可见性可能滞后）
G6_STATE=""
for _ in $(seq 1 40); do
  G6_STATE="$(val 'SELECT CONCAT(consumed_qty, "/", returned_qty) FROM part_usage WHERE order_id = 9905 AND part_id = 9900')"
  [ "${G6_STATE}" = "1.00/1.00" ] && break
  sleep 0.1
done
ONE_CNT=0
[ "${G6_RC_A}" = "1" ] && ONE_CNT=$((ONE_CNT + 1))
[ "${G6_RC_B}" = "1" ] && ONE_CNT=$((ONE_CNT + 1))
if [ "${ONE_CNT}" -eq 1 ] && [ "${G6_STATE}" = "1.00/1.00" ]; then
  pass "组 6 并发退回：affected A=${G6_RC_A} B=${G6_RC_B}（恰 1 个成功），终态 ${G6_STATE}"
else
  fail "组 6 并发退回：affected A=${G6_RC_A} B=${G6_RC_B}（期望恰 1 个=1），终态 ${G6_STATE}（期望 1.00/1.00）"
fi

# =============================================================================
# 清理与残留校验
# =============================================================================
echo; echo "--- 清理夹具 ---"
cleanup
LEFT="$(val "SELECT (SELECT COUNT(*) FROM part_usage WHERE order_id BETWEEN 9900 AND 9999)
                  + (SELECT COUNT(*) FROM part_stock_txn WHERE biz_key LIKE 'VERIFY:%')")"
if [ "${LEFT}" = "0" ]; then
  pass "清理完成：夹具残留 0 行"
else
  fail "清理未干净：夹具残留 ${LEFT} 行"
fi

echo
echo "=============================================================="
echo " 06 汇总：PASS=${PASS_CNT} FAIL=${FAIL_CNT}"
echo "=============================================================="
[ "${FAIL_CNT}" -eq 0 ] || exit 1
exit 0
