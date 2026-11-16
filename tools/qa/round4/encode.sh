#!/usr/bin/env bash
# =============================================================================
# encode.sh —— 把定时抓到的**真实浏览器帧**编码成 mp4
#
# 用法： bash tools/qa/round4/encode.sh <frames目录> <fps> <输出.mp4> [裁剪到秒]
# 说明：帧是 lib.mjs startRecorder 按固定间隔抓的 Page 渲染结果；
#       这里只做编码与（可选）截断，不做任何合成/贴图。
# =============================================================================
set -uo pipefail

DIR="${1:?用法: encode.sh <framesDir> <fps> <out.mp4> [keepSeconds]}"
FPS="${2:-4}"
OUT="${3:?缺少输出路径}"
KEEP="${4:-0}"
FF="${FFMPEG:-/d/wxxm/_logs/r4/tools/ffmpeg.exe}"

COUNT=$(ls "${DIR}"/f*.png 2>/dev/null | wc -l)
[ "${COUNT}" -gt 0 ] || { echo "[encode][FAIL] ${DIR} 没有帧" >&2; exit 1; }

mkdir -p "$(dirname "${OUT}")"
ARGS=(-hide_banner -loglevel error -framerate "${FPS}" -i "${DIR}/f%05d.png")
if [ "${KEEP}" != "0" ]; then ARGS+=(-t "${KEEP}"); fi
ARGS+=(-vf "scale=trunc(iw/2)*2:trunc(ih/2)*2" -c:v libx264 -preset veryfast -crf 23 -pix_fmt yuv420p -movflags +faststart -y "${OUT}")

"${FF}" "${ARGS[@]}"
echo "[encode] ${OUT} frames=${COUNT} fps=${FPS} size=$(stat -c %s "${OUT}" 2>/dev/null || echo '?')"
