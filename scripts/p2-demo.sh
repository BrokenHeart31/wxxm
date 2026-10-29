#!/usr/bin/env bash
# ============================================================================
# T-P215 · P2 一条命令演示（从"能登录的空库"到 S70 已交付）
#
# 用法：
#   bash scripts/p2-demo.sh                 # 走完整链路，成功后打印摘要
#   bash scripts/p2-demo.sh --dry-run       # 只检查前置（health/口令/库），不发写请求
#
# 前置（缺一即退出，不猜测）：
#   1) 后端已启动且 /api/health 可达（本脚本**不负责**启动服务，避免端口/进程管理歧义）；
#   2) WXXM_DEV_PASSWORD：开发期置备口令（ADR-0047）；账号取 WXXM_DEV_USERS 的第一个（默认 admin）；
#   3) WXXM_DEMO_PASSWORD + mysql 客户端：**仅**用于插入"交付签名附件"。
#      原因：POST /api/attachments 尚未实现（R43），交付前置拿不到 biz_type=3 附件。
#      这一处是本脚本唯一的"绕过 HTTP"的夹具，已在输出中显式标注；
#   4) 目标库 wxxm_test（脚本连库前断言，绝不动 wxxm / lims）。
#
# 纪律：
#   - 每步断言 `code == 0`，任一失败立即退出并打印**原始响应**（不吞错、不伪造成功）；
#   - 幂等键每步独立生成（`Idempotency-Key` 必填），不靠重放；
#   - 不写死任何 id：订单/报价/报告/质检 id 全部从响应里取。
# ============================================================================
set -euo pipefail

ROOT="${BASH_SOURCE[0]%/*}/.."
ROOT="$(cd "$ROOT" && pwd)"

BASE_URL="${WXXM_BASE_URL:-http://127.0.0.1:8081/api}"
DB_HOST="${WXXM_DEMO_DB_HOST:-127.0.0.1}"
DB_PORT="${WXXM_DEMO_DB_PORT:-3306}"
DB_NAME="wxxm_test"                        # 硬编码 allowlist
DB_USER="wxxm_demo"
MYSQL_BIN="${WXXM_MYSQL_BIN:-${MYSQL_BIN:-mysql}}"
DRY_RUN=0
for arg in "$@"; do
  case "$arg" in
    --dry-run) DRY_RUN=1 ;;
    *) echo "[demo] 未知参数：$arg" >&2; exit 2 ;;
  esac
done

fail() { echo "[p2-demo][FAIL] $*" >&2; exit 1; }
log()  { echo "[p2-demo] $*"; }

# ---------------------------------------------------------------- JSON 取值
# 用法：<响应> | jget data.orderId
# 注意：必须用 `python -c` 而不是 heredoc —— heredoc 会占用 stdin，管道输入就读不到了。
JGET_PY='
import sys, json
path = sys.argv[1].split(".")
data = json.load(sys.stdin)
for key in path:
    if not isinstance(data, dict):
        data = None
        break
    data = data.get(key)
if isinstance(data, bool):
    print("true" if data else "false")
elif data is None:
    print("")
else:
    print(data)
'
jget() {
  python -c "$JGET_PY" "$1"
}

TOKEN=""
IDEM_SEQ=0
new_idem() { IDEM_SEQ=$((IDEM_SEQ + 1)); printf 'p2demo%s%04d' "$(date +%H%M%S)" "$IDEM_SEQ"; }

# call METHOD PATH [BODY] [IDEM]
call() {
  local method="$1" path="$2" body="${3:-}" idem="${4:-}"
  local args=(-sS -X "$method" "$BASE_URL$path" -H "Authorization: Bearer $TOKEN")
  if [ -n "$body" ]; then
    args+=(-H 'Content-Type: application/json' -d "$body")
  fi
  if [ -n "$idem" ]; then
    args+=(-H "Idempotency-Key: $idem")
  fi
  curl "${args[@]}"
}

# expect_ok STEP RESPONSE —— 断言 code==0，失败打印原始响应
expect_ok() {
  local step="$1" response="$2"
  local code
  code="$(printf '%s' "$response" | jget code || true)"
  if [ "$code" != "0" ]; then
    echo "[p2-demo][FAIL] $step -> code=$code" >&2
    echo "[p2-demo][FAIL] 原始响应：$response" >&2
    exit 1
  fi
  log "OK  $step"
}

# ---------------------------------------------------------------- 前置检查
log "base-url = $BASE_URL"
HEALTH="$(curl -sS "$BASE_URL/health" || true)"
[ -n "$HEALTH" ] || fail "后端不可达：$BASE_URL/health（请先启动：java -jar ... --spring.profiles.active=dev）"
log "health = $(printf '%s' "$HEALTH" | jget data.status)"

USERS="${WXXM_DEV_USERS:-admin}"
DEMO_USER="${WXXM_DEMO_USER:-${USERS%%,*}}"
[ -n "${WXXM_DEV_PASSWORD:-}" ] || fail "未设置 WXXM_DEV_PASSWORD（开发期口令，ADR-0047）"
[ -n "$DEMO_USER" ] || fail "未指定演示账号（WXXM_DEV_USERS / WXXM_DEMO_USER）"

if [ "$DRY_RUN" = "1" ]; then
  log "dry-run：前置检查通过（未发送任何写请求）"
  exit 0
fi

# ---------------------------------------------------------------- 1. 登录
LOGIN_BODY="$(python - "$DEMO_USER" "$WXXM_DEV_PASSWORD" <<'PY'
import json, sys
print(json.dumps({"username": sys.argv[1], "password": sys.argv[2]}))
PY
)"
LOGIN="$(curl -sS -X POST "$BASE_URL/auth/login" -H 'Content-Type: application/json' -d "$LOGIN_BODY")"
expect_ok "登录 $DEMO_USER" "$LOGIN"
TOKEN="$(printf '%s' "$LOGIN" | jget data.accessToken)"
[ -n "$TOKEN" ] || fail "登录成功但拿不到 accessToken"

# ---------------------------------------------------------------- 2. 建单（S10）
STAMP="$(date +%H%M%S)"
SN="P2DEMO-$STAMP"
PHONE="139$(date +%H%M%S)$(printf '%02d' $((RANDOM % 100)))"
CREATE_BODY="$(python - "$SN" "$PHONE" <<'PY'
import json, sys
sn, phone = sys.argv[1], sys.argv[2]
print(json.dumps({
    "customer": {"name": "P2 演示客户", "phone": phone, "type": 1},
    "device": {"brand": "Lenovo", "model": "ThinkPad X1", "sn": sn,
               "purchaseDate": "2026-06-01", "purchaseChannel": "JD", "warrantyMonths": 24},
    "faultDesc": "P2 演示：开机无反应，电源指示灯不亮",
    "requestId": "req-p2demo-create"
}, ensure_ascii=False))
PY
)"
CREATED="$(call POST /orders "$CREATE_BODY" "$(new_idem)")"
expect_ok "建单" "$CREATED"
ORDER_ID="$(printf '%s' "$CREATED" | jget data.orderId)"
ORDER_NO="$(printf '%s' "$CREATED" | jget data.orderNo)"
[ -n "$ORDER_ID" ] || fail "建单响应缺 orderId"
log "order = $ORDER_NO (id=$ORDER_ID)"

order_version() {
  call GET "/orders/$ORDER_ID" | jget data.version
}
V="$(order_version)"

# ---------------------------------------------------------------- 3. START_DIAGNOSIS（10->20）
R="$(call POST "/orders/$ORDER_ID/actions" \
  "{\"action\":\"START_DIAGNOSIS\",\"expectedVersion\":$V,\"payload\":{},\"requestId\":\"req-p2demo-start\"}" \
  "$(new_idem)")"
expect_ok "START_DIAGNOSIS (10->20)" "$R"
V="$(order_version)"

# ---------------------------------------------------------------- 4. 提交诊断
R="$(call POST "/orders/$ORDER_ID/diagnoses" '{
  "faultType":"POWER","result":"REPAIRABLE",
  "symptom":"按压电源键无反应，适配器指示灯正常",
  "rootCause":"电源键微动开关断裂",
  "suggestedAction":"更换电源键组件","qcRequired":true,
  "requestId":"req-p2demo-diag"}' "$(new_idem)")"
expect_ok "提交诊断" "$R"
REVISION_ID="$(printf '%s' "$R" | jget data.revisionId)"
V="$(order_version)"

# ---------------------------------------------------------------- 5. 保修人工裁决（在保）
R="$(call POST "/orders/$ORDER_ID/warranty-decisions" \
  "{\"decision\":\"IN_WARRANTY\",\"reason\":\"购机 2026-06-01，整机保修 24 个月，判定在保\",\"expectedVersion\":$V,\"requestId\":\"req-p2demo-warranty\"}" \
  "$(new_idem)")"
expect_ok "保修裁决 IN_WARRANTY" "$R"
V="$(order_version)"

# ---------------------------------------------------------------- 6. SUBMIT_DIAGNOSIS（20->30）
R="$(call POST "/orders/$ORDER_ID/actions" \
  "{\"action\":\"SUBMIT_DIAGNOSIS\",\"expectedVersion\":$V,\"payload\":{\"diagnosisRevisionId\":$REVISION_ID},\"requestId\":\"req-p2demo-submit\"}" \
  "$(new_idem)")"
expect_ok "SUBMIT_DIAGNOSIS (20->30)" "$R"
V="$(order_version)"

# ---------------------------------------------------------------- 7. 报价草稿 + 发送
R="$(call POST "/orders/$ORDER_ID/quotes" \
  "{\"items\":[{\"itemType\":1,\"name\":\"更换电源键组件\",\"unit\":\"个\",\"unitPrice\":\"100.00\",\"qty\":\"1.00\"}],\"taxRate\":0.13,\"expectedVersion\":$V,\"requestId\":\"req-p2demo-quote\"}" \
  "$(new_idem)")"
expect_ok "建报价草稿" "$R"
QUOTE_ID="$(printf '%s' "$R" | jget data.versionId)"
QUOTE_HASH="$(printf '%s' "$R" | jget data.snapshotHash)"
QUOTE_GROSS="$(printf '%s' "$R" | jget data.amountGross)"
V="$(order_version)"

R="$(call POST "/orders/$ORDER_ID/quotes/$QUOTE_ID/send" \
  "{\"expectedVersion\":$V,\"requestId\":\"req-p2demo-send\"}" "$(new_idem)")"
expect_ok "发送报价 (DRAFT->SENT)" "$R"
V="$(order_version)"

# ---------------------------------------------------------------- 8. CONFIRM_QUOTE（30->40）
R="$(call POST "/orders/$ORDER_ID/actions" \
  "{\"action\":\"CONFIRM_QUOTE\",\"expectedVersion\":$V,\"payload\":{\"quoteVersionId\":$QUOTE_ID,\"snapshotHash\":\"$QUOTE_HASH\"},\"requestId\":\"req-p2demo-confirm\"}" \
  "$(new_idem)")"
expect_ok "CONFIRM_QUOTE (30->40)" "$R"
V="$(order_version)"

# ---------------------------------------------------------------- 9. COMPLETE_REPAIR（40->50）
R="$(call POST "/orders/$ORDER_ID/actions" \
  "{\"action\":\"COMPLETE_REPAIR\",\"expectedVersion\":$V,\"payload\":{\"repairNote\":\"更换电源键组件，通电测试正常\"},\"requestId\":\"req-p2demo-repair\"}" \
  "$(new_idem)")"
expect_ok "COMPLETE_REPAIR (40->50)" "$R"
V="$(order_version)"

# ---------------------------------------------------------------- 10. 质检提交
R="$(call POST "/orders/$ORDER_ID/qc" '{
  "items":[
    {"checkCode":"APPEARANCE","checkName":"外观","conclusion":"PASS"},
    {"checkCode":"FUNCTION","checkName":"功能","conclusion":"PASS"},
    {"checkCode":"BATTERY","checkName":"电池","conclusion":"PASS"},
    {"checkCode":"SCREEN","checkName":"屏幕","conclusion":"PASS"}],
  "remark":"P2 演示质检","requestId":"req-p2demo-qc"}' "$(new_idem)")"
expect_ok "提交质检轮次" "$R"
QC_ID="$(printf '%s' "$R" | jget data.qcCheckId)"

# ---------------------------------------------------------------- 11. PASS_QC（50->60）
R="$(call POST "/orders/$ORDER_ID/actions" \
  "{\"action\":\"PASS_QC\",\"expectedVersion\":$V,\"payload\":{\"qcCheckId\":$QC_ID},\"requestId\":\"req-p2demo-passqc\"}" \
  "$(new_idem)")"
expect_ok "PASS_QC (50->60)" "$R"
V="$(order_version)"

# ---------------------------------------------------------------- 12. 报告草稿 + 签发
R="$(call POST "/orders/$ORDER_ID/reports" \
  "{\"expectedVersion\":$V,\"requestId\":\"req-p2demo-report\"}" "$(new_idem)")"
expect_ok "生成报告草稿" "$R"
REPORT_ID="$(printf '%s' "$R" | jget data.reportId)"
V="$(order_version)"

R="$(call POST "/orders/$ORDER_ID/reports/$REPORT_ID/issue" '' "$(new_idem)")"
expect_ok "签发报告" "$R"

# ---------------------------------------------------------------- 13. 交付签名附件（夹具，R43）
# 唯一绕过 HTTP 的一步：POST /api/attachments 未实现，交付前置需要 biz_type=3 且 biz_id=本单 的附件。
if [ -z "${WXXM_DEMO_PASSWORD:-}" ]; then
  fail "未设置 WXXM_DEMO_PASSWORD：交付步骤需要插入签名附件夹具（POST /attachments 未实现，R43）"
fi
command -v "$MYSQL_BIN" >/dev/null 2>&1 || [ -x "$MYSQL_BIN" ] || fail "找不到 mysql 客户端：$MYSQL_BIN"

IDENTITY="$(MYSQL_PWD="$WXXM_DEMO_PASSWORD" "$MYSQL_BIN" --batch --raw -h "$DB_HOST" -P "$DB_PORT" \
  -u "$DB_USER" -D "$DB_NAME" -N -B -e 'SELECT DATABASE(), CURRENT_USER();')"
DB_ACTUAL="${IDENTITY%%$'\t'*}"
[ "$DB_ACTUAL" = "$DB_NAME" ] || fail "目标库不符：期望 $DB_NAME，实际 $DB_ACTUAL"

SIGN_SHA="$(printf 'p2demo-sign-%s' "$STAMP" | sha256sum | cut -d' ' -f1)"
MYSQL_PWD="$WXXM_DEMO_PASSWORD" "$MYSQL_BIN" --default-character-set=utf8mb4 --batch --raw \
  -h "$DB_HOST" -P "$DB_PORT" -u "$DB_USER" -D "$DB_NAME" -e \
  "INSERT INTO attachment (biz_type, biz_id, file_name, content_type, size_bytes, sha256, storage_key,
                           uploaded_by, created_by, updated_by)
   VALUES (3, $ORDER_ID, 'p2demo-sign.jpg', 'image/jpeg', 2048, '$SIGN_SHA', 'p2demo/sign/$STAMP',
           'p2demo', 'p2demo', 'p2demo');"
SIGN_ID="$(MYSQL_PWD="$WXXM_DEMO_PASSWORD" "$MYSQL_BIN" --batch --raw -h "$DB_HOST" -P "$DB_PORT" \
  -u "$DB_USER" -D "$DB_NAME" -N -B -e "SELECT id FROM attachment WHERE storage_key = 'p2demo/sign/$STAMP';")"
[ -n "$SIGN_ID" ] || fail "签名附件夹具插入失败"
log "OK  签名附件夹具（biz_type=3, biz_id=$ORDER_ID, id=$SIGN_ID）—— POST /attachments 未实现，R43"

# ---------------------------------------------------------------- 14. DELIVER（60->70）
V="$(order_version)"
R="$(call POST "/orders/$ORDER_ID/actions" \
  "{\"action\":\"DELIVER\",\"expectedVersion\":$V,\"payload\":{\"receiverName\":\"P2 演示签收\",\"receiverPhone\":\"13900009999\",\"signatureAttachmentId\":$SIGN_ID,\"paidAmount\":\"$QUOTE_GROSS\"},\"requestId\":\"req-p2demo-deliver\"}" \
  "$(new_idem)")"
expect_ok "DELIVER (60->70)" "$R"

# ---------------------------------------------------------------- 15. 终态断言
FINAL="$(call GET "/orders/$ORDER_ID")"
FINAL_STATUS="$(printf '%s' "$FINAL" | jget data.statusCode)"
[ "$FINAL_STATUS" = "70" ] || fail "终态断言失败：期望 70，实际 $FINAL_STATUS"
WARRANTY_END="$(printf '%s' "$FINAL" | jget data.warrantyEndAt)"

cat <<EOF

================ P2 演示完成 ================
订单        : $ORDER_NO (id=$ORDER_ID)
最终状态    : 70 已交付
报价        : id=$QUOTE_ID  总额=$QUOTE_GROSS
质检        : id=$QC_ID
报告        : id=$REPORT_ID（已签发）
质保到期    : $WARRANTY_END
时间线      : GET $BASE_URL/orders/$ORDER_ID/timeline
============================================
EOF
