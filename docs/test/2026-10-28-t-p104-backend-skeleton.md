# T-P104 / T-P112 验证报告（后端公共骨架 + 开发期口令置备）

- **日期**：2026-10-28
- **执行**：主理人 Agent（单 Agent 串行，无外部 QA）
- **代码基线**：`docs/p0-archaeology` @ `5195a4a`（T-P111 收尾提交，未推送）
- **本轮新增**：`backend/`（仅此目录；`db/**` 零改动）
- **交付提交**：`65e49a7`（本地，未推送）
- **门禁命令**：`cd backend && mvn -o test` / `cd backend && mvn -o -Pit test`

> **证据纪律**：本文件所有数字都来自本轮真实命令输出；未执行的项显式标 ⏸。

## 0. 结论摘要

| # | 验收项 | 结果 | 证据 |
|---:|---|---|---|
| 1 | T-P112 开发凭据置备可重复 + 两类口令分层 ADR | ✅ 通过 | 第 5 节 + `ADR-0047` |
| 2 | 占位口令 `CHANGE_ME` 稳定真实 HTTP 401 | ✅ 通过 | 第 3/4/5 节 |
| 3 | 后端可构建、可启动、可连库 | ✅ 通过（见第 1/2/6 节） | `mvn -o test` + `java -jar` 全上下文启动 |
| 4 | 接入既有 Flyway 链且不重建库（启动后无新行） | ✅ 通过 | 第 6 节 |
| 5 | 统一响应/异常符合契约（8 条切片） | ✅ 9/9（8 条 + 1 附加正例） | 第 3 节 |
| 6 | 认证失败真实 401 | ✅ 通过 | 第 3/4 节 |
| 7 | 权限不足真实 403 | ✅ 通过 | 第 3/4 节 |
| 8 | RBAC 路径无 `sys_menu.status` 过滤 + 反例 | ✅ 通过 | 第 4 节第 9 条 |
| 9 | TECH / FIN 关键权限（`/api/auth/me` 正反例） | ✅ 通过 | 第 4 节第 6/7 条 |
| 10 | `shouldAllowTechSubmitDiagnosis` 三层口径 | **层 1 已有（T-P111）/ 层 2 本轮完成 / 层 3 ⏸ 挂 T-P108** | 第 4 节、第 9 节 |
| 11 | `migrate.sh` 篡改态 fail-loud 实测 | ✅ 实测（exit=1 + checksum mismatch 原文） | 第 7 节 |
| 12 | 自动化测试真实报告 | ✅ 37 单测 + 23 集成 = 60 | 第 2 节 |
| 13 | 原库/参考仓库未被未授权修改 | ✅ `wxxm` 0 表 / `lims` 28 表 / `_reference/lims` 干净 | 第 8 节 |
| 14 | Git/文档/索引/交接一致；`db/**` 零改动 | ✅ `git status --porcelain -- db/` 为 0 行 | 第 8 节 |
| 15 | 独立 QA 收敛 P0/P1 | ⏸ **未做独立 QA**（本轮单 Agent，作者不能自评） | 第 9 节 |

## 1. 技术栈实测（依赖树，不是 POM 自述）

命令：`mvn -B dependency:tree -DoutputFile=...`（输出 110 行，存 `_logs/deps.txt`）。关键行：

```
+- org.springframework.boot:spring-boot-starter-flyway:jar:4.1.2
|  \- org.springframework.boot:spring-boot-flyway:jar:4.1.2
|     \- org.flywaydb:flyway-core:jar:12.4.0
+- com.baomidou:mybatis-plus-spring-boot4-starter:jar:3.5.18
|  +- com.baomidou:mybatis-plus-core:jar:3.5.18
|  +- com.baomidou:mybatis-plus-spring-boot-autoconfigure:jar:3.5.18
+- com.mysql:mysql-connector-j:jar:9.7.0:runtime
+- io.jsonwebtoken:jjwt-api:jar:0.12.6 / jjwt-impl / jjwt-jackson
|  \- com.fasterxml.jackson.core:jackson-databind:jar:2.21.7:runtime
|  |  \- tools.jackson.core:jackson-databind:jar:3.1.7:compile
|  |  +- org.apache.tomcat.embed:tomcat-embed-core:jar:11.0.27
|  \- com.zaxxer:HikariCP:jar:7.0.2
   +- org.springframework.security:spring-security-core:jar:7.1.2
   \- org.springframework.security:spring-security-web:jar:7.1.2
```

- **Jackson 2 与 Jackson 3 同时存在已实测**：业务 JSON 走 Jackson 3（`tools.jackson.*`，Boot 注入），jjwt 内部用 Jackson 2（`com.fasterxml.jackson.*`）。二者包名不同、**不共用 ObjectMapper**；安全层的 401/403 报文干脆不依赖 ObjectMapper（手写固定 JSON）。
- 编译目标 Java 17，实际 JDK **21.0.12.1**（`maven.compiler.release=17`）。
- Boot 4 的 Web 切片测试注解已迁到 `spring-boot-webmvc-test`（`org.springframework.boot.webmvc.test.autoconfigure`），`spring-boot-starter-test` 不再自带 —— 不引它则 `WebMvcTest` 直接编译不过。

## 2. 门禁结果

| 门禁 | 命令 | 结果 | 数字 |
|---|---|---|---|
| 单测/切片（默认、离线） | `cd backend && mvn -o test` | ✅ BUILD SUCCESS，exit 0 | **Tests run: 37, Failures: 0, Errors: 0, Skipped: 0** |
| 集成（显式 `-Pit`，离线） | `cd backend && mvn -o -Pit test` | ✅ BUILD SUCCESS，exit 0 | **Tests run: 23, Failures: 0, Errors: 0, Skipped: 0** |

单测 37 = `AuthErrorMappingTest` 9 + `AuditSanitizerTest` 2 + `DevCredentialGuardTest` 4 + `DevProvisionGateTest` 3 + `IdempotencyServiceTest` 4 + `JsonCanonicalizerTest` 6 + `JwtServiceTest` 5 + `PasswordPolicyTest` 4。
集成 23 = `AuthFlowIT` 14 + `AuthLiveHttpIT` 6 + `DevProvisioningIT` 3。
无 DB 时集成测试自动跳过（```EnabledIfEnvironmentVariable(DB_PASSWORD)`，`disabledReason` 写明"未设置 DB_PASSWORD"）。

## 3. 统一响应与错误映射（八条清单逐条）

切片：```WebMvcTest(controllers=ErrorProbeController)` + mock service 抛异常 + **真令牌**（同一 `JwtService` 签发、真过滤器解析），不用 `WithMockUser`。

| # | 场景 | 断言 | 实测 |
|---:|---|---|---|
| 1 | `ConflictException(4106)` | HTTP 409 + `code=4106` | ✅ |
| 2 | `KeyReusedException(4202)` | HTTP 422 + `data.reason=IDEMPOTENCY_KEY_REUSED` | ✅ |
| 3 | `BusinessException(4101)` | **HTTP 200** + `code=4101`（两层语义） | ✅ |
| 4 | 参数校验失败（`{}` 提交给 ```Valid` DTO） | 真 HTTP 400 | ✅ |
| 5 | 未认证 | 真 HTTP 401（不是 200 包 code） | ✅ |
| 6 | 已认证但无 `diagnosis:write` | 真 HTTP 403 | ✅ |
| 7 | 资源不存在 | HTTP 404 + JSON | ✅ |
| 8 | 未知异常（消息里塞了 SQL / 假哈希 / key） | HTTP 500 + 仅 `data.traceId`；`msg` 不含 SQL/secret | ✅ |
| +1 | 有 `diagnosis:write` 访问受保护切片端点 | HTTP 200 | ✅ |

实现口径（`ADR-0049`）：业务拒绝＝200+code；409＝`ConflictException`；422＝`KeyReusedException`+`data.reason`；500 只回 traceId，堆栈只进服务端日志。

## 4. 认证与授权（9 条权限清单 + 真实 HTTP）

`AuthFlowIT`（```SpringBootTest` + MockMvc + `wxxm_test` + `Transactional` 回滚）14 条；`AuthLiveHttpIT`（`RANDOM_PORT` 真 Tomcat + 真 socket + `/api` context-path）6 条。

| # | 要求 | 测试 | 结果 |
|---:|---|---|---|
| 1 | 无 Token 访问受保护接口 -> 真 401 | `shouldReturnReal401WithoutValidToken` / `shouldRejectMeWithoutToken` | ✅ 401 |
| 2 | 无权限用户 -> 真 403 | `shouldReturnReal403ForFinOnProbe` / `shouldMapAccessDeniedTo403` | ✅ 403 |
| 3 | 合法开发用户登录成功 | `shouldServeLoginAndMeOverRealHttp` / `shouldLoginAndExposeTechPerms` | ✅ 200 + code=0 |
| 4 | 错误口令与占位口令均真 401 | `shouldRejectWrongPassword` / `shouldReturnReal401ForPlaceholderPassword` / `shouldRejectPlaceholderPassword` | ✅ 401 |
| 5 | 非管理员按实际权限矩阵鉴权 | FIN 无 `quote:confirm`（`shouldNotGrantStaffPermsToFin`） | ✅ |
| 6 | TECH 的 `diagnosis:write` 可读（`/auth/me` 断言） | `shouldLoginAndExposeTechPerms` + `shouldServeLoginAndMeOverRealHttp` | ✅ perms 含 `diagnosis:write` |
| 7 | FIN 不具备 `quote:confirm`（`/auth/me` 反例） | `shouldNotGrantStaffPermsToFin` / `shouldReturnReal403ForFinOnProbe` | ✅ 不含 |
| 8 | 客户主体不会自动获得员工角色 | `shouldNotGrantStaffRolesToCustomerSubject` / `shouldReturnReal403ForCustomerSubject` | ✅ perms 恰 2 个 `*:self`、探针 403 |
| 9 | `status=0` 菜单夹具的权限码仍被加载 | `shouldLoadPermsOfDisabledMenu` | ✅ 仍含 `it:probe:disabled` + `diagnosis:write` |

附加用例：`shouldReloadPermsRealtime`（删 `sys_role_menu` 后 `/me` 立即不含该码）、`shouldRejectUnknownLoginFields`（登录体带 `role` -> 400）、`shouldRotateRefreshToken`、`shouldRejectAccessTokenAsRefresh`、`shouldKeepTokenValidAfterLogout`、`shouldRejectExpiredAccessToken`、`shouldServeHealthAndJson404`（内含未知路径 JSON 404 断言）。

> **勘误（`T-P115` `QA115-D04`，2026-10-28）**：本行原写 `shouldReturnJson404ForUnknownPath`，该测试方法**不存在**；真实的 404 断言在 `AuthLiveHttpIT.shouldServeHealthAndJson404`（`AuthLiveHttpIT.java:199`）。已按 QA 结论更正。第 9 行的 `shouldLoadPermsOfDisabledMenu` 在 `T-P107` 中已按 `ADR-0053` 升格为 `AuthFlowIT.shouldStillLoadPermsOfDisabledMenuRow`（语义由"反例"变为"正例：菜单 status 只管渲染"）。

**RBAC SQL 口径**（`RbacMapper`）：

```sql
SELECT DISTINCT m.perm_code
  FROM sys_user u
  JOIN sys_user_role ur ON ur.user_id = u.id
  JOIN sys_role_menu rm ON rm.role_id = ur.role_id
  JOIN sys_menu m ON m.id = rm.menu_id
 WHERE u.username = #{username}
   AND u.deleted_at IS NULL
   AND m.perm_code IS NOT NULL
```

**与任务书给的口径的差异（已按真实 DDL 修正）**：`sys_user` 没有 `deleted` 列（只有 `deleted_at DATETIME(3) NULL`，见 `ADR-0007`/`ADR-0038`），权限列名是 `sys_menu.perm_code` 而非 `permission`。因此写成 `u.deleted_at IS NULL` + `m.perm_code IS NOT NULL`。**没有**追加 `m.status` / `r.status` 过滤（`STATUS` R17 口径），反例测试见上表第 9 条。

## 5. T-P112 开发期口令置备（8 条验收）

实现：`DevCredentialService`（七道闸门）+ `DevCredentialProvisionRunner`（```Profile("dev")` + `ConditionalOnProperty(wxxm.dev.provision.enabled=true)`）。

| # | 验收 | 证据 | 结果 |
|---:|---|---|---|
| 1 | 合法开发账号可按流程创建或更新 | `java -jar … --spring.profiles.active=dev --wxxm.dev.provision.enabled=true --spring.main.web-application-type=none` -> `provision OK: database=wxxm_test users=[admin, tech01, cs01] rows=3 encoder=BCrypt(10)`；`DevProvisioningIT.shouldProvisionAndBeIdempotent` | ✅ |
| 2 | 口令以正确安全编码保存 | 库里 `password_hash` 为 `$2…` 60 字符且 `BCryptPasswordEncoder.matches` 为 true（IT 断言） | ✅ |
| 3 | 错误口令不能登录 | `shouldRejectWrongPassword` / 真机 401 | ✅ |
| 4 | `CHANGE_ME` 占位口令稳定 401 | `shouldRejectPlaceholderPassword` + `shouldReturnReal401ForPlaceholderPassword`（同时用 `CHANGE_ME` 与正常口令各试一次） | ✅ |
| 5 | 未明确启用时默认关闭 | `DevProvisionGateTest.runnerAbsentByDefault`（无 bean）+ 服务内 `enabled=false` 直接拒绝 | ✅ |
| 6 | 生产配置不能置备 | `DevCredentialGuardTest.shouldRefuseOnProdProfile` + 服务内 `acceptsProfiles("prod")` 即抛 | ✅ |
| 7 | 重复执行不产生重复用户/角色关联 | 二跑 `rows=3`；`sys_user=5 / sys_user_role=5 / sys_role_menu=111` 不变（IT + 真机各验一次） | ✅ |
| 8 | 秘密未进版本控制/日志/报告 | 置备日志只有 `database/users/rows`；`AuditSanitizer` 单测覆盖口令/token/secret 脱敏；`git grep` 无口令 | ✅ |

**防后门反例**：`CHANGE_ME` 作为口令必须 401。实现里"哈希不是合法 BCrypt -> 直接 401"（不进入 `matches`、更不跳过校验）；测试用"占位哈希 + `CHANGE_ME` 口令"和"占位哈希 + 正常口令"两条同时钉死。

## 6. Flyway 双入口禁令（启动前后对比）

- 配置：`spring.flyway.enabled: false`（`application.yml`），依赖侧仍保留 `spring-boot-starter-flyway`，所以"禁用"是**真的关掉了一个本可生效的自动配置**，不是没引依赖。
- 启动期只读自检：`SchemaReadinessChecker`（`ApplicationRunner`, `Order(0)`）只查 `information_schema.TABLES` 与 `flyway_schema_history`，**不写库、不迁移**；缺表或存在 `success=0` 即拒绝启动。
- 证据（本轮实际命令）：

```
$ mysql … -e "SELECT installed_rank,version,description,checksum,success,installed_on FROM wxxm_test.flyway_schema_history ORDER BY installed_rank"
# 应用启动前后各取一次快照，Compare-Object 结果：
diff=0
```

启动日志原文：`schema readiness OK: flyway_schema_history present, latest applied version=9`。

## 7. G-05：`migrate.sh` 篡改态 fail-loud 实测

**方法**：把 `db/` 整体复制到 `_logs/g05/db`（隔离副本），只把 `TARGET_DB` 从 `wxxm_test` 改成一次性库 `wxxm_g05`，其余逻辑逐字节保留；先正常迁移，再往副本里的 `V3__order_core.sql` 追加一行注释制造 checksum 漂移，再迁移一次。

**实测输出（原文摘录）**：

```
=== [2] 正常迁移（期望 exit 0）===
NORMAL_EXIT=0
[INFO] Successfully applied 10 migrations to schema wxxm_g05, now at version v9 (execution time 00:01.139s)
=== [4] 篡改后再次迁移（期望非零 exit）===
TAMPERED_EXIT=1
[ERROR] Failed to execute goal org.flywaydb:flyway-maven-plugin:12.4.0:migrate (default-cli) on project wxxm-db: org.flywaydb.core.api.exception.FlywayValidateException: Validate failed: Migrations have failed validation
[ERROR] Migration checksum mismatch for migration version 3
=== [5] 断言（自动化判据）===
[PASS] 正常迁移 exit=0
[PASS] 篡改态 exit=1 (非零)
[PASS] 失败原因包含 checksum mismatch
[PASS] 失败原因原文可定位
G05_PASS=4 G05_FAIL=0
```

- 失败**未被管道/shell 吞掉**：退出码就是 `migrate.sh` 的退出码（1），脚本自身 `set -euo pipefail` + `if mvn …; then … else MIGRATE_STATUS=$?` 的取码方式生效。
- **正式 `wxxm_test` 零变化**：见第 8 节（flyway 历史 diff=0），一次性库 `wxxm_g05` 在库名断言通过后被删除。
- 环境坑（已排除后重测）：本机 MSYS 缺 `/bin/sh`，Maven 的 `mvn` 脚本首行 `#!/bin/sh` 会报 `bad interpreter`（exit 126）；用 `#!/Git/bin/bash` 的 wrapper 直接 `exec /Git/bin/bash mvn` 后正常。**这是环境问题，不是脚本问题**，此处留痕避免后人误判为 G-05 未通过。

## 8. 数据库不变量（本轮前后）

| 项 | 值 | 结论 |
|---|---|---|
| `SHOW DATABASES` | `information_schema, lims, mysql, performance_schema, sys, wxxm, wxxm_spike, wxxm_test` | ✅ 无新增残留库（`wxxm_g05` 已删） |
| `wxxm` 表数 | **0** | ✅ 未被触碰 |
| `lims` 表数 | **28** | ✅ 未被触碰 |
| `wxxm_test` 表数 | **25**（24 业务表 + `flyway_schema_history`） | ✅ |
| `flyway_schema_history` | 10 行，与开工基线 `Compare-Object` **diff=0** | ✅ 双入口未失守 |
| `sys_user / sys_role_menu / sys_menu / customer` | 5 / 111 / 37 / 0 | ✅ 种子行数未漂移，夹具全回滚 |
| `it%` / `itlive_%` 残留 | **0** | ✅ |
| `_reference/lims` | `git status --porcelain` 空 | ✅ |
| 仓库 `db/**` | `git status --porcelain -- db/` **0 行** | ✅ 冻结遵守 |

置备后账号状态（**只记状态、不记任何密文**）：`admin/cs01/tech01` 已是 BCrypt 密文；`manager/qc01` 仍是 `CHANGE_ME`（恰好用来做占位口令反例）。

## 9. 未执行 / 已知限制（不得当作已通过）

| 项 | 状态 | 原因 |
|---|---|---|
| `shouldAllowTechSubmitDiagnosis` **层 3**（业务端到端 `POST /orders/{id}/actions`） | ⏸ 未运行 | 业务端点属 `T-P108`；本轮只交层 2（登录 -> 令牌 -> ```PreAuthorize` -> 真 401/403） |
| 独立 QA（作者不得自评） | ⏸ 未做 | 本轮单 Agent；独立评审项留给下一轮 |
| B2~B8 业务端点 | ⏸ 未实现 | 明确禁止提前实现 |
| 幂等拦截器挂端点 | ⏸ 未挂 | 骨架期只交 `IdempotencyService` 纯逻辑 + 单测（无端点可挂 = 无判据） |
| 令牌即时吊销 / 登录失败计数 | ⏸ 未实现 | 契约第 2 节已披露限制；`V9-6` 候选 |
| 独立进程 `java -jar` 监听 8081 的存活探测 | ⏸ 未做 | 宿主环境对"脱离子进程"会报 job runner 异常（本轮实测两次）；改用两路等价证据：① `java -jar … --spring.main.web-application-type=none` 全上下文启动 + 连库 + 写入；② `AuthLiveHttpIT` 用真 Tomcat + 真 socket 打 `/api/…` |

## 10. 复现命令（照抄可跑）

```bash
# 0) 环境（口令只在本会话）
export JAVA_HOME='<你的 JDK 21 安装路径>'   # 原记录为作者本机路径，已改为占位以便他机复现
export DB_PASSWORD='<本机口令>'

# 1) 单测 / 切片（不碰库）
cd backend && mvn -o test

# 2) 集成（wxxm_test；**不要**与 db/verify 同时跑）
cd backend && mvn -o -Pit test

# 3) 开发口令置备（演示用；口令与账号只走环境变量）
export WXXM_JWT_SECRET='<>=32 字节随机串>'
export WXXM_DEV_PASSWORD='<自定口令，>=8 位且非 CHANGE_ME>'
export WXXM_DEV_USERS=admin,tech01,cs01
java -jar backend/target/wxxm-backend-0.1.0-SNAPSHOT.jar \
  --spring.profiles.active=dev --wxxm.dev.provision.enabled=true \
  --spring.main.web-application-type=none

# 4) G-05 fail-loud（隔离副本 + 一次性库）
bash _logs/g05-verify.sh    # 见本轮 journal；脚本不在仓库内
```
