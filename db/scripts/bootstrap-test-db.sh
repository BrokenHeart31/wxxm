#!/usr/bin/env bash
# =============================================================================
# bootstrap-test-db.sh —— 创建测试库 wxxm_test（只在不存在时创建）
# 依据 docs/design/09-db-schema.md §6.4 / ADR-0043
#
# 安全边界（硬规则）：
#   ① 目标库名写死为 wxxm_test，任何覆盖都无效；
#   ② 已存在则「打印警告 + 退出 0」，绝不 DROP / 绝不重建 / 绝不改字符集；
#   ③ 禁止 DROP DATABASE、禁止 flyway clean（本项目全仓无此命令）。
# =============================================================================
set -euo pipefail

TARGET_DB='wxxm_test'

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-3306}"
DB_USER="${DB_USER:-root}"

# 口令只从环境变量取，不落任何文件
: "${DB_PASSWORD:?环境变量 DB_PASSWORD 未设置。请先 export DB_PASSWORD=... （口令不得写入仓库）}"

if [ ! -x "${MYSQL_BIN}" ]; then
  echo "[FAIL] 找不到 mysql 客户端：${MYSQL_BIN}" >&2
  echo "       可用 MYSQL_BIN=/path/to/mysql 覆盖。" >&2
  exit 1
fi

mysql_srv() {
  MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" \
    -h "${DB_HOST}" -P "${DB_PORT}" -u "${DB_USER}" \
    --default-character-set=utf8mb4 "$@"
}

echo "=============================================================="
echo " bootstrap-test-db.sh"
echo " 目标实例 : ${DB_HOST}:${DB_PORT}  用户: ${DB_USER}  口令: ***"
echo " 目标库   : ${TARGET_DB}"
echo "=============================================================="

# --- 连通性 ---
if ! mysql_srv -N -B -e "SELECT 1" >/dev/null 2>&1; then
  echo "[FAIL] 无法连接 MySQL（${DB_HOST}:${DB_PORT}，用户 ${DB_USER}），请检查 DB_PASSWORD 与服务状态。" >&2
  exit 1
fi

EXISTS="$(mysql_srv -N -B -e "SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME = '${TARGET_DB}'")"

if [ "${EXISTS}" != "0" ]; then
  echo "[WARN] 库 ${TARGET_DB} 已存在 —— 本脚本不会删除、不会重建、不会修改字符集。"
  mysql_srv -N -B -e "SELECT DEFAULT_CHARACTER_SET_NAME, DEFAULT_COLLATION_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME = '${TARGET_DB}'" \
    | awk '{print "[INFO] 现有字符集/排序: " $1 " / " $2}'
  echo "[OK] 退出码 0（幂等 no-op）。"
  exit 0
fi

echo "[1/2] 创建库 ${TARGET_DB}（utf8mb4 / utf8mb4_0900_ai_ci）..."
mysql_srv -e "CREATE DATABASE \`${TARGET_DB}\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"

echo "[2/2] 复核..."
mysql_srv -N -B -e "SELECT CONCAT('[OK] ', SCHEMA_NAME, ' / ', DEFAULT_CHARACTER_SET_NAME, ' / ', DEFAULT_COLLATION_NAME) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME = '${TARGET_DB}'"
echo "[DONE] 测试库已就绪。下一步：bash db/scripts/migrate.sh"
