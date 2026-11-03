#!/usr/bin/env bash
# =============================================================================
# backup-app.sh —— 应用级一致性备份（T-P305）
#
# 为什么不能只 dump 数据库：附件的**字节**不在库里，库里只有 storage_key/sha256。
# 只备库 = 恢复后所有附件链接指向不存在的文件。本脚本把「库 + 附件 + 清单 + 元信息」
# 作为一个整体产出，并用**同一个时间戳**绑定，避免库与文件来自不同时刻。
#
# 一致性做法：
#   - 数据库：mysqldump --single-transaction（InnoDB 一致性快照，不锁表）
#   - 附件：先算清单再打包（附件目录在备份期间不应有写入；由调用方保证静默）
#   - 元信息：记录版本、表数、逐表精确行数、触发器清单与 DEFINER、附件文件数
#
# 安全：
#   - 口令只从环境变量读，脚本与产物**都不含口令**
#   - 产物落 _backup/（gitignored）
#   - 只读：本脚本不执行任何写库语句
#
# 用法：bash tools/backup-app.sh [输出目录]
# 产物结构：
#   <out>/db.sql              数据库（结构+数据+触发器+例程）
#   <out>/attachments.tar.gz  附件目录打包
#   <out>/attachments.sha256  每个附件文件的 sha256 清单
#   <out>/meta.txt            版本/时间/表数/行数/触发器/附件数
#   <out>/table-rows.tsv      逐表精确行数（恢复后对比用）
#   <out>/triggers.tsv        触发器清单（名称/表/事件/时机/DEFINER）
#   <out>/SHA256SUMS          上面所有产物的校验和
# =============================================================================
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2
. tools/lib/table-rows.sh   # R67：行数文件的格式与完整性校验
set +u
[ -f _logs/env-local.sh ] && . _logs/env-local.sh
set -u

: "${DB_PASSWORD:?需要只读/管理员口令（DB_PASSWORD）}"

MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
MYSQLDUMP_BIN="${MYSQLDUMP_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysqldump.exe}"
DB_HOST="${WXXM_DB_HOST:-127.0.0.1}"
DB_PORT="${WXXM_DB_PORT:-3306}"
DB_NAME="${WXXM_DB_NAME:-wxxm_test}"
DB_USER="${WXXM_DB_USER_ADMIN:-root}"
ATTACH_ROOT="${WXXM_ATTACHMENT_ROOT:-backend/_data/attachments}"

OUT="${1:-_backup/$(date +%Y%m%d-%H%M%S)}"
mkdir -p "$OUT"

echo "== 备份 =="
echo "  库     : ${DB_NAME}"
echo "  身份   : $(MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u "$DB_USER" -h "$DB_HOST" -P "$DB_PORT" -N -B -e 'SELECT CURRENT_USER();')"
echo "  附件根 : ${ATTACH_ROOT}"
echo "  输出   : ${OUT}"
echo

[ -d "$ATTACH_ROOT" ] || { echo "[FAIL] 附件根不存在：${ATTACH_ROOT}" >&2; exit 1; }

q() { MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u "$DB_USER" -h "$DB_HOST" -P "$DB_PORT" \
        --default-character-set=utf8mb4 -N -B -D "$DB_NAME" -e "$1" 2>/dev/null; }

TS_START="$(date -Iseconds)"

# ---------------------------------------------------------------- 1) 数据库
echo "[1/5] 数据库 dump（--single-transaction --routines --triggers）"
MYSQL_PWD="$DB_PASSWORD" "$MYSQLDUMP_BIN" -u "$DB_USER" -h "$DB_HOST" -P "$DB_PORT" \
  --single-transaction --routines --triggers --events \
  --default-character-set=utf8mb4 --set-gtid-purged=OFF \
  "$DB_NAME" > "$OUT/db.sql" || { echo "[FAIL] mysqldump 失败" >&2; exit 1; }
echo "      $(wc -c < "$OUT/db.sql") bytes"

# ---------------------------------------------------------------- 2) 元信息
echo "[2/5] 元信息与逐表行数"
{
  echo "generated_at=${TS_START}"
  echo "database=${DB_NAME}"
  echo "server_version=$(q 'SELECT VERSION();')"
  echo "table_count=$(q "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='${DB_NAME}';")"
  echo "trigger_count=$(q "SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_schema='${DB_NAME}';")"
  echo "attachment_rows=$(q 'SELECT COUNT(*) FROM attachment;')"
  echo "attach_root=${ATTACH_ROOT}"
  echo "attach_files=$(find "$ATTACH_ROOT" -type f | wc -l | tr -d ' ')"
} > "$OUT/meta.txt"

# 逐表精确行数（information_schema.TABLE_ROWS 是估算值，不能用于校验）
TABLES=$(q "SELECT table_name FROM information_schema.tables WHERE table_schema='${DB_NAME}' AND table_type='BASE TABLE' ORDER BY table_name;" | tr -d '\r')
[ -n "${TABLES}" ] || { echo "[FAIL] 读不到表清单（权限或库名？）" >&2; exit 1; }
TABLE_COUNT=$(printf '%s\n' "${TABLES}" | grep -c .)
: > "$OUT/table-rows.tsv"
for t in $TABLES; do
  # Windows 下 mysql 输出带 CRLF：不剥 \r 会污染表名，使 COUNT 静默失败（T-P305 的假验证根因）
  n=$(q "SELECT COUNT(*) FROM \`${t}\`;" | tr -d '\r')
  # 失败关闭：空值/非数字一律中止，绝不把查询失败写成 0 行
  case "$n" in
    ''|*[!0-9]*) echo "[FAIL] 表 ${t} 的行数查询失败或非法：'${n}'" >&2; exit 1 ;;
  esac
  printf '%s\t%s\n' "$t" "$n" >> "$OUT/table-rows.tsv"
done
validate_table_rows "$OUT/table-rows.tsv" "${TABLE_COUNT}" || { echo "[FAIL] table-rows 校验未通过" >&2; exit 1; }
echo "      表数 ${TABLE_COUNT}（格式与完整性已校验）"

q "SELECT trigger_name, event_object_table, event_manipulation, action_timing, definer
     FROM information_schema.triggers WHERE trigger_schema='${DB_NAME}' ORDER BY trigger_name;" \
  > "$OUT/triggers.tsv"
echo "      触发器 $(wc -l < "$OUT/triggers.tsv")"

# ---------------------------------------------------------------- 3) 附件清单
echo "[3/5] 附件 sha256 清单"
( cd "$ATTACH_ROOT" && find . -type f | sed 's|^\./||' | sort | xargs -r sha256sum ) > "$OUT/attachments.sha256"
echo "      文件 $(wc -l < "$OUT/attachments.sha256")"

# ---------------------------------------------------------------- 4) 附件打包
echo "[4/5] 附件打包"
tar -czf "$OUT/attachments.tar.gz" -C "$ATTACH_ROOT" . || { echo "[FAIL] tar 失败" >&2; exit 1; }
echo "      $(wc -c < "$OUT/attachments.tar.gz") bytes"

# ---------------------------------------------------------------- 5) 总校验
# 注意顺序：meta.txt 必须先写完再算校验和，否则 SHA256SUMS 必然与自身不符（曾因此在 T-P320 前置卡住）
cat >> "$OUT/meta.txt" <<EOF
finished_at=$(date -Iseconds)
db_sql_bytes=$(wc -c < "$OUT/db.sql" | tr -d ' ')
attachments_bytes=$(wc -c < "$OUT/attachments.tar.gz" | tr -d ' ')
EOF

echo "[5/5] 生成 SHA256SUMS 并立即校验"
( cd "$OUT" && sha256sum db.sql attachments.tar.gz attachments.sha256 meta.txt table-rows.tsv triggers.tsv > SHA256SUMS )
# 清单不含自身；生成后立刻全量校验，任何缺失/不匹配都视为备份失败
( cd "$OUT" && sha256sum -c SHA256SUMS > /dev/null 2>&1 ) \
  || { echo "[FAIL] 备份自校验失败（SHA256SUMS 不匹配）" >&2; exit 1; }
echo "      SHA256SUMS $(wc -l < "$OUT/SHA256SUMS") 项，校验通过"

echo
echo "== 完成 =="
cat "$OUT/meta.txt"
echo
echo "校验：cd $OUT && sha256sum -c SHA256SUMS"
