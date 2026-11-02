#!/usr/bin/env bash
# =============================================================================
# r60-probe2.sh —— R60 第二轮隔离实验：定位「DEFINER 的最小可执行权限集」
#
# 上一轮发现（真实报错，不是推测）：
#   - 只给 `TRIGGER` + `SELECT(audit_log)` → 触发器执行报 1143 SELECT denied
#   - 撤掉 `TRIGGER` → 报 1142 TRIGGER denied（说明 TRIGGER 不只是"创建权限"）
#   → 说明"最小集"比预想大，必须用**权限阶梯**逐级实测，而不是凭直觉删。
#
# 本脚本：从"零权限"开始逐级加，记录每一级触发器能否执行，找到第一个能工作的组合。
#
# 安全：只动 wxxm_r60_probe2 与 wxxm_r60b_*；不碰共享库与既有账号。
#
# 用法：bash tools/r60-probe2.sh 2>&1 | tee _logs/r60-probe2.log
# =============================================================================
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2
set +u
[ -f _logs/env-local.sh ] && . _logs/env-local.sh
set -u

: "${DB_PASSWORD:?需要管理员口令（DB_PASSWORD）}"

MYSQL_BIN="${MYSQL_BIN:-/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe}"
H=127.0.0.1; P=3306
DB='wxxm_r60_probe2'
U_DEF='wxxm_r60b_def'      # 扮演 DEFINER
U_APP='wxxm_r60b_app'      # 扮演应用（只 UPDATE 触发表）
PW_DEF='ProbeDef#2026x'; PW_APP='ProbeApp#2026x'

adm() { MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h "$H" -P "$P" --default-character-set=utf8mb4 -N -B "$@"; }
as_() { local u="$1" p="$2"; shift 2; MYSQL_PWD="$p" "$MYSQL_BIN" -u "$u" -h "$H" -P "$P" --default-character-set=utf8mb4 -N -B "$@"; }

app_update() {  # 合法升序 +1；返回 rc；错误原文输出
  as_ "$U_APP" "$PW_APP" -D "$DB" -e "UPDATE t SET v = v + 1 WHERE id = 1;" 2>&1
}

echo "== R60 权限阶梯实验 =="
echo "server: $(adm -e 'SELECT VERSION();' | tr -d '\r')  admin: $(adm -e 'SELECT CURRENT_USER();' | tr -d '\r')"

# ---- 准备
adm -e "DROP DATABASE IF EXISTS \`${DB}\`;" >/dev/null 2>&1 || true
for u in "$U_DEF" "$U_APP"; do adm -e "DROP USER IF EXISTS '${u}'@'localhost';" >/dev/null 2>&1 || true; done
adm -e "CREATE DATABASE \`${DB}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
adm -e "CREATE TABLE \`${DB}\`.t (id INT PRIMARY KEY, v INT NOT NULL);
        CREATE TABLE \`${DB}\`.audit_log (id INT AUTO_INCREMENT PRIMARY KEY, note VARCHAR(50));
        INSERT INTO \`${DB}\`.audit_log(note) VALUES ('allow');
        INSERT INTO \`${DB}\`.t VALUES (1,10);"
adm -e "CREATE USER '${U_DEF}'@'localhost' IDENTIFIED BY '${PW_DEF}';
        CREATE USER '${U_APP}'@'localhost' IDENTIFIED BY '${PW_APP}';"
adm -e "GRANT SELECT, UPDATE ON \`${DB}\`.t TO '${U_APP}'@'localhost';"

# DEFINER 用完整权限建触发器（先保证建得出来）
adm -e "GRANT SELECT,INSERT,UPDATE,DELETE,CREATE,INDEX,CREATE TEMPORARY TABLES,TRIGGER ON \`${DB}\`.* TO '${U_DEF}'@'localhost';"
MYSQL_PWD="$PW_DEF" "$MYSQL_BIN" -u "$U_DEF" -h "$H" -P "$P" --default-character-set=utf8mb4 -D "$DB" 2>&1 <<'SQL'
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
echo "触发器 DEFINER = $(adm -e "SELECT DEFINER FROM information_schema.triggers WHERE trigger_schema='${DB}';" | tr -d '\r')"

# 撤销全部，开始逐级加
adm -e "REVOKE ALL PRIVILEGES, GRANT OPTION FROM '${U_DEF}'@'localhost';"

row() {  # $1=阶梯说明；$2=结果
  printf '| %-42s | %s\n' "$1" "$2"
}

echo
echo "== 权限阶梯（每级都实际执行一次 UPDATE） =="
row "授权组合" "触发器执行结果"

# 第 1 级：零权限
out=$(app_update); row "（零权限，基线）" "rc=$? ${out:0:60}"

# 第 2 级：只 TRIGGER(t)
adm -e "GRANT TRIGGER ON \`${DB}\`.t TO '${U_DEF}'@'localhost';"
out=$(app_update); row "+ TRIGGER(t)" "rc=$? ${out:0:60}"

# 第 3 级：+ SELECT(audit_log)
adm -e "GRANT SELECT ON \`${DB}\`.audit_log TO '${U_DEF}'@'localhost';"
out=$(app_update); row "+ SELECT(audit_log)" "rc=$? ${out:0:60}"

# 第 4 级：+ SELECT(t)
adm -e "GRANT SELECT ON \`${DB}\`.t TO '${U_DEF}'@'localhost';"
out=$(app_update); row "+ SELECT(t)" "rc=$? ${out:0:60}"

# 第 5 级：+ UPDATE(t)（若前四级仍不够）
adm -e "GRANT SELECT, UPDATE ON \`${DB}\`.t TO '${U_DEF}'@'localhost';"
out=$(app_update); row "+ UPDATE(t)" "rc=$? ${out:0:60}"

# 第 6 级：+ UPDATE(audit_log)
adm -e "GRANT UPDATE ON \`${DB}\`.audit_log TO '${U_DEF}'@'localhost';"
out=$(app_update); row "+ UPDATE(audit_log)" "rc=$? ${out:0:60}"

echo
echo "== 锁定该 DEFINER 后再执行 =="
adm -e "ALTER USER '${U_DEF}'@'localhost' ACCOUNT LOCK;"
out=$(app_update); row "ACCOUNT LOCK（权限不变）" "rc=$? ${out:0:60}"
echo "  登录尝试：$(as_ "$U_DEF" "$PW_DEF" -e 'SELECT 1;' 2>&1 | head -1 | cut -c1-80)"

echo
echo "== 最终授权 =="
adm -e "SHOW GRANTS FOR '${U_DEF}'@'localhost';" | tr -d '\r' | sed 's/^/  /'
