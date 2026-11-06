#!/usr/bin/env bash
# =============================================================================
# provision-migrator.sh —— 【管理员操作】创建/维护迁移专用账号 wxxm_migrator
# 依据：T-P113、ADR-0056、docs/design/13-db-migrator-least-privilege.md
#
# 本脚本是**账号置备路径**，与普通迁移执行（db/scripts/migrate.sh）严格分离：
#   - 只有它能执行 CREATE USER / GRANT，且必须由持有 CREATE USER + GRANT OPTION 的
#     管理员账号运行（默认 DB_ADMIN_USER=root，只在这里出现）。
#   - migrate.sh **不调用**本脚本，也没有任何"缺权限就自动提权"的分支。
#
# 安全边界（硬规则）：
#   ① 目标 schema 白名单：wxxm_test / 一次性验证库 wxxm_t113 /
#      E2E 专用隔离 schema wxxm_e2e_*（T-P321）。其余一律拒绝，
#      尤其禁止 lims（上游只读）、wxxm（应用库）、mysql/sys/performance_schema。
#   ② 授权为 **schema 级** 且逐项列举，**绝不** ON *.*，**绝不** WITH GRANT OPTION。
#   ③ 口令只从环境变量 WXXM_MIGRATOR_PASSWORD 取，且拒绝与 DB_PASSWORD（管理员口令）相同
#      —— 避免"换个用户名继续用 root 口令"。
#   ④ 已存在的账号**不重置口令**（除非显式 --rotate），避免每次置备都把在用的凭据换掉。
#   ⑤ 脚本打印 SHOW GRANTS 供取证，但**永不**打印口令。
# =============================================================================
set -euo pipefail

MIGRATOR_USER='wxxm_migrator'
MIGRATOR_HOST='localhost'
# 逐项列举，顺序即文档中的矩阵顺序。缺一项迁移就会在真实 SQL 上失败（见 design 13 §2）。
# V14 起需要 ALTER（model_call_log 增列）：范围仍限本 schema，理由与复核见 ADR-0076。
PRIVILEGES='SELECT, INSERT, UPDATE, DELETE, CREATE, CREATE TEMPORARY TABLES, INDEX, TRIGGER, ALTER'
ALLOWED_SCHEMAS=('wxxm_test' 'wxxm_t113')

MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-3306}"
DB_ADMIN_USER="${DB_ADMIN_USER:-root}"

ROTATE=0
SCHEMAS=()
for arg in "$@"; do
  case "${arg}" in
    --rotate) ROTATE=1 ;;
    -*) echo "[FAIL] 未知参数：${arg}（只支持 --rotate 与 schema 名）" >&2; exit 2 ;;
    *) SCHEMAS+=("${arg}") ;;
  esac
done
if [ "${#SCHEMAS[@]}" -eq 0 ]; then
  SCHEMAS=('wxxm_test')
fi

# --- 管理员口令（只在本脚本内使用）---
: "${DB_PASSWORD:?环境变量 DB_PASSWORD（管理员口令）未设置。本脚本属管理员操作，口令不得写入仓库}"

# --- 迁移账号口令 ---
if [ "${ROTATE}" -eq 1 ]; then
  : "${WXXM_MIGRATOR_PASSWORD:?--rotate 需要 WXXM_MIGRATOR_PASSWORD（≥16 位，且不同于管理员口令）}"
fi
if [ -n "${WXXM_MIGRATOR_PASSWORD:-}" ]; then
  if [ "${#WXXM_MIGRATOR_PASSWORD}" -lt 16 ]; then
    echo "[FAIL] WXXM_MIGRATOR_PASSWORD 至少 16 位（当前 ${#WXXM_MIGRATOR_PASSWORD} 位）。" >&2
    exit 1
  fi
  if [ "${WXXM_MIGRATOR_PASSWORD}" = "${DB_PASSWORD}" ]; then
    echo "[FAIL] 拒绝：迁移账号口令与管理员口令相同 —— 等于换个用户名继续用 root 凭据。" >&2
    exit 1
  fi
  if [ "${WXXM_MIGRATOR_PASSWORD}" = 'CHANGE_ME' ]; then
    echo "[FAIL] 拒绝：占位口令不得用于真实账号。" >&2
    exit 1
  fi
  # 只允许可打印 ASCII：换行/制表会把 DDL 拆成多语句（虽会 fail-loud，但没有理由接受）。
  # 注意不能用 grep 判换行——grep 按行匹配，换行会被当成行分隔而"看不见"；用 bash 模式匹配整串。
  case "${WXXM_MIGRATOR_PASSWORD}" in
    *[![:print:]]*)
      echo "[FAIL] 拒绝：口令只能包含可打印 ASCII 字符（不含换行/制表/非 ASCII）。" >&2
      exit 1
      ;;
  esac
fi

if [ ! -x "${MYSQL_BIN}" ]; then
  echo "[FAIL] 找不到 mysql 客户端：${MYSQL_BIN}（可用 MYSQL_BIN=... 覆盖）" >&2
  exit 1
fi

# --- schema 白名单 ---
for s in "${SCHEMAS[@]}"; do
  ok=0
  for a in "${ALLOWED_SCHEMAS[@]}"; do
    [ "${s}" = "${a}" ] && ok=1 && break
  done
  # E2E 专用隔离库（T-P321）按前缀放行；'wxxm'/'lims'/'mysql'/'sys' 不匹配该前缀，仍被拒。
  case "${s}" in
    wxxm_e2e_*|wxxm_it_*) ok=1 ;;
  esac
  if [ "${ok}" -ne 1 ]; then
    echo "[ABORT] 拒绝：schema '${s}' 不在白名单（${ALLOWED_SCHEMAS[*]} / wxxm_e2e_* / wxxm_it_*）。" >&2
    echo "        lims / wxxm / mysql / sys / *.* 一律不允许。" >&2
    exit 1
  fi
done

admin_sql() {
  MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" \
    -h "${DB_HOST}" -P "${DB_PORT}" -u "${DB_ADMIN_USER}" \
    --default-character-set=utf8mb4 -N -B "$@"
}

# 口令**不得进 argv**（`ps`/进程列表可见）。凡含口令的 DDL 一律走 stdin：
#   mysql 不带 -e 时从标准输入读语句，命令行里只有主机/用户，没有口令。
admin_exec_stdin() {
  MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" \
    -h "${DB_HOST}" -P "${DB_PORT}" -u "${DB_ADMIN_USER}" \
    --default-character-set=utf8mb4 -N -B
}

# MySQL 字符串字面量转义：先转义反斜杠，再把单引号翻倍。
sql_literal() {
  printf "%s" "$1" | sed -e 's/\\/\\\\/g' -e "s/'/''/g"
}

echo "=============================================================="
echo " provision-migrator.sh —— 迁移专用账号置备（管理员操作）"
echo " 目标实例 : ${DB_HOST}:${DB_PORT}"
echo " 管理员   : ${DB_ADMIN_USER}  口令: ***"
echo " 迁移账号 : ${MIGRATOR_USER}@${MIGRATOR_HOST}"
echo " 授权范围 : ${SCHEMAS[*]}"
echo " 权限项   : ${PRIVILEGES}"
echo "=============================================================="

if ! admin_sql -e "SELECT 1" >/dev/null 2>&1; then
  echo "[FAIL] 管理员连接失败（${DB_HOST}:${DB_PORT}，用户 ${DB_ADMIN_USER}）。" >&2
  exit 1
fi

EXISTS="$(admin_sql -e "SELECT COUNT(*) FROM mysql.user WHERE user='${MIGRATOR_USER}' AND host='${MIGRATOR_HOST}'")"
if [ "${EXISTS}" = '0' ]; then
  : "${WXXM_MIGRATOR_PASSWORD:?账号不存在，需要 WXXM_MIGRATOR_PASSWORD 创建}"
  printf "CREATE USER '%s'@'%s' IDENTIFIED BY '%s';\n" \
    "${MIGRATOR_USER}" "${MIGRATOR_HOST}" "$(sql_literal "${WXXM_MIGRATOR_PASSWORD}")" | admin_exec_stdin
  echo "[OK] 已创建 ${MIGRATOR_USER}@${MIGRATOR_HOST}（caching_sha2_password 默认插件）"
else
  if [ "${ROTATE}" -eq 1 ]; then
    printf "ALTER USER '%s'@'%s' IDENTIFIED BY '%s';\n" \
      "${MIGRATOR_USER}" "${MIGRATOR_HOST}" "$(sql_literal "${WXXM_MIGRATOR_PASSWORD}")" | admin_exec_stdin
    echo "[OK] 已按 --rotate 轮换口令"
  else
    echo "[INFO] 账号已存在，未改口令（需要轮换请加 --rotate）"
  fi
fi

# --- 逐 schema 授权（幂等：GRANT 可重复执行）---
for s in "${SCHEMAS[@]}"; do
  admin_sql -e "GRANT ${PRIVILEGES} ON \`${s}\`.* TO '${MIGRATOR_USER}'@'${MIGRATOR_HOST}';"
  echo "[OK] 已授权 ${PRIVILEGES} ON \`${s}\`.*"
done

# --- 反向断言：绝不允许出现全局授权或 GRANT OPTION ---
GLOBAL_GRANTS="$(admin_sql -e "
  SELECT COUNT(*) FROM information_schema.SCHEMA_PRIVILEGES WHERE GRANTEE=\"'${MIGRATOR_USER}'@'${MIGRATOR_HOST}'\"")"
# 注意：每个账号在 USER_PRIVILEGES 里都有一行隐式的 USAGE（= 没有任何全局权限），
# 断言必须把它排除，否则会把"干净账号"误判成"有全局授权"。
USER_GRANTS="$(admin_sql -e "
  SELECT COUNT(*) FROM information_schema.USER_PRIVILEGES
   WHERE GRANTEE=\"'${MIGRATOR_USER}'@'${MIGRATOR_HOST}'\" AND PRIVILEGE_TYPE <> 'USAGE'")"
if [ "${USER_GRANTS}" != '0' ]; then
  echo "[ABORT] 检测到全局（ON *.*）授权 ${USER_GRANTS} 条，必须为 0。请人工核查。" >&2
  exit 1
fi
echo "[OK] 反向断言：全局授权 0 条；schema 级授权 ${GLOBAL_GRANTS} 条"

GRANT_OPTION_HITS="$(admin_sql -e "SHOW GRANTS FOR '${MIGRATOR_USER}'@'${MIGRATOR_HOST}'" | grep -c 'WITH GRANT OPTION' || true)"
if [ "${GRANT_OPTION_HITS}" != '0' ]; then
  echo "[ABORT] 检测到 WITH GRANT OPTION ${GRANT_OPTION_HITS} 处，必须为 0。" >&2
  exit 1
fi
echo "[OK] 反向断言：WITH GRANT OPTION 0 处"

echo "--------------------------------------------------------------"
echo "SHOW GRANTS FOR '${MIGRATOR_USER}'@'${MIGRATOR_HOST}'"
echo "--------------------------------------------------------------"
MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" -h "${DB_HOST}" -P "${DB_PORT}" -u "${DB_ADMIN_USER}" \
  -N -B -e "SHOW GRANTS FOR '${MIGRATOR_USER}'@'${MIGRATOR_HOST}';"

echo
echo "[DONE] 置备完成。迁移执行请用："
echo "       export WXXM_MIGRATOR_PASSWORD='***'   # 与上面设置的一致"
echo "       bash db/scripts/migrate.sh"
