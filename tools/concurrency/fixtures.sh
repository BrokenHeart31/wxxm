#!/usr/bin/env bash
# =============================================================================
# fixtures.sh —— Round-4 双实例并发验收的**测试数据夹具**（只操作隔离库）
#
# 用法（先 source _logs/env-local.sh）：
#   bash tools/concurrency/fixtures.sh reset
#   bash tools/concurrency/fixtures.sh seed-devices 30 R4S1
#   bash tools/concurrency/fixtures.sh seed-branch BR2 城东网点
#   bash tools/concurrency/fixtures.sh set-status R4S5-001 70
#   bash tools/concurrency/fixtures.sh verify R4
#
# 边界：库名硬断言为 wxxm_it_* / wxxm_e2e_*；SQL 只碰本脚本自己建的 R4 前缀数据。
# 说明：这些夹具是**测试前置数据**，不是业务代码路径；被测行为仍全部经 HTTP 接口。
# =============================================================================
set -euo pipefail

DB_NAME="${WXXM_DB_NAME:-wxxm_it_r4conc}"
case "${DB_NAME}" in
  wxxm_it_*|wxxm_e2e_*) ;;
  *) echo "[ABORT] 拒绝执行：DB=${DB_NAME} 不是隔离库" >&2; exit 1 ;;
esac
: "${DB_PASSWORD:?需要管理员口令 DB_PASSWORD}"
MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"

sql() { MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" -u root -h 127.0.0.1 --default-character-set=utf8mb4 "${DB_NAME}" -N -B -e "$1"; }

CMD="${1:-}"
case "${CMD}" in
  reset)
    sql "
      DELETE l FROM order_status_log l JOIN repair_order o ON o.id=l.order_id
        JOIN device d ON d.id=o.device_id WHERE d.sn LIKE 'R4%';
      DELETE o FROM repair_order o JOIN device d ON d.id=o.device_id WHERE d.sn LIKE 'R4%';
      DELETE FROM idempotency_record WHERE idem_key LIKE 'r4-%';
      DELETE FROM device WHERE sn LIKE 'R4%';
      DELETE FROM customer WHERE name LIKE 'R4客户%';
      SELECT 'reset done';"
    ;;
  seed-devices)
    N="${2:?need count}"; P="${3:?need prefix}"
    # 客户只建一次（uk_customer_phone(phone,type) 唯一），后续设备复用同一客户
    sql "
      INSERT INTO customer (name, phone, type, remark, created_by, updated_by)
      SELECT 'R4客户A', '13900000001', 1, 'round4 fixture', 'r4-fixture', 'r4-fixture'
      WHERE NOT EXISTS (SELECT 1 FROM customer WHERE name='R4客户A');
      SET @cid = (SELECT id FROM customer WHERE name='R4客户A' AND deleted_at IS NULL LIMIT 1);
      INSERT INTO device (customer_id, brand, model, sn, purchase_channel, warranty_months, created_by, updated_by)
      SELECT @cid, 'Apple', 'iPad Pro 11', CONCAT('${P}-', LPAD(n,3,'0')), '直营店', 24, 'r4-fixture', 'r4-fixture'
      FROM (SELECT 1 n UNION SELECT 2 UNION SELECT 3 UNION SELECT 4 UNION SELECT 5
            UNION SELECT 6 UNION SELECT 7 UNION SELECT 8 UNION SELECT 9 UNION SELECT 10) t
      WHERE n <= ${N}
        AND NOT EXISTS (SELECT 1 FROM device d2 WHERE d2.sn = CONCAT('${P}-', LPAD(n,3,'0')));
      SELECT CONCAT('seeded ', COUNT(*), ' devices for ${P}') FROM device WHERE sn LIKE '${P}-%';"
    # 超过 10 台时按 10 台一批补齐
    if [ "${N}" -gt 10 ]; then
      for start in $(seq 11 "${N}"); do
        sql "INSERT INTO device (customer_id, brand, model, sn, purchase_channel, warranty_months, created_by, updated_by)
             SELECT id, 'Apple', 'iPad Pro 11', CONCAT('${P}-', LPAD(${start},3,'0')), '直营店', 24, 'r4-fixture', 'r4-fixture'
             FROM customer
             WHERE name='R4客户A'
               AND NOT EXISTS (SELECT 1 FROM device d WHERE d.sn = CONCAT('${P}-', LPAD(${start},3,'0')))
             LIMIT 1;"
      done
      sql "SELECT CONCAT('seeded total ', COUNT(*)) FROM device WHERE sn LIKE '${P}-%';"
    fi
    ;;
  seed-branch)
    CODE="${2:?need code}"; NAME="${3:?need name}"
    sql "
      INSERT INTO branch (code, name, parent_id, status, created_by, updated_by)
      SELECT '${CODE}', '${NAME}', NULL, 1, 'r4-fixture', 'r4-fixture'
      WHERE NOT EXISTS (SELECT 1 FROM branch WHERE code='${CODE}');
      SELECT id, code, name FROM branch WHERE code='${CODE}';"
    ;;
  seed-user)
    # 参数：用户名 真实名 角色码 网点码
    U="${2:?user}"; RN="${3:?realname}"; ROLE="${4:?role}"; BR="${5:?branch}"
    sql "
      INSERT INTO sys_user (username, password_hash, real_name, branch_id, status, auth_version, created_by, updated_by)
      SELECT '${U}', '\$2a\$10\$abcdefghijklmnopqrstuv', '${RN}',
             (SELECT id FROM branch WHERE code='${BR}' LIMIT 1), 1, 0, 'r4-fixture', 'r4-fixture'
      WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username='${U}');
      INSERT INTO sys_user_role (user_id, role_id)
      SELECT u.id, r.id FROM sys_user u JOIN sys_role r ON r.code='${ROLE}'
      WHERE u.username='${U}' AND NOT EXISTS (SELECT 1 FROM sys_user_role ur WHERE ur.user_id=u.id AND ur.role_id=r.id);
      SELECT u.id,u.username,u.branch_id,r.code FROM sys_user u JOIN sys_user_role ur ON ur.user_id=u.id JOIN sys_role r ON r.id=ur.role_id WHERE u.username='${U}';"
    ;;
  set-status)
    SN="${2:?sn}"; ST="${3:?status}"
    if [ "${ST}" = '70' ]; then
      # 70 已交付必须同时满足 ck_ro_delivered / ck_ro_warranty_end（V3 的检查约束），
      # 否则夹具会被 DB 拒绝——这正是"状态不是随便改的"的证据。
      sql "UPDATE repair_order o JOIN device d ON d.id=o.device_id
              SET o.status=70, o.delivered_at=NOW(3), o.receiver_name='R4签收人',
                  o.receiver_phone='13900000002', o.paid_amount=0.00,
                  o.warranty_end_at=DATE_ADD(NOW(3), INTERVAL 12 MONTH), o.updated_by='r4-fixture'
            WHERE d.sn='${SN}' AND o.status NOT IN (70,80);"
    else
      sql "UPDATE repair_order o JOIN device d ON d.id=o.device_id SET o.status=${ST}, o.updated_by='r4-fixture'
           WHERE d.sn='${SN}' AND o.status NOT IN (70,80);"
    fi
    sql "SELECT o.id,o.order_no,o.status FROM repair_order o JOIN device d ON d.id=o.device_id WHERE d.sn='${SN}';"
    ;;
  verify)
    P="${2:-R4}"
    sql "
      SELECT d.sn, COUNT(o.id) AS orders, SUM(o.status NOT IN (70,80)) AS active,
             GROUP_CONCAT(CONCAT(o.id,':',o.status) ORDER BY o.id) AS detail
        FROM device d LEFT JOIN repair_order o ON o.device_id=d.id
       WHERE d.sn LIKE '${P}%' GROUP BY d.sn ORDER BY d.sn;"
    ;;
  lock)
    # 模拟"A 持有设备锁"：事务内 SELECT ... FOR UPDATE，持锁 N 秒
    SN="${2:?sn}"; SECS="${3:-2}"
    sql "SET SESSION innodb_lock_wait_timeout=30;
         START TRANSACTION;
         SELECT id INTO @d FROM device WHERE sn='${SN}' FOR UPDATE;
         SELECT SLEEP(${SECS});
         COMMIT;
         SELECT 'lock released';"
    ;;
  *)
    echo "用法: fixtures.sh {reset|seed-devices N PREFIX|seed-branch CODE NAME|seed-user U NAME ROLE BRANCH|set-status SN ST|verify [PREFIX]|lock SN SECS}" >&2
    exit 2
    ;;
esac
