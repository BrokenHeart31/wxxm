#!/usr/bin/env bash
# =============================================================================
# check-definer.sh —— 触发器 DEFINER 合规检查（R65 / T-P320）
#
# 为什么需要它：
#   备份恢复会把触发器 DDL 连同 `DEFINER=` 一起重放。从**整改前**的备份恢复到新库，
#   7 个守卫触发器的 DEFINER 会原样变回 `root@localhost` —— 整改被一次回滚静默撤销。
#   因此"恢复后必须检查 DEFINER"不是可选项，而是恢复流程的固定一步。
#
# 用法：
#   bash tools/check-definer.sh                    # 检查全部 wxxm_* schema
#   bash tools/check-definer.sh wxxm_test          # 只查一个
#   bash tools/check-definer.sh --expect 'wxxm_migrator@%' wxxm_test
#
# 退出码：0 = 全部合规；1 = 存在不匹配（可直接用于 CI / 恢复流水线）
# =============================================================================
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2
set +u
[ -f _logs/env-local.sh ] && . _logs/env-local.sh
set -u

: "${DB_PASSWORD:?需要只读/管理员口令（DB_PASSWORD）}"

MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
H="${WXXM_DB_HOST:-127.0.0.1}"; P="${WXXM_DB_PORT:-3306}"
EXPECT='wxxm_migrator@%'

ARGS=()
while [ $# -gt 0 ]; do
  case "$1" in
    --expect) EXPECT="${2:?--expect 需要值}"; shift 2 ;;
    -h|--help) sed -n '2,18p' "$0"; exit 0 ;;
    *) ARGS+=("$1"); shift ;;
  esac
done

q() { MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h "$H" -P "$P" --default-character-set=utf8mb4 -N -B -e "$1" 2>/dev/null | tr -d '\r'; }

if [ ${#ARGS[@]} -gt 0 ]; then
  WHERE="trigger_schema = '${ARGS[0]}'"
  SCOPE="${ARGS[0]}"
else
  WHERE="trigger_schema LIKE 'wxxm\_%' AND trigger_schema <> 'wxxm_t320_probe'"
  SCOPE="全部 wxxm_* schema"
fi

echo "== 触发器 DEFINER 合规检查 =="
echo "  范围     : ${SCOPE}"
echo "  期望前缀 : ${EXPECT}"
echo

TOTAL=$(q "SELECT COUNT(*) FROM information_schema.triggers WHERE ${WHERE};")
BAD=$(q "SELECT COUNT(*) FROM information_schema.triggers WHERE ${WHERE} AND definer NOT LIKE '${EXPECT}';")
echo "  触发器总数 : ${TOTAL}"
echo "  不匹配     : ${BAD}"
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
  exit 1
fi

echo "  ✅ 全部合规"
exit 0
