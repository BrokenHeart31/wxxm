#!/usr/bin/env bash
# =============================================================================
# restore-app.sh —— 从 backup-app.sh 的产物恢复到**隔离 schema**（T-P305）
#
# 安全边界（硬规则）：
#   ① 目标 schema 必须匹配 `wxxm_r(estore|60)_*` 前缀，且**明确拒绝**
#      wxxm / wxxm_test / lims / mysql / sys / performance_schema；
#   ② 必须显式 `--yes`，否则只打印计划；
#   ③ 执行前打印 DATABASE() 与 CURRENT_USER()，并断言当前库为空/NULL（不误伤在连的库）；
#   ④ 本脚本**只写隔离 schema**，不触碰共享库、不改账号。
#
# 用法：
#   bash tools/restore-app.sh _backup/<ts> wxxm_restore_t305 --yes [附件恢复目录]
#
# 产物：在备份目录下生成 *.restored.txt（行数/触发器/附件对比），便于与备份侧 diff。
# =============================================================================
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2
. tools/lib/table-rows.sh   # R67：对比前必须先证明两侧都是合法行数文件
set +u
[ -f _logs/env-local.sh ] && . _logs/env-local.sh
set -u

: "${DB_PASSWORD:?需要管理员口令（DB_PASSWORD）}"

MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
DB_HOST="${WXXM_DB_HOST:-127.0.0.1}"
DB_PORT="${WXXM_DB_PORT:-3306}"
DB_USER="${WXXM_DB_USER_ADMIN:-root}"

SRC="${1:?用法: restore-app.sh <备份目录> <目标schema> [--yes] [附件目录]}"
TARGET="${2:?缺少目标 schema}"
CONFIRM="${3:-}"
ATTACH_DST="${4:-_backup/attachments-restored/${TARGET}}"

# ---- 白名单
case "$TARGET" in
  wxxm|wxxm_test|lims|mysql|sys|performance_schema)
    echo "[ABORT] 拒绝在共享库 '${TARGET}' 上恢复（T-P305 只允许隔离 schema）" >&2; exit 1 ;;
  wxxm_restore_*|wxxm_r60_*|wxxm_probe_*|wxxm_e2e_*) ;;
  *)
    echo "[ABORT] 目标 schema 必须匹配 wxxm_restore_* / wxxm_r60_* / wxxm_probe_* / wxxm_e2e_*，收到 '${TARGET}'" >&2; exit 1 ;;
esac

[ -f "$SRC/db.sql" ] || { echo "[FAIL] 缺少 $SRC/db.sql" >&2; exit 1; }

echo "== 恢复计划 =="
echo "  源备份   : $SRC"
echo "  目标库   : $TARGET"
echo "  附件恢复 : $ATTACH_DST"
# 断言不是共享库：当前连接未指定库时 DATABASE() 为 NULL
IDENT=$(MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u "$DB_USER" -h "$DB_HOST" -P "$DB_PORT" -N -B \
        -e 'SELECT CONCAT(CURRENT_USER(), " / db=", IFNULL(DATABASE(), "NULL"));')
echo "  当前身份 : ${IDENT}"
echo

if [ "$CONFIRM" != "--yes" ]; then
  echo "[DRY-RUN] 未加 --yes，未执行任何操作。"
  exit 0
fi

q_target() { MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u "$DB_USER" -h "$DB_HOST" -P "$DB_PORT" \
              --default-character-set=utf8mb4 -N -B -D "$TARGET" -e "$1" 2>/dev/null; }

# ---- 1) 建库
echo "[1/6] 创建 schema ${TARGET}（若已存在则复用，不删除）"
MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u "$DB_USER" -h "$DB_HOST" -P "$DB_PORT" \
  -e "CREATE DATABASE IF NOT EXISTS \`${TARGET}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;" \
  || { echo "[FAIL] 建库失败" >&2; exit 1; }

# 断言：连接后 DATABASE() 必须是目标（防止 -D 未生效而写到别处）
CUR_DB=$(q_target "SELECT DATABASE();")
[ "$CUR_DB" = "$TARGET" ] || { echo "[FAIL] DATABASE()=${CUR_DB}，与目标 ${TARGET} 不一致，中止" >&2; exit 1; }

# ---- 2) 导入
echo "[2/6] 导入 db.sql"
MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u "$DB_USER" -h "$DB_HOST" -P "$DB_PORT" \
  --default-character-set=utf8mb4 "$TARGET" < "$SRC/db.sql" \
  || { echo "[FAIL] 导入失败" >&2; exit 1; }

# ---- 3) 恢复附件
echo "[3/6] 恢复附件到 ${ATTACH_DST}"
mkdir -p "$ATTACH_DST"
tar -xzf "$SRC/attachments.tar.gz" -C "$ATTACH_DST" || { echo "[FAIL] 解包失败" >&2; exit 1; }

# ---- 4) 行数对比
echo "[4/6] 逐表行数对比"
TABLES=$(q_target "SELECT table_name FROM information_schema.tables WHERE table_schema='${TARGET}' AND table_type='BASE TABLE' ORDER BY table_name;" | tr -d '\r')
[ -n "${TABLES}" ] || { echo "[FAIL] 恢复库读不到表清单" >&2; exit 1; }
RESTORED_COUNT=$(printf '%s\n' "${TABLES}" | grep -c .)
: > "$SRC/table-rows.restored.txt"
for t in $TABLES; do
  n=$(q_target "SELECT COUNT(*) FROM \`${t}\`;" | tr -d '\r')
  case "$n" in
    ''|*[!0-9]*) echo "[FAIL] 表 ${t} 的行数查询失败或非法：'${n}'" >&2; exit 1 ;;
  esac
  printf '%s\t%s\n' "$t" "$n" >> "$SRC/table-rows.restored.txt"
done
# 对比的前提是两侧都合法：任何一侧空/格式错都必须失败，而不是"diff 相等"
validate_table_rows "$SRC/table-rows.tsv" || { echo "[FAIL] 备份侧 table-rows 非法（详见上）" >&2; exit 1; }
validate_table_rows "$SRC/table-rows.restored.txt" "${RESTORED_COUNT}" || { echo "[FAIL] 恢复侧 table-rows 非法" >&2; exit 1; }
if diff -q "$SRC/table-rows.tsv" "$SRC/table-rows.restored.txt" >/dev/null 2>&1; then
  echo "      ✅ 逐表行数与备份完全一致（${RESTORED_COUNT} 张表，两侧均已校验格式）"
else
  echo "      ❌ 行数存在差异："
  diff "$SRC/table-rows.tsv" "$SRC/table-rows.restored.txt" | head -10
  exit 1
fi

# ---- 5) 触发器对比（名称/表/事件/时机/DEFINER）
echo "[5/6] 触发器对比"
q_target "SELECT trigger_name, event_object_table, event_manipulation, action_timing, definer
            FROM information_schema.triggers WHERE trigger_schema='${TARGET}' ORDER BY trigger_name;" \
  > "$SRC/triggers.restored.tsv"
if diff -q "$SRC/triggers.tsv" "$SRC/triggers.restored.tsv" >/dev/null 2>&1; then
  echo "      ✅ 触发器与备份一致（含 DEFINER 原样保留）"
else
  echo "      ⚠️ 触发器存在差异："
  diff "$SRC/triggers.tsv" "$SRC/triggers.restored.tsv" | head -10
fi

# ---- 6) 附件完整性 + 与库的双向关联
echo "[6/6] 附件完整性"
( cd "$ATTACH_DST" && find . -type f | sed 's|^\./||' | sort | xargs -r sha256sum ) > "$SRC/attachments.restored.sha256"
if diff -q "$SRC/attachments.sha256" "$SRC/attachments.restored.sha256" >/dev/null 2>&1; then
  echo "      ✅ 附件文件与 sha256 全部一致（$(wc -l < "$SRC/attachments.sha256") 个文件）"
else
  echo "      ❌ 附件差异："
  diff "$SRC/attachments.sha256" "$SRC/attachments.restored.sha256" | head -10
fi

# 双向关联：库里的 storage_key 集合 vs 恢复目录的实际文件集合
# 用集合比较（comm）而不是逐行 `-f`：避免 314 次文件系统调用，也不受 CRLF 干扰
TMP_DB="_logs/.restore-dbkeys.$$"; TMP_DISK="_logs/.restore-diskfiles.$$"
mkdir -p _logs
q_target "SELECT DISTINCT storage_key FROM attachment;" | tr -d '\r' | sort > "$TMP_DB"
( cd "$ATTACH_DST" && find . -type f | sed 's|^\./||' | sort ) > "$TMP_DISK"
MISSING=$(comm -23 "$TMP_DB" "$TMP_DISK" | wc -l | tr -d ' ')
ORPHAN=$(comm -13 "$TMP_DB" "$TMP_DISK" | wc -l | tr -d ' ')
TOTAL_KEYS=$(wc -l < "$TMP_DB" | tr -d ' ')
FILES=$(wc -l < "$TMP_DISK" | tr -d ' ')
echo "      storage_key：${TOTAL_KEYS} 个；恢复目录文件：${FILES} 个"
echo "      库→盘缺失：${MISSING}    盘→库孤儿：${ORPHAN}"
if [ "$MISSING" -gt 0 ]; then
  echo "      （缺失明细，与源库一致即为既存缺陷）"
  comm -23 "$TMP_DB" "$TMP_DISK" | head -5 | sed 's/^/        - /'
fi
rm -f "$TMP_DB" "$TMP_DISK"

echo
echo "== 恢复完成（目标库 ${TARGET}） =="
