# 本地运行手册（P3 阶段）

> 面向本机 Windows + Git Bash。所有命令均在仓库根目录执行，除非另行 `cd`。
> **本文件不含任何口令值**；口令只从环境变量读取。

---

## 1. 前置

| 项 | 要求 | 本机实测 |
|---|---|---|
| JDK | 21（编译目标 17） | Temurin 21.0.12.1 |
| Maven | 3.8+ | 3.8.8 |
| MySQL | 8.0，`wxxm_test` 已迁移 | 8.0.44 @ 127.0.0.1:3306 |
| Node | 20+ | v24.21.0（DSH 运行时路径） |
| pnpm | 11+ | 11.28.5 |
| 浏览器 | Chromium 内核 | Edge / Chrome |

`java -version` 可能仍指向 JDK 8；运行 Maven / 后端前必须显式设置 `JAVA_HOME` 到 JDK 21。

---

## 2. 环境变量（只经环境提供）

| 变量 | 用途 | 备注 |
|---|---|---|
| `DB_PASSWORD` | 管理员/应用连接口令 | 仅本机环境；不写入仓库 |
| `WXXM_MIGRATOR_PASSWORD` | 迁移账号 `wxxm_migrator` | 与管理员口令不同 |
| `WXXM_DEMO_PASSWORD` | 演示账号 `wxxm_demo` | ≥16 位、`[A-Za-z0-9_-]` |
| `WXXM_JWT_SECRET` | 后端 JWT 签名密钥 | ≥32 字节；缺失即启动失败 |
| `WXXM_DEV_PASSWORD` | 开发账号置备口令 | 仅 `dev` profile + 显式开启 |
| `WXXM_DEV_USERS` | 要置备的账号 CSV | 默认只更新既有账号 |

本机可把变量放进 **gitignored** 的 `_logs/demo.env` / `_logs/env.sh`，用 `source` 装载；禁止提交、禁止贴进文档/日志。

---

## 3. 数据库

### 3.1 迁移（唯一入口）

```bash
bash db/scripts/migrate.sh
```

- 账号固定 `wxxm_migrator@localhost`；**root 会被硬拒绝**；
- 目标库只允许 `wxxm_test`（及一次性隔离库）；脚本会断言 `SELECT DATABASE()` 与 `CURRENT_USER()`；
- 迁移失败会非零退出，并在 `flyway_schema_history` 留下 `success=0`，不要手工改历史表。

### 3.2 演示数据（`T-P207`）

```bash
# 首次：用管理员置备演示账号（逐表授权，无 DDL）
DB_PASSWORD=*** WXXM_DEMO_PASSWORD=*** bash db/scripts/provision-demo.sh

# 灌入 + 验收（幂等）
WXXM_DEMO_PASSWORD=*** bash scripts/reset-demo.sh

# 只验收 / 只清理 / 清理后重灌
bash scripts/reset-demo.sh --verify
bash scripts/reset-demo.sh --clean
bash scripts/reset-demo.sh --reset
```

- 演示账号口令只从 `WXXM_DEMO_PASSWORD` 读取，不进命令行参数；
- 连续运行两次行数不变（29 项 diff 全等）；
- **演示数据与 `-Pit` 集成测试共享 `wxxm_test`，二者互斥**：跑后端集成测试前先 `--clean`，演示前再 `--reset`。

---

## 4. 后端

### 4.1 测试

```bash
cd backend
mvn -o -B clean test          # 纯单测（离线、不碰 DB）
mvn -o -B -Pit test           # 集成测试（真 MySQL wxxm_test）
```

要求 `DB_PASSWORD` 已设置；未设置时集成测试按 `@EnabledIfEnvironmentVariable` 跳过并打印原因。

### 4.2 启动（dev profile）

```bash
cd backend
mvn -o -B -DskipTests package
WXXM_DEV_PROVISION_ENABLED=true \
WXXM_DEV_USERS=admin \
WXXM_DEV_PASSWORD=*** \
WXXM_JWT_SECRET=*** \
java -jar target/wxxm-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev
```

- `--spring.profiles.active=dev` 是 `DevCredentialProvisionRunner` 的硬条件（`@Profile("dev")`）；
- 置备只更新既有账号（不建号），口令不进日志；
- 后端端口 8081，context-path `/api`；健康检查 `GET http://127.0.0.1:8081/api/health`；
- 首次登录前必须完成一次置备，否则一律 401。

---

## 5. 前端

```bash
cd frontend
pnpm install
pnpm run dev          # http://127.0.0.1:5174 ，/api 反代 8081
```

### 5.1 门禁

```bash
pnpm run typecheck    # vue-tsc --noEmit
pnpm run lint         # ESLint 9 flat config
pnpm test             # Vitest + jsdom
pnpm run build        # vue-tsc && vite build
```

### 5.2 截图验收

```bash
WXXM_DEV_PASSWORD=*** pnpm run screenshots
```

- 默认浏览器：`C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe`；可用 `WXXM_BROWSER` 覆盖；
- 输出 `docs/test/screenshots/*.png`；脚本会记录 viewport、URL，并在 `pageerror`/console error 时非零退出；
- 使用真实登录与真实 API，不注入假数据。

### 5.3 pnpm 构建脚本审批

pnpm 11 默认拦截依赖 postinstall。本仓库在 `frontend/pnpm-workspace.yaml` 允许 `esbuild`：

```yaml
allowBuilds:
  esbuild: true
```

首次安装若仍提示 `Ignored build scripts`，运行：

```bash
pnpm approve-builds --all
pnpm install
```

---

## 6. 端口与进程

| 服务 | 地址 | 检查 |
|---|---|---|
| 后端 | `http://127.0.0.1:8081/api` | `GET /api/health → {"status":"UP","database":"UP"}` |
| 前端 | `http://127.0.0.1:5174` | 登录页 200 |
| MySQL | `127.0.0.1:3306` | `SELECT 1` |

端口被占时：后端看 `WXXM_SERVER_PORT`；前端 `strictPort=true`，**不会**自动换端口。

---

## 7. 常见问题

| 现象 | 根因 | 处理 |
|---|---|---|
| `mvn` 报 `/bin/sh: bad interpreter` | Git Bash 无 `/bin/sh` | 用 `mvn.cmd`（Windows 批处理）或 PowerShell 直调 |
| `java -version` 是 1.8 | PATH 上仍是 JDK 8 | 显式设置 `JAVA_HOME` 到 JDK 21，或 `source _logs/env.sh` 后修正路径 |
| 后端启动报缺 `DB_PASSWORD` / `WXXM_JWT_SECRET` | 安全默认值：缺配置即失败 | 设置环境变量，不写默认值 |
| 登录 401 | 未跑开发口令置备 | `dev` profile + `WXXM_DEV_PROVISION_ENABLED=true` + 账号/口令 |
| 前端 5174 打不开 | Vite 绑定 `127.0.0.1`；检查进程 | `curl http://127.0.0.1:5174/login`；确认 `pnpm run dev` 在跑 |
| 演示验收 diff 全行不同 | MySQL 输出 CRLF，expected 用 LF | 脚本已用 `tr -d '\r'` 归一化；不要手改 expected 行尾 |
| `--clean` 报报告不可删 | 演示报告被签发（不可变触发器） | 由 DBA 在一次性库处理或恢复快照；不要绕过触发器 |
| 迁移被 root 拒绝 | 迁移账号最小权限策略 | 用 `wxxm_migrator` 与 `WXXM_MIGRATOR_PASSWORD` |

---

## 8. 停止与清理

- 后台进程：结束 `java -jar` 与 `vite` 进程即可；数据库数据保留。
- 演示数据：`bash scripts/reset-demo.sh --clean`（回到种子基线 10/0）。
- 不要 `DROP DATABASE wxxm_test`；不要清空 `wxxm` / `lims`。
