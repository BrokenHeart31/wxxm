# 2026-11-12 · 主理人 Agent · 本地启动与 Chrome 验证

## 目标

用户要求"启动这个项目用 chrome 打开测试"。需要把 MySQL / 后端 8081 / 前端 5174 拉起，并用 Chrome 打开验证。

## 做法

1. MySQL：`mysqld --datadir=D:/lims-tools/mysql-data --port=3306`（本机 MySQL 8.0.44，datadir 已含 `wxxm_e2e_p6r4`）。
2. 后端：`target/*.jar` 构建时间 11-09，落后于 `application.yml`/`AiProviderService`（11-10 16:30~16:42），先 `mvn -o -B -DskipTests package`（18.4s BUILD SUCCESS）再按 `_logs/start-local.sh` 的口径启动：
   - `--spring.profiles.active=dev --server.port=8081 --wxxm.db.allowed-schemas=wxxm_e2e_p6r4`
   - 环境变量：`WXXM_DB_NAME/USER/PASSWORD`（取自 `_logs/p6r4.env`）、`WXXM_JWT_SECRET`、`WXXM_KB_EMBEDDING_PROVIDER=hashing`、`WXXM_ASSISTANT_PROVIDER=fake`、`WXXM_ATTACHMENT_SCAN_PROVIDER=fake`、`WXXM_ATTACHMENT_ROOT=_data/p6r4-attachments`
   - 启动 14.5s，`SchemaReadinessChecker` 报 `startup checks OK: db=wxxm_e2e_p6r4`，`flyway_schema_history` 19 条、`order_fault_part` 存在。
3. 前端：`npm run dev` 等价命令（vite `--port 5174 --strictPort`）**起得来但请求全部挂住**（端口可 connect，HTTP 不应答，node 进程 CPU 持续上涨）。改用 `vite preview`（服务 `dist/`，`/api` 反代 8081 生效）。

## 判断

- `dist/` 构建于当日 14:44，晚于最后一次前端源码改动（14:33），因此 preview 产物包含 UI 第四轮改动，可用作验证载体。
- dev server 挂死的根因：`node_modules` 顶层链接大面积缺失（顶层 27 项 vs `.pnpm` 内 371 个包），`esbuild` 与 `@esbuild/win32-x64` 均无法解析；Vite dev 的依赖预构建靠 esbuild，缺失后优化器一直转圈，阻塞所有请求。`node_modules/.vite/deps` 被 `--force` 清空后也无法重建。
- 因此**不是**代码问题，也不是 node 运行时问题：自建最小 http server（5199）22ms 返回 200；`vite build`（当日 14:44）此前成功。

## 踩坑

| 现象 | 根因 | 处理 |
|---|---|---|
| 8081 首次登录请求 20s 超时 | 首次请求触发懒初始化 | 直接打后端再重试，401 立即返回，属正常 |
| 演示口令用 `demo.env` 的 `WXXM_DEMO_PASSWORD` 登录全 401 | `R109`：口令与库内 hash 不一致 | 改用 `demo.env` 的 `WXXM_DEV_PASSWORD`（dev 置备口径），admin/manager/cs01/tech01/qc01 五个账号全部 200 |
| PowerShell 里长命令输出偶发丢失 | 采集层截断/丢弃（与命令本身无关） | 结果落 `_logs/*.txt` 再读，不重复跑命令 |
| `vite --force` 后 `.vite/deps` 变空 | 清缓存后因缺 esbuild 无法重建 | 保留 preview 作为可用入口；恢复 dev 需修 node_modules |

## 验证

| 项 | 证据 |
|---|---|
| 3306 | 可连；`wxxm_e2e_p6r4` 41 表 / `sys_user` 155 行 |
| 8081 | `/api/health` → `{"code":0,"data":{"status":"UP","database":"UP"}}` |
| 5174 | `GET /` 200（42ms），`index-*.js` / `vendor-*.js` / `index-*.css` 均 200 |
| 接口链路（经 5174 反代） | 登录 200 `code=0`、`/auth/me` `perms=47`、`/orders` `total=18` |
| 浏览器渲染 | Playwright + 本机 Chrome：登录页标题「维修台 · 数码设备售后维修与质保追溯平台」，console 0 error |
| UI 登录 | admin 提交后跳「运营总览」，页面 18 单、KPI 正常，console 0 error |
| 截图 | `_logs/login-shot.png`、`_logs/dashboard-shot.png` |

## 可复用结论

1. 本机起 wxxm 的正确口径是 `_logs/start-local.sh`（dev profile + `wxxm_e2e_p6r4` + fake provider），**不要**连 `wxxm_test`（停在 V15）。
2. 演示登录口令在 `_logs/demo.env` 的 `WXXM_DEV_PASSWORD`（不是 `WXXM_DEMO_PASSWORD`）。
3. 前端 dev server 当前不可用，原因是 `node_modules` 顶层链接缺失；恢复方式 `pnpm install --frozen-lockfile`（本机无 pnpm，需先由 corepack/网络恢复）。
