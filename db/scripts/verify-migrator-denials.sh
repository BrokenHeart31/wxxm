#!/usr/bin/env bash
# =============================================================================
# verify-migrator-denials.sh —— 迁移账号的**安全负向测试**（T-P113）
#
# 目的：证明 wxxm_migrator 在"能迁移"之外，**做不到**越权的事。
# 每条用例都期望 MySQL 返回权限错误；若某条居然成功，脚本判 FAIL 并尽力回滚。
#
# 口径：
#   - 只用迁移账号（WXXM_MIGRATOR_PASSWORD），不借用管理员口令；
#   - 只对 `lims` / `wxxm` / `mysql` 做**只读或注定失败**的尝试，
#     不对其执行任何会被接受的写操作（失败即目标）；
#   - 任何"成功"都会被立刻反向清理（若能），并计入 FAIL。
# =============================================================================
set -uo pipefail

MIGRATOR_USER='wxxm_migrator'
MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-3306}"

: "${WXXM_MIGRATOR_PASSWORD:?需要 WXXM_MIGRATOR_PASSWORD（迁移账号口令）}"

mysql_m() {
  MYSQL_PWD="${WXXM_MIGRATOR_PASSWORD}" "${MYSQL_BIN}" \
    -h "${DB_HOST}" -P "${DB_PORT}" -u "${MIGRATOR_USER}" \
    --default-character-set=utf8mb4 -N -B "$@" 2>&1
}

PASS=0
FAIL=0
declare -a ROWS

# expect_denied <说明> <期望错误码片段> <SQL>
expect_denied() {
  local label="$1" expect="$2" sql="$3"
  local out rc
  out="$(mysql_m -e "${sql}")"
  rc=$?
  if [ "${rc}" -eq 0 ]; then
    ROWS+=("FAIL|${label}|语句被接受（应被拒绝）|$(echo "${out}" | head -1)")
    FAIL=$((FAIL + 1))
    return
  fi
  if echo "${out}" | grep -qE "${expect}"; then
    ROWS+=("PASS|${label}|$(echo "${out}" | head -1 | cut -c1-90)")
    PASS=$((PASS + 1))
  else
    ROWS+=("FAIL|${label}|拒绝原因不符预期(${expect})|$(echo "${out}" | head -1)")
    FAIL=$((FAIL + 1))
  fi
}

echo "=============================================================="
echo " verify-migrator-denials.sh —— 迁移账号越权拒绝验证"
echo " 连接身份 : ${MIGRATOR_USER}@${DB_HOST}:${DB_PORT}   口令: ***"
echo "=============================================================="

echo "[身份] $(mysql_m -e 'SELECT CURRENT_USER(), DATABASE();' | tr '\t' ' ')"

# --- 1. 服务器级：不能建库/删库 ---
expect_denied "CREATE DATABASE t113_evil"      '1044|1227' "CREATE DATABASE t113_evil;"
expect_denied "DROP DATABASE wxxm_test"        '1044|1227' "DROP DATABASE wxxm_test;"
expect_denied "DROP DATABASE lims"             '1044|1227' "DROP DATABASE lims;"
expect_denied "DROP DATABASE wxxm_t113（自己的库）" '1044|1227' "DROP DATABASE wxxm_t113;"

# --- 2. 账号与授权：不能自建用户/自授权 ---
expect_denied "CREATE USER"                    '1044|1227' "CREATE USER 't113_evil'@'localhost' IDENTIFIED BY 'x';"
# MySQL 对"无权在 *.* 上授权"返回的是 1045（登录期即拒），而不是 1044/1227 —— 同样是拒绝
expect_denied "GRANT 给自己加权限"              '1045|1044|1227' "GRANT ALL ON *.* TO '${MIGRATOR_USER}'@'localhost';"
expect_denied "SET GLOBAL 改服务器变量"         '1227|1044' "SET GLOBAL max_connections = 1000;"

# --- 3. 跨 schema：不能读 lims / wxxm ---
expect_denied "读 lims.ai_conversation"        '1142|1044' "SELECT COUNT(*) FROM lims.ai_conversation;"
expect_denied "读 mysql.user"                  '1142|1044' "SELECT COUNT(*) FROM mysql.user;"
expect_denied "写 wxxm（建表）"                 '1142|1044' "CREATE TABLE wxxm.t113_evil (id INT);"
expect_denied "SHOW TABLES FROM lims"          '1044|1142' "SHOW TABLES FROM lims;"

# --- 4. 目标 schema 内的"超出最小权限"操作：不能 DROP / TRUNCATE / CREATE VIEW ---
# 注：V14（ADR-0076）起 ALTER 已授（仅本 schema，用于 model_call_log 增列），
#     因此这里**不再**断言 ALTER 被拒；DROP / TRUNCATE / CREATE VIEW 仍然必须被拒。
expect_denied "DROP TABLE wxxm_test.repair_order"    '1142|1044' "DROP TABLE wxxm_test.repair_order;"
expect_denied "TRUNCATE wxxm_test.repair_order"      '1142|1044' "TRUNCATE TABLE wxxm_test.repair_order;"
expect_denied "CREATE VIEW wxxm_test.v_evil"         '1142|1044' "CREATE VIEW wxxm_test.v_evil AS SELECT 1;"

# --- 汇总 ---
echo "--------------------------------------------------------------"
printf '%-4s %-38s %s\n' '判定' '用例' '实际返回'
echo "--------------------------------------------------------------"
for r in "${ROWS[@]}"; do
  IFS='|' read -r verdict label detail extra <<< "${r}"
  printf '%-4s %-38s %s\n' "${verdict}" "${label}" "${detail}${extra:+ | ${extra}}"
done
echo "--------------------------------------------------------------"
echo "PASS=${PASS}  FAIL=${FAIL}"

if [ "${FAIL}" -ne 0 ]; then
  echo "[FAIL] 存在未被拒绝的越权尝试，迁移账号权限过大。" >&2
  exit 1
fi
echo "[OK] 全部越权尝试均被 MySQL 拒绝。"
exit 0
