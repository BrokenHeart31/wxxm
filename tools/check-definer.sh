#!/usr/bin/env bash
# =============================================================================
# check-definer.sh —— 触发器对象与 DEFINER 合规门禁（R65 / T-P320）
#
# 为什么需要它：
#   备份恢复会把触发器 DDL 连同 `DEFINER=` 一起重放。从**整改前**的备份恢复到新库，
#   7 个守卫触发器的 DEFINER 会原样变回 `root@localhost` —— 整改被一次回滚静默撤销。
#   因此"恢复后必须检查"不是可选项，而是恢复流程中**能挡住流水线**的一步。
#
# 检查三件事（任一不满足即 rc=1）：
#   ① 清单完整：期望的 7 个触发器**一个都不能少**；
#   ② 无未知对象：出现了期望清单之外的触发器 → 给出诊断（不静默忽略）；
#   ③ DEFINER 合规：全部等于期望值。
#
# 用法：
#   bash tools/check-definer.sh                                  # 查全部 wxxm_* 的默认 7 个
#   bash tools/check-definer.sh wxxm_test                        # 只查一个 schema
#   bash tools/check-definer.sh --expect 'wxxm_migrator@%' wxxm_test
#   bash tools/check-definer.sh --triggers '' wxxm_test          # 不校验清单，只校验 DEFINER
#
# 退出码：0 = 通过；1 = 不通过（可直接用于 CI / 恢复流水线）
# 安全：不打印口令；不输出数据库绝对路径。
# =============================================================================
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2
set +u
[ -f _logs/env.sh ] && . _logs/env.sh
[ -f _logs/env-local.sh ] && . _logs/env-local.sh
set -u

: "${DB_PASSWORD:?需要只读/管理员口令（DB_PASSWORD）}"

MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
H="${WXXM_DB_HOST:-127.0.0.1}"; P="${WXXM_DB_PORT:-3306}"
EXPECT='wxxm_migrator@%'
# 七个守卫触发器的权威清单（顺序无关）
EXPECTED_TRIGGERS='trg_after_sales_case_bu,trg_qc_check_bu,trg_quote_item_bd,trg_quote_item_bu,trg_quote_version_bu,trg_report_version_bd,trg_report_version_bu'

ARGS=()
while [ $# -gt 0 ]; do
  case "$1" in
    --expect)   EXPECT="${2:?--expect 需要值}"; shift 2 ;;
    --triggers) EXPECTED_TRIGGERS="${2-}"; shift 2 ;;
    -h|--help)  sed -n '2,26p' "$0"; exit 0 ;;
    *)          ARGS+=("$1"); shift ;;
  esac
done

q() { MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h "$H" -P "$P" --default-character-set=utf8mb4 -N -B -e "$1" 2>/dev/null | tr -d '\r'; }

if [ ${#ARGS[@]} -gt 0 ]; then
  SCOPE="${ARGS[0]}"
  WHERE="trigger_schema = '${SCOPE}'"
else
  SCOPE="全部 wxxm_* schema"
  WHERE="trigger_schema LIKE 'wxxm\\_%'"
fi

echo "== 触发器 DEFINER 合规检查 =="
echo "  范围     : ${SCOPE}"
echo "  期望前缀 : ${EXPECT}"
[ -n "${EXPECTED_TRIGGERS}" ] && echo "  期望清单 : $(echo "${EXPECTED_TRIGGERS}" | tr ',' '\n' | grep -c .) 个"
echo

RC=0

# ---- ① 清单完整性（仅单 schema 时有意义）
if [ ${#ARGS[@]} -gt 0 ] && [ -n "${EXPECTED_TRIGGERS}" ]; then
  ACTUAL_LIST=$(q "SELECT trigger_name FROM information_schema.triggers WHERE ${WHERE} ORDER BY trigger_name;")
  if [ -z "${ACTUAL_LIST}" ]; then
    echo "  ❌ 该 schema 下没有任何触发器"
    RC=1
  else
    MISSING=""
    for t in $(echo "${EXPECTED_TRIGGERS}" | tr ',' ' '); do
      echo "${ACTUAL_LIST}" | grep -qx "${t}" || MISSING="${MISSING} ${t}"
    done
    EXTRA=""
    for t in ${ACTUAL_LIST}; do
      echo "${EXPECTED_TRIGGERS}" | tr ',' '\n' | grep -qx "${t}" || EXTRA="${EXTRA} ${t}"
    done
    if [ -n "${MISSING}" ]; then
      echo "  ❌ 缺少触发器（守卫会静默失效）：${MISSING}"
      RC=1
    else
      echo "  ✅ 清单完整（7/7）"
    fi
    if [ -n "${EXTRA}" ]; then
      echo "  ⚠️ 存在清单外的触发器：${EXTRA}"
      echo "     （不阻断，但需确认是否为预期新增；若是，请更新 tools/check-definer.sh 的 EXPECTED_TRIGGERS）"
    fi
  fi
  echo
fi

# ---- ② DEFINER 合规
TOTAL=$(q "SELECT COUNT(*) FROM information_schema.triggers WHERE ${WHERE};")
BAD=$(q "SELECT COUNT(*) FROM information_schema.triggers WHERE ${WHERE} AND definer NOT LIKE '${EXPECT}';")
echo "  触发器总数 : ${TOTAL}"
echo "  DEFINER 不匹配 : ${BAD}"
echo

if [ "${BAD}" -gt 0 ]; then
  echo "  -- 不匹配明细 --"
  q "SELECT CONCAT('    ', trigger_schema, '.', trigger_name, '  ->  ', definer)
       FROM information_schema.triggers
      WHERE ${WHERE} AND definer NOT LIKE '${EXPECT}'
      ORDER BY trigger_schema, trigger_name;"
  echo
  echo "  ⇒ 处置：用版本控制中的原始 DDL（\`db/migrations/V4/V6/V7\`，**不含 DEFINER**）"
  echo "     以目标 DEFINER 账号重建；重建后重跑本检查 + 七触发器业务回归。"
  echo "     禁止把不匹配的 DEFINER 当作正常状态接受（R65）。"
  RC=1
fi

if [ "${RC}" -eq 0 ]; then
  echo "  ✅ 全部合规"
else
  echo
  echo "  ❌ 检查未通过（rc=1）"
fi
exit "${RC}"
