#!/usr/bin/env bash
# ============================================================================
# T-P207 演示数据专用账号置备（一次性；由管理员执行）
#
# 身份：wxxm_demo@localhost
# 权限：**逐表** SELECT/INSERT/DELETE（+ part_stock 的 UPDATE）；无 DDL、无建库/建用户、
#       无 GRANT OPTION、无 ON *.* 授权。设计依据见 docs/design/14-demo-data-account.md。
#
# 口令：只从环境变量 WXXM_DEMO_PASSWORD 读取；本脚本不打印、不落仓库、不写日志。
#       字符集限制为 [A-Za-z0-9_-] 且长度 >= 16（避免 SQL 字面量转义问题）。
#
# 用法：
#   DB_PASSWORD=... WXXM_DEMO_PASSWORD=... bash db/scripts/provision-demo.sh
# ============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DB_HOST="${WXXM_DEMO_DB_HOST:-127.0.0.1}"
DB_PORT="${WXXM_DEMO_DB_PORT:-3306}"
DB_NAME="wxxm_test"
DEMO_USER="wxxm_demo"
DEMO_HOST="localhost"
MYSQL_BIN="${WXXM_MYSQL_BIN:-${MYSQL_BIN:-mysql}}"

fail() { echo "[provision-demo][FAIL] $*" >&2; exit 1; }
log()  { echo "[provision-demo] $*"; }

[ -n "${DB_PASSWORD:-}" ] || fail "未设置 DB_PASSWORD（管理员口令，仅从环境变量读取）"
[ -n "${WXXM_DEMO_PASSWORD:-}" ] || fail "未设置 WXXM_DEMO_PASSWORD"
[ "${#WXXM_DEMO_PASSWORD}" -ge 16 ] || fail "WXXM_DEMO_PASSWORD 至少 16 位"
case "$WXXM_DEMO_PASSWORD" in
  *[!A-Za-z0-9_-]*) fail "WXXM_DEMO_PASSWORD 只允许 [A-Za-z0-9_-]（避免 SQL 转义问题）" ;;
esac
[ "$WXXM_DEMO_PASSWORD" != "${DB_PASSWORD}" ] || fail "演示账号口令不得与管理员口令相同"
if [ -n "${WXXM_MIGRATOR_PASSWORD:-}" ] && [ "$WXXM_DEMO_PASSWORD" = "$WXXM_MIGRATOR_PASSWORD" ]; then
  fail "演示账号口令不得与迁移账号口令相同"
fi

admin_run() {
  MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" --default-character-set=utf8mb4 --batch --raw \
    -h "$DB_HOST" -P "$DB_PORT" -u root -D "$DB_NAME" "$@"
}

# 反向断言：管理员连接与目标库
ADMIN_ID="$(admin_run -N -B -e 'SELECT DATABASE(), CURRENT_USER();')"
[ "${ADMIN_ID%%$'\t'*}" = "$DB_NAME" ] || fail "管理员连接的目标库不是 $DB_NAME"
log "admin identity: $ADMIN_ID"

# 表级权限清单（唯一来源；修改必须同步 docs/design/14-demo-data-account.md）
TABLES_CRUD="customer device repair_order order_status_log diagnosis_revision quote_version quote_item qc_check qc_item report_version part_stock_txn part_usage approval_record attachment"
TABLES_RO="part branch sys_user"

TMP_SQL="$(mktemp)"
umask 077
trap 'rm -f "$TMP_SQL"' EXIT
{
  echo "CREATE USER IF NOT EXISTS '$DEMO_USER'@'$DEMO_HOST' IDENTIFIED BY '$WXXM_DEMO_PASSWORD';"
  echo "ALTER USER '$DEMO_USER'@'$DEMO_HOST' IDENTIFIED BY '$WXXM_DEMO_PASSWORD';"
  echo "REVOKE ALL PRIVILEGES, GRANT OPTION FROM '$DEMO_USER'@'$DEMO_HOST';"
  for t in $TABLES_CRUD; do
    echo "GRANT SELECT, INSERT, DELETE ON \`$DB_NAME\`.\`$t\` TO '$DEMO_USER'@'$DEMO_HOST';"
  done
  for t in $TABLES_RO; do
    echo "GRANT SELECT ON \`$DB_NAME\`.\`$t\` TO '$DEMO_USER'@'$DEMO_HOST';"
  done
  echo "GRANT SELECT, UPDATE ON \`$DB_NAME\`.\`part_stock\` TO '$DEMO_USER'@'$DEMO_HOST';"
} > "$TMP_SQL"
chmod 600 "$TMP_SQL"

admin_run < "$TMP_SQL"
rm -f "$TMP_SQL"; trap - EXIT
log "account provisioned: $DEMO_USER@$DEMO_HOST"

# ---------------------------------------------------------------- 反向断言
GRANTS="$(MYSQL_PWD="$WXXM_DEMO_PASSWORD" "$MYSQL_BIN" --batch --raw \
  -h "$DB_HOST" -P "$DB_PORT" -u "$DEMO_USER" -D "$DB_NAME" -N -B -e 'SHOW GRANTS;')"
echo "$GRANTS" | sed -E 's/IDENTIFIED BY .*//' | grep -v '^GRANT USAGE ON \*\*\.\*' || true

if echo "$GRANTS" | grep -q 'WITH GRANT OPTION'; then fail "存在 GRANT OPTION"; fi
if echo "$GRANTS" | grep -E 'ON \*\*\.\*' | grep -vq '^GRANT USAGE ON \*\*\.\*'; then
  fail "存在全局（ON *.*）授权"
fi
TABLE_GRANTS="$(echo "$GRANTS" | grep -c "ON \`$DB_NAME\`\." || true)"
[ "$TABLE_GRANTS" -ge 18 ] || fail "表级授权行数不足（$TABLE_GRANTS < 18）"
log "grants: table-scoped=$TABLE_GRANTS, global=USAGE only, grant-option=none"

negative() {
  local label="$1"; shift
  if MYSQL_PWD="$WXXM_DEMO_PASSWORD" "$MYSQL_BIN" --batch --raw \
       -h "$DB_HOST" -P "$DB_PORT" -u "$DEMO_USER" -D "$DB_NAME" -e "$1" >/dev/null 2>&1; then
    fail "越权操作未被拒绝：$label"
  fi
  log "denied as expected: $label"
}
negative "CREATE DATABASE" "CREATE DATABASE wxxm_demo_probe;"
negative "SELECT lims" "SELECT COUNT(*) FROM lims.sample_info;"
negative "UPDATE repair_order" "UPDATE repair_order SET status = status WHERE 1 = 0;"
negative "DROP TABLE part" "DROP TABLE part;"
negative "CREATE TABLE" "CREATE TABLE demo_probe (id INT);"
negative "DELETE part" "DELETE FROM part WHERE 1 = 0;"
log "all negative checks passed"
