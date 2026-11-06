# 环境配置手册 · 跨机器冷启动

> **读者**：换了一台电脑的人，或刚接手本项目的 AI Agent。
> **目标**：从"只有一个空目录 + git 仓库地址"到"能跑测试、能起服务、能继续上一轮进度"。
> **纪律**：本文只写**怎么做、怎么判定成功**；当前进度不写在这里（进度看 `STATUS.md` / `HANDOFF.md` / `TODO.md`）。

---

## 0. 三条硬规则（先读，违反会返工）

1. **口令永远不进仓库、不进命令行、不进日志。** 全部走环境变量，落在 `_logs/env-local.sh`（已 gitignore）。
2. **迁移只走 `db/scripts/migrate.sh`，且只允许 `wxxm_migrator`。** 用 root 迁移会被脚本硬拒绝（ADR-0056）。
3. **不要"看起来能跑"就宣布配好。** 必须走完第 7 节的验证矩阵，每一项都要有命令输出作证据。

---

## 1. 验收标准（配好的定义）

以下 6 条全部成立才算环境可用：

| # | 判定项 | 命令 | 通过标准 |
|---|---|---|---|
| 1 | 工具链版本正确 | `bash scripts/preflight.sh` | 无 `[FAIL]`，且 java 为 21.x |
| 2 | 数据库可达且已迁移 | `bash db/scripts/migrate.sh` | 输出 `is up to date` 或 `Successfully applied`，且 `tables=36 triggers=11` |
| 3 | 后端可构建 | `cd backend && mvn -B -DskipTests package` | `BUILD SUCCESS`，产出 `target/wxxm-backend-*.jar` |
| 4 | 后端可启动 | 见 §6.3 | `GET /api/health` 返回 `{"code":0,...,"database":"UP"}` |
| 5 | 前端可构建 | `cd frontend && pnpm run build` | `vue-tsc` 无错 + `vite build` 成功 |
| 6 | 能登录 | 浏览器打开 `http://127.0.0.1:5174/login` | 用 `admin` + 开发口令进入"运营总览" |

> 基线数字（表数/触发器数/用例数）**以 `STATUS.md` 为准**。任何文档里的历史数字都可能过期，不要拿它当验收依据。

---

## 2. 工具链矩阵

本机（参考机）实测版本，新机器按下表装：

| 组件 | 版本 | 参考安装路径 | 用途 | 是否必需 |
|---|---|---|---|---|
| JDK | **21**（21.0.12.1+1） | `D:\lims-tools\jdk-21.0.12.1+1` | 后端编译/运行、Flyway | 必需 |
| Maven | 3.8.8 | `D:\Program Files\apache-maven-3.8.8` | 构建、Flyway 插件 | 必需 |
| MySQL | **8.0.44** | `D:\lims-tools\mysql-8.0.44-winx64`（数据目录 `D:\lims-tools\mysql-data`） | 唯一数据库 | 必需 |
| Node.js | 22.x（22.22.2） | 系统安装 | 前端 | 必需 |
| pnpm | 12.x（经 `corepack`） | 无需单独安装 | 前端依赖 | 必需 |
| Git | 2.x | 系统安装 | 版本控制 | 必需 |
| Python | 3.11+ | 系统安装 | 脚本工具（可选） | 可选 |
| ClamAV | 1.4+ | `D:\lims-tools\clamav` | 附件病毒扫描 | 可选（开发用 fake） |
| Ollama | 最新 | 系统安装 | 本地模型 / 知识库向量 | 可选（开发用 hashing/fake） |

**关键坑：PATH 上默认的 `java` 往往是 JDK 8。** 本项目后端要求 JDK 21 才能跑 Flyway（`migrate.sh` 会强校验版本）。所有命令前必须显式：

```bash
export JAVA_HOME=/d/lims-tools/jdk-21.0.12.1+1
export PATH="$JAVA_HOME/bin:$PATH"
```

**MySQL 客户端不在 PATH**（Windows 便携版），脚本用绝对路径：

```bash
export MYSQL_BIN=/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe
```

---

## 3. 安装（Windows 10/11，Git Bash）

### 3.1 JDK 21

```bash
# 解压到 D:\lims-tools\jdk-21.0.12.1+1（目录名随意，下文路径要对上）
/d/lims-tools/jdk-21.0.12.1+1/bin/java -version   # 应输出 openjdk version "21.x"
```

### 3.2 Maven 3.8.8

解压到 `D:\Program Files\apache-maven-3.8.8`，确认 `mvn -v` 可用。
**注意**：Maven 自身跑在 JDK 8 上没关系，构建时用 `JAVA_HOME` 覆盖即可。

### 3.3 Node 22 + pnpm

```bash
node -v            # v22.x
corepack pnpm -v   # 12.x（Node 22 自带 corepack，无需 npm i -g pnpm）
```

### 3.4 MySQL 8.0.44（便携版）

```bash
MYSQL_HOME=/d/lims-tools/mysql-8.0.44-winx64
DATA=/d/lims-tools/mysql-data

# 仅首次：初始化数据目录（root 空口令）
"$MYSQL_HOME/bin/mysqld.exe" --initialize-insecure --basedir="$MYSQL_HOME" --datadir="$DATA"

# 启动（前台；生产/长期用请注册为服务）
"$MYSQL_HOME/bin/mysqld.exe" --basedir="$MYSQL_HOME" --datadir="$DATA" --port=3306 --console
```

**必设服务器参数**（否则建触发器报 `1419`）：

```sql
SET PERSIST log_bin_trust_function_creators = 1;
```

**必须设 root 口令**（初始化后是空口令，脚本会拒绝空口令分支）：

```bash
MYSQL_PWD='' /d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe -u root -h 127.0.0.1 \
  -e "ALTER USER 'root'@'localhost' IDENTIFIED BY '<你的root口令>';"
```

### 3.5 Git 身份（首次必配，否则 commit 直接失败）

```bash
git config --global user.name  "<你的名字>"
git config --global user.email "<你的邮箱>"
# 或只对本仓库生效：去掉 --global
```

`scripts/preflight.sh` 第 5 项会检查；未配置时报 `[FAIL] Git 身份未配置 → commit 会失败`。

### 3.6 可选组件

```bash
git --version
# 可选：ClamAV（附件扫描）、Ollama（本地模型）。不装也能开发，见 §5.2。
```

---

## 4. 数据库置备（六步，顺序不可换）

> 全部在 Git Bash 下执行，仓库根目录为 `wxxm/`。
> 口令用占位符 `<...>` 表示，**不要**把真实口令写进任何文件或命令行历史。

### 4.1 建库

```bash
export MYSQL_BIN=/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe
export DB_PASSWORD='<root口令>'

MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h 127.0.0.1 -e "
  CREATE DATABASE IF NOT EXISTS wxxm_test
    CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
```

命名白名单（脚本会硬校验，不在名单内直接 `[ABORT]`）：
`wxxm_test` / `wxxm_t113` / `wxxm_e2e_*` / `wxxm_it_*` / `wxxm_r(estore|60)_*`
**永远不要**用 `wxxm`（应用库）、`lims`（上游只读库）、`mysql`、`sys`。

### 4.2 建迁移账号（管理员操作，只做一次）

```bash
export WXXM_MIGRATOR_PASSWORD='<迁移口令，≥16 位，且必须不同于 root 口令>'
bash db/scripts/provision-migrator.sh wxxm_test
```

期望输出包含：`[OK] 已授权 SELECT, INSERT, UPDATE, DELETE, CREATE, CREATE TEMPORARY TABLES, INDEX, TRIGGER, ALTER`、`全局授权 0 条`、`WITH GRANT OPTION 0 处`。

> **迁移账号平时是 `ACCOUNT LOCK` 的**（安全姿态）。每次迁移前必须解锁，迁移后立刻锁回 —— 见 §7.3。

### 4.3 执行迁移

```bash
export JAVA_HOME=/d/lims-tools/jdk-21.0.12.1+1
export PATH="$JAVA_HOME/bin:$PATH"
export MYSQL_BIN=/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe

# 解锁 → 迁移 → 锁回（三步都要做）
MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h 127.0.0.1 \
  -e "ALTER USER 'wxxm_migrator'@'localhost' ACCOUNT UNLOCK;"

DB_NAME=wxxm_test WXXM_MIGRATOR_PASSWORD="$WXXM_MIGRATOR_PASSWORD" \
  bash db/scripts/migrate.sh

MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h 127.0.0.1 \
  -e "ALTER USER 'wxxm_migrator'@'localhost' ACCOUNT LOCK;"
```

期望：`Successfully applied N migrations ... now at version vNN` + `tables=36  triggers=11`。
若报 `ERROR 3118 Account is locked` → 你漏了 UNLOCK；若报 `1044 Access denied` → 漏了 §4.2 授权。

### 4.4 建应用账号与测试账号

```bash
export WXXM_APP_PASSWORD='<应用账号口令>'
export WXXM_IT_PASSWORD='<集成测试账号口令>'
bash tools/provision-app.sh wxxm_test          # 建 wxxm_app + wxxm_it，只给 4 项 DML
bash tools/provision-app.sh --verify wxxm_test # 反向断言：越权必须被拒
```

### 4.5 建演示账号（只有需要演示数据时）

```bash
export WXXM_DEMO_PASSWORD='<演示账号口令>'
bash db/scripts/provision-demo.sh            # 建 wxxm_demo（逐表授权）
WXXM_DEMO_PASSWORD="$WXXM_DEMO_PASSWORD" bash scripts/reset-demo.sh
```

### 4.6 建隔离库（跑 E2E / IT / 审测时才需要）

```bash
# 集成测试库
MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h 127.0.0.1 -e "
  CREATE DATABASE wxxm_it_local CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
bash db/scripts/provision-migrator.sh wxxm_it_local
# 解锁后：DB_NAME=wxxm_it_local WXXM_ALLOW_ISOLATED=1 bash db/scripts/migrate.sh

# 浏览器 E2E 库（由 tools/e2e/run-e2e.sh 消费，见 _logs/e2e.env）
MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h 127.0.0.1 -e "
  CREATE DATABASE wxxm_e2e_local CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
```

**共享库纪律**：`wxxm_test` 是开发/测试共用库，**不得**在 `-Pit` 集成测试与演示数据之间并发使用（迁移会清场）。

---

## 5. 环境变量

### 5.1 必填（没有就起不来）

| 变量 | 说明 | 示例 |
|---|---|---|
| `WXXM_DB_NAME` | 目标 schema | `wxxm_test` |
| `WXXM_DB_USER` | 应用账号 | `wxxm_app` |
| `WXXM_DB_PASSWORD` | 应用账号口令 | `<...>` |
| `WXXM_DB_ALLOWED_SCHEMAS` | 启动期 schema 白名单（防连错库） | `wxxm_test` |
| `WXXM_JWT_SECRET` | HS256 密钥，**≥32 字节**；空则启动失败 | `<64 位随机串>` |
| `WXXM_ATTACHMENT_ROOT` | 附件根目录（本地盘，必须可写） | `_data/attachments` |
| `WXXM_DB_HOST` / `WXXM_DB_PORT` | 默认 `127.0.0.1` / `3306` | 可省 |
| `WXXM_SERVER_PORT` | 后端端口，默认 8081 | 可省 |

### 5.2 开发期可选（无外部依赖也能跑通）

| 变量 | 值 | 作用 |
|---|---|---|
| `WXXM_KB_EMBEDDING_PROVIDER` | `hashing` | 不装 Ollama 时用词法向量（**prod 下会启动失败**，安全阀） |
| `WXXM_ASSISTANT_PROVIDER` | `fake` | 确定性假回答，仅开发/测试 |
| `WXXM_ASSISTANT_FAKE_MODE` | `ok` | fake 的行为模式 |
| `WXXM_ATTACHMENT_SCAN_PROVIDER` | `fake` | 不装 ClamAV 时用（**prod 下会启动失败**） |
| `WXXM_ATTACHMENT_SCAN_FAKE_MODE` | `echo` | fake 扫描行为 |
| `WXXM_DEV_PROVISION_ENABLED` | `true` | 允许开发口令置备（默认 false） |
| `WXXM_DEV_USERS` | `admin,tech01,cs01` | 要置备口令的账号（逗号分隔，必须已存在） |
| `WXXM_DEV_PASSWORD` | `<开发口令>` | 上述账号的统一口令 |

### 5.3 测试专用

| 变量 | 用途 |
|---|---|
| `WXXM_IT_USER` / `WXXM_IT_PASSWORD` | `-Pit` 集成测试账号（默认 `wxxm_it`） |
| `WXXM_E2E_DB` / `WXXM_E2E_DB_USER` / `WXXM_E2E_DB_PASSWORD` | 浏览器 E2E 隔离库（必须 `wxxm_e2e_*`） |
| `WXXM_E2E_API_PORT` / `WXXM_E2E_WEB_PORT` | E2E 服务端口（默认 8082 / 5175） |
| `WXXM_E2E_ATTACHMENT_ROOT` | E2E 附件隔离目录 |
| `WXXM_ALLOW_ISOLATED` | 迁移隔离库时必须显式 `1` |

### 5.4 存放位置

**不要写 `.env` 提交到仓库。** 本项目的约定是：

```
_logs/env-local.sh     # gitignored，本机专用；所有 export 写这里
_logs/e2e.env          # gitignored，E2E 专用
_logs/demo.env         # gitignored，演示口令
```

骨架（复制后填值）：

```bash
# _logs/env-local.sh
export JAVA_HOME="/d/lims-tools/jdk-21.0.12.1+1"
export PATH="$JAVA_HOME/bin:/d/lims-tools/mysql-8.0.44-winx64/bin:$PATH"
export MYSQL_BIN="/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe"
export DB_PASSWORD='<root>'
export WXXM_MIGRATOR_PASSWORD='<migrator>'
export WXXM_DB_USER=wxxm_app
export WXXM_DB_PASSWORD='<app>'
export WXXM_IT_USER=wxxm_it
export WXXM_IT_PASSWORD='<it>'
export WXXM_JWT_SECRET='<≥32 字节随机串>'
export WXXM_ATTACHMENT_ROOT="/绝对路径/_data/attachments"
```

`_logs/` 已在 `.gitignore` 中；如果你的 `git status` 里出现 `_logs/`，说明 `.gitignore` 被改坏了，先修它。

---

## 6. 首次启动

### 6.1 装依赖

```bash
cd backend && mvn -B -DskipTests package     # 首次会下载依赖
cd ../frontend && corepack pnpm install --frozen-lockfile
```

### 6.2 置备开发口令（只做一次，或口令重置后用）

```bash
cd backend
WXXM_DEV_PROVISION_ENABLED=true \
WXXM_DEV_USERS='admin,manager,cs01,tech01,qc01' \
WXXM_DEV_PASSWORD="$WXXM_DEV_PASSWORD" \
java -jar target/wxxm-backend-0.1.0-SNAPSHOT.jar \
  --spring.profiles.active=dev --spring.main.web-application-type=none \
  --wxxm.dev.provision.enabled=true \
  --wxxm.dev.provision.expected-database="$WXXM_DB_NAME"
```

> `expected-database` 默认是 `wxxm_test`。**在隔离库上置备必须显式覆盖**，否则报"置备只允许在 wxxm_test 上执行"。

### 6.3 起后端

```bash
cd backend
java -jar target/wxxm-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev
# 期望日志：startup checks OK: user=wxxm_app@localhost db=wxxm_test schemaVersion=NN
curl -s http://127.0.0.1:8081/api/health
# {"code":0,"msg":"success","data":{"status":"UP","database":"UP"}}
```

### 6.4 起前端

```bash
cd frontend
corepack pnpm run dev     # http://127.0.0.1:5174，dev 反代 /api → 8081
```

---

## 7. 验证矩阵（按顺序，每步留证据）

### 7.1 环境自检

```bash
bash scripts/preflight.sh      # 只读，不改任何文件
```

### 7.2 数据库结构与种子

```bash
MYSQL_PWD="$WXXM_DB_PASSWORD" "$MYSQL_BIN" -u "$WXXM_DB_USER" -h 127.0.0.1 -D wxxm_test -N -B -e "
SELECT CONCAT('tables=',(SELECT COUNT(*) FROM information_schema.TABLES
                         WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME<>'flyway_schema_history'),
              ' triggers=',(SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE()),
              ' menus=',(SELECT COUNT(*) FROM sys_menu),
              ' grants=',(SELECT COUNT(*) FROM sys_role_menu));"
```

与 `db/verify/01-structure.sql` 的期望值对照（该文件是唯一权威）。

### 7.3 迁移账号姿态

```bash
MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h 127.0.0.1 -N -B -e "
SELECT CONCAT(user,'@',host,' locked=',account_locked) FROM mysql.user WHERE user LIKE 'wxxm%';"
```

期望：`wxxm_migrator locked=Y`，`wxxm_app`/`wxxm_it` 未锁，且都没有 `ON *.*` 授权。

### 7.4 七角色登录

```bash
for u in admin manager cs01 tech01 qc01 fin01 wh01; do
  code=$(curl -s -o /dev/null -w '%{http_code}' -X POST http://127.0.0.1:8081/api/auth/login \
    -H 'Content-Type: application/json' \
    -d "{\"username\":\"$u\",\"password\":\"$WXXM_DEV_PASSWORD\"}")
  echo "$u -> $code"
done
```

期望 7 个 200。若某账号 401，说明该账号没被 `WXXM_DEV_USERS` 置备（只置备了部分账号）。

### 7.5 构建与测试

```bash
cd backend  && mvn -B clean test          # 纯单测，不需要数据库
cd frontend && corepack pnpm run typecheck && corepack pnpm run build
```

---

## 8. 测试命令速查

| 目的 | 命令 | 前置 |
|---|---|---|
| 后端单测 | `cd backend && mvn -B test` | 无 |
| 后端集成测试 | `cd backend && mvn -B -Pit test` | `WXXM_DB_NAME` 指向 `wxxm_it_*` 且已迁移；`WXXM_IT_USER/PASSWORD` |
| 前端单测 | `cd frontend && corepack pnpm test` | 无 |
| 前端类型检查 | `cd frontend && corepack pnpm run typecheck` | 无 |
| 浏览器 E2E | `bash tools/e2e/run-e2e.sh` | `_logs/e2e.env` 已配、JAR 与 dist 已构建 |
| 数据库结构验收 | `bash db/verify/run-verify.sh` | 迁移完成、`WXXM_DB_*` 指向目标库 |
| 应用一致性备份 | `bash tools/backup-app.sh` | 需要 `DB_PASSWORD` |

**IT 隔离铁律**：`IsolatedSchemaGuard` 只放行 `wxxm_it_*` / `wxxm_e2e_*` / `wxxm_qa_*` / `wxxm_t113`。
如果你看到测试连到 `wxxm_test`，**立即停止**并检查 `WXXM_DB_NAME`。

---

## 9. 常见故障速查

| 现象 | 根因 | 处理 |
|---|---|---|
| `ERROR 3118 Account is locked` | `wxxm_migrator` 平时锁定 | `ALTER USER ... ACCOUNT UNLOCK;` 后重跑，完事立刻 LOCK |
| `ERROR 1044 Access denied ... to database` | 迁移账号未获该 schema 授权 | `bash db/scripts/provision-migrator.sh <schema>` |
| `ERROR 1419 ... SUPER privilege` | `log_bin_trust_function_creators=0` | `SET PERSIST log_bin_trust_function_creators=1;` |
| 后端启动报 `schemaVersion` 不匹配 | 库未迁移到最新 | 按 §4.3 迁移 |
| 后端启动报 `JWT secret` 相关 | `WXXM_JWT_SECRET` 为空或 <32 字节 | 生成 64 位随机串 |
| 后端启动报 `Access denied` / `Unknown database` | `WXXM_DB_*` 填错，或 `WXXM_DB_ALLOWED_SCHEMAS` 不含目标库 | 核对变量，看日志里的 `startup checks` 行 |
| `mvn` 报 `release version 17 not supported` | 用的是 JDK 8 | `export JAVA_HOME=<jdk21>` 后重试 |
| 前端 `pnpm: command not found` | 未用 corepack | `corepack pnpm install` 或 `corepack enable` |
| 端口被占 | 上一次进程没退 | `netstat -ano | grep :8081` 后 `taskkill //PID <pid> //F` |
| 附件上传 503 | 扫描 provider=clamav 但 clamd 未启动 | 开发期设 `WXXM_ATTACHMENT_SCAN_PROVIDER=fake` |
| 助手/知识库报模型不可用 | 没有 Ollama | 开发期设 `WXXM_ASSISTANT_PROVIDER=fake`、`WXXM_KB_EMBEDDING_PROVIDER=hashing` |
| E2E 全红、报 schema 不在白名单 | `_logs/e2e.env` 的 `WXXM_E2E_DB` 不是 `wxxm_e2e_*` | 改名或新建合规 schema |
| `migrate.sh` 报 `需要显式 WXXM_ALLOW_ISOLATED=1` | 目标是隔离库 | 加 `WXXM_ALLOW_ISOLATED=1` |
| `dev provision` 报"只允许在 wxxm_test 上执行" | `expected-database` 默认值 | 加 `--wxxm.dev.provision.expected-database=<你的库>` |

---

## 10. Agent 执行清单（可直接复制）

> 给 AI Agent：按顺序执行，**每一步都要看退出码与关键输出**，失败就停下按 §9 排查，不要"跳过继续"。

```bash
set -euo pipefail
cd /d/wxxm

# ── 0. 现场确认（不得跳过）
git status --short
git branch --show-current
git rev-parse HEAD
bash scripts/preflight.sh || true      # 先看有哪些 FAIL

# ── 1. 工具链
export JAVA_HOME=/d/lims-tools/jdk-21.0.12.1+1
export PATH="$JAVA_HOME/bin:$PATH"
java -version 2>&1 | head -1            # 必须是 21.x
node -v && corepack pnpm -v

# ── 2. 凭据（从 _logs/env-local.sh 读，不存在则按 §5.4 创建）
[ -f _logs/env-local.sh ] && . _logs/env-local.sh
: "${DB_PASSWORD:?缺少 DB_PASSWORD}" "${WXXM_MIGRATOR_PASSWORD:?缺少迁移口令}" \
  "${WXXM_IT_PASSWORD:?缺少 IT 口令}" "${WXXM_JWT_SECRET:?缺少 JWT 密钥}"
export MYSQL_BIN=/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe

# ── 3. 数据库是否就绪
MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h 127.0.0.1 -N -B -e "SELECT VERSION();"
# 迁移（解锁 → 迁移 → 锁回）
MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h 127.0.0.1 \
  -e "ALTER USER 'wxxm_migrator'@'localhost' ACCOUNT UNLOCK;" || true
DB_NAME="${WXXM_DB_NAME:-wxxm_test}" WXXM_MIGRATOR_PASSWORD="$WXXM_MIGRATOR_PASSWORD" \
  bash db/scripts/migrate.sh
MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -u root -h 127.0.0.1 \
  -e "ALTER USER 'wxxm_migrator'@'localhost' ACCOUNT LOCK;"

# ── 4. 构建
(cd backend  && mvn -B -DskipTests package)
(cd frontend && corepack pnpm install --frozen-lockfile && corepack pnpm run build)

# ── 5. 起服务自检
(cd backend && java -jar target/wxxm-backend-*.jar --spring.profiles.active=dev &) 
sleep 25
curl -fsS http://127.0.0.1:8081/api/health

# ── 6. 登录冒烟（7 角色）
for u in admin manager cs01 tech01 qc01 fin01 wh01; do
  printf '%s -> ' "$u"
  curl -s -o /dev/null -w '%{http_code}\n' -X POST http://127.0.0.1:8081/api/auth/login \
    -H 'Content-Type: application/json' \
    -d "{\"username\":\"$u\",\"password\":\"$WXXM_DEV_PASSWORD\"}"
done
```

**Agent 判定点**：

| 步骤 | 通过 | 失败时 |
|---|---|---|
| 2 | 4 个变量都非空 | 停下来问人，**不要**猜口令 |
| 3 | 输出含 `Successfully applied` 或 `is up to date` | §9 对应行 |
| 4 | 两次 `BUILD SUCCESS` | 检查 JDK 版本 |
| 5 | `"database":"UP"` | 看 `startup checks` 日志行 |
| 6 | 7 个 200 | 缺账号 → 按 §6.2 重新置备 |

---

## 11. 与 git 同步之后怎么"接着干"

环境配好只是第一步。**同步到最新代码后，不要凭记忆继续**，按下面顺序恢复上下文：

```bash
git fetch origin
git status --short                 # 有未提交改动先处理，不要 reset --hard
git log --oneline -10              # 看清最近做了什么
```

然后按 `START-CHECKLIST.md` 读四份文件（**只读这四份，不要通读历史**）：

| 文件 | 读什么 |
|---|---|
| `STATUS.md` | 当前测试基线、阻塞项、未决风险 |
| `HANDOFF.md` | 上一轮做到哪、下一轮第一件事 |
| `TODO.md` | 本轮任务 ID 的依赖与验收标准 |
| `DECISIONS.md` | 只看 `Status: Accepted`，确认方案不撞约束 |

**分支策略**（与 `preflight.sh` 的告警一致）：

- `main` 是**发布线**，只接受已验收的合并；不直接在 main 上提交。
- 功能/修复走 `feat/*`、`fix/*`、`docs/*`，完成后合并回 main。
- 合并前必须：`git status` 干净 + 测试通过 + `STATUS.md` 已更新。

**迁移是否需要重跑**：只要 `git pull` 带来了 `db/migrations/` 下的新文件，就必须按 §4.3 重跑一次（Flyway 幂等，已应用的不会重复执行）。

**环境变量是否要更新**：如果 `application.yml` 新增了 `${WXXM_*}` 变量，`git pull` 后必须同步补到 `_logs/env-local.sh`，否则启动即失败（本项目对关键变量是 fail-fast，不留默认值）。

---

## 12. 安全纪律（不可协商）

1. 口令只存在于 `_logs/env-local.sh`（gitignored）与运行进程的环境变量里。
2. 任何脚本、文档、提交信息、截图都**不得**包含真实口令。
3. 迁移账号平时 `ACCOUNT LOCK`；`UNLOCK` 窗口越短越好，用完立刻 `LOCK`。
4. 应用账号只有 4 项 DML，**没有** DDL；迁移账号有 DDL 但**没有** `DROP`。
5. 共享库（`wxxm_test`）与隔离库（`wxxm_it_*` / `wxxm_e2e_*`）严格分开，测试不得写共享库。
6. `_reference/lims` 是只读上游，**禁止提交**，也禁止在其目录内做任何写操作。

---

## 附：本文档与其他文档的边界

| 想知道 | 去哪 |
|---|---|
| 怎么从零配好一台机器 | **本文** |
| 每轮开工/收尾要做哪些检查 | `docs/governance/START-CHECKLIST.md` / `END-CHECKLIST.md` |
| 当前进度、基线、阻塞 | `STATUS.md` / `HANDOFF.md` / `TODO.md` |
| 为什么这么设计（架构/取舍） | `DECISIONS.md` + `docs/design/` |
| 本地日常运行细节（P3 时期） | `docs/design/19-local-runbook.md`（部分内容已被本文覆盖，冲突时以本文与脚本为准） |
| 数据库结构与约束 | `db/README.md` + `db/verify/` |
