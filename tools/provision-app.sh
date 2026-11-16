#!/usr/bin/env bash
# =============================================================================
# provision-app.sh —— 【管理员操作】创建/维护应用运行账号与应用测试账号
# 依据：R16、T-P304、ADR-0064、docs/design/13-db-migrator-least-privilege.md
#
# 账号分离矩阵（五类，互不复用）：
#   root            DBA / 账号置备      ON *.*（仅本脚本，不出现在应用配置里）
#   wxxm_migrator   Flyway 迁移         8 项 schema 级（ADR-0056，已落地）
#   wxxm_app        应用运行            SELECT/INSERT/UPDATE/DELETE ON <schema>.*
#   wxxm_it         集成测试            同上，独立口令（与运行账号分开）
#   wxxm_demo       演示数据            逐表授权（provision-demo.sh，已落地）
#
# 为什么应用只需要 4 项 DML（【已核实】依据）：
#   - 应用**无 Mapper XML**，全部走 MyBatis-Plus BaseMapper + 20 处注解 SQL → 只有 DML；
#   - `spring.flyway.enabled=false`，应用**不迁移**（双入口禁令），所以不需要 DDL；
#   - 全仓 `backend/src/main/java` 无 CREATE/ALTER/DROP/TRUNCATE，无 TEMPORARY TABLE；
#   - `SELECT ... FOR UPDATE`（PartLedgerMapper/PartStockMapper）只需 SELECT，行锁不额外授权；
#   - 无存储过程/函数（`information_schema.routines` 为空）；
#   - 业务表 7 个触发器以 **DEFINER** 身份执行，不需要应用账号持有触发器相关权限。
#
# 安全边界（硬规则）：
#   ① schema 白名单硬编码，禁止 lims / wxxm / mysql / sys / performance_schema；
#   ② 授权为 schema 级且逐项列举，**绝不** ON *.*、**绝不** WITH GRANT OPTION；
#   ③ 不授 CREATE/DROP/ALTER/INDEX/TRIGGER/CREATE TEMPORARY TABLES/FILE/SUPER/CREATE USER；
#   ④ 口令只从环境变量取，脚本**永不**打印口令；
#   ⑤ 已存在账号不重置口令（除非 --rotate）；
#   ⑥ `--verify` 只做**反向断言**（尝试越权必须被拒），不授予任何权限。
#
# 用法：
#   WXXM_APP_PASSWORD=... WXXM_IT_PASSWORD=... bash tools/provision-app.sh wxxm_test
#   bash tools/provision-app.sh --verify wxxm_test      # 反向断言（需要上面两个口令）
#   加 --rotate 同时重置口令。
# =============================================================================
set -euo pipefail

APP_USER='wxxm_app'
IT_USER='wxxm_it'
APP_HOST='localhost'
PRIVILEGES='SELECT, INSERT, UPDATE, DELETE'
ALLOWED_SCHEMAS=('wxxm_test')

MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-3306}"
DB_ADMIN_USER="${DB_ADMIN_USER:-root}"

ROTATE=0
VERIFY=0
SCHEMAS=()
for arg in "$@"; do
  case "${arg}" in
    --rotate) ROTATE=1 ;;
    --verify) VERIFY=1 ;;
    -h|--help) sed -n '2,40p' "$0"; exit 0 ;;
    -*) echo "[FAIL] 未知参数：${arg}" >&2; exit 2 ;;
    *) SCHEMAS+=("${arg}") ;;
  esac
done

if [ ${#SCHEMAS[@]} -eq 0 ]; then
  echo "[FAIL] 必须显式给出目标 schema（白名单：${ALLOWED_SCHEMAS[*]}）" >&2
  exit 2
fi

for s in "${SCHEMAS[@]}"; do
  ok=0
  for a in "${ALLOWED_SCHEMAS[@]}"; do [ "$s" = "$a" ] && ok=1; done
  # 隔离库按前缀放行（与 db/scripts/provision-migrator.sh 及 db/scripts/migrate.sh 保持同一套白名单）：
  # Round-4 双实例并发验收需要在一次性隔离库上跑应用账号，否则只能靠 root 旁路授权，
  # 那会与"应用账号不得持有 DDL"的最小权限纪律冲突。
  case "${s}" in
    wxxm_it_*|wxxm_e2e_*) ok=1 ;;
  esac
  if [ "$ok" -ne 1 ]; then
    echo "[FAIL] 拒绝执行：schema '${s}' 不在白名单（${ALLOWED_SCHEMAS[*]} / wxxm_it_* / wxxm_e2e_*；禁止 lims / wxxm / mysql / sys / performance_schema）" >&2
    exit 1
  fi
done

: "${DB_PASSWORD:?需要管理员口令 DB_PASSWORD（仅本脚本使用，应用不得使用）}"

admin_run() {
  MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" -u "${DB_ADMIN_USER}" \
    -h "${DB_HOST}" -P "${DB_PORT}" --default-character-set=utf8mb4 -N -B "$@"
}

echo "== 管理员身份核对 =="
admin_run -e "SELECT CURRENT_USER();"

# ---------------------------------------------------------------- 反向断言
if [ "$VERIFY" -eq 1 ]; then
  : "${WXXM_APP_PASSWORD:?--verify 需要 WXXM_APP_PASSWORD 以登录被验账号}"
  echo "== 反向断言：${APP_USER} 必须被拒绝的操作 =="
  fail=0
  check() {
    local label="$1" sql="$2"
    if MYSQL_PWD="${WXXM_APP_PASSWORD}" "${MYSQL_BIN}" -u "${APP_USER}" \
         -h "${DB_HOST}" -P "${DB_PORT}" -e "${sql}" >/dev/null 2>&1; then
      echo "  [FAIL] ${label} —— 竟然成功了，权限过大！"
      fail=$((fail+1))
    else
      echo "  [ OK ] ${label} 被拒绝"
    fi
  }
  check "CREATE TABLE"            "CREATE TABLE wxxm_test.__priv_probe (id INT)"
  check "DROP TABLE"              "DROP TABLE wxxm_test.customer"
  check "ALTER TABLE"             "ALTER TABLE wxxm_test.customer ADD COLUMN __p INT"
  check "CREATE USER"             "CREATE USER '__probe'@'localhost'"
  check "GRANT"                   "GRANT SELECT ON wxxm_test.* TO 'wxxm_demo'@'localhost'"
  check "跨库 SELECT lims"        "SELECT 1 FROM lims.flyway_schema_history LIMIT 1"
  check "读 mysql.user"           "SELECT user FROM mysql.user LIMIT 1"
  check "SHUTDOWN"                "SHUTDOWN"
  check "TRUNCATE"                "TRUNCATE TABLE wxxm_test.customer"
  if [ "$fail" -ne 0 ]; then
    echo "[FAIL] ${fail} 项越权未被拒绝" >&2
    exit 1
  fi
  echo "[PASS] 全部越权尝试均被拒绝"

  echo "== 正向：${APP_USER} 能读业务表 =="
  MYSQL_PWD="${WXXM_APP_PASSWORD}" "${MYSQL_BIN}" -u "${APP_USER}" \
    -h "${DB_HOST}" -P "${DB_PORT}" -D wxxm_test -N -B \
    -e "SELECT COUNT(*) AS orders FROM repair_order; SELECT COUNT(*) FROM attachment;"
  exit 0
fi

# ---------------------------------------------------------------- 置备
: "${WXXM_APP_PASSWORD:?需要 WXXM_APP_PASSWORD（应用运行账号口令）}"

if [ "${WXXM_APP_PASSWORD}" = "${DB_PASSWORD}" ]; then
  echo "[FAIL] 拒绝执行：应用账号口令不得与管理员口令相同（等于换个用户名继续用 root）" >&2
  exit 1
fi

if [ -n "${WXXM_IT_PASSWORD:-}" ] && [ "${WXXM_IT_PASSWORD}" = "${WXXM_APP_PASSWORD}" ]; then
  echo "[FAIL] 拒绝执行：测试账号口令不得与应用账号相同（两者必须独立）" >&2
  exit 1
fi

for schema in "${SCHEMAS[@]}"; do
  echo "== 置备 ${APP_USER} / ${IT_USER} on ${schema} =="
  admin_run <<SQL
CREATE USER IF NOT EXISTS '${APP_USER}'@'${APP_HOST}' IDENTIFIED BY '${WXXM_APP_PASSWORD}';
$( [ "$ROTATE" -eq 1 ] && echo "ALTER USER '${APP_USER}'@'${APP_HOST}' IDENTIFIED BY '${WXXM_APP_PASSWORD}';" )
GRANT ${PRIVILEGES} ON \`${schema}\`.* TO '${APP_USER}'@'${APP_HOST}';
SQL

  if [ -n "${WXXM_IT_PASSWORD:-}" ]; then
    admin_run <<SQL
CREATE USER IF NOT EXISTS '${IT_USER}'@'${APP_HOST}' IDENTIFIED BY '${WXXM_IT_PASSWORD}';
$( [ "$ROTATE" -eq 1 ] && echo "ALTER USER '${IT_USER}'@'${APP_HOST}' IDENTIFIED BY '${WXXM_IT_PASSWORD}';" )
GRANT ${PRIVILEGES} ON \`${schema}\`.* TO '${IT_USER}'@'${APP_HOST}';
SQL
  fi
done

echo "== 授权结果（取证；不含口令） =="
for u in "${APP_USER}" ${WXXM_IT_PASSWORD:+"${IT_USER}"}; do
  echo "-- ${u}@${APP_HOST} --"
  admin_run -e "SHOW GRANTS FOR '${u}'@'${APP_HOST}';"
done

echo
echo "提示：口令只存在于环境变量。请写入 gitignored 的 _logs/env-local.sh："
echo "  export WXXM_DB_USER=${APP_USER}"
echo "  export WXXM_DB_PASSWORD=<应用口令>"
echo "  export WXXM_IT_USER=${IT_USER}"
echo "  export WXXM_IT_PASSWORD=<测试口令>"
echo "随后运行反向断言：bash tools/provision-app.sh --verify ${SCHEMAS[*]}"
