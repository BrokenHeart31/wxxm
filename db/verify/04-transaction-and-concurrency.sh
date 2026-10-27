#!/usr/bin/env bash
# =============================================================================
# 04-transaction-and-concurrency.sh —— 真实事务与并发验收（4 组）
# 依据 docs/design/09-db-schema.md §3.10（条件 UPDATE 不超卖）、§3.16（uk_pst_biz_key）、
#      §3.11（version 乐观锁）、§5（P-I1 / P-I2 / 乐观锁）、07 §4.3
#
# 这四组都是「只能靠真库 + 真并发证明」的东西，不许用单测冒充：
#   1. 事务回滚：START TRANSACTION 里插工单+流水，中途故意报错 → ROLLBACK → 两表均 0 行
#   2. 库存条件更新不超卖：qty_on_hand=1，两个并发连接各 +1 预留，必须只有 1 个 affected rows=1
#   3. biz_key 防重复扣减：同 biz_key 插两次 → 第二次必须 ERROR 1062
#   4. 乐观锁：同 version 连做两次 UPDATE → 第一次 1 行，第二次 0 行
#
# 运行： bash db/verify/04-transaction-and-concurrency.sh
# 退出码：0 = 全 PASS；1 = 有 FAIL；2 = 前置条件不满足
# =============================================================================
set -uo pipefail   # 注意：故意不用 -e —— 本脚本要「预期失败」的语句，错误必须被捕获而非中断

TARGET_DB='wxxm_test'
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-3306}"
DB_USER="${DB_USER:-root}"
DB_NAME="${DB_NAME:-wxxm_test}"

: "${DB_PASSWORD:?环境变量 DB_PASSWORD 未设置。请先 export DB_PASSWORD=... （口令不得写入仓库）}"

PASS_CNT=0
FAIL_CNT=0
pass() { PASS_CNT=$((PASS_CNT + 1)); echo "[PASS] $*"; }
fail() { FAIL_CNT=$((FAIL_CNT + 1)); echo "[FAIL] $*"; }

mysql_db() {
  MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" \
    -h "${DB_HOST}" -P "${DB_PORT}" -u "${DB_USER}" \
    --default-character-set=utf8mb4 "${DB_NAME}" "$@"
}
# 取单值（-N -B：无表头、Tab 分隔）
q() { mysql_db -N -B -e "$1" 2>/dev/null; }

echo "=============================================================="
echo " 04-transaction-and-concurrency.sh"
echo " 目标 : ${DB_HOST}:${DB_PORT}/${DB_NAME}  user=${DB_USER}  password=***"
echo "=============================================================="

# --- 前置条件 ---
if [ "${DB_NAME}" != "${TARGET_DB}" ]; then
  echo "[ABORT] 拒绝执行：目标库为 '${DB_NAME}'，本脚本只允许 '${TARGET_DB}'。" >&2
  exit 2
fi
if [ ! -x "${MYSQL_BIN}" ]; then
  echo "[FAIL] 找不到 mysql 客户端：${MYSQL_BIN}" >&2
  exit 2
fi
CURRENT_DB="$(q 'SELECT DATABASE()')"
if [ "${CURRENT_DB}" != "${TARGET_DB}" ]; then
  echo "[ABORT] 二次断言失败：SELECT DATABASE() = '${CURRENT_DB}'。" >&2
  exit 2
fi
for t in repair_order order_status_log part_stock part_stock_txn; do
  c="$(q "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='${t}'")"
  if [ "${c}" != "1" ]; then
    echo "[ABORT] 表 ${t} 不存在 —— 请先执行 db/scripts/migrate.sh" >&2
    exit 2
  fi
done

# --- 夹具清理（可重复执行）---
cleanup_fixtures() {
  mysql_db -e "DELETE FROM part_stock_txn WHERE biz_key LIKE 'VERIFY:%';" 2>/dev/null
  mysql_db -e "DELETE FROM order_status_log WHERE order_id >= 9900;" 2>/dev/null
  mysql_db -e "DELETE FROM repair_order WHERE id >= 9900;" 2>/dev/null
}
cleanup_fixtures

echo
echo "--------------------------------------------------------------"
echo " 组 1：事务回滚（P-I1 的前置：流水与余额必须同事务）"
echo "--------------------------------------------------------------"
# 在同一个会话里：开事务 → 插工单 → 插流水 → 故意插一条非法 event_type(=99)
# → 语句级报错（ERROR 3819）→ ROLLBACK。两条插入必须一起消失。
OUT1="$(mysql_db --force -N -B 2>&1 <<'SQL'
START TRANSACTION;
INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc,
                          created_by, updated_by)
VALUES (9901, 'WXVERIFY9901', 9901, 9901, 1, 10, 'txn rollback probe', 'verify', 'verify');
INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, operator,
                              created_by, updated_by)
VALUES (9901, 1, 'CREATE', NULL, 10, 'verify', 'verify', 'verify');
INSERT INTO order_status_log (order_id, event_type, operator, created_by, updated_by)
VALUES (9901, 99, 'verify', 'verify', 'verify');
ROLLBACK;
SQL
)"
ORD_CNT="$(q 'SELECT COUNT(*) FROM repair_order WHERE id = 9901')"
LOG_CNT="$(q 'SELECT COUNT(*) FROM order_status_log WHERE order_id = 9901')"
if ! grep -q 'ERROR 3819' <<<"${OUT1}"; then
  fail "组 1：预期中途报 ERROR 3819，实际未见（输出：$(tr '\n' ' ' <<<"${OUT1}") ）"
elif [ "${ORD_CNT}" = "0" ] && [ "${LOG_CNT}" = "0" ]; then
  pass "组 1 事务回滚：repair_order=0 order_status_log=0（中途 ERROR 3819 后 ROLLBACK 生效）"
else
  fail "组 1 事务回滚：回滚后仍有残留 repair_order=${ORD_CNT} order_status_log=${LOG_CNT}"
fi

echo
echo "--------------------------------------------------------------"
echo " 组 2：库存条件更新不超卖（qty_on_hand=1，两个并发连接各 +1 预留）"
echo "--------------------------------------------------------------"
q "UPDATE part_stock SET qty_on_hand = 1.00, qty_reserved = 0.00, version = 0, updated_by='verify'
    WHERE part_id = 3 AND branch_id = 1" >/dev/null
BEFORE_RSV="$(q 'SELECT qty_reserved FROM part_stock WHERE part_id = 3 AND branch_id = 1')"

# 两个独立连接并发执行同一条条件 UPDATE；事务内 SLEEP 0.3s 制造真实重叠
CONC_SQL="START TRANSACTION;
UPDATE part_stock
   SET qty_reserved = qty_reserved + 1, version = version + 1, updated_by = 'verify'
 WHERE part_id = 3 AND branch_id = 1
   AND qty_on_hand - qty_reserved >= 1;
SET @rc := ROW_COUNT();
SELECT SLEEP(0.3);
SELECT @rc;
COMMIT;"

mysql_db -N -B -e "${CONC_SQL}" > /tmp/wxxm_conc_a.out 2>&1 &
PID_A=$!
mysql_db -N -B -e "${CONC_SQL}" > /tmp/wxxm_conc_b.out 2>&1 &
PID_B=$!
wait "${PID_A}"; wait "${PID_B}"

# 会话里还有一句 SELECT SLEEP(0.3)（输出 0），故只取「最后一行纯数字」作为 affected rows
RC_A="$(grep -E '^[0-9]+$' /tmp/wxxm_conc_a.out | tail -1)"
RC_B="$(grep -E '^[0-9]+$' /tmp/wxxm_conc_b.out | tail -1)"
AFTER_RSV="$(q 'SELECT qty_reserved FROM part_stock WHERE part_id = 3 AND branch_id = 1')"
rm -f /tmp/wxxm_conc_a.out /tmp/wxxm_conc_b.out

ONE_CNT=0
[ "${RC_A}" = "1" ] && ONE_CNT=$((ONE_CNT + 1))
[ "${RC_B}" = "1" ] && ONE_CNT=$((ONE_CNT + 1))
if [ "${ONE_CNT}" -eq 1 ] && [ "${AFTER_RSV}" = "1.00" ]; then
  pass "组 2 不超卖：affected rows A=${RC_A} B=${RC_B}（恰 1 个成功）；qty_reserved ${BEFORE_RSV}→${AFTER_RSV}"
else
  fail "组 2 不超卖：affected rows A=${RC_A} B=${RC_B}（期望恰 1 个 =1）；qty_reserved ${BEFORE_RSV}→${AFTER_RSV}（期望 1.00）"
fi
# 复原余额
q "UPDATE part_stock SET qty_on_hand = 10.00, qty_reserved = 0.00, version = version + 1, updated_by='verify'
    WHERE part_id = 3 AND branch_id = 1" >/dev/null

echo
echo "--------------------------------------------------------------"
echo " 组 3：biz_key 防重复扣减（P-I2）"
echo "--------------------------------------------------------------"
q "INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc,
                            created_by, updated_by)
   VALUES (9903, 'WXVERIFY9903', 9901, 9901, 1, 40, 'bizkey probe', 'verify', 'verify')" >/dev/null
INS_A_OUT="$(mysql_db -N -B -e "INSERT INTO part_stock_txn
  (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand,
   before_reserved, after_reserved, biz_key, operator, created_by, updated_by)
  VALUES (3, 1, 9903, 4, 1.00, 10.00, 9.00, 0.00, 0.00, 'VERIFY:9903:3:CONSUME:REQ1', 'verify', 'verify', 'verify')" 2>&1)"
INS_A_RC=$?
INS_B_OUT="$(mysql_db -N -B -e "INSERT INTO part_stock_txn
  (part_id, branch_id, order_id, txn_type, qty, before_on_hand, after_on_hand,
   before_reserved, after_reserved, biz_key, operator, created_by, updated_by)
  VALUES (3, 1, 9903, 4, 1.00, 9.00, 8.00, 0.00, 0.00, 'VERIFY:9903:3:CONSUME:REQ1', 'verify', 'verify', 'verify')" 2>&1)"
INS_B_RC=$?
TXN_CNT="$(q "SELECT COUNT(*) FROM part_stock_txn WHERE biz_key = 'VERIFY:9903:3:CONSUME:REQ1'")"
if [ "${INS_A_RC}" -eq 0 ] && [ "${INS_B_RC}" -ne 0 ] && grep -q 'ERROR 1062' <<<"${INS_B_OUT}" && [ "${TXN_CNT}" = "1" ]; then
  pass "组 3 防重复扣减：第一次 success，第二次 ERROR 1062，库存流水仅 1 条"
else
  fail "组 3 防重复扣减：rc_A=${INS_A_RC} rc_B=${INS_B_RC} 流水数=${TXN_CNT}，第二次输出=$(tr '\n' ' ' <<<"${INS_B_OUT}")"
fi

echo
echo "--------------------------------------------------------------"
echo " 组 4：乐观锁（同 version 连做两次 UPDATE）"
echo "--------------------------------------------------------------"
q "INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc,
                            version, created_by, updated_by)
   VALUES (9904, 'WXVERIFY9904', 9901, 9901, 1, 20, 'optimistic lock probe', 0, 'verify', 'verify')" >/dev/null
OLA_OUT="$(mysql_db -N -B -e "UPDATE repair_order SET status = 30, version = version + 1, updated_by='verify'
   WHERE id = 9904 AND version = 0; SET @rc := ROW_COUNT(); SELECT @rc;" 2>&1)"
OLA_RC="$(grep -E '^[0-9]+$' <<<"${OLA_OUT}" | tail -1)"
OLB_OUT="$(mysql_db -N -B -e "UPDATE repair_order SET status = 30, version = version + 1, updated_by='verify'
   WHERE id = 9904 AND version = 0; SET @rc := ROW_COUNT(); SELECT @rc;" 2>&1)"
OLB_RC="$(grep -E '^[0-9]+$' <<<"${OLB_OUT}" | tail -1)"
FINAL_VER="$(q 'SELECT version FROM repair_order WHERE id = 9904')"
if [ "${OLA_RC}" = "1" ] && [ "${OLB_RC}" = "0" ] && [ "${FINAL_VER}" = "1" ]; then
  pass "组 4 乐观锁：第一次 affected=1，第二次 affected=0（同 version 已被消费）；最终 version=${FINAL_VER}"
else
  fail "组 4 乐观锁：第一次 affected=${OLA_RC}（期望 1），第二次 affected=${OLB_RC}（期望 0），最终 version=${FINAL_VER}"
fi

echo
echo "--------------------------------------------------------------"
echo " 清理夹具"
echo "--------------------------------------------------------------"
cleanup_fixtures
LEFT="$(q "SELECT (SELECT COUNT(*) FROM repair_order WHERE id >= 9900)
                + (SELECT COUNT(*) FROM order_status_log WHERE order_id >= 9900)
                + (SELECT COUNT(*) FROM part_stock_txn WHERE biz_key LIKE 'VERIFY:%')")"
if [ "${LEFT}" = "0" ]; then
  pass "清理完成：夹具残留 0 行"
else
  fail "清理未干净：夹具残留 ${LEFT} 行"
fi
q "UPDATE part_stock SET qty_on_hand = 10.00, qty_reserved = 0.00, updated_by='seed'
    WHERE part_id = 3 AND branch_id = 1" >/dev/null

echo
echo "=============================================================="
echo " 04 汇总：PASS=${PASS_CNT} FAIL=${FAIL_CNT}"
echo "=============================================================="
[ "${FAIL_CNT}" -eq 0 ] || exit 1
exit 0
