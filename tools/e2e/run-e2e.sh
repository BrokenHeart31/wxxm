#!/usr/bin/env bash
# =============================================================================
# tools/e2e/run-e2e.sh —— 隔离 E2E 运行入口
#
# 目标：让现有 73 条 Playwright 用例跑在**专用 schema + 专用账号**上，
# 且**即使环境变量填错也写不进 `wxxm_test`**。
#
# 三层防线（缺一不可，本脚本只负责第 2、3 层，第 1 层是数据库权限）：
#   ① 账号层（数据库强制）：`wxxm_e2e_app` 只被授予 E2E schema 的 DML，
#      连 `wxxm_test` 都连不上（`1044 Access denied`）——**这是真正兜底的一层**；
#   ② 配置层：本脚本对 schema 名做前缀白名单（只接受 `wxxm_e2e_*`）；
#   ③ 启动层：T-P308 用 `WXXM_DB_ALLOWED_SCHEMAS` 校验 `DATABASE()`，不匹配即拒绝启动。
#
# 知识库（P4）：隔离环境没有 embedding 模型，后端以 `WXXM_KB_EMBEDDING_PROVIDER=hashing`
# （词法向量）启动；生产默认仍是 ollama，hashing 在 prod 下会启动失败。
#
# 附件扫描（T-P316）：隔离环境没有 clamd，后端以 `WXXM_ATTACHMENT_SCAN_PROVIDER=fake`
# （echo 模式）启动。**这是 E2E 的显式配置，不是默认值**；生产缺省仍是 clamav。
#
# 用法：
#   bash tools/e2e/run-e2e.sh                 # 前置检查 + 启动 + 跑 + 校验 + 停服
#   bash tools/e2e/run-e2e.sh --keep          # 跑完保留服务（调试用）
#   bash tools/e2e/run-e2e.sh --help
#
# 退出码：0 = E2E 通过且统计自洽；非 0 = 任一步失败（不掩盖）
# =============================================================================
set -uo pipefail

cd "$(dirname "$0")/../.." || exit 2
ROOT="$(pwd)"

if [ "${1:-}" = "--help" ] || [ "${1:-}" = "-h" ]; then
  sed -n '2,24p' "$0" | sed 's/^# \{0,1\}//'
  exit 0
fi
KEEP=0
[ "${1:-}" = "--keep" ] && KEEP=1

set +u
[ -f _logs/env.sh ] && . _logs/env.sh
[ -f _logs/env-local.sh ] && . _logs/env-local.sh
[ -f _logs/e2e.env ] && . _logs/e2e.env
set -u

# ---------------------------------------------------------------- 0) 前置检查
echo "== [0/7] 前置检查 =="
: "${WXXM_E2E_DB:?缺少 WXXM_E2E_DB（见 _logs/e2e.env）}"
: "${WXXM_E2E_DB_USER:?缺少 WXXM_E2E_DB_USER}"
: "${WXXM_E2E_DB_PASSWORD:?缺少 WXXM_E2E_DB_PASSWORD}"
SCHEMA="${WXXM_E2E_DB}"
case "$SCHEMA" in
  wxxm_e2e_*) ;;
  *) echo "[ABORT] schema '${SCHEMA}' 不符合 wxxm_e2e_* —— 拒绝在非隔离库上跑 E2E" >&2; exit 1 ;;
esac
[ -n "${MYSQL_BIN:-}" ] || { echo "[ABORT] 未设置 MYSQL_BIN（global-setup 需要它重置库存）" >&2; exit 1; }
[ -x "$(command -v "${MYSQL_BIN}" 2>/dev/null || echo /nonexistent)" ] || [ -f "${MYSQL_BIN}" ] \
  || { echo "[ABORT] MYSQL_BIN 不可执行：${MYSQL_BIN}" >&2; exit 1; }
JAR="$(ls backend/target/wxxm-backend-*.jar 2>/dev/null | head -1)"
[ -n "$JAR" ] || { echo "[ABORT] 缺少 jar，请先 mvn -DskipTests package" >&2; exit 1; }
[ -d frontend/dist ] || { echo "[ABORT] 缺少 frontend/dist，请先 vite build" >&2; exit 1; }
echo "  schema=${SCHEMA} user=${WXXM_E2E_DB_USER} api=:${WXXM_E2E_API_PORT} web=:${WXXM_E2E_WEB_PORT}"

# 身份与授权证据（脱敏：不打印口令）
M() { MYSQL_PWD="${WXXM_E2E_DB_PASSWORD}" "${MYSQL_BIN}" -u "${WXXM_E2E_DB_USER}" -h 127.0.0.1 -D "${SCHEMA}" -N -B -e "$1" 2>&1 | tr -d '\r'; }
WHO=$(M "SELECT CONCAT(DATABASE(),'/',CURRENT_USER());")
[ "$WHO" = "${SCHEMA}/${WXXM_E2E_DB_USER}@localhost" ] \
  || { echo "[ABORT] 身份断言失败：期望 ${SCHEMA}/${WXXM_E2E_DB_USER}@localhost，实际 ${WHO}" >&2; exit 1; }
echo "  身份确认：${WHO}"

# 共享库防护反向断言：E2E 账号必须进不去 wxxm_test
DENY=$(MYSQL_PWD="${WXXM_E2E_DB_PASSWORD}" "${MYSQL_BIN}" -u "${WXXM_E2E_DB_USER}" -h 127.0.0.1 -D wxxm_test -e "SELECT 1;" 2>&1 | head -1)
case "$DENY" in
  *1044*|*1045*|*denied*) echo "  ✅ 共享库防护：e2e 账号访问 wxxm_test 被拒" ;;
  *) echo "[ABORT] 严重：e2e 账号竟能访问 wxxm_test：${DENY}" >&2; exit 1 ;;
esac

# ---------------------------------------------------------------- 1) 清场
echo "== [1/7] 清理上次残留进程（仅本项目端口）=="
for p in "${WXXM_E2E_API_PORT}" "${WXXM_E2E_WEB_PORT}"; do
  PID=$(netstat -ano 2>/dev/null | grep ":$p " | grep LISTENING | awk '{print $5}' | head -1)
  if [ -n "$PID" ]; then taskkill //PID "$PID" //F >/dev/null 2>&1 && echo "  已停 :$p"; fi
done

# ---------------------------------------------------------------- 2) 启动后端
echo "== [2/7] 启动被测后端（隔离 schema）=="
LOG_DIR="_logs/e2e-run"; mkdir -p "$LOG_DIR"
( cd backend && \
  WXXM_DB_NAME="${SCHEMA}" \
  WXXM_DB_USER="${WXXM_E2E_DB_USER}" \
  WXXM_DB_PASSWORD="${WXXM_E2E_DB_PASSWORD}" \
  WXXM_DB_ALLOWED_SCHEMAS="${SCHEMA}" \
  WXXM_ATTACHMENT_ROOT="${WXXM_E2E_ATTACHMENT_ROOT}" \
  WXXM_ATTACHMENT_SCAN_PROVIDER="${WXXM_E2E_SCAN_PROVIDER:-fake}" \
  WXXM_ATTACHMENT_SCAN_FAKE_MODE="${WXXM_E2E_SCAN_FAKE_MODE:-echo}" \
  WXXM_KB_EMBEDDING_PROVIDER="${WXXM_E2E_KB_EMBEDDING_PROVIDER:-hashing}" \
  WXXM_ASSISTANT_PROVIDER="${WXXM_E2E_ASSISTANT_PROVIDER:-fake}" \
  WXXM_ASSISTANT_FAKE_MODE="${WXXM_E2E_ASSISTANT_FAKE_MODE:-ok}" \
  JAVA_HOME="${JAVA_HOME:-/d/lims-tools/jdk-21.0.12.1+1}" \
  "${JAVA_HOME:-/d/lims-tools/jdk-21.0.12.1+1}/bin/java" -jar "$ROOT/$JAR" \
    --spring.profiles.active=dev --server.port="${WXXM_E2E_API_PORT}" \
    > "$ROOT/$LOG_DIR/api.log" 2>&1 ) &
API_LAUNCH_RC=$?
[ $API_LAUNCH_RC -eq 0 ] || { echo "[FAIL] 后端进程启动失败 rc=${API_LAUNCH_RC}" >&2; exit 1; }

for i in $(seq 1 40); do
  code=$(curl -s -m 2 -o /dev/null -w '%{http_code}' "http://127.0.0.1:${WXXM_E2E_API_PORT}/api/health" || true)
  [ "$code" = "200" ] && break
  sleep 1
done
if [ "$code" != "200" ]; then
  echo "[FAIL] 后端未就绪（最后 HTTP=${code}）。日志尾部：" >&2
  tail -5 "$LOG_DIR/api.log" >&2
  exit 1
fi
grep -o "startup checks OK[^\"]*" "$LOG_DIR/api.log" | head -1 | sed 's/^/  /'
# 扫描 provider 是 E2E 的关键前置（T-P316）：隔离环境没有 clamd，必须是 fake。
# 若这里打印不出 FakeScanProvider，说明配置没生效——上传会全部 503，后面的用例会成片失败。
grep -o "FakeScanProvider[^\"]*" "$LOG_DIR/api.log" | head -1 | sed 's/^/  扫描: /' || true

# ---------------------------------------------------------------- 3) 启动前端
echo "== [3/7] 启动前端 preview（proxy → ${WXXM_E2E_API_PORT}）=="
( cd frontend && \
  WXXM_E2E_API_TARGET="http://127.0.0.1:${WXXM_E2E_API_PORT}" \
  npx vite preview --port "${WXXM_E2E_WEB_PORT}" --strictPort > "$ROOT/$LOG_DIR/web.log" 2>&1 ) &
for i in $(seq 1 30); do
  wcode=$(curl -s -m 2 -o /dev/null -w '%{http_code}' "http://127.0.0.1:${WXXM_E2E_WEB_PORT}/" || true)
  [ "$wcode" = "200" ] && break
  sleep 1
done
[ "$wcode" = "200" ] || { echo "[FAIL] 前端未就绪（HTTP=${wcode}）" >&2; tail -5 "$LOG_DIR/web.log" >&2; exit 1; }
echo "  web ok"

# ---------------------------------------------------------------- 3.5) 运行前快照（R68）
# 每轮先记一次计数：没有"运行前"的数字，事后只能靠 created_at 反推"跑了几轮"，
# 而这正是 R68 里 +140 与 +35×2 对不上的原因（见 docs/design/30-e2e-resource-policy.md §1）。
QR() { MYSQL_PWD="${WXXM_E2E_DB_PASSWORD}" "${MYSQL_BIN}" -u "${WXXM_E2E_DB_USER}" -h 127.0.0.1 -D "${SCHEMA}" -N -B -e "$1" 2>&1 | tr -d '\r'; }
BEFORE_ORD=$(QR 'SELECT COUNT(*) FROM repair_order;')
BEFORE_ATT=$(QR 'SELECT COUNT(*) FROM attachment;')
RUN_ID="$(date +%Y%m%d-%H%M%S)"
ART_DIR="artifacts-$(date +%H%M%S)"

# ---------------------------------------------------------------- 4) 跑 E2E
echo "== [4/7] 执行 E2E（run=${RUN_ID}，before=${BEFORE_ORD}/${BEFORE_ATT}）=="
RAW="$ROOT/$LOG_DIR/raw.json"
( cd frontend && \
  WXXM_WEB_URL="http://127.0.0.1:${WXXM_E2E_WEB_PORT}" \
  WXXM_E2E_DB="${SCHEMA}" \
  WXXM_E2E_DB_USER="${WXXM_E2E_DB_USER}" \
  WXXM_E2E_DB_PASSWORD="${WXXM_E2E_DB_PASSWORD}" \
  MYSQL_BIN="${MYSQL_BIN}" WXXM_MYSQL_BIN="${MYSQL_BIN}" \
  WXXM_E2E_STORAGE_ROOT="${ROOT}/backend/${WXXM_E2E_ATTACHMENT_ROOT}/att" \
  A11Y_STRICT=1 \
  npx playwright test --reporter=json --output="$ROOT/$LOG_DIR/${ART_DIR}" > "$RAW" 2> "$ROOT/$LOG_DIR/e2e.err" )
E2E_RC=$?
echo "  playwright rc=${E2E_RC}"

# ---------------------------------------------------------------- 5) 统计自洽校验
echo "== [5/7] 统计真实性校验 =="
node - "$RAW" "$E2E_RC" <<'NODE'
const fs = require("fs");
const [rawPath, rcArg] = process.argv.slice(2);
const rc = Number(rcArg);
const raw = fs.readFileSync(rawPath, "utf8");
const i = raw.indexOf("{");
if (i < 0) { console.error("[FAIL] 统计 JSON 不存在或不含 '{'（可能服务未启动就被中止）"); process.exit(1); }
let d;
try { d = JSON.parse(raw.slice(i)); } catch (e) { console.error("[FAIL] 统计 JSON 无法解析：" + e.message); process.exit(1); }
const s = d.stats || {};
const counts = { expected: s.expected ?? 0, unexpected: s.unexpected ?? 0, flaky: s.flaky ?? 0, skipped: s.skipped ?? 0 };
const actual = counts.expected + counts.unexpected + counts.flaky + counts.skipped;
console.log(`  stats: ${JSON.stringify(counts)} actual=${actual}`);
const errs = [];
if (actual === 0) errs.push("实际执行数为 0（空跑）");
if (counts.unexpected > 0) errs.push(`unexpected=${counts.unexpected}`);
if (counts.skipped > 0) errs.push(`skipped=${counts.skipped}（skip 不算通过）`);
if (rc !== 0) errs.push(`playwright rc=${rc}`);
if ((d.errors || []).length > 0) errs.push(`errors=${d.errors.length}（如 globalSetup 失败）`);
if (errs.length) { console.error("[FAIL] " + errs.join("；")); process.exit(1); }
fs.writeFileSync(rawPath.replace(/raw\.json$/, "stats.tsv"),
  `expected\t${counts.expected}\nunexpected\t${counts.unexpected}\nflaky\t${counts.flaky}\nskipped\t${counts.skipped}\nactual\t${actual}\nrc\t${rc}\n`);
console.log("  ✅ 统计自洽（非空、无 unexpected、无 skip、rc=0）");
NODE
STAT_RC=$?

# ---------------------------------------------------------------- 6) 数据增量
echo "== [6/7] 隔离库数据增量 =="
Q() { MYSQL_PWD="${WXXM_E2E_DB_PASSWORD}" "${MYSQL_BIN}" -u "${WXXM_E2E_DB_USER}" -h 127.0.0.1 -D "${SCHEMA}" -N -B -e "$1" 2>&1 | tr -d '\r'; }
AFTER_ORD=$(Q 'SELECT COUNT(*) FROM repair_order;')
AFTER_ATT=$(Q 'SELECT COUNT(*) FROM attachment;')
echo "  ${SCHEMA}: repair_order=${AFTER_ORD} attachment=${AFTER_ATT}（before ${BEFORE_ORD}/${BEFORE_ATT}，Δ +$((AFTER_ORD-BEFORE_ORD)) / +$((AFTER_ATT-BEFORE_ATT))）"
echo "  共享库 wxxm_test（只读核对，应保持 893/383）:"
mysql_root() { MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" -u root -h 127.0.0.1 -N -B -e "$1" 2>&1 | tr -d '\r'; }
echo "    repair_order=$(mysql_root 'SELECT COUNT(*) FROM wxxm_test.repair_order;') attachment=$(mysql_root 'SELECT COUNT(*) FROM wxxm_test.attachment;')"

# 每轮唯一的统计副本 + 运行元数据（R68）：口径不再靠事后反推
cp -f "$RAW" "$ROOT/$LOG_DIR/raw-${RUN_ID}.json" 2>/dev/null || true
node - "$ROOT/$LOG_DIR" "$RUN_ID" "$SCHEMA" "$ART_DIR" "$BEFORE_ORD" "$BEFORE_ATT" \
       "$AFTER_ORD" "$AFTER_ATT" "$E2E_RC" <<'NODE'
const fs = require("fs");
const [, , dir, runId, schema, artifacts, bo, ba, ao, aa, rcArg] = process.argv;
const meta = {
  runId, schema, artifacts,
  before: { repairOrder: Number(bo), attachment: Number(ba) },
  after: { repairOrder: Number(ao), attachment: Number(aa) },
  delta: { repairOrder: Number(ao) - Number(bo), attachment: Number(aa) - Number(ba) },
  stats: null,
  exitCode: Number(rcArg),
};
try {
  const raw = fs.readFileSync(`${dir}/raw.json`, "utf8");
  const i = raw.indexOf("{");
  if (i >= 0) {
    const s = JSON.parse(raw.slice(i)).stats || {};
    meta.stats = { expected: s.expected ?? 0, unexpected: s.unexpected ?? 0, flaky: s.flaky ?? 0, skipped: s.skipped ?? 0 };
  }
} catch (e) {
  meta.statsError = e.message;
}
fs.writeFileSync(`${dir}/run-meta.json`, JSON.stringify(meta, null, 2) + "\n");
console.log(`  run-meta.json 已写入（run=${runId} Δ+${meta.delta.repairOrder}/+${meta.delta.attachment}）`);
NODE

# ---------------------------------------------------------------- 7) 停服
echo "== [7/7] 关闭被测服务 =="
if [ "$KEEP" -eq 1 ]; then
  echo "  --keep：保留 8082/5175 供调试"
else
  for p in "${WXXM_E2E_API_PORT}" "${WXXM_E2E_WEB_PORT}"; do
    PID=$(netstat -ano 2>/dev/null | grep ":$p " | grep LISTENING | awk '{print $5}' | head -1)
    if [ -n "$PID" ]; then taskkill //PID "$PID" //F >/dev/null 2>&1 && echo "  已停 :$p"; fi
  done
fi

echo
if [ "$STAT_RC" -ne 0 ]; then echo "[FAIL] 统计校验未通过"; exit 1; fi
if [ "$E2E_RC" -ne 0 ]; then echo "[FAIL] E2E 退出码 ${E2E_RC}"; exit 1; fi
echo "✅ E2E 隔离运行通过；产物：${LOG_DIR}/{raw.json,stats.tsv,api.log,web.log,e2e.err}"
exit 0
