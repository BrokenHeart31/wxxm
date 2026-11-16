#!/usr/bin/env bash
# =============================================================================
# instance.sh —— 启动一个**独立 JVM** 后端实例（Round-4 双实例并发验收用）
#
# 用法：
#   bash tools/concurrency/instance.sh <port> <logfile> [extra spring args...]
#
# 纪律：
#   ① 只允许连 wxxm_it_* / wxxm_e2e_* 隔离库（本脚本硬校验），绝不碰 wxxm / lims / wxxm_test；
#   ② 口令只从环境变量取（先 source _logs/env-local.sh），不进 argv、不进日志；
#   ③ 每个实例独立端口、独立附件目录、独立日志文件 —— 用于证明是"两个 JVM"而不是同进程两线程。
# =============================================================================
set -euo pipefail

PORT="${1:?用法: instance.sh <port> <logfile> [extra args...]}"
LOG="${2:?缺少日志文件路径}"
shift 2

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "${REPO_ROOT}"

DB_NAME="${WXXM_DB_NAME:-wxxm_it_r4conc}"
case "${DB_NAME}" in
  wxxm_it_*|wxxm_e2e_*) ;;
  wxxm_test)
    # 演示/界面验收实例（Phase 2 EGO）跑在开发库上：必须显式声明，避免并发验收脚本
    # 误连开发库把夹具数据写进去。R4_ALLOW_SHARED_DB=1 只在人工确认时设置。
    [ "${R4_ALLOW_SHARED_DB:-0}" = '1' ] || { echo "[ABORT] 拒绝启动：DB=wxxm_test 需要 R4_ALLOW_SHARED_DB=1 显式确认" >&2; exit 1; }
    ;;
  *) echo "[ABORT] 拒绝启动：DB=${DB_NAME} 不是隔离库（只允许 wxxm_it_* / wxxm_e2e_*）" >&2; exit 1 ;;
esac

: "${WXXM_JWT_SECRET:?缺少 WXXM_JWT_SECRET（先 source _logs/env-local.sh）}"
: "${WXXM_DB_PASSWORD:?缺少 WXXM_DB_PASSWORD}"

mkdir -p "$(dirname "${LOG}")"
mkdir -p "${REPO_ROOT}/_data/attachments-r4-${PORT}"

export WXXM_DB_NAME="${DB_NAME}"
export WXXM_DB_USER="${WXXM_DB_USER:-wxxm_app}"
export WXXM_DB_ALLOWED_SCHEMAS="${DB_NAME}"
export WXXM_SERVER_PORT="${PORT}"
export WXXM_ATTACHMENT_ROOT="${REPO_ROOT}/_data/attachments-r4-${PORT}"
export WXXM_KB_EMBEDDING_PROVIDER="${WXXM_KB_EMBEDDING_PROVIDER:-hashing}"
export WXXM_ASSISTANT_PROVIDER="${WXXM_ASSISTANT_PROVIDER:-fake}"
export WXXM_ASSISTANT_FAKE_MODE="${WXXM_ASSISTANT_FAKE_MODE:-ok}"
export WXXM_ATTACHMENT_SCAN_PROVIDER="${WXXM_ATTACHMENT_SCAN_PROVIDER:-fake}"
export WXXM_ATTACHMENT_SCAN_FAKE_MODE="${WXXM_ATTACHMENT_SCAN_FAKE_MODE:-echo}"

echo "[instance] port=${PORT} db=${DB_NAME} log=${LOG} pid=$$"
exec "${JAVA_HOME:-/d/lims-tools/jdk-21.0.12.1+1}/bin/java" -jar backend/target/wxxm-backend-0.1.0-SNAPSHOT.jar \
  --spring.profiles.active=dev \
  --wxxm.dev.provision.enabled=true \
  --wxxm.dev.provision.expected-database="${DB_NAME}" \
  "$@"
