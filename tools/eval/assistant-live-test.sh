#!/usr/bin/env bash
# 智能维修助手 · 真实模型端到端实测（P5 一轮 / ADR-0073）。
#
# 与 AssistantLiveIT 的分工：
#   · AssistantLiveIT 验证 Provider 契约（结构化输出可解析、错误分类、digest）；
#   · 本脚本验证**真实业务链**：隔离库 → 真实 bge-m3 索引 → 导入手册 → 建单 →
#     POST /api/assistant/orders/{id}/analyze（provider=ollama）→ 回答类型/引用/耗时。
#
# 纪律：
#   · 独立 schema（wxxm_asst_live_<ts>），不写 wxxm_test；结束撤销授权（--drop 可清理）；
#   · 口令只从 _logs/env*.sh / demo.env / e2e.env 读取，不写入脚本与命令行；
#   · 真实模型 CPU 推理 30~90s/次，脚本默认超时 240s，如实打印耗时与 token。
set -u -o pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT" || exit 1
set -a; . ./_logs/env.sh 2>/dev/null; . ./_logs/env-local.sh 2>/dev/null; set +a
for f in _logs/demo.env _logs/e2e.env; do [ -f "$f" ] && { set -a; . "./$f"; set +a; }; done

PORT="${WXXM_ASST_LIVE_PORT:-18082}"
TS="$(date +%Y%m%d_%H%M%S)"
SCHEMA="${WXXM_ASST_LIVE_SCHEMA:-wxxm_asst_live_${TS}}"
JAR="backend/target/wxxm-backend-0.1.0-SNAPSHOT.jar"
OUT="docs/test/eval/assistant-live-${TS}.json"
API="http://127.0.0.1:${PORT}"
APP_USER="${WXXM_E2E_DB_USER:?缺少 WXXM_E2E_DB_USER}"
APP_PASS="${WXXM_E2E_DB_PASSWORD:?缺少 WXXM_E2E_DB_PASSWORD}"
USER_NAME="${WXXM_ASST_LIVE_USER:-admin}"
USER_PASS="${WXXM_DEV_PASSWORD:?缺少 WXXM_DEV_PASSWORD（开发期置备口令）}"
MODEL="${WXXM_ASSISTANT_MODEL:-qwen3:4b-instruct}"
DROP_AFTER=0
[ "${1:-}" = "--drop" ] && DROP_AFTER=1

MYSQL="$MYSQL_BIN"
q() { MYSQL_PWD="$DB_PASSWORD" "$MYSQL" -uroot -h127.0.0.1 -N -B -e "$1" 2>&1; }
fail() { printf '[FAIL] %s\n' "$*" >&2; exit 1; }
mkdir -p "$(dirname "$OUT")" _logs

[ -f "$JAR" ] || fail "缺少后端 jar（先 mvn -DskipTests package）"
[ "$(q "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='${SCHEMA}' AND TABLE_NAME='model_call_log';")" = "0" ] || fail "schema 已存在：${SCHEMA}"

PID=""
cleanup() {
  if [ -n "$PID" ] && kill -0 "$PID" 2>/dev/null; then
    kill "$PID" 2>/dev/null || true
    for _ in $(seq 1 20); do kill -0 "$PID" 2>/dev/null || break; sleep 0.5; done
    kill -9 "$PID" 2>/dev/null || true
  fi
  q "REVOKE SELECT,INSERT,UPDATE,DELETE,CREATE,INDEX,CREATE TEMPORARY TABLES,TRIGGER ON \`${SCHEMA}\`.* FROM 'wxxm_migrator'@'localhost';" >/dev/null
  q "REVOKE SELECT,INSERT,UPDATE,DELETE ON \`${SCHEMA}\`.* FROM '${APP_USER}'@'localhost';" >/dev/null
  q "ALTER USER 'wxxm_migrator'@'localhost' ACCOUNT LOCK;" >/dev/null
  if [ "$DROP_AFTER" = "1" ]; then
    q "DROP DATABASE IF EXISTS \`${SCHEMA}\`;" >/dev/null
    echo "已按 --drop 清理 schema ${SCHEMA}"
  else
    echo "schema 保留供复查：${SCHEMA}（清理需显式 --drop）"
  fi
}
trap cleanup EXIT

echo "== [1/4] 建隔离 schema ${SCHEMA}（克隆 wxxm_test，V13）=="
q "CREATE DATABASE \`${SCHEMA}\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
q "GRANT SELECT,INSERT,UPDATE,DELETE,CREATE,INDEX,CREATE TEMPORARY TABLES,TRIGGER ON \`${SCHEMA}\`.* TO 'wxxm_migrator'@'localhost';"
q "GRANT SELECT,INSERT,UPDATE,DELETE ON \`${SCHEMA}\`.* TO '${APP_USER}'@'localhost';"
MYSQL_PWD="$DB_PASSWORD" "$(dirname "$MYSQL")/mysqldump.exe" -uroot -h127.0.0.1 \
  --single-transaction --routines --triggers --set-gtid-purged=OFF wxxm_test 2>/dev/null \
  | MYSQL_PWD="$DB_PASSWORD" "$MYSQL" -uroot -h127.0.0.1 "$SCHEMA" 2>&1 | head -3
VERSION=$(q "SELECT version FROM \`${SCHEMA}\`.flyway_schema_history WHERE success=1 AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1;")
echo "  schema 版本=${VERSION}"

echo "== [2/4] 启动后端（provider=ollama，embedding=ollama）=="
WXXM_DB_NAME="$SCHEMA" WXXM_DB_USER="$APP_USER" WXXM_DB_PASSWORD="$APP_PASS" \
WXXM_DB_ALLOWED_SCHEMAS="$SCHEMA" WXXM_ATTACHMENT_ROOT="backend/target/asst-live-attachments" \
WXXM_ATTACHMENT_SCAN_PROVIDER=fake WXXM_ATTACHMENT_SCAN_FAKE_MODE=echo \
WXXM_KB_EMBEDDING_PROVIDER=ollama WXXM_ASSISTANT_PROVIDER=ollama WXXM_ASSISTANT_MODEL="$MODEL" \
WXXM_ASSISTANT_TIMEOUT_MS=240000 \
"${JAVA_HOME}/bin/java" -jar "$JAR" --spring.profiles.active=dev --server.port="$PORT" \
  > "_logs/asst-live-${TS}.log" 2>&1 &
PID=$!
for _ in $(seq 1 90); do
  kill -0 "$PID" 2>/dev/null || { tail -25 "_logs/asst-live-${TS}.log" >&2; fail "后端启动失败"; }
  [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$API/api/health" || true)" = "200" ] && break
  sleep 1
done
[ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$API/api/health" || true)" = "200" ] || fail "后端未就绪"

echo "== [3/4] 导入手册 + 建单 + 真实生成分析 =="
python - "$API" "$USER_NAME" "$USER_PASS" "$OUT" "$SCHEMA" << 'PY'
import json, sys, time, urllib.request
api, user, password, out, schema = sys.argv[1:6]

def call(method, path, payload=None, token=None, timeout=300):
    data = None if payload is None else json.dumps(payload, ensure_ascii=False).encode()
    headers = {"Content-Type": "application/json"}
    if token: headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(api + path, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read())

token = call("POST", "/api/auth/login", {"username": user, "password": password})["data"]["accessToken"]

# 导入手册（docType=1，通用资料）
manual = """# 实测用屏幕维修手册

## 显示异常（花屏、竖线、闪烁）
屏幕出现彩色竖线或闪烁时，先断电重压排线座；仍存在则更换屏幕总成。更换后检查无亮点、无漏光、触摸全区域可用。

## 拆装要点
拆屏前必须断开电池，避免带电插拔击穿背光电路。
"""
boundary = "----wxxm-live"
body = (
    f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"live-manual.md\"\r\n"
    f"Content-Type: text/markdown\r\n\r\n{manual}\r\n"
    f"--{boundary}\r\nContent-Disposition: form-data; name=\"title\"\r\n\r\n实测用屏幕维修手册\r\n"
    f"--{boundary}\r\nContent-Disposition: form-data; name=\"docType\"\r\n\r\n1\r\n"
    f"--{boundary}\r\nContent-Disposition: form-data; name=\"source\"\r\n\r\nP5 实测自制样本\r\n"
    f"--{boundary}--\r\n"
).encode()
req = urllib.request.Request(api + "/api/knowledge/documents", data=body,
    headers={"Content-Type": f"multipart/form-data; boundary={boundary}", "Authorization": "Bearer " + token},
    method="POST")
with urllib.request.urlopen(req, timeout=120) as resp:
    imported = json.loads(resp.read())["data"]
print("  导入文档 status=%s chunks=%s" % (imported["status"], imported["chunkCount"]))

suffix = str(int(time.time()))[-8:]

# 建单（带幂等键）
data = json.dumps({
    "customer": {"name": "实测客户 " + suffix, "phone": "139" + suffix, "type": 1},
    "device": {"brand": "实测品牌", "model": "实测-屏幕-" + suffix, "sn": "LIVE-SN-" + suffix,
               "purchaseDate": "2026-06-01", "purchaseChannel": "JD", "warrantyMonths": 24},
    "faultDesc": "屏幕出现彩色竖线并且闪烁，偶尔花屏",
    "requestId": "req-live-" + suffix,
}, ensure_ascii=False).encode()
req = urllib.request.Request(api + "/api/orders", data=data,
    headers={"Content-Type": "application/json", "Authorization": "Bearer " + token,
             "Idempotency-Key": "live-order-" + suffix}, method="POST")
with urllib.request.urlopen(req, timeout=60) as resp:
    order = json.loads(resp.read())["data"]
print("  工单 orderId=%s" % order["orderId"])

# 真实生成（超时 240s）
t0 = time.time()
analysis = call("POST", f"/api/assistant/orders/{order['orderId']}/analyze",
                {"question": "屏幕出现彩色竖线闪烁怎么修"}, token, timeout=240)["data"]
elapsed = time.time() - t0
print("  回答类型=%s 耗时=%.1fs 引用=%d 有效/剔除=%d/%d" % (
    analysis["answerType"], elapsed, len(analysis["citations"]),
    analysis["generation"]["citationCount"], analysis["generation"]["rejectedCitationCount"]))
print("  摘要：%s" % (analysis["summary"] or "")[:90])
print("  模型=%s digest=%s tokens=%s/%s" % (
    analysis["generation"]["model"], (analysis["generation"]["modelRevision"] or "")[:16],
    analysis["generation"]["promptTokens"], analysis["generation"]["completionTokens"]))
for c in analysis["citations"][:3]:
    print("  引用 %s → 《%s》 %s" % (c["label"], c["title"], c["sectionPath"] or ""))

report = {
    "schema": schema, "model": analysis["generation"]["model"],
    "modelRevision": analysis["generation"]["modelRevision"],
    "orderId": order["orderId"], "question": analysis["question"],
    "answerType": analysis["answerType"], "elapsedMs": analysis["generation"]["elapsedMs"],
    "promptTokens": analysis["generation"]["promptTokens"],
    "completionTokens": analysis["generation"]["completionTokens"],
    "citationCount": len(analysis["citations"]),
    "citations": [{"label": c["label"], "title": c["title"], "docVersion": c["docVersion"],
                   "sectionPath": c["sectionPath"], "pageNo": c["pageNo"]} for c in analysis["citations"]],
    "sections": {k: len(analysis[k]) for k in ("possibleCauses", "inspectionSteps", "repairSuggestions", "warnings")},
    "missingInformation": analysis["missingInformation"],
    "needsTechnicianReview": analysis["needsTechnicianReview"],
    "disclaimer": analysis["disclaimer"],
}
json.dump(report, open(out, "w", encoding="utf-8"), ensure_ascii=False, indent=2)
print("  报告：%s" % out)
PY
RC=$?

echo "== [4/4] 收尾 =="
[ "$RC" -eq 0 ] || fail "真实生成链失败（rc=${RC}）"
[ -f "$OUT" ] || fail "未生成报告：$OUT"
echo "[DONE] 真实模型端到端通过：$OUT"
