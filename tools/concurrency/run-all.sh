#!/usr/bin/env bash
# =============================================================================
# run-all.sh —— Round-4 / R118 双实例并发验收总控
#
# 前置：两个独立 JVM 已在 8091 / 8092 启动（tools/concurrency/instance.sh），
#       共用同一隔离库 wxxm_it_r4conc；已跑过 seed-accounts.py。
#
# 产出：_logs/r4/ 下的 JSONL（逐轮）、lock-waits.txt（锁等待采样）、run-all.log（总日志）
#
# 七个场景（对应用户要求 1.2）：
#   s1  A 创建 / B 同时创建（设备已存在，无活动单）        30 轮
#   s1b 同上但设备**不存在**（同 SN 并发建档）             10 轮
#   s2  A 持有设备行锁，B 等待                             1 次（锁 2.5s）
#   s3  A 事务回滚后 B 正常创建                           20 轮
#   s4  不同设备并发互不阻塞                              10 轮
#   s5  同设备旧单已交付(70) → 再次送修                    5 轮
#   s6  同设备旧单已取消(80) → 再次送修                    5 轮
#   s7  两个网点同时为同一设备建单                         10 轮
# =============================================================================
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "${ROOT}"
mkdir -p _logs/r4
LOG=_logs/r4/run-all.log
: > "${LOG}"

say() { echo "$*" | tee -a "${LOG}"; }
DBX="${WXXM_DB_NAME:-wxxm_it_r4conc}"
MYSQL() { MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" -u root -h 127.0.0.1 --default-character-set=utf8mb4 "${DBX}" -N -B -e "$1"; }

# --- 锁等待采样（后台跑，收到 stop 文件后退出）---
sample_locks() {
  local out=$1 stop=$2
  : > "${out}"
  while [ ! -f "${stop}" ]; do
    # sys.innodb_lock_waits 是官方视图：一行 = 一次真实的行锁等待（含等待方/阻塞方 SQL）
    MYSQL "SELECT CONCAT(NOW(3),' | wait=',wait_age,' | ',waiting_lock_mode,' <- ',blocking_lock_mode,' | locked=',locked_table,'.',IFNULL(locked_index,'-'),' | waiting_pid=',waiting_pid,' | ',LEFT(waiting_query,90),' | blocked_by_pid=',blocking_pid,' | ',LEFT(blocking_query,60)) FROM sys.innodb_lock_waits" >> "${out}" 2>/dev/null
    sleep 0.03
  done
}

say "== R4 并发验收开始 $(date '+%F %T') =="
say "库：${WXXM_DB_NAME:-wxxm_it_r4conc}  实例：8091 / 8092"

bash tools/concurrency/fixtures.sh reset | tee -a "${LOG}"

######################################## s1 / s1b / s3 / s4 / s5 / s6 / s7 数据准备
say "--- 夹具：s1 30 台已存在设备 ---"
bash tools/concurrency/fixtures.sh seed-devices 30 R4S1 | tee -a "${LOG}"
say "--- 夹具：s3 20 台 ---"
bash tools/concurrency/fixtures.sh seed-devices 20 R4S3 | tee -a "${LOG}"
say "--- 夹具：s5 5 台 / s6 5 台 / s7 10 台 ---"
bash tools/concurrency/fixtures.sh seed-devices 5 R4S5 | tee -a "${LOG}"
bash tools/concurrency/fixtures.sh seed-devices 5 R4S6 | tee -a "${LOG}"
bash tools/concurrency/fixtures.sh seed-devices 10 R4S7 | tee -a "${LOG}"
bash tools/concurrency/fixtures.sh seed-devices 1 R4S2 | tee -a "${LOG}"

######################################## s1：30 轮
say ""
say "=== s1：同设备并发建单 30 轮（设备已存在） ==="
: > _logs/r4/lock-waits-s1.txt
touch /tmp/r4-stop-s1 && rm -f /tmp/r4-stop-s1
sample_locks _logs/r4/lock-waits-s1.txt /tmp/r4-stop-s1 &
SAMPLER=$!
node tools/concurrency/r4-concurrency.mjs --scenario s1 --rounds 30 --prefix R4S1 2>&1 | tee -a "${LOG}"
touch /tmp/r4-stop-s1
wait "${SAMPLER}" 2>/dev/null

######################################## s1b：全新设备
say ""
say "=== s1b：同 SN 并发建档 + 建单 10 轮（设备不存在） ==="
node tools/concurrency/r4-concurrency.mjs --scenario s1b --rounds 10 --prefix R4S1B --out _logs/r4/conc-s1b.jsonl 2>&1 | tee -a "${LOG}"

######################################## s2：行锁等待
say ""
say "=== s2：外部会话持有设备行锁 2.5s，请求应阻塞等待 ==="
: > _logs/r4/lock-waits-s2.txt
touch /tmp/r4-stop-s2 && rm -f /tmp/r4-stop-s2
sample_locks _logs/r4/lock-waits-s2.txt /tmp/r4-stop-s2 &
SAMPLER=$!
( bash tools/concurrency/fixtures.sh lock R4S2-001 2.5 > _logs/r4/s2-lock-holder.log 2>&1 ) &
HOLDER=$!
sleep 0.6
node tools/concurrency/r4-concurrency.mjs --scenario s2 --sn R4S2-001 --out _logs/r4/conc-s2.jsonl 2>&1 | tee -a "${LOG}"
wait "${HOLDER}"
touch /tmp/r4-stop-s2
wait "${SAMPLER}" 2>/dev/null

######################################## s3：事务回滚
say ""
say "=== s3：A 事务回滚（附件越权）→ B 正常建单 20 轮 ==="
node tools/concurrency/r4-concurrency.mjs --scenario s3 --rounds 20 --prefix R4S3 --out _logs/r4/conc-s3.jsonl 2>&1 | tee -a "${LOG}"

######################################## s4：不同设备
say ""
say "=== s4：不同设备并发互不阻塞 10 轮 ==="
node tools/concurrency/r4-concurrency.mjs --scenario s4 --rounds 10 --prefix R4S4 --out _logs/r4/conc-s4.jsonl 2>&1 | tee -a "${LOG}"

######################################## s5 / s6：终态后再次送修
say ""
say "=== s5：旧单已交付(70) → 再次送修 ==="
# 每台设备先由 s1 逻辑造出一张活动单，再用夹具置为 70
node tools/concurrency/r4-concurrency.mjs --scenario s1 --rounds 5 --prefix R4S5 --out _logs/r4/conc-s5-pre.jsonl >/dev/null 2>&1
for i in 001 002 003 004 005; do bash tools/concurrency/fixtures.sh set-status "R4S5-${i}" 70 >/dev/null; done
node tools/concurrency/r4-concurrency.mjs --scenario s5 --rounds 5 --prefix R4S5 --out _logs/r4/conc-s5.jsonl 2>&1 | tee -a "${LOG}"

say ""
say "=== s6：旧单已取消(80) → 再次送修 ==="
node tools/concurrency/r4-concurrency.mjs --scenario s1 --rounds 5 --prefix R4S6 --out _logs/r4/conc-s6-pre.jsonl >/dev/null 2>&1
for i in 001 002 003 004 005; do bash tools/concurrency/fixtures.sh set-status "R4S6-${i}" 80 >/dev/null; done
node tools/concurrency/r4-concurrency.mjs --scenario s6 --rounds 5 --prefix R4S6 --out _logs/r4/conc-s6.jsonl 2>&1 | tee -a "${LOG}"

######################################## s7：跨网点
say ""
say "=== s7：两个网点同时为同一设备建单 10 轮（cs01@MAIN vs cs02@BR2） ==="
node tools/concurrency/r4-concurrency.mjs --scenario s7 --rounds 10 --prefix R4S7 --userA cs01 --userB cs02 --out _logs/r4/conc-s7.jsonl 2>&1 | tee -a "${LOG}"

######################################## 数据库终态
say ""
say "=== 数据库终态（每台设备的活动单数必须 <= 1） ==="
MYSQL "SELECT 'ACTIVE_DUP', COUNT(*) FROM (SELECT device_id FROM repair_order WHERE status NOT IN (70,80) GROUP BY device_id HAVING COUNT(*) > 1) t" | tee -a "${LOG}"
MYSQL "SELECT 'ORDERS_R4', COUNT(*), SUM(status NOT IN (70,80)) FROM repair_order o JOIN device d ON d.id=o.device_id WHERE d.sn LIKE 'R4%'" | tee -a "${LOG}"
MYSQL "SELECT 'DEVICES_R4', COUNT(*) FROM device WHERE sn LIKE 'R4%'" | tee -a "${LOG}"
MYSQL "SELECT d.sn, COUNT(o.id), SUM(o.status NOT IN (70,80)) FROM device d JOIN repair_order o ON o.device_id=d.id WHERE d.sn LIKE 'R4%' GROUP BY d.sn ORDER BY d.sn" > _logs/r4/final-per-device.tsv
say "逐设备明细：_logs/r4/final-per-device.tsv（$(wc -l < _logs/r4/final-per-device.tsv) 行）"

say ""
say "== 完成 $(date '+%F %T') =="
