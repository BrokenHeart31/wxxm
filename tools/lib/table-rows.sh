#!/usr/bin/env bash
# =============================================================================
# tools/lib/table-rows.sh —— `table-rows.tsv` 的格式与完整性校验（R67）
#
# 背景：T-P305 曾出现"25 表行数完全一致"的假验证 —— 文件里只有 `表名\r\t\n`，
# 行数全空；两个空文件 `diff` 当然相等。本库把"什么算合法"写成可测试的断言：
#   ① 文件非空；
#   ② 每行 `表名<TAB>行数`，恰好一个 TAB；
#   ③ 表名非空、不重复；
#   ④ 行数匹配 ^[0-9]+$（**空值/非数字一律失败**，不允许把查询失败当成 0 行）；
#   ⑤ 行数与期望表数一致（由调用方传入当前 schema 的真实表数）。
#
# 用法：
#   . tools/lib/table-rows.sh
#   validate_table_rows <file> [expected_count]   # 通过返回 0，失败打印原因并返回 1
# =============================================================================

validate_table_rows() {
  local file="${1:?缺少文件路径}" expect="${2:-}"
  if [ ! -s "$file" ]; then
    echo "[FAIL] table-rows 文件不存在或为空：$file" >&2
    return 1
  fi

  # 允许输入带 CRLF（外部工具可能产生），统一剥掉后再校验；写出一律用 LF
  local tmp
  tmp="$(mktemp)"
  tr -d '\r' < "$file" > "$tmp"

  local -A seen=()
  local line tbl cnt no=0
  while IFS= read -r line; do
    no=$((no + 1))
    if [ -z "$line" ]; then
      echo "[FAIL] 第 ${no} 行为空行：$file" >&2; rm -f "$tmp"; return 1
    fi
    # 必须恰好含一个 TAB：${line%%$'\t'*} == line 表示没有 TAB
    if [ "$line" = "${line%%$'\t'*}" ]; then
      echo "[FAIL] 第 ${no} 行缺少 TAB 分隔：'$line'" >&2; rm -f "$tmp"; return 1
    fi
    tbl="${line%%$'\t'*}"
    cnt="${line#*$'\t'}"
    if [ -z "$tbl" ]; then
      echo "[FAIL] 第 ${no} 行表名为空" >&2; rm -f "$tmp"; return 1
    fi
    if [ -n "${seen[$tbl]:-}" ]; then
      echo "[FAIL] 表名重复：$tbl（第 ${no} 行）" >&2; rm -f "$tmp"; return 1
    fi
    seen[$tbl]=1
    case "$cnt" in
      ''|*[!0-9]*)
        echo "[FAIL] 第 ${no} 行（$tbl）的行数非法：'$cnt'" >&2
        rm -f "$tmp"; return 1 ;;
    esac
  done < "$tmp"
  rm -f "$tmp"

  if [ "$no" -eq 0 ]; then
    echo "[FAIL] table-rows 没有任何数据行：$file" >&2
    return 1
  fi
  if [ -n "$expect" ] && [ "$no" -ne "$expect" ]; then
    echo "[FAIL] 表数不一致：文件 $no 行，期望 $expect（schema 表清单可能已变）" >&2
    return 1
  fi
  return 0
}
