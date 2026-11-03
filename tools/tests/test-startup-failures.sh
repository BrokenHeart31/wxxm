#!/usr/bin/env bash
# =============================================================================
# tools/tests/test-startup-failures.sh —— 启动自检的失败关闭验证（T-P308）
#
# 判定标准（三条缺一不可）：
#   ① 进程以非零退出（不是"启动后继续跑"）；
#   ② 日志给出可诊断原因（不是一句 500）；
#   ③ 日志不含数据库口令。
#
# 关于 "Started WxxmApplication"：Spring 会先把容器拉起来再执行 ApplicationRunner，
# 所以该行**出现是正常的**；关键是随后自检抛异常、进程退出非零。
# 用"出现 Started 就判失败"是错误标准（本脚本第一版就踩了这个坑）。
#
# 每条用例独立进程、随机端口（--server.port=0），不影响正在运行的服务。
#
# 用法：bash tools/tests/test-startup-failures.sh
# 可选环境变量：T308_PROBE_USER / T308_PROBE_PASSWORD / T308_PROBE_SCHEMA（错误 schema 用例）
# 退出码：0 全部符合预期；1 有不符合项
# =============================================================================
set -uo pipefail

cd "$(dirname "$0")/../.." || exit 2
set +u
[ -f _logs/env.sh ] && . _logs/env.sh
[ -f _logs/env-local.sh ] && . _logs/env-local.sh
set -u

JAR="$(ls backend/target/wxxm-backend-*.jar 2>/dev/null | head -1)"
[ -n "${JAR}" ] || { echo "[FAIL] 找不到 backend/target/*.jar，请先 mvn -DskipTests package" >&2; exit 1; }
export JAVA_HOME="${JAVA_HOME:-/d/lims-tools/jdk-21.0.12.1+1}"
JAVA="${JAVA_HOME}/bin/java"
OUT_DIR="_logs/t308"; mkdir -p "${OUT_DIR}"

PASS=0; FAIL=0

# $1=日志名；其余=额外 JVM/Spring 参数。输出 "rc 耗时"
run_case() {
  local log="$1"; shift
  local t0 t1 rc
  t0=$(date +%s)
  timeout 90 "${JAVA}" -jar "${JAR}" \
      --spring.profiles.active=dev --server.port=0 "$@" > "${OUT_DIR}/${log}" 2>&1
  rc=$?
  t1=$(date +%s)
  echo "${rc} $((t1 - t0))"
}

# $1=用例名 $2=rc $3=秒 $4=日志 $5=错误特征正则
report() {
  local name="$1" rc="$2" secs="$3" logfile="$4" pattern="$5"
  local ok=1 why=""
  [ "$rc" -eq 0 ] && { ok=0; why="期望非零退出，实际 rc=0"; }
  [ "$rc" -eq 124 ] && { ok=0; why="超时挂起(>90s)，不允许无限重试"; }
  if [ -n "${DB_PASSWORD:-}" ] && grep -qF "${DB_PASSWORD}" "${logfile}" 2>/dev/null; then
    ok=0; why="${why} 日志中出现数据库口令"
  fi
  if ! grep -qE "${pattern}" "${logfile}" 2>/dev/null; then
    ok=0; why="${why} 未看到预期错误特征 /${pattern}/"
  fi
  if [ "$ok" -eq 1 ]; then
    PASS=$((PASS+1)); printf '| %-12s | %-3s | %-4ss | ✅ 已退出且原因可诊断\n' "$name" "$rc" "$secs"
  else
    FAIL=$((FAIL+1)); printf '| %-12s | %-3s | %-4ss | ❌ %s\n' "$name" "$rc" "$secs" "$why"
  fi
  echo "      日志：${logfile}"
  echo "      关键行：$(grep -E 'IllegalStateException|Communications link|Access denied|Unknown database|APPLICATION FAILED' "${logfile}" 2>/dev/null | head -1 | cut -c1-140)"
}

echo "== T-P308 启动失败路径验证 =="
echo "  jar = ${JAR}"
printf '| %-12s | %-3s | %-4s | %s\n' "用例" "rc" "耗时" "结果"
echo "|--------------|-----|------|--------------------------------------"

# ---- 1) 错误账号
R=$(run_case "01-wrong-user.log" \
    --spring.datasource.username=wxxm_t308_no_such_user \
    --spring.datasource.password=irrelevant)
report "错误账号" "${R%% *}" "${R##* }" "${OUT_DIR}/01-wrong-user.log" \
    "Access denied|Cannot create|Failed to obtain|数据库不可用"

# ---- 2) 错误 schema（可连但不在白名单）
if [ -n "${T308_PROBE_USER:-}" ] && [ -n "${T308_PROBE_SCHEMA:-}" ]; then
  R=$(run_case "02-wrong-schema.log" \
      --spring.datasource.username="${T308_PROBE_USER}" \
      --spring.datasource.password="${T308_PROBE_PASSWORD:-}" \
      --spring.datasource.url="jdbc:mysql://127.0.0.1:3306/${T308_PROBE_SCHEMA}?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai")
  report "错误 schema" "${R%% *}" "${R##* }" "${OUT_DIR}/02-wrong-schema.log" \
      "不在允许列表|不在白名单|allowed"
else
  echo "| 错误 schema  | -   | -    | ⏭ 跳过（未提供 T308_PROBE_*）"
  FAIL=$((FAIL+1))
fi

# ---- 3) 数据库断连（未监听端口）
R=$(run_case "03-db-down.log" \
    --spring.datasource.url="jdbc:mysql://127.0.0.1:3999/wxxm_test?connectTimeout=3000&socketTimeout=3000&useSSL=false")
report "数据库断连" "${R%% *}" "${R##* }" "${OUT_DIR}/03-db-down.log" \
    "Communications link|Connection refused|数据库不可用|Cannot create"

echo
echo "== 汇总：通过 ${PASS}，失败 ${FAIL} =="
[ "$FAIL" -eq 0 ] || exit 1
