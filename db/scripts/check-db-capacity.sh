#!/usr/bin/env bash
# =============================================================================
# check-db-capacity.sh —— 核对 MySQL 缓冲池是否覆盖知识库工作集
#
# 背景（R74 压测结论）：kb_chunk 的体积一旦超过 innodb_buffer_pool_size，检索会从
# 内存级退化到磁盘级——实测 50k 片段时 1.49 s → 2.04 s（P95 1.69 s → 3.07 s），
# 而默认安装的 128 MB 连 1/3 都不到。这个脚本把"配没配对"变成一条可执行断言。
#
# 用法：
#   bash db/scripts/check-db-capacity.sh [库名]
#   默认库名 wxxm_test；口令沿用 _logs/env.sh 的 DB_PASSWORD（管理员只读查询）
#
# 退出码：0 = 达标；1 = 不达标（缓冲池明显小于工作集）；2 = 无法连接/参数错误
# =============================================================================
set -uo pipefail

SCHEMA="${1:-wxxm_test}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

# shellcheck source=/dev/null
if [ -f "${REPO_ROOT}/_logs/env-local.sh" ]; then . "${REPO_ROOT}/_logs/env-local.sh"; fi
MYSQL_BIN="${MYSQL_BIN:-mysql.exe}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-3306}"
: "${DB_PASSWORD:?缺少 DB_PASSWORD（管理员口令，仅用于只读统计）}"

q() { MYSQL_PWD="${DB_PASSWORD}" "${MYSQL_BIN}" -h "${DB_HOST}" -P "${DB_PORT}" -u root -N -B -e "$1" 2>&1; }

if ! q "SELECT 1" >/dev/null; then
  echo "[FAIL] 连不上 MySQL（${DB_HOST}:${DB_PORT}）" >&2
  exit 2
fi

BP_MB="$(q "SELECT ROUND(@@innodb_buffer_pool_size/1024/1024)")"
CHUNK_MB="$(q "SELECT IFNULL(ROUND((data_length+index_length)/1024/1024),0)
                 FROM information_schema.TABLES
                WHERE TABLE_SCHEMA='${SCHEMA}' AND TABLE_NAME='kb_chunk'")"
DOC_MB="$(q "SELECT IFNULL(ROUND((data_length+index_length)/1024/1024),0)
               FROM information_schema.TABLES
              WHERE TABLE_SCHEMA='${SCHEMA}' AND TABLE_NAME='kb_document'")"
ROWS="$(q "SELECT IFNULL(COUNT(*),0) FROM \`${SCHEMA}\`.kb_chunk WHERE block_type IN (1,2)")"
RAM_MB="$(q "SELECT ROUND(@@innodb_buffer_pool_size/1024/1024)")"

if [ -z "${BP_MB}" ] || [ -z "${CHUNK_MB}" ]; then
  echo "[FAIL] 读取容量信息失败：${BP_MB} ${CHUNK_MB}" >&2
  exit 2
fi

WORK_MB=$(( CHUNK_MB + DOC_MB ))
[ "${WORK_MB}" -lt 1 ] && WORK_MB=1
RATIO=$(( BP_MB * 100 / WORK_MB ))

echo "=============================================================="
echo " 知识库容量核对  schema=${SCHEMA}"
echo "=============================================================="
printf " 可检索片段      : %s\n" "${ROWS}"
printf " kb_chunk 体积   : %s MB\n" "${CHUNK_MB}"
printf " kb_document 体积: %s MB\n" "${DOC_MB}"
printf " 工作集合计      : %s MB\n" "${WORK_MB}"
printf " buffer pool     : %s MB（覆盖比 %s%%）\n" "${BP_MB}" "${RATIO}"
echo "--------------------------------------------------------------"

if [ "${RATIO}" -ge 150 ]; then
  echo "[PASS] 缓冲池 ≥ 工作集 1.5 倍：检索走内存，符合 R74 的推荐配置。"
  exit 0
elif [ "${RATIO}" -ge 100 ]; then
  echo "[WARN] 缓冲池仅勉强覆盖工作集（100%~150%），并发上升后会开始换页。"
  echo "       建议：SET PERSIST innodb_buffer_pool_size = $(( WORK_MB * 2 ))M"
  exit 1
else
  echo "[FAIL] 缓冲池小于工作集（<100%）：每次检索都会从磁盘重读向量页。"
  echo "       实测影响：50k 片段时 P95 从 1.69 s 退化到 3.07 s。"
  echo "       建议：SET PERSIST innodb_buffer_pool_size = $(( WORK_MB * 2 ))M（并按机器内存上限收敛）"
  exit 1
fi
