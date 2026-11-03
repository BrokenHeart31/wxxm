#!/usr/bin/env bash
# =============================================================================
# tools/tests/test-table-rows.sh —— `validate_table_rows` 的回归测试（R67）
#
# 为什么要有它：T-P305 的"25 表行数一致"曾被两个空文件骗过去（`diff` 相等）。
# 所以"校验函数能识别坏输入"这件事本身必须被测，而不是靠人看一眼日志。
#
# 覆盖：
#   合法 LF / 合法 CRLF / 空文件 / 只有表名无行数（原缺陷形态）/ 非数字行数 /
#   缺 TAB / 重复表名 / 表数与期望不符 / 行尾多余字段
#
# 用法：bash tools/tests/test-table-rows.sh      # 全通过 rc=0，任一失败 rc=1
# =============================================================================
set -uo pipefail

cd "$(dirname "$0")/../.." || exit 2
. tools/lib/table-rows.sh

mkdir -p _logs/tmp && TMP="$(mktemp -d _logs/tmp/tr.XXXXXX)"
trap 'rm -rf "$TMP"' EXIT

PASS=0; FAIL=0
# $1=用例名 $2=期望(ok|fail) $3=文件 $4=期望表数（可选，空=不传）
check() {
  local name="$1" expect="$2" file="$3" count="${4:-}"
  local out rc
  if [ -n "$count" ]; then
    out="$(validate_table_rows "$file" "$count" 2>&1)"; rc=$?
  else
    out="$(validate_table_rows "$file" 2>&1)"; rc=$?
  fi
  local verdict
  if [ "$expect" = "ok" ]; then
    [ $rc -eq 0 ] && verdict="✅ 通过" || verdict="❌ 应通过但失败（rc=${rc}）：${out:0:70}"
  else
    [ $rc -ne 0 ] && verdict="✅ 正确拒绝：${out:0:60}" || verdict="❌ 应拒绝但通过了"
  fi
  [ "${verdict:0:1}" = "✅" ] && PASS=$((PASS+1)) || FAIL=$((FAIL+1))
  printf '| %-34s | %-4s | %s\n' "$name" "$expect" "$verdict"
}

echo "== table-rows 校验回归 =="
printf '| %-34s | %-4s | %s\n' "用例" "期望" "结果"
echo "|------------------------------------|------|----------------------------------"

: > "$TMP/good_lf.tsv"
printf 'orders\t12\nafter_sales_case\t3\n' > "$TMP/good_lf.tsv"
check "合法 LF（2 表）" ok "$TMP/good_lf.tsv" 2

printf 'orders\t12\r\nafter_sales_case\t3\r\n' > "$TMP/good_crlf.tsv"
check "合法 CRLF（应剥离后通过）" ok "$TMP/good_crlf.tsv" 2

: > "$TMP/empty.tsv"
check "空文件" fail "$TMP/empty.tsv"

# 原始缺陷形态：表名 + CR + TAB + 空行数
printf 'orders\r\t\nafter_sales_case\r\t\n' > "$TMP/defect_crlf.tsv"
check "原缺陷形态（行数为空）" fail "$TMP/defect_crlf.tsv"

printf 'orders\tabc\n' > "$TMP/nonnumeric.tsv"
check "行数非数字" fail "$TMP/nonnumeric.tsv"

printf 'orders\n' > "$TMP/notab.tsv"
check "缺少 TAB 分隔" fail "$TMP/notab.tsv"

printf 'orders\t1\norders\t2\n' > "$TMP/dup.tsv"
check "表名重复" fail "$TMP/dup.tsv"

check "表数与期望不符（2 vs 3）" fail "$TMP/good_lf.tsv" 3

printf 'orders\t1\t2\n' > "$TMP/extra_field.tsv"
check "行尾多余字段" fail "$TMP/extra_field.tsv"

printf '\t12\n' > "$TMP/empty_name.tsv"
check "表名为空" fail "$TMP/empty_name.tsv"

printf 'orders\t0\n' > "$TMP/zero.tsv"
check "行数为 0（合法，空表）" ok "$TMP/zero.tsv" 1

echo
echo "== 汇总：通过 ${PASS}，失败 ${FAIL} =="
[ "$FAIL" -eq 0 ] || exit 1
