#!/usr/bin/env bash
# =============================================================================
# verify-attachments.sh —— 附件库↔盘对账（**只读**，默认 dry-run）
# 依据：R51、T-P318、ADR-0066、T-P317（存储抽象后的适用范围）
#
# 只做一件事：把 `attachment` 表与 `wxxm.attachment.root` 下的实际文件做双向比对，
# 输出**分类计数 + 脱敏明细**。第一阶段**不删除、不移动、不修复任何文件**。
#
# ┌─ 适用范围（T-P317 起必须显式声明，别把本地目录不存在当成"所有 Provider 都没有对象"）─┐
# │ 本脚本**直接读文件系统**，不经过 Provider 接口，因此：                                  │
# │   · 只对 `provider=local` 的部署有意义；                                                │
# │   · 服务端若配置了 MinIO/S3，本脚本的 MISSING_FILE 只能说明"本地目录里没有"，          │
# │     不能说明"对象存储里没有"；                                                          │
# │   · 检测到 `WXXM_ATTACHMENT_PROVIDER != local` 时，脚本**拒绝出报告**（exit 2），       │
# │     而不是产出一份会被误读的对账结果。                                                  │
# │ 非 local provider 的完整性校验，应由该 Provider 的 verify 能力提供（当前未实现）。      │
# └─────────────────────────────────────────────────────────────────────────────────────────┘
#
# 六个分类：
#   MISSING_FILE    库里有记录，磁盘上找不到文件
#   ORPHAN_FILE     磁盘上有文件，库里没有任何记录引用
#   SIZE_MISMATCH   文件大小与 size_bytes 不符
#   HASH_MISMATCH   文件内容 sha256 与库里 sha256 不符
#   STAGED_STALE    biz_id=0（暂存件）且超过 --staged-days 天仍未绑定
#   MULTI_REF       同一 storage_key 被多条记录引用（**正常**：内容寻址去重，仅作信息）
#
# 脱敏规则（R51 明确要求）：
#   - 不输出文件**绝对路径**，只输出相对存储根的 key 的**前 12 位 + 扩展名**；
#   - 不输出完整 `storage_key`（它含日期与内容哈希，属内部布局）；
#   - 不输出附件原始文件名（可能含客户信息）。
#
# 用法：
#   bash tools/verify-attachments.sh                 # 默认：只报告，退出码 0
#   bash tools/verify-attachments.sh --strict        # 有异常分类时退出码 1（CI 用）
#   bash tools/verify-attachments.sh --json out.json # 同时落 JSON 供比对
#   bash tools/verify-attachments.sh --staged-days 7 # 暂存超期阈值（默认 3）
#
# 可重复执行：纯 SELECT + find + sha256sum，无任何写入。
# =============================================================================
set -o pipefail

cd "$(dirname "$0")/.." || exit 2
# env-local.sh 内部用 [ -z "$DB_PASSWORD" ] 探测，在 set -u 下会报 unbound；
# 因此加载期间临时关闭 nounset，加载完再打开。
set +u
if [ -f _logs/env-local.sh ]; then . _logs/env-local.sh; fi
set -u

: "${DB_PASSWORD:?需要管理员或只读账号口令（DB_PASSWORD）}"

MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
DB_HOST="${WXXM_DB_HOST:-127.0.0.1}"
DB_PORT="${WXXM_DB_PORT:-3306}"
DB_NAME="${WXXM_DB_NAME:-wxxm_test}"
DB_USER="${WXXM_RO_USER:-root}"
# 与 application.yml 的 wxxm.attachment.root 默认值一致；可用环境变量覆盖
ROOT="${WXXM_ATTACHMENT_ROOT:-backend/_data/attachments}"
# 服务端实际使用的 provider（T-P317）；本脚本只在 local 下成立
PROVIDER="${WXXM_ATTACHMENT_PROVIDER:-local}"

STRICT=0
JSON_OUT=""
STAGED_DAYS=3
while [ $# -gt 0 ]; do
  case "$1" in
    --strict) STRICT=1; shift ;;
    --json) JSON_OUT="${2:?--json 需要文件路径}"; shift 2 ;;
    --staged-days) STAGED_DAYS="${2:?}"; shift 2 ;;
    -h|--help) sed -n '2,30p' "$0"; exit 0 ;;
    *) echo "[FAIL] 未知参数：$1" >&2; exit 2 ;;
  esac
done

q() { MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" -u "${DB_USER}" -h "${DB_HOST}" -P "${DB_PORT}" \
        --default-character-set=utf8mb4 -N -B -D "${DB_NAME}" -e "$1" 2>/dev/null; }

echo "== 环境 =="
echo "  库      : ${DB_NAME}（$(q 'SELECT DATABASE();')）"
echo "  身份    : $(q 'SELECT CURRENT_USER();')"
echo "  存储根  : ${ROOT}"
echo "  Provider: ${PROVIDER}（本脚本只支持 local，直接读文件系统）"
if [ "${PROVIDER}" != "local" ]; then
  echo "[FAIL] provider=${PROVIDER} 不受本脚本支持：本地目录的缺失不能解释为对象存储的对象缺失。" >&2
  echo "       请用该 Provider 自己的校验能力，或把被测服务改回 provider=local 后再对账。" >&2
  exit 2
fi
[ -d "${ROOT}" ] || { echo "[FAIL] 存储根不存在：${ROOT}" >&2; exit 1; }
echo

# ---------------------------------------------------------------- 取数
DB_ROWS="$(q "SELECT id, storage_key, size_bytes, sha256, biz_type, biz_id,
                      TIMESTAMPDIFF(DAY, created_at, NOW())
                 FROM attachment ORDER BY id;")"
[ -n "${DB_ROWS}" ] || { echo "[FAIL] 读不到 attachment 记录（权限或库名？）" >&2; exit 1; }

declare -A REFS=()          # key -> 引用次数
declare -A KEY_BY_ID=()     # id -> key
declare -A SHA_CACHE=()     # key -> 实际 sha256（同一物理文件只算一次）
declare -A SIZE_CACHE=()    # key -> 实际大小
C_MISSING=0; C_SIZE=0; C_HASH=0; C_STAGED=0; C_MULTI=0
MISSING_LIST=""; SIZE_LIST=""; HASH_LIST=""; STAGED_LIST=""; MULTI_LIST=""

mask() {  # key -> 脱敏（前 12 位 + 扩展名）
  local k="$1" ext=""
  case "$k" in *.*) ext=".${k##*.}" ;; esac
  printf '%s…%s' "$(printf '%s' "$k" | cut -c1-12)" "${ext}"
}

while IFS=$'\t' read -r id key size sha btype bid age; do
  [ -n "${id:-}" ] || continue
  KEY_BY_ID["$id"]="$key"
  REFS["$key"]=$(( ${REFS["$key"]:-0} + 1 ))
  path="${ROOT}/${key}"
  if [ ! -f "${path}" ]; then
    C_MISSING=$((C_MISSING+1))
    MISSING_LIST="${MISSING_LIST}$(printf '    id=%-8s key=%s biz=%s/%s' "$id" "$(mask "$key")" "$btype" "$bid")"$'\n'
    continue
  fi
  actual_size="${SIZE_CACHE[$key]:-}"
  if [ -z "${actual_size}" ]; then
    actual_size=$(stat -c '%s' "${path}" 2>/dev/null || echo -1)
    SIZE_CACHE["$key"]="${actual_size}"
  fi
  if [ "${actual_size}" != "${size}" ]; then
    C_SIZE=$((C_SIZE+1))
    SIZE_LIST="${SIZE_LIST}$(printf '    id=%-8s key=%s db=%s disk=%s' "$id" "$(mask "$key")" "$size" "$actual_size")"$'\n'
  fi
  if [ -n "${sha:-}" ] && [ "${sha}" != "NULL" ]; then
    actual_sha="${SHA_CACHE[$key]:-}"
    if [ -z "${actual_sha}" ]; then
      actual_sha=$(sha256sum "${path}" 2>/dev/null | cut -d' ' -f1)
      SHA_CACHE["$key"]="${actual_sha}"
    fi
    if [ "${actual_sha}" != "${sha}" ]; then
      C_HASH=$((C_HASH+1))
      HASH_LIST="${HASH_LIST}$(printf '    id=%-8s key=%s db=%s… disk=%s…' "$id" "$(mask "$key")" "$(printf '%s' "$sha" | cut -c1-12)" "$(printf '%s' "$actual_sha" | cut -c1-12)")"$'\n'
    fi
  fi
  if [ "${bid:-0}" = "0" ] && [ "${age:-0}" -ge "${STAGED_DAYS}" ] 2>/dev/null; then
    C_STAGED=$((C_STAGED+1))
    STAGED_LIST="${STAGED_LIST}$(printf '    id=%-8s key=%s 未绑定已 %s 天' "$id" "$(mask "$key")" "$age")"$'\n'
  fi
done <<< "${DB_ROWS}"

for k in "${!REFS[@]}"; do
  if [ "${REFS[$k]}" -gt 1 ]; then
    C_MULTI=$((C_MULTI+1))
    MULTI_LIST="${MULTI_LIST}$(printf '    key=%s 被 %s 条记录引用' "$(mask "$k")" "${REFS[$k]}")"$'\n'
  fi
done

# 磁盘 → 库
C_ORPHAN=0; ORPHAN_LIST=""
while IFS= read -r rel; do
  [ -n "${rel}" ] || continue
  if [ -z "${REFS["$rel"]:-}" ]; then
    C_ORPHAN=$((C_ORPHAN+1))
    sz=$(stat -c '%s' "${ROOT}/${rel}" 2>/dev/null || echo -1)
    ORPHAN_LIST="${ORPHAN_LIST}$(printf '    key=%s size=%s' "$(mask "$rel")" "$sz")"$'\n'
  fi
done < <(cd "${ROOT}" && find . -type f | sed 's|^\./||' | sort)

# ---------------------------------------------------------------- 报告
cat <<EOF
== 对账结果（只读，未删除任何文件） ==

  [库有盘无] MISSING_FILE    ${C_MISSING}
  [盘有库无] ORPHAN_FILE     ${C_ORPHAN}
  [大小不符] SIZE_MISMATCH   ${C_SIZE}
  [内容不符] HASH_MISMATCH   ${C_HASH}
  [暂存超期] STAGED_STALE    ${C_STAGED}   (>${STAGED_DAYS} 天且 biz_id=0)
  [多重引用] MULTI_REF       ${C_MULTI}   （正常：内容寻址去重）
EOF
echo
[ -n "${MISSING_LIST}" ] && { echo "-- MISSING_FILE --"; printf '%s' "${MISSING_LIST}"; }
[ -n "${ORPHAN_LIST}" ]  && { echo "-- ORPHAN_FILE --";  printf '%s' "${ORPHAN_LIST}"; }
[ -n "${SIZE_LIST}" ]    && { echo "-- SIZE_MISMATCH --"; printf '%s' "${SIZE_LIST}"; }
[ -n "${HASH_LIST}" ]    && { echo "-- HASH_MISMATCH --"; printf '%s' "${HASH_LIST}"; }
[ -n "${STAGED_LIST}" ]  && { echo "-- STAGED_STALE --"; printf '%s' "${STAGED_LIST}"; }
[ -n "${MULTI_LIST}" ]   && { echo "-- MULTI_REF（信息，非异常） --"; printf '%s' "${MULTI_LIST}"; }

ANOMALY=$(( C_MISSING + C_ORPHAN + C_SIZE + C_HASH ))
echo
echo "== 汇总：异常 ${ANOMALY} 项，信息项 ${C_MULTI} 项（MULTI_REF 不计入异常） =="

if [ -n "${JSON_OUT}" ]; then
  mkdir -p "$(dirname "${JSON_OUT}")"
  cat > "${JSON_OUT}" <<JSON
{
  "generatedAt": "$(date -Iseconds)",
  "database": "${DB_NAME}",
  "root": "${ROOT}",
  "counts": {
    "missingFile": ${C_MISSING},
    "orphanFile": ${C_ORPHAN},
    "sizeMismatch": ${C_SIZE},
    "hashMismatch": ${C_HASH},
    "stagedStale": ${C_STAGED},
    "multiRef": ${C_MULTI}
  },
  "anomalyTotal": ${ANOMALY}
}
JSON
  echo "  JSON 已写入：${JSON_OUT}"
fi

if [ "${STRICT}" -eq 1 ] && [ "${ANOMALY}" -gt 0 ]; then
  echo "[STRICT] 存在 ${ANOMALY} 项异常，按 --strict 返回 1" >&2
  exit 1
fi
exit 0
