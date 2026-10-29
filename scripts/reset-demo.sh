#!/usr/bin/env bash
# ============================================================================
# T-P207 演示数据入口（唯一入口；ADR-0054）
#
# 用法：
#   bash scripts/reset-demo.sh              # 幂等灌入 + 验收（默认）
#   bash scripts/reset-demo.sh --verify     # 只验收
#   bash scripts/reset-demo.sh --clean      # 只清理（回到种子基线）
#   bash scripts/reset-demo.sh --reset      # 清理 + 重新灌入 + 验收
#
# 安全边界（缺一即退出）：
#   1) 目标库硬编码 allowlist = wxxm_test；连接串里的库名不参与信任判断；
#   2) 运行身份必须是 wxxm_demo@...（脚本先查 CURRENT_USER()，不复用 root/migrator）；
#   3) 口令只从环境变量 WXXM_DEMO_PASSWORD 读取，绝不进命令行参数、日志或仓库；
#   4) 任何 SQL 失败 → 非零退出（set -euo pipefail + mysql 默认遇错即停）。
#
# 依赖：bash、mysql 客户端（WXXM_MYSQL_BIN 或 PATH 上的 mysql）、diff。
# ============================================================================
set -euo pipefail

ROOT="${BASH_SOURCE[0]%/*}/.."
ROOT="$(cd "$ROOT" && pwd)"
DEMO_DIR="${ROOT}/db/seed/demo"
DB_HOST="${WXXM_DEMO_DB_HOST:-127.0.0.1}"
DB_PORT="${WXXM_DEMO_DB_PORT:-3306}"
DB_NAME="wxxm_test"                       # 硬编码 allowlist，不接受覆盖
DB_USER="wxxm_demo"
MYSQL_BIN="${WXXM_MYSQL_BIN:-${MYSQL_BIN:-mysql}}"

fail() { echo "[demo][FAIL] $*" >&2; exit 1; }
log()  { echo "[demo] $*"; }

[ -f "$DEMO_DIR/demo-data.sql" ] || fail "缺少 $DEMO_DIR/demo-data.sql（先运行 python db/seed/demo/generate_demo_data.py）"
[ -n "${WXXM_DEMO_PASSWORD:-}" ] || fail "未设置 WXXM_DEMO_PASSWORD（口令只从环境变量读取）"
command -v "$MYSQL_BIN" >/dev/null 2>&1 || [ -x "$MYSQL_BIN" ] || fail "找不到 mysql 客户端：$MYSQL_BIN"

# 口令进 MYSQL_PWD（进程环境），不进 argv；mysql 客户端只输出结果与错误。
mysql_run() {
  MYSQL_PWD="$WXXM_DEMO_PASSWORD" "$MYSQL_BIN" \
    --default-character-set=utf8mb4 --batch --raw \
    -h "$DB_HOST" -P "$DB_PORT" -u "$DB_USER" -D "$DB_NAME" "$@"
}

# ---------------------------------------------------------------- 身份与前置
IDENTITY="$(mysql_run -N -B -e 'SELECT DATABASE(), CURRENT_USER();')"
DB_ACTUAL="${IDENTITY%%$'\t'*}"
USER_ACTUAL="${IDENTITY##*$'\t'}"
[ "$DB_ACTUAL" = "$DB_NAME" ] || fail "目标库不符：期望 $DB_NAME，实际 $DB_ACTUAL"
case "$USER_ACTUAL" in
  wxxm_demo@*) : ;;
  *) fail "运行身份不符：期望 wxxm_demo@%，实际 $USER_ACTUAL" ;;
esac
log "identity: db=$DB_ACTUAL user=$USER_ACTUAL"

# 种子前置（只读）：branch=1、part 1~3、part_stock 1~3
PRECHECK="$(mysql_run -N -B -e "
  SELECT CONCAT(
    (SELECT COUNT(*) FROM branch WHERE id = 1), '/',
    (SELECT COUNT(*) FROM part WHERE id IN (1,2,3)), '/',
    (SELECT COUNT(*) FROM part_stock WHERE branch_id = 1 AND part_id IN (1,2,3)));")"
[ "$PRECHECK" = "1/3/3" ] || fail "种子前置不满足（branch/part/part_stock=$PRECHECK，期望 1/3/3）"

stock_pair() {
  mysql_run -N -B -e "SELECT CONCAT(qty_on_hand, '/', qty_reserved) FROM part_stock
                       WHERE part_id = $1 AND branch_id = 1;"
}
assert_stock_state() {
  local p1 p2 p3
  p1="$(stock_pair 1)"; p2="$(stock_pair 2)"; p3="$(stock_pair 3)"
  local baseline_ok=0 demo_ok=0
  if [ "$p1" = "10.00/0.00" ] && [ "$p2" = "10.00/0.00" ] && [ "$p3" = "10.00/0.00" ]; then baseline_ok=1; fi
  if [ "$p1" = "10.00/1.00" ] && [ "$p2" = "9.00/0.00" ] && [ "$p3" = "9.00/0.00" ]; then demo_ok=1; fi
  if [ "$baseline_ok" -ne 1 ] && [ "$demo_ok" -ne 1 ]; then
    fail "库存既不是种子基线也不是演示终态（$p1 | $p2 | $p3）；拒绝覆盖他人写入，请先核对 part_stock"
  fi
  log "stock pre-state: part1=$p1 part2=$p2 part3=$p3"
}

# ---------------------------------------------------------------- 动作
seed() {
  assert_stock_state
  log "seeding db/seed/demo/demo-data.sql ..."
  mysql_run < "$DEMO_DIR/demo-data.sql"
  log "seed done"
}

verify() {
  local tmp
  tmp="$(mktemp)"
  mysql_run -N -B < "$DEMO_DIR/verify-demo.sql" | tr -d '\r' > "$tmp"
  # expected 文件在 Windows 检出后是 CRLF，而 actual 已 tr -d '\r'；两边统一按 LF 比较
  if ! diff -u <(tr -d '\r' < "$DEMO_DIR/verify-expected.tsv") "$tmp"; then
    rm -f "$tmp" || true
    fail "演示数据验收失败（上方为 expected/actual diff）"
  fi
  # 本机 safe-delete 包装会拒绝删除某些临时路径；临时文件删不掉不应让验收失败
  rm -f "$tmp" || true
  log "verify OK: $(wc -l < "$DEMO_DIR/verify-expected.tsv" | tr -d ' ') checks"
}

clean() {
  local issued
  issued="$(mysql_run -N -B -e "
    SELECT COUNT(*) FROM report_version
     WHERE order_id IN (SELECT id FROM repair_order WHERE order_no LIKE 'DM2026%')
       AND status <> 1;")"
  [ "$issued" = "0" ] || fail "存在已签发/已作废的演示报告（$issued 行），按不可变设计删除被触发器拒绝；
  请由 DBA 在一次性库中处理，或恢复 wxxm_test 快照后重试。"
  log "cleaning demo rows ..."
  mysql_run < "$DEMO_DIR/clean-demo.sql"
  local tmp
  tmp="$(mktemp)"
  mysql_run -N -B < "$DEMO_DIR/verify-clean.sql" | tr -d '\r' > "$tmp"
  if ! diff -u <(tr -d '\r' < "$DEMO_DIR/verify-clean-expected.tsv") "$tmp"; then
    rm -f "$tmp" || true
    fail "清理后基线核对失败（上方为 expected/actual diff）"
  fi
  # 同上：删除临时文件失败不改变"验收已通过"这一事实
  rm -f "$tmp" || true
  log "clean OK（库存已回到种子基线 10/0）"
}

counts() {
  mysql_run -N -B -e "
    SELECT CONCAT('demo orders=', COUNT(*)) FROM repair_order WHERE order_no LIKE 'DM2026%';
    SELECT CONCAT('demo customers=', COUNT(*)) FROM customer WHERE remark LIKE 'DEMO:DM-SEED%';
    SELECT CONCAT('demo stock_txns=', COUNT(*)) FROM part_stock_txn WHERE biz_key LIKE '%:DMSEED%';"
}

MODE="${1:-seed}"
case "$MODE" in
  seed)     counts; seed; verify; counts ;;
  --verify) verify ;;
  --clean)  clean ;;
  --reset)  clean; seed; verify ;;
  *)        fail "未知参数：$MODE（只支持 --verify / --clean / --reset）" ;;
esac