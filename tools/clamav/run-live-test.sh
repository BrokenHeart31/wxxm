#!/usr/bin/env bash
# =============================================================================
# tools/clamav/run-live-test.sh —— 真实 ClamAV 集成测试入口（T-P316）
#
# 作用：起一个隔离的 clamd（Docker，端口只绑 127.0.0.1）→ 等 PING 通 →
#       跑 ClamAVLiveIT（干净 PDF / EICAR / 停服 UNAVAILABLE）→ 停容器。
#
# 前置：Docker（或自备一台 clamd，用 --no-docker + WXXM_CLAMAV_HOST/PORT 指向它）
#
# 用法：
#   bash tools/clamav/run-live-test.sh                # 起容器跑完再停
#   bash tools/clamav/run-live-test.sh --keep         # 跑完保留容器（排障）
#   bash tools/clamav/run-live-test.sh --no-docker    # 用已在运行的 clamd
#
# 退出码：0 = 真实引擎用例通过；2 = 环境不具备（未装 Docker / 端口不通）；其它 = 测试失败
# =============================================================================
set -uo pipefail

cd "$(dirname "$0")/../.." || exit 2
ROOT="$(pwd)"
COMPOSE="$ROOT/tools/clamav/docker-compose.yml"

KEEP=0
USE_DOCKER=1
for arg in "$@"; do
  case "$arg" in
    --keep) KEEP=1 ;;
    --no-docker) USE_DOCKER=0 ;;
    -h|--help) sed -n '2,18p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "[ABORT] 未知参数：$arg" >&2; exit 2 ;;
  esac
done

set +u
[ -f _logs/env.sh ] && . _logs/env.sh
[ -f _logs/env-local.sh ] && . _logs/env-local.sh
set -u

HOST="${WXXM_CLAMAV_HOST:-127.0.0.1}"
PORT="${WXXM_CLAMAV_PORT:-3310}"

wait_ping() {
  for _ in $(seq 1 120); do
    # Git Bash 支持 /dev/tcp：发 zPING\0，收到 PONG 即就绪
    if exec 3<>"/dev/tcp/${HOST}/${PORT}" 2>/dev/null; then
      printf 'zPING\0' >&3 2>/dev/null || true
      reply=$(timeout 3 head -c 16 <&3 2>/dev/null | tr -d '\0')
      exec 3<&- 2>/dev/null || true
      exec 3>&- 2>/dev/null || true
      if [ "${reply%%$'\r'*}" = "PONG" ]; then
        echo "  clamd 就绪：${HOST}:${PORT}"
        return 0
      fi
    fi
    sleep 5
  done
  return 1
}

if [ "$USE_DOCKER" -eq 1 ]; then
  if ! command -v docker >/dev/null 2>&1; then
    echo "[ABORT] 未安装 docker（或不在 PATH）。真实 ClamAV 用例**未执行**，不得记为通过。" >&2
    echo "        可选：用 --no-docker 指向一台已运行的 clamd。" >&2
    exit 2
  fi
  echo "== 启动 clamd（镜像 clamav/clamav:1.4，端口仅 127.0.0.1:${PORT}）=="
  docker compose -f "$COMPOSE" up -d || { echo "[ABORT] 容器启动失败" >&2; exit 2; }
fi

echo "== 等待 PING（首次启动需 freshclam 拉签名库，可能数分钟）=="
if ! wait_ping; then
  echo "[ABORT] clamd 未在时限内就绪；用例**未执行**。" >&2
  tail -20 <(docker compose -f "$COMPOSE" logs --tail=20 2>/dev/null) 2>/dev/null || true
  [ "$KEEP" -eq 1 ] || docker compose -f "$COMPOSE" down >/dev/null 2>&1
  exit 2
fi

echo "== 执行 ClamAVLiveIT =="
( cd backend && \
  WXXM_CLAMAV_LIVE=true \
  WXXM_CLAMAV_HOST="$HOST" WXXM_CLAMAV_PORT="$PORT" \
  mvn -o -B -Pit -Dtest=ClamAVLiveIT test )
RC=$?

if [ "$USE_DOCKER" -eq 1 ] && [ "$KEEP" -eq 0 ]; then
  echo "== 停止 clamd =="
  docker compose -f "$COMPOSE" down >/dev/null 2>&1 || true
fi

if [ "$RC" -ne 0 ]; then
  echo "[FAIL] 真实 ClamAV 用例失败（rc=${RC}）" >&2
  exit "$RC"
fi
echo "✅ 真实 ClamAV 用例通过"
