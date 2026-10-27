#!/usr/bin/env bash
# =============================================================================
# run-verify.sh —— 顺序执行四个验收脚本，汇总 PASS/FAIL，任一 FAIL 退出码非 0
# 依据 docs/design/09-db-schema.md §5（不变量可验证性）、§6.3、§1.3
#
# 运行：
#   export DB_PASSWORD=...
#   bash db/verify/run-verify.sh
#
# 产物：db/scripts/.verify-01.log ~ .verify-04.log（*.log 已在 .gitignore 内）
# 判读：
#   · 01 / 02 / 03 的「应当失败」用例由文件自带的 `-- EXPECT:` 行给出计数契约，
#     本脚本把实测计数与契约逐项比对 —— 少一条错误 = 约束没生效 = FAIL。
#   · 04 直接读它自己打印的 [PASS]/[FAIL] 行。
# =============================================================================
set -uo pipefail

TARGET_DB='wxxm_test'
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DB_SCRIPTS_DIR="$(cd "${SCRIPT_DIR}/../scripts" && pwd)"
MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-3306}"
DB_USER="${DB_USER:-root}"
DB_NAME="${DB_NAME:-wxxm_test}"

: "${DB_PASSWORD:?环境变量 DB_PASSWORD 未设置。请先 export DB_PASSWORD=... （口令不得写入仓库）}"

TOTAL_PASS=0
TOTAL_FAIL=0
SECTION_FAIL=0

mysql_db() {
  MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" \
    -h "${DB_HOST}" -P "${DB_PORT}" -u "${DB_USER}" \
    --default-character-set=utf8mb4 "${DB_NAME}" "$@"
}

hdr() { echo; echo "=============================================================="; echo " $*"; echo "=============================================================="; }
ok()   { TOTAL_PASS=$((TOTAL_PASS + 1)); echo "  [PASS] $*"; }
ng()   { TOTAL_FAIL=$((TOTAL_FAIL + 1)); SECTION_FAIL=$((SECTION_FAIL + 1)); echo "  [FAIL] $*"; }

echo "##############################################################"
echo "# wxxm 数据库验收（T-P102）"
echo "# 目标 : ${DB_HOST}:${DB_PORT}/${DB_NAME}  user=${DB_USER}  password=***"
echo "# 时间 : $(date '+%Y-%m-%d %H:%M:%S')"
echo "##############################################################"

# --- 前置：库名断言 + 对象存在 ---
if [ "${DB_NAME}" != "${TARGET_DB}" ]; then
  echo "[ABORT] 拒绝执行：目标库 '${DB_NAME}'，只允许 '${TARGET_DB}'。" >&2
  exit 2
fi
CUR="$(mysql_db -N -B -e 'SELECT DATABASE()' 2>/dev/null)"
if [ "${CUR}" != "${TARGET_DB}" ]; then
  echo "[ABORT] 二次断言失败：SELECT DATABASE()='${CUR}'。" >&2
  exit 2
fi
OBJ="$(mysql_db -N -B -e "SELECT CONCAT((SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME NOT IN ('flyway_schema_history')), '/', (SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE()))" 2>/dev/null)"
if [ "${OBJ}" != "24/7" ]; then
  echo "[ABORT] 当前对象计数 ${OBJ}（期望 24/7）—— 请先执行 bash db/scripts/migrate.sh。" >&2
  exit 2
fi

# ===========================================================================
# 01 结构
# ===========================================================================
hdr "01-structure.sql  结构（24 表 / 生成列 / 索引 / CHECK / 7 触发器 / 种子行数）"
L1="${DB_SCRIPTS_DIR}/.verify-01.log"
mysql_db -B -N < "${SCRIPT_DIR}/01-structure.sql" > "${L1}" 2>&1
RC1=$?
P1="$(grep -c $'\tPASS$' "${L1}")"
F1="$(grep -c $'\tFAIL$' "${L1}")"
if [ "${RC1}" -ne 0 ]; then
  ng "01 执行失败（exit=${RC1}），详见 ${L1}"
else
  [ "${P1}" -gt 0 ] && ok "01 结构检查：${P1} 项 PASS"
  if [ "${F1}" -eq 0 ]; then
    ok "01 结构检查：0 项 FAIL"
  else
    ng "01 结构检查：${F1} 项 FAIL"
    grep $'\tFAIL$' "${L1}" | sed 's/^/      /'
  fi
fi

# ===========================================================================
# 02 约束（--force 必需）
# ===========================================================================
hdr "02-constraints.sql  约束双向验收（CHECK 3819 / UNIQUE 1062）"
L2="${DB_SCRIPTS_DIR}/.verify-02.log"
mysql_db -B -N --force < "${SCRIPT_DIR}/02-constraints.sql" > "${L2}" 2>&1
EXPECT2="$(grep -m1 '^-- EXPECT:' "${SCRIPT_DIR}/02-constraints.sql")"
OK2="$(grep -cE '^OK[0-9]+$' "${L2}")"
E3819_2="$(grep -c 'ERROR 3819' "${L2}")"
E1062_2="$(grep -c 'ERROR 1062' "${L2}")"
echo "  契约：${EXPECT2#-- EXPECT: }"
echo "  实测：OK=${OK2} ERROR3819=${E3819_2} ERROR1062=${E1062_2}"
EXP_OK2="$(sed -n 's/.*OK=\([0-9]\+\).*/\1/p' <<<"${EXPECT2}")"
EXP_3819_2="$(sed -n 's/.*ERROR3819=\([0-9]\+\).*/\1/p' <<<"${EXPECT2}")"
EXP_1062_2="$(sed -n 's/.*ERROR1062=\([0-9]\+\).*/\1/p' <<<"${EXPECT2}")"
SECTION_FAIL_BEFORE=${SECTION_FAIL}
[ "${OK2}" = "${EXP_OK2}" ]         || ng "02 成功侧用例数 ${OK2} ≠ 契约 ${EXP_OK2}（有 DML 被误拒）"
[ "${E3819_2}" = "${EXP_3819_2}" ]  || ng "02 CHECK 违反数 ${E3819_2} ≠ 契约 ${EXP_3819_2}（有约束没生效）"
[ "${E1062_2}" = "${EXP_1062_2}" ]  || ng "02 唯一键冲突数 ${E1062_2} ≠ 契约 ${EXP_1062_2}（有条目漏查）"
if [ "${SECTION_FAIL}" -eq "${SECTION_FAIL_BEFORE}" ]; then
  ok "02 约束：成功侧 ${OK2} 条全通过，失败侧 ${E3819_2}+${E1062_2} 条全部按预期报错"
fi
UNEXPECTED2="$(grep -E '^ERROR' "${L2}" | grep -vE 'ERROR (3819|1062)' || true)"
if [ -n "${UNEXPECTED2}" ]; then
  ng "02 出现非预期错误码：$(tr '\n' ' ' <<<"${UNEXPECTED2}")"
else
  ok "02 无非预期错误码（只有 3819/1062）"
fi

# ===========================================================================
# 03 不可变（--force 必需）
# ===========================================================================
hdr "03-immutability.sql  不可变性双向验收（触发器 1644）"
L3="${DB_SCRIPTS_DIR}/.verify-03.log"
mysql_db -B -N --force < "${SCRIPT_DIR}/03-immutability.sql" > "${L3}" 2>&1
EXPECT3="$(grep -m1 '^-- EXPECT:' "${SCRIPT_DIR}/03-immutability.sql")"
OK3="$(grep -cE '^OK[0-9]+$' "${L3}")"
E1644_3="$(grep -c 'ERROR 1644' "${L3}")"
echo "  契约：${EXPECT3#-- EXPECT: }"
echo "  实测：OK=${OK3} ERROR1644=${E1644_3}"
EXP_OK3="$(sed -n 's/.*OK=\([0-9]\+\).*/\1/p' <<<"${EXPECT3}")"
EXP_1644_3="$(sed -n 's/.*ERROR1644=\([0-9]\+\).*/\1/p' <<<"${EXPECT3}")"
SECTION_FAIL_BEFORE=${SECTION_FAIL}
[ "${OK3}" = "${EXP_OK3}" ]        || ng "03 成功侧用例数 ${OK3} ≠ 契约 ${EXP_OK3}（有合法操作被误拒）"
[ "${E1644_3}" = "${EXP_1644_3}" ] || ng "03 不可变拒绝数 ${E1644_3} ≠ 契约 ${EXP_1644_3}（不可变没生效）"
if [ "${SECTION_FAIL}" -eq "${SECTION_FAIL_BEFORE}" ]; then
  ok "03 不可变：成功侧 ${OK3} 条全通过，失败侧 ${E1644_3} 条全部被触发器拒绝"
fi
UNEXPECTED3="$(grep -E '^ERROR' "${L3}" | grep -vE 'ERROR 1644' || true)"
if [ -n "${UNEXPECTED3}" ]; then
  ng "03 出现非预期错误码：$(tr '\n' ' ' <<<"${UNEXPECTED3}")"
else
  ok "03 无非预期错误码（只有 1644）"
fi
CLEAN3="$(grep -c '90_rollback_left_nothing.*PASS$' "${L3}")"
[ "${CLEAN3}" = "1" ] && ok "03 事务已回滚（夹具 0 行残留）" || ng "03 回滚后仍有残留数据"

# ===========================================================================
# 04 事务与并发
# ===========================================================================
hdr "04-transaction-and-concurrency.sh  事务回滚 / 不超卖 / biz_key / 乐观锁"
L4="${DB_SCRIPTS_DIR}/.verify-04.log"
bash "${SCRIPT_DIR}/04-transaction-and-concurrency.sh" > "${L4}" 2>&1
RC4=$?
P4="$(grep -c '^\[PASS\]' "${L4}")"
F4="$(grep -c '^\[FAIL\]' "${L4}")"
grep -E '^\[(PASS|FAIL)\]' "${L4}" | sed 's/^/  /'
if [ "${RC4}" -eq 0 ] && [ "${F4}" -eq 0 ] && [ "${P4}" -ge 4 ]; then
  ok "04 事务与并发：${P4} 组全 PASS"
else
  ng "04 事务与并发：PASS=${P4} FAIL=${F4} exit=${RC4}（详见 ${L4}）"
  [ "${F4}" -eq 0 ] && ng "04 未达到最少 4 组用例（实际 ${P4}）"
fi

# ===========================================================================
# 汇总
# ===========================================================================
echo
echo "##############################################################"
echo "# 汇总：PASS=${TOTAL_PASS}  FAIL=${TOTAL_FAIL}"
echo "# 日志：${DB_SCRIPTS_DIR}/.verify-0{1,2,3,4}.log"
echo "##############################################################"
if [ "${TOTAL_FAIL}" -ne 0 ]; then
  echo "[RESULT] FAIL —— 存在 ${TOTAL_FAIL} 项未通过，退出码 1"
  exit 1
fi
echo "[RESULT] PASS —— 全部检查通过，退出码 0"
exit 0
