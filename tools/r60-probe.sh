#!/usr/bin/env bash
# =============================================================================
# r60-probe.sh —— R60 触发器 DEFINER 隔离实验（**只在新建隔离 schema/账号上**）
#
# 回答四个问题（用真实 MySQL 8.0.44，不靠记忆）：
#   ① 方案 B（migrator 建 + 缩权 + 锁定）可行吗？
#   ② 方案 C（专用 trigger 账号自建）可行吗？最小权限是什么？
#   ③ ACCOUNT LOCK / 改密 / REVOKE / RENAME / DROP 对触发器执行的真实影响？
#   ④ 缩权或锁定失败时，会不会"静默成功"？
#
# 实现要点（踩过的坑）：
#   触发器体是 `BEGIN … END`，不能用 mysql `-e` 传（内部分号会被当语句结束，得 1064）。
#   必须用 heredoc + `DELIMITER`，走批处理模式。
#
# 安全边界：只动 `wxxm_r60_probe` 与 `wxxm_r60_*`；不碰 wxxm / wxxm_test / lims，
#          不改 root / wxxm_migrator / wxxm_app。可重复执行。
#
# 用法：bash tools/r60-probe.sh 2>&1 | tee _logs/r60-probe.log
# =============================================================================
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2
set +u
[ -f _logs/env-local.sh ] && . _logs/env-local.sh
set -u

: "${DB_PASSWORD:?需要管理员口令（DB_PASSWORD）}"

MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
H=127.0.0.1; P=3306
DB='wxxm_r60_probe'
U_MIG='wxxm_r60_mig'; U_TRG='wxxm_r60_trg'; U_TRG2='wxxm_r60_trg2'; U_APP='wxxm_r60_app'
PW_MIG='ProbeMig#2026x'; PW_TRG='ProbeTrg#2026x'; PW_TRG2='ProbeTrg#2026y'; PW_APP='ProbeApp#2026x'

adm() { MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h "$H" -P "$P" --default-character-set=utf8mb4 -N -B "$@"; }
as_() { local u="$1" p="$2"; shift 2; MYSQL_PWD="$p" "$MYSQL_BIN" -u "$u" -h "$H" -P "$P" --default-character-set=utf8mb4 -N -B "$@"; }
step() { echo; echo "===== $* ====="; }
definer_of() { adm -e "SELECT DEFINER FROM information_schema.triggers WHERE trigger_schema='${DB}' AND trigger_name='trg_t_bu';" | tr -d '\r'; }

# 用指定账号建触发器（heredoc + DELIMITER：唯一可靠的方式）
build_trigger() {
  local u="$1" p="$2"
  MYSQL_PWD="$p" "$MYSQL_BIN" -u "$u" -h "$H" -P "$P" --default-character-set=utf8mb4 -D "$DB" 2>&1 <<'SQL'
DROP TRIGGER IF EXISTS trg_t_bu;
DELIMITER //
CREATE TRIGGER trg_t_bu BEFORE UPDATE ON t FOR EACH ROW
BEGIN
  IF NEW.v < OLD.v THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'no downgrade';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM audit_log WHERE note = 'allow') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit gate closed';
  END IF;
END//
DELIMITER ;
SQL
}

# 让 app 账号跑两次更新：合法（应成功）+ 非法降级（应 45000）
probe_app() {
  local label="$1" ok bad
  ok=$(as_ "$U_APP" "$PW_APP" -D "$DB" -e "UPDATE t SET v=20 WHERE id=1;" 2>&1); local r1=$?
  bad=$(as_ "$U_APP" "$PW_APP" -D "$DB" -e "UPDATE t SET v=5 WHERE id=1;" 2>&1); local r2=$?
  printf '  [%-14s] 合法 rc=%s | 降级 rc=%s %s\n' "$label" "$r1" "$r2" "$(echo "$bad" | head -1 | cut -c1-70)"
}

echo "== R60 隔离实验（真实 MySQL） =="
echo "server : $(adm -e 'SELECT VERSION();' | tr -d '\r')"
echo "admin  : $(adm -e 'SELECT CURRENT_USER();' | tr -d '\r')"

# ---------------------------------------------------------------- 0 准备
step "0. 重建隔离对象"
adm -e "DROP DATABASE IF EXISTS \`${DB}\`;" >/dev/null 2>&1 || true
for u in "$U_MIG" "$U_TRG" "$U_TRG2" "$U_APP"; do
  adm -e "DROP USER IF EXISTS '${u}'@'localhost';" >/dev/null 2>&1 || true
done
adm -e "CREATE DATABASE \`${DB}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
adm -e "CREATE TABLE \`${DB}\`.t (id INT PRIMARY KEY, v INT NOT NULL, note VARCHAR(50));
        CREATE TABLE \`${DB}\`.audit_log (id INT AUTO_INCREMENT PRIMARY KEY, note VARCHAR(50));
        INSERT INTO \`${DB}\`.audit_log(note) VALUES ('allow');
        INSERT INTO \`${DB}\`.t VALUES (1,10,'seed');"
adm -e "CREATE USER '${U_MIG}'@'localhost' IDENTIFIED BY '${PW_MIG}';
        CREATE USER '${U_TRG}'@'localhost' IDENTIFIED BY '${PW_TRG}';
        CREATE USER '${U_APP}'@'localhost' IDENTIFIED BY '${PW_APP}';"
adm -e "GRANT SELECT,UPDATE ON \`${DB}\`.* TO '${U_APP}'@'localhost';"
echo "  schema=${DB}；账号=${U_MIG}/${U_TRG}/${U_APP}"

# ---------------------------------------------------------------- B
step "B. 方案 B：migrator 建 → 缩权 → 锁定"
adm -e "GRANT SELECT,INSERT,UPDATE,DELETE,CREATE,INDEX,CREATE TEMPORARY TABLES,TRIGGER ON \`${DB}\`.* TO '${U_MIG}'@'localhost';"
BUILD_B="$(build_trigger "$U_MIG" "$PW_MIG")"
echo "  建触发器：${BUILD_B:-OK}"; echo "  DEFINER = $(definer_of)"
probe_app "B-缩权前"

step "B2. 缩到最小（仅 SELECT(audit_log) + TRIGGER(t)）"
adm -e "REVOKE ALL PRIVILEGES, GRANT OPTION FROM '${U_MIG}'@'localhost';"
adm -e "GRANT SELECT ON \`${DB}\`.audit_log TO '${U_MIG}'@'localhost';
        GRANT TRIGGER ON \`${DB}\`.t TO '${U_MIG}'@'localhost';"
probe_app "B-缩权后"

step "B3. 锁定 migrator"
adm -e "ALTER USER '${U_MIG}'@'localhost' ACCOUNT LOCK;"
echo "  登录尝试：$(as_ "$U_MIG" "$PW_MIG" -e 'SELECT 1;' 2>&1 | head -1 | cut -c1-90)"
probe_app "B-已锁定"

step "B4. 锁定状态下执行迁移会怎样"
echo "  迁移尝试：$(as_ "$U_MIG" "$PW_MIG" -D "$DB" -e 'CREATE TABLE v10_t(id INT);' 2>&1 | head -1 | cut -c1-90)"
echo "  → 迁移**直接失败**（3118），不会静默降级；但也意味着 V10+ 必须先解锁+临时扩权"

# ---------------------------------------------------------------- C
step "C. 方案 C：专用 trigger 账号自建（不指定 DEFINER）"
adm -e "GRANT SELECT ON \`${DB}\`.audit_log TO '${U_TRG}'@'localhost';
        GRANT TRIGGER ON \`${DB}\`.t TO '${U_TRG}'@'localhost';"
BUILD_C="$(build_trigger "$U_TRG" "$PW_TRG")"
echo "  建触发器：${BUILD_C:-OK}"; echo "  DEFINER = $(definer_of)"
echo "  → 若为 ${U_TRG}@localhost：**不需要 SET_USER_ID** 就能让专用账号做 DEFINER"

step "C2. 锁定 trigger 账号"
adm -e "ALTER USER '${U_TRG}'@'localhost' ACCOUNT LOCK;"
echo "  登录尝试：$(as_ "$U_TRG" "$PW_TRG" -e 'SELECT 1;' 2>&1 | head -1 | cut -c1-90)"
probe_app "C-已锁定"

step "C3. 撤掉触发器体内必需的 SELECT"
adm -e "REVOKE SELECT ON \`${DB}\`.audit_log FROM '${U_TRG}'@'localhost';"
probe_app "C-无SELECT"
adm -e "GRANT SELECT ON \`${DB}\`.audit_log TO '${U_TRG}'@'localhost';"
probe_app "C-恢复SELECT"

step "C4. 撤掉 TRIGGER 权限（创建用，非执行用）"
adm -e "REVOKE TRIGGER ON \`${DB}\`.t FROM '${U_TRG}'@'localhost';"
probe_app "C-无TRIGGER"

# ---------------------------------------------------------------- D 行为矩阵
step "D. 账号生命周期对触发器的影响（DEFINER=$(definer_of)）"
echo "D1 改密："
adm -e "ALTER USER '${U_TRG}'@'localhost' IDENTIFIED BY '${PW_TRG2}';"
probe_app "改密后"
echo "D2 新/旧口令登录："
adm -e "ALTER USER '${U_TRG}'@'localhost' ACCOUNT UNLOCK;"
echo "  新口令：$(as_ "$U_TRG" "$PW_TRG2" -e 'SELECT 1;' 2>&1 | head -1 | cut -c1-70)"
echo "  旧口令：$(as_ "$U_TRG" "$PW_TRG" -e 'SELECT 1;' 2>&1 | head -1 | cut -c1-70)"
echo "D3 RENAME USER（被触发器引用）："
echo "  $(adm -e "RENAME USER '${U_TRG}'@'localhost' TO '${U_TRG2}'@'localhost';" 2>&1 | head -2 | tr '\n' ' ' | cut -c1-140)"
echo "D4 改名后触发器 DEFINER 是否跟着变/失效："
definer_of | sed 's/^/  DEFINER=/'
probe_app "RENAME后"
echo "D5 DROP USER（被触发器引用）："
echo "  $(adm -e "DROP USER IF EXISTS '${U_TRG}'@'localhost';" 2>&1 | head -2 | tr '\n' ' ' | cut -c1-140)"
definer_of | sed 's/^/  DEFINER=/'
probe_app "DROP后"

echo
echo "== 实验结束（实验对象保留，便于复核：${DB} / wxxm_r60_*） =="
