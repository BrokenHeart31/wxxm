#!/usr/bin/env bash
# 清理 E2E 残留数据（只针对 wxxm_test 中由 Playwright 用例创建的数据）
#
# 背景：E2E 的 `createOrder` 会以 `E2E 客户 {suffix}` 建真实客户/设备/工单，
# 跑得越多演示库里的"演示单"占比越低（2026-11-02 实测 481/492）。本脚本按**客户名前缀**
# 精确圈定这批数据，不做按时间/按 id 区间的模糊删除，也不碰种子演示单。
#
# 用法：
#   bash scripts/cleanup-e2e-data.sh              # 只统计（默认，不删任何东西）
#   WXXM_CONFIRM_CLEANUP=yes bash scripts/cleanup-e2e-data.sh --apply
#
# 安全闸门（任一不满足即退出）：
#   1. 库名**硬编码** wxxm_test，脚本不接受库名参数；执行前打印 DATABASE() 与 CURRENT_USER()
#   2. 需要 --apply 且 WXXM_CONFIRM_CLEANUP=yes 同时成立才执行删除
#   3. 全流程单事务：中途失败整体回滚
#   4. 只删 customer.name LIKE 'E2E 客户 %' 及其级联对象
#
# 实现说明：MySQL 的临时表在同一条语句里不能被引用两次（ERROR 1137），
# 因此全部改用 `DELETE ... JOIN` / `SELECT ... JOIN` 的单引用写法，不建临时表。
#
# 注意：idempotency_record 不按工单关联（键是请求 id），本脚本不删，不影响业务数据。
set -eo pipefail

cd "$(dirname "$0")/.."
if [ -f _logs/env-local.sh ]; then . _logs/env-local.sh; fi
set -u

: "${DB_PASSWORD:?需要 DB_PASSWORD（见 docs/design/19-local-runbook.md）}"
MYSQL="${MYSQL_BIN:-mysql}"

TARGET_DB="wxxm_test"
SCOPE="c.name LIKE 'E2E 客户 %'"

APPLY=0
for arg in "$@"; do
  case "$arg" in
    --apply) APPLY=1 ;;
    --help|-h) sed -n '2,20p' "$0"; exit 0 ;;
    *) echo "未知参数：$arg（只支持 --apply）" >&2; exit 2 ;;
  esac
done

mysql_run() {
  MYSQL_PWD="$DB_PASSWORD" "$MYSQL" -u "${WXXM_DB_USER:-root}" \
    -h "${WXXM_DB_HOST:-127.0.0.1}" -P "${WXXM_DB_PORT:-3306}" -D "$TARGET_DB" \
    --default-character-set=utf8mb4 -N -B "$@"
}

CONN="$(mysql_run -e 'SELECT DATABASE(), CURRENT_USER();' 2>/dev/null || true)"
DB_NAME="${CONN%%$'\t'*}"
if [ "$DB_NAME" != "$TARGET_DB" ]; then
  echo "拒绝执行：连接后的默认库为 '${DB_NAME:-<空>}'，期望 '$TARGET_DB'" >&2
  exit 1
fi
echo "连接身份：${CONN}（库名已核对为 $TARGET_DB）"

if [ "$APPLY" -eq 1 ] && [ "${WXXM_CONFIRM_CLEANUP:-}" != "yes" ]; then
  echo "拒绝执行：--apply 需要同时设置 WXXM_CONFIRM_CLEANUP=yes（防止误删）" >&2
  exit 1
fi

COUNT_SQL=$(cat <<EOF
SELECT 'customer', COUNT(*) FROM customer c WHERE $SCOPE
UNION ALL SELECT 'device', COUNT(*) FROM device d JOIN customer c ON c.id = d.customer_id WHERE $SCOPE
UNION ALL SELECT 'repair_order', COUNT(*) FROM repair_order o JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
UNION ALL SELECT 'order_status_log', COUNT(*) FROM order_status_log l JOIN repair_order o ON o.id = l.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
UNION ALL SELECT 'diagnosis_revision', COUNT(*) FROM diagnosis_revision r JOIN repair_order o ON o.id = r.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
UNION ALL SELECT 'quote_version', COUNT(*) FROM quote_version q JOIN repair_order o ON o.id = q.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
UNION ALL SELECT 'qc_check', COUNT(*) FROM qc_check qc JOIN repair_order o ON o.id = qc.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
UNION ALL SELECT 'report_version', COUNT(*) FROM report_version rv JOIN repair_order o ON o.id = rv.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
UNION ALL SELECT 'part_usage', COUNT(*) FROM part_usage pu JOIN repair_order o ON o.id = pu.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
UNION ALL SELECT 'part_stock_txn', COUNT(*) FROM part_stock_txn t JOIN repair_order o ON o.id = t.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
UNION ALL SELECT 'after_sales_case', COUNT(*) FROM after_sales_case ac JOIN repair_order o ON o.id = ac.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
UNION ALL SELECT 'attachment', (
  SELECT COUNT(*) FROM attachment a JOIN repair_order o ON a.biz_type IN (1,3) AND a.biz_id = o.id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
) + (
  SELECT COUNT(*) FROM attachment a JOIN diagnosis_revision r ON r.id = a.biz_id AND a.biz_type = 1 JOIN repair_order o ON o.id = r.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
) + (
  SELECT COUNT(*) FROM attachment a JOIN qc_check qc ON qc.id = a.biz_id AND a.biz_type = 2 JOIN repair_order o ON o.id = qc.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
) + (
  SELECT COUNT(*) FROM attachment a JOIN after_sales_case ac ON ac.id = a.biz_id AND a.biz_type = 4 JOIN repair_order o ON o.id = ac.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE
);
EOF
)

DELETE_SQL=$(cat <<EOF
START TRANSACTION;
DELETE qi FROM qc_item qi JOIN qc_check qc ON qc.id = qi.qc_check_id JOIN repair_order o ON o.id = qc.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE qc FROM qc_check qc JOIN repair_order o ON o.id = qc.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE qv FROM quote_version qv JOIN repair_order o ON o.id = qv.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE rv FROM report_version rv JOIN repair_order o ON o.id = rv.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE r FROM diagnosis_revision r JOIN repair_order o ON o.id = r.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE l FROM order_status_log l JOIN repair_order o ON o.id = l.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE pu FROM part_usage pu JOIN repair_order o ON o.id = pu.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE t FROM part_stock_txn t JOIN repair_order o ON o.id = t.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE ac FROM after_sales_case ac JOIN repair_order o ON o.id = ac.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE ar FROM approval_record ar JOIN repair_order o ON ar.biz_type IN (1,4) AND ar.biz_id = o.id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE a FROM attachment a JOIN repair_order o ON a.biz_type IN (1,3) AND a.biz_id = o.id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE a FROM attachment a JOIN diagnosis_revision r ON r.id = a.biz_id AND a.biz_type = 1 JOIN repair_order o ON o.id = r.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE a FROM attachment a JOIN qc_check qc ON qc.id = a.biz_id AND a.biz_type = 2 JOIN repair_order o ON o.id = qc.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE a FROM attachment a JOIN after_sales_case ac ON ac.id = a.biz_id AND a.biz_type = 4 JOIN repair_order o ON o.id = ac.order_id JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE o FROM repair_order o JOIN customer c ON c.id = o.customer_id WHERE $SCOPE;
DELETE d FROM device d JOIN customer c ON c.id = d.customer_id WHERE $SCOPE AND NOT EXISTS (SELECT 1 FROM repair_order o WHERE o.device_id = d.id);
DELETE c FROM customer c WHERE c.name LIKE 'E2E 客户 %';
COMMIT;
EOF
)

if [ "$APPLY" -eq 0 ]; then
  echo "== 只统计，不删除（加 --apply 且 WXXM_CONFIRM_CLEANUP=yes 才执行） =="
  echo "$COUNT_SQL" | mysql_run | column -t -s $'\t'
  echo
  echo "以上为将被删除的行数（未执行）。确认无误后："
  echo "  WXXM_CONFIRM_CLEANUP=yes bash scripts/cleanup-e2e-data.sh --apply"
  exit 0
fi

echo "== 执行清理（单事务） =="
echo "$DELETE_SQL" | mysql_run
echo "== 清理后剩余 =="
echo "$COUNT_SQL" | mysql_run | column -t -s $'\t'
echo
echo "提示：附件文件仍在 attachment.root（默认 backend/_data/attachments），"
echo "本脚本只删元数据、未删磁盘文件；回收空间需按 storage_key 清单人工清理（见 R51）。"
