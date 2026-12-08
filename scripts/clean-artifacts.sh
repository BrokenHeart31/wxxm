#!/usr/bin/env bash
# =============================================================================
# clean-artifacts.sh · Playwright / Lighthouse 本地产物轮转
# -----------------------------------------------------------------------------
# 背景：`_logs/e2e-run/artifacts-*` 每轮解包出 1 万多个文件（约 200 MB），
# 攒到 30 轮就是 5.8 GB。`docs/design/30-e2e-resource-policy.md` §③ 规定
# "可清理，但必须由 owner 显式执行" —— 本脚本就是那个显式入口。
#
# 纪律：
#   1. 默认 dry-run，只打印将被删除的目录；必须显式 --apply 才动手；
#   2. 永远保留最近 N 轮（默认 1），并按名字（时间戳）排序，不依赖 mtime；
#   3. 只处理 _logs/e2e-run 下的 artifacts-*，不碰 raw-*.json 与运行日志；
#   4. 绝不使用 `git clean`，也绝不触碰 _data / _backup / 数据库。
#
# 用法：
#   bash scripts/clean-artifacts.sh              # 预演
#   bash scripts/clean-artifacts.sh --apply      # 执行
#   bash scripts/clean-artifacts.sh --keep 3     # 保留最近 3 轮
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
TARGET="$ROOT/_logs/e2e-run"
KEEP=1
APPLY=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --apply) APPLY=1; shift ;;
    --keep)
      if [[ $# -lt 2 ]]; then echo "--keep 需要正整数参数" >&2; exit 2; fi
      KEEP="$2"
      shift 2
      ;;
    *) echo "未知参数：$1" >&2; exit 2 ;;
  esac
done

if [[ ! "$KEEP" =~ ^[1-9][0-9]{0,5}$ ]]; then
  echo "--keep 必须为正整数" >&2
  exit 2
fi

if [[ ! -d "$TARGET" ]]; then
  echo "目录不存在，无需清理：$TARGET"
  exit 0
fi

if [[ "$(cd "$TARGET" && pwd -P)" != "$TARGET" ]]; then
  echo "产物目录的物理位置与预期不符：$TARGET" >&2
  exit 2
fi

# 只轮转本工具约定的时间戳目录，跳过文件、符号链接与其他命名。
mapfile -t ALL < <(
  cd "$TARGET"
  for candidate in artifacts-*; do
    if [[ "$candidate" =~ ^artifacts-([0-9]{8}-)?[0-9]{6}$ && -d "$candidate" && ! -L "$candidate" ]] &&
       [[ "$(cd -- "$candidate" && pwd -P)" == "$TARGET/$candidate" ]]; then
      printf '%s\n' "$candidate"
    fi
  done | sort
)
TOTAL=${#ALL[@]}

if [[ "$TOTAL" -le "$KEEP" ]]; then
  echo "当前 $TOTAL 轮产物，保留阈值 $KEEP —— 无需清理。"
  exit 0
fi

DELETE_COUNT=$((TOTAL - KEEP))
echo "产物目录：$TOTAL 轮，保留最近 $KEEP 轮，将清理 $DELETE_COUNT 轮"
echo "保留：${ALL[*]: -$KEEP}"
echo "----- 待清理 -----"
for ((i = 0; i < DELETE_COUNT; i++)); do
  dir="${ALL[$i]}"
  files=$(find "$TARGET/$dir" -type f 2>/dev/null | wc -l)
  size=$(du -sh "$TARGET/$dir" 2>/dev/null | cut -f1 || echo "?")
  printf "  %-24s %6s 个文件  %s\n" "$dir" "$files" "$size"
done

if [[ "$APPLY" -ne 1 ]]; then
  echo
  echo "（预演）确认无误后执行：bash scripts/clean-artifacts.sh --apply"
  exit 0
fi

for ((i = 0; i < DELETE_COUNT; i++)); do
  dir="$TARGET/${ALL[$i]}"
  if [[ -L "$dir" || "$(cd -- "$dir" && pwd -P)" != "$dir" ]]; then
    echo "产物路径发生变化，停止清理：$dir" >&2
    exit 2
  fi
  rm -rf -- "$dir"
  echo "已删除 ${ALL[$i]}"
done
echo "完成。剩余 $KEEP 轮。"
