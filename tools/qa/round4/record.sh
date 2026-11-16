#!/usr/bin/env bash
# =============================================================================
# record.sh —— 用 ffmpeg(gdigrab) 录**真实桌面**（含鼠标指针），与 EGO 脚本同跑
#
# 用法： bash tools/qa/round4/record.sh <输出.mp4> <ego脚本.mjs> [最长秒数]
#
# 为什么是桌面录制而不是页面截图拼接：
#   gdigrab 抓的是 Windows 桌面帧，鼠标指针由系统绘制（-draw_mouse 1），
#   鼠标移动、窗口切换、页面状态都是实时发生的，不是后期把静态图拼起来。
#
# 停止方式：ffmpeg 用 -t 限时（实测 FIFO 写 'q' 会被外壳的进程管理打断），
#   录制结束后用 -c copy 裁掉多余尾巴，不重新编码。
# =============================================================================
set -uo pipefail

OUT="${1:?用法: record.sh <out.mp4> <script.mjs> [maxSeconds]}"
SCRIPT="${2:?缺少 ego 脚本}"
DUR="${3:-180}"
FF="${FFMPEG:-/d/wxxm/_logs/r4/tools/ffmpeg.exe}"
FPS="${FPS:-12}"

[ -x "${FF}" ] || { echo "[ABORT] 找不到 ffmpeg：${FF}" >&2; exit 1; }
[ -f "${SCRIPT}" ] || { echo "[ABORT] 找不到脚本：${SCRIPT}" >&2; exit 1; }

mkdir -p "$(dirname "${OUT}")"
TMP="${OUT%.mp4}.raw.mp4"

"${FF}" -hide_banner -loglevel error -f gdigrab -framerate "${FPS}" -draw_mouse 1 \
  -i desktop -t "${DUR}" -pix_fmt yuv420p -y "${TMP}" &
FFPID=$!

START=$(date +%s)
ego-browser nodejs < "${SCRIPT}"
RC=$?
END=$(date +%s)
ELAPSED=$((END - START))

# 让 ffmpeg 自然结束（最多再等 DUR 秒）；超时就结束它，后面仍可裁切
wait "${FFPID}" 2>/dev/null
echo "[record] 脚本耗时 ${ELAPSED}s，ffmpeg 退出码 $?"

if [ -s "${TMP}" ]; then
  KEEP=$((ELAPSED + 2))
  "${FF}" -hide_banner -loglevel error -ss 0 -t "${KEEP}" -i "${TMP}" -c copy -y "${OUT}" \
    && rm -f "${TMP}"
  echo "[record] 已保存 ${OUT}（裁到 ${KEEP}s）"
else
  echo "[record][FAIL] 未生成录像 ${TMP}" >&2
fi

exit ${RC}
