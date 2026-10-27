#!/usr/bin/env bash
# =============================================================================
# reset-test-db.sh —— 把 wxxm_test 恢复为 0 对象（供 QA 的「首次迁移」是真首次）
# 依据 docs/design/09-db-schema.md §6.3（24 表清单）+ §6.2（7 触发器清单）
#
# 安全边界（硬规则）：
#   ① 目标库名硬断言为 wxxm_test，否则 exit 1；
#   ② 只删「白名单」里的对象（24 张业务表 + flyway_schema_history + 7 个触发器），
#      逐个硬编码、不动态枚举 —— 绝不「删掉库里的所有表」；
#   ③ 禁止 DROP DATABASE、禁止 flyway clean；
#   ④ 顺序：先 DROP TRIGGER，再按依赖逆序 DROP TABLE。
# =============================================================================
set -euo pipefail

TARGET_DB='wxxm_test'

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-3306}"
DB_USER="${DB_USER:-root}"
DB_NAME="${DB_NAME:-wxxm_test}"

: "${DB_PASSWORD:?环境变量 DB_PASSWORD 未设置。请先 export DB_PASSWORD=... （口令不得写入仓库）}"

mysql_db() {
  MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" \
    -h "${DB_HOST}" -P "${DB_PORT}" -u "${DB_USER}" \
    --default-character-set=utf8mb4 "${DB_NAME}" "$@"
}

echo "=============================================================="
echo " reset-test-db.sh —— 把 ${DB_NAME} 恢复为 0 对象"
echo " 目标实例 : ${DB_HOST}:${DB_PORT}  用户: ${DB_USER}  口令: ***"
echo "=============================================================="

if [ "${DB_NAME}" != "${TARGET_DB}" ]; then
  echo "[ABORT] 拒绝执行：目标库为 '${DB_NAME}'，本脚本只允许 '${TARGET_DB}'。" >&2
  exit 1
fi
if [ ! -x "${MYSQL_BIN}" ]; then
  echo "[FAIL] 找不到 mysql 客户端：${MYSQL_BIN}（可用 MYSQL_BIN=... 覆盖）" >&2
  exit 1
fi

CURRENT_DB="$(mysql_db -N -B -e 'SELECT DATABASE()')"
if [ "${CURRENT_DB}" != "${TARGET_DB}" ]; then
  echo "[ABORT] 二次断言失败：SELECT DATABASE() = '${CURRENT_DB}'。" >&2
  exit 1
fi

# --- 白名单（硬编码，不动态枚举）---
# 7 个触发器：先删（DROP TABLE 也会隐式删掉自己的触发器，但显式删更好读、更可控）
TRIGGERS=(
  trg_quote_version_bu
  trg_quote_item_bu
  trg_quote_item_bd
  trg_qc_check_bu
  trg_report_version_bu
  trg_report_version_bd
  trg_after_sales_case_bu
)
# 25 张表 = 24 业务表 + flyway_schema_history，按迁移依赖逆序（V8 → V1）
TABLES=(
  flyway_schema_history
  idempotency_record
  after_sales_case
  approval_record
  attachment
  report_version
  qc_item
  qc_check
  part_usage
  part_stock_txn
  quote_item
  quote_version
  diagnosis_revision
  order_status_log
  repair_order
  part_stock
  part
  device
  customer
  sys_role_menu
  sys_user_role
  sys_menu
  sys_role
  sys_user
  branch
)

echo "[INFO] 删除前对象计数："
mysql_db -N -B -e "SELECT CONCAT('       tables=', (SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()), '  triggers=', (SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE()), '  views=', (SELECT COUNT(*) FROM information_schema.VIEWS WHERE TABLE_SCHEMA=DATABASE()), '  routines=', (SELECT COUNT(*) FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA=DATABASE()))"

echo "[1/3] DROP TRIGGER（白名单 ${#TRIGGERS[@]} 个）..."
for t in "${TRIGGERS[@]}"; do
  mysql_db -e "DROP TRIGGER IF EXISTS \`${t}\`;"
  echo "      - ${t}"
done

echo "[2/3] DROP TABLE（白名单 ${#TABLES[@]} 张，依赖逆序）..."
for t in "${TABLES[@]}"; do
  mysql_db -e "DROP TABLE IF EXISTS \`${t}\`;"
  echo "      - ${t}"
done

# --- 复核：必须 0/0；若仍有残留对象，说明存在「白名单之外」的对象，需要人工确认 ---
echo "[3/3] 复核："
RESULT="$(mysql_db -N -B -e "SELECT CONCAT((SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()), ' ', (SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE()), ' ', (SELECT COUNT(*) FROM information_schema.VIEWS WHERE TABLE_SCHEMA=DATABASE()), ' ', (SELECT COUNT(*) FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA=DATABASE()))")"
read -r R_TABLES R_TRIGGERS R_VIEWS R_ROUTINES <<< "${RESULT}"

echo "      tables=${R_TABLES} triggers=${R_TRIGGERS} views=${R_VIEWS} routines=${R_ROUTINES}"

if [ "${R_TABLES}" != "0" ] || [ "${R_TRIGGERS}" != "0" ] || [ "${R_VIEWS}" != "0" ] || [ "${R_ROUTINES}" != "0" ]; then
  echo "[WARN] 仍有残留对象（白名单之外），请人工确认："
  mysql_db -B -e "SELECT TABLE_TYPE, TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()"
  mysql_db -B -e "SELECT TRIGGER_NAME FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE()"
  exit 1
fi

echo "[DONE] wxxm_test 已恢复为 0 对象（tables=0 triggers=0）。QA 的「首次迁移」现在是真首次。"
