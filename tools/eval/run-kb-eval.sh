#!/usr/bin/env bash
# 知识库检索评测：一次跑完 hashing 基线 与 bge-m3 真实模型，并留下可对比的两份报告（T-P404）。
#
# 为什么要两个阶段：
#   1. 基线（hashing）证明"离线词法向量能做到什么程度"，也让"语义检索"的增益有对照；
#   2. 真实模型（bge-m3）必须通过**同一套**导入/索引/检索链路，否则指标不可比。
#   3. 两阶段之间用 `POST /api/knowledge/reindex` 做全量重建，正好把"换模型"的真实流程
#      跑一遍（含索引状态告警与重建任务进度）。
#
# 纪律：
#   · 独立 schema（wxxm_kb_eval_<ts>），**不写 wxxm_test**；
#   · 迁移走 Flyway（V1..V13），不手工建表；
#   · 结束后缩权、锁迁移账号，schema 保留供复查（清理需显式 --drop）。
set -u -o pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT" || exit 1

# shellcheck source=/dev/null
set -a; . ./_logs/env.sh; . ./_logs/env-local.sh; set +a
# 账号口令只从本地 gitignored 文件读取（不写进脚本、不进仓库）
for f in _logs/demo.env _logs/e2e.env; do
  [ -f "$f" ] && { set -a; . "./$f"; set +a; }
done

JAVA_BIN="${JAVA_HOME:-/d/lims-tools/jdk-21.0.12.1+1}/bin/java"
JAR="backend/target/wxxm-backend-0.1.0-SNAPSHOT.jar"
PORT="${WXXM_KB_EVAL_PORT:-18080}"
TS="$(date +%Y%m%d_%H%M%S)"
SCHEMA="${WXXM_KB_EVAL_SCHEMA:-wxxm_kb_eval_${TS}}"
OUT_DIR="docs/test/eval"
API="http://127.0.0.1:${PORT}"
APP_USER="${WXXM_E2E_DB_USER:-wxxm_e2e_app}"
APP_PASS="${WXXM_E2E_DB_PASSWORD:?缺少 WXXM_E2E_DB_PASSWORD}"
EVAL_USER="${WXXM_KB_EVAL_USER:-admin}"
EVAL_PASS="${WXXM_DEV_PASSWORD:?缺少 WXXM_DEV_PASSWORD}"
DROP_AFTER=0
[ "${1:-}" = "--drop" ] && DROP_AFTER=1

mkdir -p "$OUT_DIR" _logs
LOG_DIR="_logs/kb-eval-${TS}"
mkdir -p "$LOG_DIR"

MYSQL="$MYSQL_BIN"
q() { MYSQL_PWD="$DB_PASSWORD" "$MYSQL" -uroot -h127.0.0.1 -N -B -e "$1" 2>&1; }

log() { printf '%s\n' "$*"; }
fail() { printf '[FAIL] %s\n' "$*" >&2; exit 1; }

PID=""
cleanup() {
  if [ -n "$PID" ] && kill -0 "$PID" 2>/dev/null; then
    kill "$PID" 2>/dev/null || true
    for _ in $(seq 1 20); do kill -0 "$PID" 2>/dev/null || break; sleep 0.5; done
    kill -9 "$PID" 2>/dev/null || true
  fi
  # 缩权：无论成功失败都不留扩大后的权限
  q "REVOKE SELECT,INSERT,UPDATE,DELETE,CREATE,INDEX,CREATE TEMPORARY TABLES,TRIGGER ON \`${SCHEMA}\`.* FROM 'wxxm_migrator'@'localhost';" >/dev/null
  q "REVOKE SELECT,INSERT,UPDATE,DELETE ON \`${SCHEMA}\`.* FROM '${APP_USER}'@'localhost';" >/dev/null
  q "ALTER USER 'wxxm_migrator'@'localhost' ACCOUNT LOCK;" >/dev/null
  if [ "$DROP_AFTER" = "1" ]; then
    q "DROP DATABASE IF EXISTS \`${SCHEMA}\`;" >/dev/null
    log "已按 --drop 清理 schema ${SCHEMA}"
  fi
}
trap cleanup EXIT

[ -f "$JAR" ] || fail "缺少后端 jar：$JAR（先 mvn -DskipTests package）"

log "== [1/6] 建隔离 schema ${SCHEMA}（从 wxxm_test 克隆，含 V1..V13）=="
# 为什么不跑 Flyway：migrate.sh 出于安全只允许 wxxm_test / wxxm_t113（T-P305 的硬约束）。
# 克隆是 E2E 已验证的做法：结构与迁移历史一并复制，且知识库两张表在 wxxm_test 里是空的。
q "DROP DATABASE IF EXISTS \`${SCHEMA}\`;"
q "CREATE DATABASE \`${SCHEMA}\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
q "GRANT SELECT,INSERT,UPDATE,DELETE,CREATE,INDEX,CREATE TEMPORARY TABLES,TRIGGER ON \`${SCHEMA}\`.* TO 'wxxm_migrator'@'localhost';"
q "GRANT SELECT,INSERT,UPDATE,DELETE ON \`${SCHEMA}\`.* TO '${APP_USER}'@'localhost';"
# 克隆要重建触发器（DEFINER=wxxm_migrator）：上面的 schema 级 TRIGGER 授权已覆盖后续新建表，
# 因此不需要再逐表授权（逐表授权在建表前执行必然报 1146）。
MYSQL_PWD="$DB_PASSWORD" "$(dirname "$MYSQL")/mysqldump.exe" -uroot -h127.0.0.1 \
  --single-transaction --routines --triggers --set-gtid-purged=OFF wxxm_test 2>/dev/null \
  | MYSQL_PWD="$DB_PASSWORD" "$MYSQL" -uroot -h127.0.0.1 "$SCHEMA" 2>&1 | head -3
VERSION=$(q "SELECT version FROM \`${SCHEMA}\`.flyway_schema_history WHERE success=1 AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1;")
KB_DOCS=$(q "SELECT COUNT(*) FROM \`${SCHEMA}\`.kb_document;")
TRIGGERS=$(q "SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA='${SCHEMA}';")
log "  schema version=${VERSION} 触发器=${TRIGGERS} 现有知识文档=${KB_DOCS}"
# 版本断言只要求"不低于 V10"（知识库表引入版本）：后续迁移只增不改，
# 硬编码具体版本会在每次迁移后误判（P5 一轮 V13 时踩到）。
[ "${VERSION:-0}" -ge 10 ] 2>/dev/null || fail "预期知识库迁移版本 >= V10，实际 ${VERSION}"
[ "$KB_DOCS" = "0" ] || fail "隔离库知识表非空（${KB_DOCS}），会污染评测"

start_backend() {
  local provider="$1" logfile="$2"
  WXXM_DB_NAME="$SCHEMA" WXXM_DB_USER="$APP_USER" WXXM_DB_PASSWORD="$APP_PASS" \
  WXXM_DB_ALLOWED_SCHEMAS="$SCHEMA" \
  WXXM_ATTACHMENT_ROOT="backend/target/kb-eval-attachments" \
  WXXM_ATTACHMENT_SCAN_PROVIDER="fake" WXXM_ATTACHMENT_SCAN_FAKE_MODE="echo" \
  WXXM_KB_EMBEDDING_PROVIDER="$provider" \
  "$JAVA_BIN" -jar "$JAR" --spring.profiles.active=dev --server.port="$PORT" \
    > "$logfile" 2>&1 &
  PID=$!
  for _ in $(seq 1 90); do
    if ! kill -0 "$PID" 2>/dev/null; then
      tail -30 "$logfile" >&2
      fail "后端启动失败（provider=${provider}）"
    fi
    code=$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$API/api/health" || true)
    [ "$code" = "200" ] && return 0
    sleep 1
  done
  tail -30 "$logfile" >&2
  fail "后端未在 90s 内就绪"
}

stop_backend() {
  if [ -n "$PID" ] && kill -0 "$PID" 2>/dev/null; then
    kill "$PID" 2>/dev/null || true
    for _ in $(seq 1 30); do kill -0 "$PID" 2>/dev/null || break; sleep 0.5; done
    kill -9 "$PID" 2>/dev/null || true
  fi
  PID=""
}

log "== [2/6] 阶段 A：hashing 基线（离线词法向量）=="
start_backend hashing "$LOG_DIR/api-hashing.log"
grep -o "HashingEmbeddingProvider[^\"]*" "$LOG_DIR/api-hashing.log" | head -1 | sed 's/^/  /' || true
# 阈值由服务端配置决定（不再从命令行传）：脚本只做断言，报告里记录服务端自报的 effective 值。
python tools/eval/kb_eval.py --base-url "$API" --user "$EVAL_USER" --password "$EVAL_PASS" \
  --mode both --label hashing --out "$OUT_DIR/kb-eval-hashing-${TS}.json" \
  --expect-min-similarity 0.55 --expect-min-coverage 0.18 \
  2>&1 | tee "$LOG_DIR/eval-hashing.txt"
HASH_RC=${PIPESTATUS[0]}
stop_backend
[ "$HASH_RC" = "0" ] || fail "hashing 评测失败"

log "== [3/6] 阶段 B：切换到 bge-m3（同一 schema，未重建）=="
start_backend ollama "$LOG_DIR/api-ollama.log"
grep -o "知识库使用\|ollama" "$LOG_DIR/api-ollama.log" | head -1 | sed 's/^/  /' || true
curl -s "$API/api/health" > /dev/null || fail "健康检查失败"

log "== [4/6] 全量重建索引（POST /api/knowledge/reindex scope=ALL）=="
TOKEN=$(curl -s -X POST "$API/api/auth/login" -H 'Content-Type: application/json' \
  -d "{\"username\":\"${EVAL_USER}\",\"password\":\"${EVAL_PASS}\"}" \
  | python -c "import sys,json;print(json.load(sys.stdin)['data']['accessToken'])")
[ -n "$TOKEN" ] || fail "登录失败"

curl -s -H "Authorization: Bearer $TOKEN" "$API/api/knowledge/index-status" \
  > "$LOG_DIR/status-before-reindex.json"
python - "$LOG_DIR/status-before-reindex.json" <<'PY'
import json,sys
d=json.load(open(sys.argv[1],encoding='utf-8'))['data']
print("  重建前：model=%s dim=%s total=%s indexed=%s stale=%s chunks=%s"
      % (d['modelId'], d['dimension'], d['totalDocs'], d['indexedDocs'], d['staleDocs'], d['searchableChunks']))
print("  告警：%s" % d.get('warning'))
PY

REBUILD_START=$(date +%s%N)
RUN_ID=$(curl -s -X POST "$API/api/knowledge/reindex" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"scope":"ALL","maxDocs":200}' \
  | python -c "import sys,json;print(json.load(sys.stdin)['data']['runId'])")
[ -n "$RUN_ID" ] || fail "重建任务未创建"
log "  runId=${RUN_ID}，轮询进度…"
for _ in $(seq 1 600); do
  curl -s -H "Authorization: Bearer $TOKEN" "$API/api/knowledge/reindex/${RUN_ID}" > "$LOG_DIR/run-${RUN_ID}.json"
  STATUS=$(python - "$LOG_DIR/run-${RUN_ID}.json" <<'PY'
import json,sys
d=json.load(open(sys.argv[1],encoding='utf-8'))['data']
print("%s|%s|%s|%s|%s" % (d['status'], d['succeededDocs'], d['failedDocs'], d['chunksIndexed'], d['statusLabel']))
PY
)
  case "$STATUS" in
    0\|*) sleep 3 ;;
    *) log "  重建结束：status=${STATUS}"; break ;;
  esac
done
REBUILD_MS=$(( ($(date +%s%N) - REBUILD_START) / 1000000 ))
log "  重建耗时 ${REBUILD_MS}ms"
python - "$LOG_DIR/run-${RUN_ID}.json" <<'PY'
import json,sys
d=json.load(open(sys.argv[1],encoding='utf-8'))['data']
print("  %s：total=%s ok=%s failed=%s skipped=%s chunks=%s"
      % (d['statusLabel'], d['totalDocs'], d['succeededDocs'], d['failedDocs'], d['skippedDocs'], d['chunksIndexed']))
if d.get('error'):
    print("  失败原因：%s" % d['error'])
PY

curl -s -H "Authorization: Bearer $TOKEN" "$API/api/knowledge/index-status" \
  > "$LOG_DIR/status-after-reindex.json"
python - "$LOG_DIR/status-after-reindex.json" <<'PY'
import json,sys
d=json.load(open(sys.argv[1],encoding='utf-8'))['data']
print("  重建后：model=%s revision=%s dim=%s indexed=%s stale=%s chunks=%s consistent=%s"
      % (d['modelId'], (d.get('modelRevision') or 'unknown')[:23], d['dimension'],
         d['indexedDocs'], d['staleDocs'], d['searchableChunks'], d['consistent']))
PY

log "== [5/6] 阶段 B：bge-m3 检索评测 =="
python tools/eval/kb_eval.py --base-url "$API" --user "$EVAL_USER" --password "$EVAL_PASS" \
  --mode eval --label bge-m3 --out "$OUT_DIR/kb-eval-bge-m3-${TS}.json" \
  --expect-min-similarity 0.55 --expect-min-coverage 0.18 \
  2>&1 | tee "$LOG_DIR/eval-bge-m3.txt"
OLLAMA_RC=${PIPESTATUS[0]}
stop_backend
[ "$OLLAMA_RC" = "0" ] || fail "bge-m3 评测失败"

log "== [6/6] 汇总结论 =="
python - "$OUT_DIR" "$TS" "$REBUILD_MS" <<'PY'
import glob,json,sys
out,ts,rebuild=sys.argv[1],sys.argv[2],sys.argv[3]
def load(pattern):
    files=sorted(glob.glob(f"{out}/{pattern}-{ts}.json"))
    return json.load(open(files[-1],encoding='utf-8')) if files else None
h=load("kb-eval-hashing"); o=load("kb-eval-bge-m3")
def line(name,r):
    if not r: return f"  {name}: 缺失"
    m=r["metrics"]["all"]
    den = r["metrics"].get("denominators", {})
    return ("  %-8s Recall@5=%s nDCG@10=%s Hit@5=%s MRR@10=%s 拒答=%s（排序分母 %s / 拒答分母 %s）"
            % (name, m.get("recall5"), m.get("ndcg10"), m.get("hit5"), m.get("mrr10"),
               m.get("refusalRate"), den.get("answerable"), den.get("noAnswer")))
print(line("hashing",h)); print(line("bge-m3",o))
if h and o:
    hm,om=h["metrics"]["all"],o["metrics"]["all"]
    print("  增益：Recall@5 %+.3f / nDCG@10 %+.3f" % (om["recall5"]-hm["recall5"], om["ndcg10"]-hm["ndcg10"]))
print("  重建耗时：%sms" % rebuild)
PY
log ""
log "✅ 评测完成：$OUT_DIR/{kb-eval-hashing-${TS}.json,kb-eval-bge-m3-${TS}.json}"
log "   日志与过程数据：$LOG_DIR/（schema=${SCHEMA} 默认保留，--drop 可清理）"
