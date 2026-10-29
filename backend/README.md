# backend/ · 后端公共骨架（T-P104）

> **定位**：能启动、能测试、认证与授权行为清晰的**公共骨架**，不是业务实现。
> 业务端点（B2~B8）属后续任务；本轮只交付认证与上下文（B1）+ 横切基础设施。

## 1. 技术栈（实测依赖树，`_logs/deps.txt` 可复现）

| 组件 | 版本 | 来源 |
|---|---|---|
| Spring Boot | **4.1.2** | `spring-boot-starter-parent` |
| Java | 编译目标 **17**，实际 JDK **21**（Temurin 21.0.12.1） | `maven.compiler.release=17` |
| MyBatis-Plus | **3.5.18**（`mybatis-plus-spring-boot4-starter`） | `ADR-0020` |
| Spring Security | **7.1.2** | Boot BOM |
| Tomcat | **11.0.27** | Boot BOM |
| Jackson | **3.1.7**（业务 JSON）+ 2.21.7（jjwt 内部，包名不同不共用） | Boot BOM + jjwt |
| jjwt | **0.12.6**（HS256） | 显式 |
| MySQL 驱动 | **9.7.0** | Boot BOM（runtime） |
| Flyway | **12.4.0**（**显式禁用自动迁移**） | `ADR-0043` |

## 2. 目录结构（只列骨架期真实存在的）

```
backend/src/main/java/com/wxxm/
├── WxxmApplication.java
├── common/          R / ApiCode / 异常 / JsonCanonicalizer / audit（AuditRecorder、AuditSanitizer、AuditActor）
├── common/handler/  GlobalExceptionHandler（单一出口）
├── config/          WxxmSecurityProperties / WxxmDevProperties / MybatisPlusConfig / TraceIdFilter
│                    SchemaReadinessChecker（启动期只读自检，fail-loud）
├── security/        AuthPrincipal / JwtService / JwtAuthenticationFilter / SecurityConfig
│                    RestAuthenticationEntryPoint（401）/ RestAccessDeniedHandler（403）
├── controller/      AuthController / HealthController / AuthorizationProbeController（仅 dev-test）
├── service/         AuthService / PermissionService / IdempotencyService / PasswordPolicy / DevCredential*
├── mapper/          SysUserMapper / RbacMapper / CustomerMapper
├── entity/ vo/ dto/ SysUser / RoleItem / LoginResponse / Me* / LoginRequest...
backend/src/test/java/com/wxxm/
├── unit/   JwtService / IdempotencyService / JsonCanonicalizer / PasswordPolicy / AuditSanitizer / DevCredentialGuard / DevProvisionGate
├── slice/  AuthErrorMappingTest（8 条错误映射 + 1 正例）
├── it/     AuthFlowIT / AuthLiveHttpIT（真 socket）/ DevProvisioningIT
└── support/ ErrorProbe*（@Profile("slice")，不得进集成上下文）
```

## 3. 环境变量（**只走环境变量，仓库零凭据**）

| 变量 | 必需 | 用途 |
|---|---|---|
| `DB_PASSWORD` | ✅ | 数据库口令（与 `db/` 脚本同名同源） |
| `WXXM_JWT_SECRET` | ✅ | HS256 密钥，**>=32 字节**；缺失/过短则启动失败（不提供默认值） |
| `WXXM_DB_HOST` / `WXXM_DB_PORT` / `WXXM_DB_NAME` / `WXXM_DB_USER` | 可选 | 默认 `127.0.0.1:3306/wxxm_test`、`root` |
| `WXXM_SERVER_PORT` | 可选 | 默认 `8081` |
| `WXXM_DEV_USERS` / `WXXM_DEV_PASSWORD` | 仅置备时 | 见第 6 节 |

> **默认库是 `wxxm_test`**（`ADR-0050`）。`wxxm` 与 `lims` **不得**出现在任何默认值或注释示例里。

## 4. 启动

```bash
export JAVA_HOME='<你的 JDK 21 安装路径>'   # 本项目实测于 Temurin 21.0.12.1，路径因机而异
export DB_PASSWORD='<本机口令>'
export WXXM_JWT_SECRET='<>=32 字节随机串>'
cd backend && mvn -o -DskipTests package
java -jar target/wxxm-backend-0.1.0-SNAPSHOT.jar
# -> http://127.0.0.1:8081/api/health
```

启动时会做**只读**结构自检：`flyway_schema_history` 不存在或含 `success=0` → **拒绝启动**并给出可诊断错误。
**启动不会迁移数据库**（`spring.flyway.enabled=false`）：迁移只能走 `db/scripts/migrate.sh`。

## 5. 现有端点（骨架期只有这些）

| 方法 | 路径 | 认证 | 说明 |
|---|---|---|---|
| POST | `/api/auth/login` | 匿名 | `{username,password}` -> 双 token + user(roles/perms)；失败一律 401 同一文案 |
| POST | `/api/auth/refresh` | 凭 refresh | 轮换新对（契约 §2.1）；typ 不符/过期 401 |
| GET | `/api/auth/me` | access | 当前主体 + roles + **实时查库的 perms** |
| POST | `/api/auth/logout` | access | 只记审计、**不吊销**（契约已知限制 3）；审计行含 `actor=STAFF:<id>`、`userId`、`jti`、`ip`（QA115-D01） |
| GET | `/api/parts` | access + `part:read` | 配件主数据分页（T-P107 首个真实业务端点）；`size ≤ 100`、`keyword` 模糊匹配 code/name |
| GET | `/api/parts/{id}/stock` | access + `part:read` | 网点库存余额；`branchId` 非本人网点且非 `MGR`/`ADMIN` → 真实 403；无行返回全 0 且 `stockInitialized=false` |
| GET | `/api/health` | 匿名 | 运维端点（非 37 个业务端点之一）：恒 200，`data.status/database` 表达真实状态 |
| GET | `/api/probe/diagnosis-write` | access + `diagnosis:write` | **非契约探针**，仅 `dev`/`test` profile；用于证明鉴权链路（层 2），B1 真实端点落地后删除 |

**不做的事**：JSON 里不含口令/哈希/token 之外的秘密；500 只回 traceId；401/403 是**真 HTTP 状态码**。

## 6. T-P112 开发期口令置备（演示口令，人工联调用）

**为什么需要**：种子 `password_hash='CHANGE_ME'` 不是合法 BCrypt，登录必 401（刻意）。想让演示账号能登录，必须显式置备——**不是**把口令写进种子。

```bash
export DB_PASSWORD='<本机数据库口令>'
export WXXM_JWT_SECRET='<>=32 字节随机串>'
export WXXM_DEV_USERS=admin,tech01,cs01        # 只允许已存在的账号
export WXXM_DEV_PASSWORD='<自定口令，>=8 位，不得是 CHANGE_ME>'

java -jar target/wxxm-backend-0.1.0-SNAPSHOT.jar \
  --spring.profiles.active=dev \
  --wxxm.dev.provision.enabled=true \
  --spring.main.web-application-type=none
# 期望输出：dev credential provision OK: database=wxxm_test users=[...] rows=3 encoder=BCrypt(10)
```

**七道闸门**（任一不过即中止，且不写库）：prod profile / 未显式启用 / 口令策略（拒 `CHANGE_ME` 与弱口令）/ `SELECT DATABASE()` 必须等于 `wxxm_test` / 账号必须已存在且未软删（**不建号**）/ BCrypt(10) / 口令与哈希不进日志与审计。

**两类口令严格分层**（`ADR-0047`）：

| 类别 | 用途 | 来源 | 是否入库 |
|---|---|---|---|
| 演示口令 | 人工联调 / 答辩演示 | 环境变量 `WXXM_DEV_PASSWORD` | 只落 BCrypt 哈希；明文**从不**落库、落日志、落仓库 |
| 测试口令 | 自动化测试 | 测试代码里的公开常量 + 夹具自建 `it*` 账号 | 哈希由测试运行时用编码器生成；**与演示口令无关** |

## 7. 测试门禁

```bash
cd backend
mvn -o test          # 48 条：单测 + Web 切片（不碰数据库）
mvn -o -Pit test     # 44 条：集成（需 DB_PASSWORD；连 wxxm_test，**不要与 db/verify 同时跑**）
```

- 集成测试用 ```EnabledIfEnvironmentVariable(DB_PASSWORD)` 门控：没有口令就**跳过并写明原因**，不会假绿。
- 夹具纪律：能回滚的用 `Transactional`；真 socket 用例必须提交，故用 `itlive_*` 前缀 + ```AfterEach` 显式清理。**禁止修改任何种子行**。

## 8. 安全纪律（改代码前先读）

1. 401/403 必须是真实 HTTP 状态码；业务拒绝才是 HTTP 200 + `code != 0`（`ADR-0044`/`ADR-0049`）。
2. 权限只能来自服务端：不读客户端传来的 `role`/`perms`/`operator`/`userId`；登录体带未知字段直接 400。
3. RBAC SQL（`ADR-0053`，T-P107 定稿）：**不过滤** `sys_menu.status`（菜单状态只管前端渲染）；
   **必须** `JOIN sys_role r ON r.id = ur.role_id AND r.status = 1`（停用角色 = 授权整体失效）。
   护栏：`AuthFlowIT.shouldStillLoadPermsOfDisabledMenuRow`（停用菜单仍加载）+ `DataScopeIT.shouldIgnorePermissionsOfDisabledRole`（停用角色 403）。
4. `WXXM_JWT_SECRET` / `DB_PASSWORD` / `WXXM_DEV_PASSWORD` 一律环境变量；日志与审计经 `AuditSanitizer` 脱敏。
5. 500 响应只含 traceId；堆栈只进服务端日志。
