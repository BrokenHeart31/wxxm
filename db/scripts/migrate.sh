#!/usr/bin/env bash
# =============================================================================
# migrate.sh —— 在 wxxm_test 上执行唯一迁移链（Flyway 12.4.0）
# 依据 docs/design/09-db-schema.md §6.3/§6.4、ADR-0043
#
# 安全门禁（顺序不可跳过）：
#   ① 打印脱敏目标信息（host/port/db/user，口令恒显示 ***）
#   ② 硬断言 DB_NAME ∈ {wxxm_test, wxxm_t113, wxxm_e2e_*}，否则 exit 1
#      （wxxm_t113 仅用于隔离验证；wxxm_e2e_* / wxxm_it_* 分别是浏览器 E2E 与集成测试的专用隔离 schema，
#       二者都要求显式 WXXM_ALLOW_ISOLATED=1，避免"环境变量填错就写进别的库"）
#   ③ 硬拒绝 DB_USER=root（T-P113：普通迁移不得使用全局账号）
#   ④ 连上后二次断言 CURRENT_USER() 是 wxxm_migrator 且 SELECT DATABASE() == 目标库
#   ⑤ flyway:info → flyway:migrate
#   ⑥ 迁移后再跑 flyway:info，输出保存到 db/scripts/.last-run.log（已 .gitignore）
#
# 账号与口令（T-P113 / ADR-0056）：
#   - 迁移账号固定为 wxxm_migrator（schema 级最小权限，见 db/README §1 与 design 13）
#   - 口令只从 WXXM_MIGRATOR_PASSWORD 读取；**不再**读 DB_PASSWORD（那是管理员口令）
#   - Flyway 的 pom 只认 env.DB_PASSWORD（历史约定），故在本进程内就近导出，
#     不落盘、不进 argv（避免出现在进程列表里）
#   - 账号置备是**独立的管理员操作**：db/scripts/provision-migrator.sh，本脚本不调用它
#
# ❌ 本脚本不含 flyway:clean，也不接受任何 clean 参数。
# =============================================================================
set -euo pipefail

TARGET_DB='wxxm_test'
# 一次性隔离验证库（T-P113）。只允许这一个额外目标，且必须由管理员预先创建。
ISOLATED_DB='wxxm_t113'
MIGRATOR_USER='wxxm_migrator'

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
POM="${REPO_ROOT}/db/pom.xml"
LOG_FILE="${SCRIPT_DIR}/.last-run.log"

MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-3306}"
DB_USER="${DB_USER:-${MIGRATOR_USER}}"
DB_NAME="${DB_NAME:-wxxm_test}"
JAVA_HOME_DEFAULT='/d/lims-tools/jdk-21.0.12.1+1'

: "${WXXM_MIGRATOR_PASSWORD:?环境变量 WXXM_MIGRATOR_PASSWORD 未设置（迁移专用账号口令）。本脚本只接受迁移账号口令，管理员口令不得用于普通迁移（ADR-0056）}"
# Flyway 的 pom 读取 env.DB_PASSWORD；这里就近导出，仅影响本脚本及其子进程。
export DB_PASSWORD="${WXXM_MIGRATOR_PASSWORD}"

mysql_db() {
  MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" \
    -h "${DB_HOST}" -P "${DB_PORT}" -u "${DB_USER}" \
    --default-character-set=utf8mb4 "${DB_NAME}" "$@"
}

echo "=============================================================="
echo " migrate.sh  —— Flyway 12.4.0 唯一迁移链"
echo " 目标实例 : ${DB_HOST}:${DB_PORT}"
echo " 目标库   : ${DB_NAME}"
echo " 用户     : ${DB_USER}"
echo " 口令     : ***"
echo " 迁移目录 : db/migrations （种子 db/seed，开发/测试环境才加载）"
echo "=============================================================="

# --- ① 硬拒绝全局账号（T-P113）---
if [ "${DB_USER}" = 'root' ] || [ "${DB_USER}" = 'admin' ]; then
  echo "[ABORT] 拒绝执行：普通迁移不得使用 '${DB_USER}' 这类全局账号（ADR-0056）。" >&2
  echo "        请用迁移专用账号：DB_USER=wxxm_migrator（默认）+ WXXM_MIGRATOR_PASSWORD。" >&2
  echo "        账号置备属管理员操作：bash db/scripts/provision-migrator.sh" >&2
  exit 1
fi

# --- ② 硬断言：库名必须在白名单内 ---
# wxxm_e2e_* 是浏览器 E2E 的专用隔离 schema（T-P321）。前缀匹配而非通配白名单：
# 'wxxm'/'lims'/'mysql'/'sys' 以及任何其它名字仍一律拒绝。
if [ "${DB_NAME}" != "${TARGET_DB}" ] && [ "${DB_NAME}" != "${ISOLATED_DB}" ]; then
  case "${DB_NAME}" in
    wxxm_e2e_*|wxxm_it_*) ;;
    *)
      echo "[ABORT] 拒绝执行：目标库为 '${DB_NAME}'，本脚本只允许 '${TARGET_DB}'、隔离验证库 '${ISOLATED_DB}'" >&2
      echo "        E2E 专用隔离 schema 'wxxm_e2e_*'，或 IT 专用隔离 schema 'wxxm_it_*'（P6 / 3.2）。" >&2
      echo "        wxxm（应用库）与 lims（上游只读库）绝不允许被本脚本写入。" >&2
      exit 1 ;;
  esac
fi
if [ "${DB_NAME}" != "${TARGET_DB}" ] && [ "${WXXM_ALLOW_ISOLATED:-0}" != '1' ]; then
  echo "[ABORT] 目标 '${DB_NAME}' 是隔离库，需显式 WXXM_ALLOW_ISOLATED=1 才允许迁移（ADR-0076）。" >&2
  exit 1
fi

# --- 前置检查 ---
if [ ! -x "${MYSQL_BIN}" ]; then
  echo "[FAIL] 找不到 mysql 客户端：${MYSQL_BIN}（可用 MYSQL_BIN=... 覆盖）" >&2
  exit 1
fi
if [ ! -f "${POM}" ]; then
  echo "[FAIL] 找不到 ${POM}" >&2
  exit 1
fi

# JDK 21：本机 JAVA_HOME / PATH 默认指向 JDK 8，**不能相信**环境变量，
# 必须显式探测一个真的是 21 的 JDK（ADR-0043 前置条件）。
# 探测顺序：JAVA21_HOME（显式指定）→ 本机默认安装路径 → 现有 JAVA_HOME。
PICKED_JAVA_HOME=''
for cand in "${JAVA21_HOME:-}" "${JAVA_HOME_DEFAULT}" "${JAVA_HOME:-}"; do
  [ -n "${cand}" ] || continue
  [ -x "${cand}/bin/java" ] || continue
  if "${cand}/bin/java" -version 2>&1 | head -1 | grep -q '"21'; then
    PICKED_JAVA_HOME="${cand}"
    break
  fi
done
if [ -z "${PICKED_JAVA_HOME}" ]; then
  echo "[FAIL] 未找到 JDK 21。请设置 JAVA21_HOME 或在本机安装 JDK 21。" >&2
  echo "       候选已试过：'${JAVA21_HOME:-}' / '${JAVA_HOME_DEFAULT}' / '${JAVA_HOME:-}'" >&2
  echo "       当前 java -version：$(java -version 2>&1 | head -1)" >&2
  exit 1
fi
export JAVA_HOME="${PICKED_JAVA_HOME}"
export PATH="${JAVA_HOME}/bin:${PATH}"
echo "[OK] JAVA_HOME=${JAVA_HOME}（$("${JAVA_HOME}/bin/java" -version 2>&1 | head -1)）"

# --- ③ 二次断言：连上后的真实当前库 ---
CURRENT_DB="$(mysql_db -N -B -e 'SELECT DATABASE()')"
# 与 DB_NAME 比较（它才是本次生效的目标；TARGET_DB 只是白名单里的主库名）
if [ "${CURRENT_DB}" != "${DB_NAME}" ]; then
  echo "[ABORT] 二次断言失败：SELECT DATABASE() = '${CURRENT_DB}'，期望 '${DB_NAME}'。" >&2
  exit 1
fi
echo "[OK] 二次断言通过：SELECT DATABASE() = ${CURRENT_DB}"

# --- ④ 身份断言：必须是迁移账号，防止"以为在用 migrator，其实还是 root"---
CURRENT_USER="$(mysql_db -N -B -e 'SELECT CURRENT_USER()')"
case "${CURRENT_USER}" in
  "${MIGRATOR_USER}@"*) : ;;
  *)
    echo "[ABORT] 身份断言失败：CURRENT_USER() = '${CURRENT_USER}'，期望 '${MIGRATOR_USER}@...'。" >&2
    echo "        普通迁移只允许迁移专用账号；全局账号请走管理员路径。" >&2
    exit 1
    ;;
esac
echo "[OK] 身份断言通过：CURRENT_USER() = ${CURRENT_USER}"

MVN_ARGS=(
  -B
  -f "${POM}"
  "-Ddb.host=${DB_HOST}"
  "-Ddb.port=${DB_PORT}"
  "-Ddb.name=${DB_NAME}"
  "-Ddb.user=${DB_USER}"
)

# --- ④ 迁移前 info + migrate ---
echo "--------------------------------------------------------------"
echo "[1/3] flyway:info（迁移前）"
echo "--------------------------------------------------------------"
# info 不是判定依据（它的退出码不能代表迁移结果），但仍要如实报错，不能静默吞掉
PRE_INFO_LOG="${LOG_FILE}.preinfo"
if mvn "${MVN_ARGS[@]}" flyway:info > "${PRE_INFO_LOG}" 2>&1; then
  grep -E "^\[INFO\] (Schema|Installed|Version|Database|\||\+)|ERROR" "${PRE_INFO_LOG}" || true
else
  echo "[WARN] 迁移前 flyway:info 失败（不影响迁移判定，但请留意：常见原因是连不上库）。日志：${PRE_INFO_LOG}" >&2
  tail -5 "${PRE_INFO_LOG}" >&2
fi

echo "--------------------------------------------------------------"
echo "[2/3] flyway:migrate"
echo "--------------------------------------------------------------"
# ⚠️ 退出码取法（这里曾经有 P0 缺陷，务必别改回去）：
#   反例：`mvn … | tee … | grep … || true` 之后读 ${PIPESTATUS[0]}
#        —— 管道失败时 bash 会去执行 `||` 后面的 `true`，而 PIPESTATUS 只反映
#        「最后一条前台管道」，于是被 `true` 覆盖成 (0)，MIGRATE_STATUS 恒为 0，
#        最终表现为「迁移失败但脚本 exit 0」+ 最后一屏还是 info 的成功输出 = 把失败伪装成成功。
#   正解：把 mvn 的退出码**立刻**用 if/else 捕获（if 条件里的命令不受 set -e 影响），
#        输出重定向到日志文件（顺带把 stderr 也留住），再做展示与过滤。
if mvn "${MVN_ARGS[@]}" flyway:migrate > "${LOG_FILE}.migrate" 2>&1; then
  MIGRATE_STATUS=0
else
  MIGRATE_STATUS=$?
fi

# 展示（仅过滤输出，**不参与**退出码判定）
grep -E "Migrating|Successfully applied|is up to date|No migration|ERROR|BUILD" "${LOG_FILE}.migrate" || true

if [ "${MIGRATE_STATUS}" -ne 0 ]; then
  echo >&2
  echo "[FAIL] flyway:migrate 失败（exit=${MIGRATE_STATUS}），脚本以该退出码结束。完整输出：${LOG_FILE}.migrate" >&2
  echo "---- 失败日志末尾 25 行 ----" >&2
  tail -25 "${LOG_FILE}.migrate" >&2
  echo "---- runbook（09 §6.5，顺序不可换）----" >&2
  echo "  ① 手工清掉半成品对象（DROP TRIGGER / DROP TABLE，按上面的日志定位）" >&2
  echo "     ⚠️ 迁移账号无 DROP 权限：本步必须由 DBA 用管理员账号执行。" >&2
  echo "  ② mvn -f db/pom.xml flyway:repair   # 只清 success=0 那行历史" >&2
  echo "  ③ bash db/scripts/migrate.sh        # 重新执行" >&2
  exit "${MIGRATE_STATUS}"
fi

# --- ⑤ 迁移后 info，保存到 .last-run.log ---
# 注意：这一步的退出码**不参与**最终退出码（验收口径：exit = flyway:migrate 的真实退出码）。
# 但它失败时必须显式 WARN —— 否则 `.last-run.log` 缺失/残缺却没人知道，又是一次"假绿"。
echo "--------------------------------------------------------------"
echo "[3/3] flyway:info（迁移后，落盘 ${LOG_FILE}）"
echo "--------------------------------------------------------------"
if {
     echo "# migrate.sh run at $(date '+%Y-%m-%d %H:%M:%S')"
     echo "# target: ${DB_HOST}:${DB_PORT}/${DB_NAME} user=${DB_USER} password=***"
     mvn "${MVN_ARGS[@]}" flyway:info 2>&1
   } > "${LOG_FILE}"; then
  POST_INFO_STATUS=0
else
  POST_INFO_STATUS=$?
fi
if [ "${POST_INFO_STATUS}" -ne 0 ]; then
  echo "[WARN] 迁移后 flyway:info 失败（exit=${POST_INFO_STATUS}），${LOG_FILE} 可能不完整。" >&2
else
  grep -E "^\| |Successfully|No migration|up to date" "${LOG_FILE}" | tail -20 || tail -5 "${LOG_FILE}"
fi

echo
echo "[DONE] 迁移链执行完毕（flyway:migrate exit=${MIGRATE_STATUS}）。"
echo "       对象计数（表数 / 触发器数随版本增长，以下为当前库实测值）："
mysql_db -N -B -e "SELECT CONCAT(' tables=', (SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME NOT IN ('flyway_schema_history')), '  triggers=', (SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE()), '  flyway_history=', (SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='flyway_schema_history'))" || \
  echo "[WARN] 对象计数查询失败（不影响迁移结果）。" >&2

# 最终退出码 = flyway:migrate 的真实退出码（成功路径到这里恒为 0）
exit "${MIGRATE_STATUS}"
