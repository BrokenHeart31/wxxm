#!/usr/bin/env bash
# =============================================================================
# t320-business-verify.sh —— 七个真实触发器的业务验证（隔离 schema + 最小权限 + 锁定 DEFINER）
#
# 前置（由调用方完成）：
#   - 隔离 schema 已建、已导入结构与数据、7 个触发器已由迁移身份创建
#   - 迁移账号已缩到最小表级权限并 ACCOUNT LOCK
#   - 应用账号对隔离 schema 有 4 项 DML
#
# 被测组合：**应用身份发 SQL → 触发器以锁定的迁移身份执行**
# 每个触发器跑两条：正常路径（应成功）+ 拒绝路径（应 45000）
#
# 用法：bash tools/t320-business-verify.sh <schema> <app_user> <app_pass>
# =============================================================================
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2
set +u
[ -f _logs/env-local.sh ] && . _logs/env-local.sh
set -u

: "${DB_PASSWORD:?需要管理员口令（DB_PASSWORD）}"
SCHEMA="${1:?缺少 schema}"
APP_U="${2:?缺少 app 账号}"
APP_P="${3:?缺少 app 口令}"

MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
H=127.0.0.1; P=3306

adm() { MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h "$H" -P "$P" --default-character-set=utf8mb4 -N -B -D "$SCHEMA" "$@"; }
appq() { MYSQL_PWD="$APP_P" "$MYSQL_BIN" -u "$APP_U" -h "$H" -P "$P" --default-character-set=utf8mb4 -N -B -D "$SCHEMA" -e "$1" 2>&1; }

PASS=0; FAIL=0
# $1=编号 $2=说明 $3=期望(OK|DENY) $4=SQL
check() {
  local id="$1" desc="$2" expect="$3" sql="$4" out rc
  out="$(appq "$sql")"; rc=$?
  local verdict
  if [ "$expect" = "OK" ]; then
    [ $rc -eq 0 ] && verdict="✅ 成功(rc=0)" || verdict="❌ 期望成功却失败 rc=${rc} ${out:0:70}"
  else
    if [ $rc -ne 0 ] && echo "$out" | grep -q "45000"; then
      verdict="✅ 被拒(45000)"
    else
      verdict="❌ 期望 45000 却得到 rc=${rc} ${out:0:70}"
    fi
  fi
  if echo "$verdict" | grep -q "✅"; then PASS=$((PASS+1)); else FAIL=$((FAIL+1)); fi
  printf '| %-4s | %-34s | %-4s | %s\n' "$id" "$desc" "$expect" "$verdict"
}

echo "== 七个触发器业务验证 =="
echo "  schema = ${SCHEMA}"
echo "  应用身份 = $(MYSQL_PWD="$APP_P" "$MYSQL_BIN" -u "$APP_U" -h "$H" -P "$P" -N -B -e 'SELECT CURRENT_USER();')"
echo "  DEFINER = $(adm -e "SELECT DISTINCT definer FROM information_schema.triggers WHERE trigger_schema='$SCHEMA';" | tr -d '\r')"
echo
printf '| %-4s | %-34s | %-4s | %s\n' "编号" "场景" "期望" "结果"
echo "|------|------------------------------------|------|----------------------------------------"

# ---- V1 trg_after_sales_case_bu（已结案 status=4 冻结关键列）
V1B=$(adm -e "SELECT id FROM after_sales_case WHERE status=4 LIMIT 1;" | tr -d '\r')
V1A=$(adm -e "SELECT id FROM after_sales_case WHERE status=1 LIMIT 1;" | tr -d '\r')
check V1a "已结案(4) 改 case_no → 拒绝" DENY \
  "UPDATE after_sales_case SET case_no='T320-X' WHERE id=${V1B};"
check V1b "未结案(1) 改 case_no → 允许" OK \
  "UPDATE after_sales_case SET case_no=CONCAT(case_no,'') WHERE id=${V1A};"

# ---- V2 trg_qc_check_bu（合格时不得存在 conclusion=3）
# 构造：给一条 result=2 的检查插一条不合格项
QCF=$(adm -e "SELECT id FROM qc_check WHERE result=2 LIMIT 1;" | tr -d '\r')
adm -e "INSERT INTO qc_item (qc_check_id, check_code, check_name, expected, actual, conclusion, created_by, created_at, updated_by, updated_at)
        VALUES (${QCF}, 'T320', 'T320 构造的不合格项', 'ok', 'bad', 3, 'system', NOW(3), 'system', NOW(3));" >/dev/null 2>&1
check V2a "存在不合格项时判合格 → 拒绝" DENY \
  "UPDATE qc_check SET result=1 WHERE id=${QCF};"
QCOK=$(adm -e "SELECT c.id FROM qc_check c WHERE c.result=2 AND NOT EXISTS (SELECT 1 FROM qc_item i WHERE i.qc_check_id=c.id AND i.conclusion=3) LIMIT 1;" | tr -d '\r')
check V2b "无不合格项时改 remark → 允许" OK \
  "UPDATE qc_check SET remark='T320 probe' WHERE id=${QCOK};"

# ---- V3 trg_quote_item_bu（父非草稿时明细冻结）
QI_L=$(adm -e "SELECT i.id FROM quote_item i JOIN quote_version v ON v.id=i.quote_version_id WHERE v.status<>1 LIMIT 1;" | tr -d '\r')
QI_D=$(adm -e "SELECT i.id FROM quote_item i JOIN quote_version v ON v.id=i.quote_version_id WHERE v.status=1 LIMIT 1;" | tr -d '\r')
check V3a "父非草稿 改明细 → 拒绝" DENY \
  "UPDATE quote_item SET qty=qty+1 WHERE id=${QI_L};"
check V3b "父草稿 改明细 → 允许" OK \
  "UPDATE quote_item SET qty=qty WHERE id=${QI_D};"

# ---- V4 trg_quote_item_bd（父非草稿时不可删）
check V4a "父非草稿 删明细 → 拒绝" DENY \
  "DELETE FROM quote_item WHERE id=${QI_L};"
check V4b "父草稿 删明细 → 允许" OK \
  "DELETE FROM quote_item WHERE id=${QI_D};"

# ---- V5 trg_quote_version_bu（非草稿内容冻结）
QV_D=$(adm -e "SELECT id FROM quote_version WHERE status=1 LIMIT 1;" | tr -d '\r')
QV_L=$(adm -e "SELECT id FROM quote_version WHERE status=3 LIMIT 1;" | tr -d '\r')
check V5a "非草稿 改金额 → 拒绝" DENY \
  "UPDATE quote_version SET amount_net=amount_net+1 WHERE id=${QV_L};"
check V5b "草稿 改状态为自身 → 允许" OK \
  "UPDATE quote_version SET status=status WHERE id=${QV_D};"

# ---- V6 trg_report_version_bu（已签发内容冻结）
RV_D=$(adm -e "SELECT id FROM report_version WHERE status=1 LIMIT 1;" | tr -d '\r')
RV_I=$(adm -e "SELECT id FROM report_version WHERE status<>1 LIMIT 1;" | tr -d '\r')
check V6a "已签发 改 content_hash → 拒绝" DENY \
  "UPDATE report_version SET content_hash='tampered' WHERE id=${RV_I};"
check V6b "草稿 改状态为自身 → 允许" OK \
  "UPDATE report_version SET status=status WHERE id=${RV_D};"

# ---- V7 trg_report_version_bd（已签发不可删）
check V7a "已签发 删除 → 拒绝" DENY \
  "DELETE FROM report_version WHERE id=${RV_I};"
check V7b "草稿 删除 → 允许" OK \
  "DELETE FROM report_version WHERE id=${RV_D};"

echo
echo "== 汇总：通过 ${PASS}，失败 ${FAIL} =="
[ "$FAIL" -eq 0 ] || exit 1
