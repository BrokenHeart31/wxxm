# T-P115 · T-P104 后端公共骨架 · 独立 QA 复核报告

- **任务编号**：`T-P115`
- **审核者**：QA Agent（严过关 / `software-qa-engineer`），**非**被审计代码作者
- **被审计提交（冻结身份）**：`b6e9809249229fbe2902ec084c62f1a9f9991c04`（分支 `feat/p1-exit-p2-core`）
- **审计日期**：2026-10-28
- **作者**：主理人 Agent（单 Agent 串行）· 作者未参与本报告任何判定
- **证据纪律**：本文件所有数字与输出均来自本轮真实命令；未执行的项显式标 ⏸，**无任何推测数字**。
- **硬约束遵守声明**：未修改 `backend/src/**`、`db/**`、`pom.xml`；未执行 `git push/commit/checkout/reset/stash`；只连过 `wxxm_test` 与一次性库 `wxxm_g05b`（已 DROP）；未删除或改写任何既有测试；未与 `db/verify` 并发运行。

---

## 0. 结论摘要

### 0.1 16 项审计面结论

| # | 审计面 | 结论 | 关键证据 |
|---:|---|---|---|
| 1 | 开发期凭据置备七道闸门真实性与不可绕过性 | ✅ 通过（附 D07 表述瑕疵） | `DevCredentialService.java:72-129`；库内实测 `$2a$10$`/60 字符 |
| 2 | `CHANGE_ME` 恒 401、不进 `matches`、不泄露存在性 | ✅ 通过 | `AuthService.java:82-89`；`UnauthorizedException.GENERIC_MESSAGE` 统一文案 |
| 3 | 登录/签发/刷新/注销契约一致性；access↔refresh 互换；logout 后 access | ✅ 通过（附 D01/D02/D03） | 契约 §2 已知限制③ 已披露 → 非缺陷；D01 属审计字段违背 |
| 4 | JWT 过滤器只注册一次；`permitAll` 最小化 | ✅ 通过 | `SecurityConfig.java:48-54, 69-71`；真 socket 用例全通（双重注册会全员 401） |
| 5 | `/auth/me` 每次实时查库、不认客户端 `userId` | ✅ 通过（附 D12） | `AuthController.java:43-49` 无参数绑定；`shouldReloadPermsRealtime` |
| 6 | RBAC JOIN 链、无 `status` 过滤、37/111 基线、TECH/FIN 关键授权 | ✅ 通过 | 真实 SQL 复核：`sys_menu=37 sys_role_menu=111`；TECH `diagnosis:write=1`，FIN `quote:confirm=0` |
| 7 | 401/403 真状态码；异常出口覆盖 8 类；500 不吐堆栈 | ✅ 通过 | 真 socket 401/403/404；切片 9/9；500 仅回 `traceId` |
| 8 | 日志无口令/Token/`password_hash`/JWT secret；`AuditSanitizer` 充分性 | ✅ 通过（附 D01/D11） | 日志扫描 0 命中；D01 为字段缺失而非泄露 |
| 9 | Flyway 自动迁移真关闭，启动只读校验 | ✅ 通过 | `application.yml:25-26`；依赖仍在（`pom.xml:53`）；3 次上下文启动均 `schema readiness OK`，无 `Migrating` 行 |
| 10 | 默认串只允许 `wxxm_test`；缺 `DB_PASSWORD`/`WXXM_JWT_SECRET` fail-fast | ✅ 通过 | 两次实测 `EXIT=1` + 点名错误信息 |
| 11 | 后端真实构建 `mvn -o -B test` | ✅ 通过 | `Tests run: 37, Failures: 0, Errors: 0, Skipped: 0`，exit 0 |
| 12 | 集成测试 `mvn -o -B -Pit test` | ✅ 通过 | `Tests run: 23, Failures: 0, Errors: 0, Skipped: 0`，exit 0（无跳过） |
| 13 | `migrate.sh` 篡改态退出码 | ✅ 通过 | 正常 `exit=0` / 篡改 `exit=1` + `Migration checksum mismatch`；`wxxm_test` 历史 `diff=0`；`wxxm_g05b` 已 DROP |
| 14 | `shouldAllowTechSubmitDiagnosis` 三层口径 | ✅ 通过（层 3 ⏸ 依约挂 T-P108） | 层 1 DB 断言复算一致；层 2 真 200/403；层 3 本版本**确实无法**完成（无 `/orders/{id}/actions`） |
| 15 | 未被任何测试覆盖的关键安全断言 | ⚠️ **存在缺口（8 项，见 §2.15）** | 见 D02/D03/D08/D11/D14 |
| 16 | 治理一致性（文档是否与实际可复现结果一致） | ⚠️ **不一致（4 处）** | D04/D05/D06 + 提交号指向 |

### 0.2 缺陷计数

| 级别 | 数量 | 编号 |
|---|---:|---|
| **P0（阻断）** | **0** | — |
| **P1（严重）** | **1** | D01 |
| **P2（一般）** | **4** | D02、D03、D04、D05 |
| **P3（建议）** | **9** | D06 ~ D14 |
| 合计 | 14 | |

### 0.3 P1 退出门禁判定

> **判定：修复后重审（P0 = 0，P1 = 1）**

理由：**P0 = 0**（未发现安全漏洞、数据损坏、核心不可用）；**P1 = 1**（`QA115-D01`：`auth.logout` 审计 `actor=null` 且缺契约 §2.1 ⑫ 明确要求的 `userId` 字段，可在日志里直接复现）。该缺陷**不影响鉴权正确性**（无绕过、无越权），属审计可追溯性契约违背，修复面极小（一处 `JwtService.parse` 回填 + 一处 `AuthService.logout` 取值），**不构成阻塞**。故判 **修复后重审**，而非"阻塞"；修复后请按 §4 的最小复核清单回归（无需重跑全量 16 项）。

---

## 1. 冻结身份复算（开工第一步）

### 1.1 命令与结果

仓库状态：

```bash
source /d/wxxm/_logs/env.sh
cd /d/wxxm
git rev-parse HEAD          # b6e9809249229fbe2902ec084c62f1a9f9991c04
git status --porcelain      # (空 —— 开工瞬间工作区 clean)
git branch --show-current   # feat/p1-exit-p2-core
```

聚合哈希复算方法（**先反解口径，再独立重算**）：以 `_logs/freeze/manifest.txt` 给出的三个 `LFNORM_SHA256` 为待比对值，先用 `_logs/freeze/files-backend.txt` 的单文件哈希校验"单文件 = LF 归一化后 sha256"这一层，确认后按"每行 `sha256<两空格><相对路径>` 排序拼接后整体 sha256"复算聚合值：

```bash
cd /d/wxxm && mkdir -p _qa115
for s in backend db docs/api; do
  out=_qa115/files-$(echo "$s" | tr '/' '_').recomputed.txt
  : > "$out"
  for f in $(awk '{print $2}' "_logs/freeze/files-$(echo "$s" | tr '/' '_').txt"); do
    h=$(perl -pe 's/\r\n/\n/g' "$f" | sha256sum | cut -d' ' -f1)
    printf '%s  %s\n' "$h" "$f" >> "$out"
  done
  sort -k2 "$out" -o "$out"
  echo "$s files=$(wc -l < "$out") agg=$(sha256sum < "$out" | cut -d' ' -f1)"
done
```

实测输出（原文）：

```
backend files=69 agg=42a3b54e06440d1303dca1a030c92afebc8a94626c25b4bcd30f58e1850bbf56
db files=22 agg=15591081ce18d408d853c51674309ba52318bb32e76a5aeb14d3b99517121ef9
docs/api files=6 agg=828302fa7e643fb73bca6a3aa786c7a6c11c3a8742c26c449f424133ad4fc8ae
```

### 1.2 与冻结清单比对

| Scope | 文件数（复算 / 清单） | 复算聚合 sha256 | 清单声明 | 一致 |
|---|---|---|---|---|
| `backend/**` | 69 / 69 | `42a3b54e…0bbf56` | `42a3b54e…0bbf56` | ✅ |
| `db/**` | 22 / 22 | `15591081…121ef9` | `15591081…121ef9` | ✅ |
| `docs/api/**` | 6 / 6 | `828302fa…ad4fc8ae` | `828302fa…ad4fc8ae` | ✅ |

### 1.3 文件集合完整性（防"清单漏登一个文件"）

```bash
diff <(git ls-files backend | sort) <(awk '{print $2}' _logs/freeze/files-backend.txt | sort) && echo "(no diff)"
diff <(git ls-files db | sort)      <(awk '{print $2}' _logs/freeze/files-db.txt | sort)      && echo "(no diff)"
diff <(git ls-files docs/api | sort) <(awk '{print $2}' _logs/freeze/files-docs_api.txt | sort) && echo "(no diff)"
```

实测：三行均 `(no diff)`；`git ls-files backend | wc -l` = `69`。

**结论：冻结身份完全一致，审计对象可信，继续。**

> **披露（重要）**：审计过程中发现工作区出现 ` M DECISIONS.md`（18 insertions / 42 deletions，内容是把 `ADR-0010/0016/0018/0019/0028/0033` 移入归档索引）。该改动**不在本轮冻结范围**（`backend/**`、`db/**`、`docs/api/**` 三处 `git status --porcelain` 始终为空），且非本人所写 —— 属并行推进的其他成员编辑。因此本报告涉及 `DECISIONS.md` 的行数一律用 **HEAD 版本**（`git show HEAD:DECISIONS.md | awk 'END{print NR}'`），不采信与被审计提交无关的工作区状态。

---

## 2. 逐项审计证据

> 每条均给"命令 → 输出 → 判定"。代码定位使用 `文件:行号`。

### 2.1 开发期凭据置备：七道闸门是否真实存在且不可绕过

**闸门逐条定位**

| # | 闸门 | 代码位置 | 实现事实 |
|---:|---|---|---|
| 1 | prod profile → 拒绝 | `backend/src/main/java/com/wxxm/service/DevCredentialService.java:72-74` | `environment.acceptsProfiles(Profiles.of("prod"))` → `IllegalStateException` |
| 2 | 未启用 → 拒绝 | `DevCredentialService.java:75-77` | `!properties.isEnabled()` → 拒绝；默认值 `WxxmDevProperties.java:10` = `false`；`application.yml:53` 默认 `false` |
| 3 | 口令策略 | `DevCredentialService.java:78` → `service/PasswordPolicy.java:25-37` | 空/长度 8~72/denylist（含 `change_me`） |
| 4 | `SELECT DATABASE()` 库名断言 | `DevCredentialService.java:80-89` | 查询失败也拒绝（`:83-85`），不与配置比对通过即中止 |
| 5 | 账号必须已存在 | `DevCredentialService.java:97-103`（先整体校验）→ `:111-118`（写入，`rows!=1` 即抛） | 只 `updateById`，**无任何 INSERT**（`SysUserMapper` 只有 `findActiveByUsername`，`mapper/SysUserMapper.java:11-22`） |
| 6 | BCrypt(10) | `security/SecurityConfig.java:36-40`（全项目唯一 `PasswordEncoder` Bean，strength=10）→ `DevCredentialService.java:107` | 无第二处 `new BCryptPasswordEncoder` |
| 7 | 不落日志 | `DevCredentialService.java:122-125` | 审计 detail 只有 `database/users/rows`；日志只有 `database/users/rows/encoder` |

**入口收敛（防"绕过服务直接建号"）**

```
$ grep -rn "Mapping(" backend/src/main/java --include=*.java
AuthController.java:32/38/43/51  → /auth/login /refresh /me /logout
AuthorizationProbeController.java:30 → /probe/diagnosis-write
HealthController.java:26 → /health
```

**没有任何 HTTP 端点暴露置备能力**；`DevCredentialProvisionRunner` 三重约束 `@Profile("dev")` + `@ConditionalOnProperty(...enabled=true)` + `@Order(10)`（`service/DevCredentialProvisionRunner.java:28-31`），且服务内部再独立复核闸门 1/2（纵深防御）。

**真库侧实证（口令形态，不打印密文）**

```bash
mysql -N -B wxxm_test -e "SELECT username, LENGTH(password_hash), LEFT(password_hash,7) FROM sys_user ORDER BY id;"
```

```
admin	60	$2a$10$
manager	9	CHANGE_
cs01	60	$2a$10$
tech01	60	$2a$10$
qc01	9	CHANGE_
```

→ 与 `STATUS.md:65`「`admin/cs01/tech01` 已置备；`manager/qc01` 仍 `CHANGE_ME`」**完全一致**；cost 因子实测为 **10**。

**判定：✅ 通过**（七道闸门全部真实存在、顺序与文档一致、无旁路入口）。表述瑕疵见 `QA115-D07`（闸门 4 判据与闸门 2 同源配置，"不可绕过"措辞偏强）。

---

### 2.2 BCrypt 校验与占位密码拒绝

**代码**：`AuthService.java:82-89`

```java
boolean bcrypt = user.getPasswordHash() != null && BCRYPT_PATTERN.matcher(user.getPasswordHash()).matches();
if (!bcrypt) { throw denied(username, "PLACEHOLDER_PASSWORD", ip); }   // 不进入 matches
if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) { throw denied(username, "BAD_CREDENTIAL", ip); }
```

- 形态正则 `AuthService.java:46`：`^\$2[aby]\$\d{2}\$[./A-Za-z0-9]{53}$` → `CHANGE_ME`（9 字符）不匹配 → 走 `:85`，**永不进入 `matches`**。
- 文案统一：`common/exception/UnauthorizedException.java:10-14` `GENERIC_MESSAGE = "用户名或密码错误"`，`denied()` 一律 `new UnauthorizedException()`（无参，用通用文案）→ 用户不存在 / 停用 / 占位 / 口令错 **四态同文案**。
- 存在性差异只进**服务端**日志（`reason=PLACEHOLDER_PASSWORD` 等，`AuthService.java:172`），不进响应体 —— 符合契约 §2.1 login ⑪。

**测试覆盖**：`AuthFlowIT.shouldRejectPlaceholderPassword`（占位哈希 + `CHANGE_ME`、占位哈希 + 正常口令，两条都断言 401）、`AuthLiveHttpIT.shouldReturnReal401ForPlaceholderPassword`（真 socket 401）、`DevProvisioningIT.shouldRefusePlaceholderPassword`（拒绝写入且原值不变）。

**判定：✅ 通过**。

---

### 2.3 登录 / 签发 / 刷新 / 注销行为；access↔refresh 互换；logout 后 access

| 检查点 | 契约依据 | 实现 | 实测 |
|---|---|---|---|
| 登录返回双 token + `user{...}` | §2.1 login ⑩ | `LoginResponse`（`service/AuthService.java:104-106`） | `AuthFlowIT.shouldLoginAndExposeTechPerms` 200 + `code=0` |
| 刷新轮换（新 refresh，jti 变化） | §2.1 refresh ②⑩ | `AuthService.java:130-134` 重签双 token | `shouldRotateRefreshToken` 断言 jti 不同 + 新 access 可用 |
| refresh 返回体**不含** `perms[]` | §2.1 refresh ⑩ | `TokenPairResponse(access, refresh, expiresIn)` 三段 | 代码层一致 |
| typ 隔离：access 不能当 refresh | §2.1 refresh ⑤ + `JwtService.parse` 注释 | `JwtService.java:99-105` | `shouldRejectAccessTokenAsRefresh` 401 |
| typ 隔离：**refresh 不能当 access** | 同上（反方向） | `JwtAuthenticationFilter.java:45` 固定 `parse(raw, TYP_ACCESS)` | **无测试** → `QA115-D03` |
| 主体停用后 refresh 失效 | §2.1 refresh ⑤ | `AuthService.java:121-124` | **无测试** → `QA115-D02` |
| logout 仅审计、不吊销 | §2 已知限制③ + `ADR-0048` ③ | `AuthService.java:160-167` | `shouldKeepTokenValidAfterLogout`（logout 200 后同 token 仍可 `/me` 200） |

**logout 后 access 仍可用：属"已披露限制"，不是缺陷。** 依据 `docs/api/api-spec.md:71` 已知限制③「登出只是客户端删令牌，**不是服务端注销**」，实现与本表契约逐字一致，且 `AuthService.java:159` 注释与 `ADR-0048` 均留痕。**但** logout 的**审计字段**背离契约 §2.1 logout ⑫，是独立缺陷 → `QA115-D01`（见 §3）。

**判定：✅ 通过**（行为正确；审计字段问题另计 D01）。

---

### 2.4 JWT 过滤器执行与安全链

**双重注册历史缺陷的修复真实存在**：

```java
// SecurityConfig.java:48-54
@Bean
public FilterRegistrationBean<JwtAuthenticationFilter> jwtAuthenticationFilterRegistration(
        JwtAuthenticationFilter filter) {
    FilterRegistrationBean<JwtAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
    registration.setEnabled(false);      // 只保留安全链内那一次
    return registration;
}
```

`JwtAuthenticationFilter` 带 `@Component`（`JwtAuthenticationFilter.java:26`）→ Boot 默认会再注册一个 servlet 过滤器；此处显式 `setEnabled(false)` 关闭自动注册，并只通过 `addFilterBefore(...)`（`SecurityConfig.java:75`）注入一次。

**`permitAll` 范围（最小化检查）**：

```java
// SecurityConfig.java:32-34, 68-71
PUBLIC_PATHS = { "/auth/login", "/auth/refresh", "/health" };
.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
.requestMatchers(PUBLIC_PATHS).permitAll()
.anyRequest().authenticated()
```

- 业务端点 `POST /health` 不存在，`/health` 只读 → 匿名可接受。
- `/api/probe/**` 未 `permitAll`（需认证 + `@PreAuthorize`）✔
- 未出现 `permitAll("/**")`、未出现 `csrf().disable()` 之外的过度放宽。

**行为级反证（比代码阅读更强）**：若双重注册回归，`OncePerRequestFilter` 的 already-filtered 标记会让安全链内那次被跳过 → **所有受保护端点恒 401**。实测 `AuthLiveHttpIT`（真 Tomcat + 真 socket + 真 `/api` context-path）6/6 通过，其中 `shouldServeLoginAndMeOverRealHttp` 拿到 200 且 `/auth/me` 含 `diagnosis:write`：

```
Tests run: 6, Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.it.AuthLiveHttpIT
```

→ 说明真实 servlet 容器里过滤器**确实只生效一次**且身份写入 `SecurityContext`。
（不足：没有一条断言直接钉住 `registration.isEnabled()==false` 这个"修复点"本身，只能靠行为间接守护 → 归入 §2.15 缺口清单第 5 项。）

**判定：✅ 通过**。

---

### 2.5 `/auth/me` 实时查库与"不认客户端 userId"

**代码**：`AuthController.java:43-49` —— 方法签名只有 `@AuthenticationPrincipal AuthPrincipal principal`，**没有任何 `@RequestParam`/`@RequestBody`/`userId` 绑定**；`AuthService.me()`（`:138-157`）用 `principal.id()` 查库：

```java
SysUser user = sysUserMapper.selectById(principal.id());                 // :150  只认 token 的 sub
...
permissionService.loadRoles(user.getUsername()),                          // :155  每次实时查
permissionService.loadPermCodes(user.getUsername())                       // :156
```

**实时性实证**：`AuthFlowIT.shouldReloadPermsRealtime` —— 先 `/me` 含 `diagnosis:write`，再用 `JdbcTemplate` 删掉 `sys_role_menu` 里 TECH 的该授权，再次 `/me` **立即**不含该码（`:186-199`）。
配套修复痕迹：`application.yml:36` `local-cache-scope: statement`（避免一级缓存挡住实时性）。

**判定：✅ 通过**（附 `QA115-D12`：`?userId=999` 会被静默忽略而非 400，与 login 的未知字段 400 口径不一致）。

---

### 2.6 RBAC 数据读取与关键角色授权（真实 SQL 复核）

**JOIN 链核对**（`mapper/RbacMapper.java:24-35`）：

```sql
SELECT DISTINCT m.perm_code
  FROM sys_user u
  JOIN sys_user_role ur ON ur.user_id = u.id
  JOIN sys_role_menu rm ON rm.role_id = ur.role_id
  JOIN sys_menu m       ON m.id = rm.menu_id
 WHERE u.username = #{username} AND u.deleted_at IS NULL AND m.perm_code IS NOT NULL
 ORDER BY m.perm_code
```

- 链式关系 = `sys_user → sys_user_role → sys_role_menu → sys_menu.perm_code` ✔（**未** JOIN `sys_role`，与契约/文档表述一致；`sys_role` 只在 `findRolesByUsername` `:37-46` 使用）
- **没有** `m.status` / `r.status` 过滤 ✔（`R17` 口径）；`RbacMapper.java:13-19` 注释把"禁止追加"写死
- 只按 `u.deleted_at IS NULL` 排除软删账号 ✔
- 反例测试 `AuthFlowIT.shouldLoadPermsOfDisabledMenu`：插入 `status=0` 菜单 `it:probe:disabled` 挂到 TECH，`/me` 仍含该码 ✔

**真实 SQL 复核 `wxxm_test` 基线**：

```bash
mysql -N -B wxxm_test -e "SELECT CONCAT('sys_menu=',(SELECT COUNT(*) FROM sys_menu),
 ' sys_role_menu=',(SELECT COUNT(*) FROM sys_role_menu),' sys_role=',(SELECT COUNT(*) FROM sys_role),
 ' sys_user=',(SELECT COUNT(*) FROM sys_user),' sys_user_role=',(SELECT COUNT(*) FROM sys_user_role));"
```

```
sys_menu=37 sys_role_menu=111 sys_role=7 sys_user=5 sys_user_role=5
```

```bash
mysql -N -B wxxm_test -e "SELECT r.code, SUM(m.perm_code='diagnosis:write'), SUM(m.perm_code='quote:confirm')
 FROM sys_role r LEFT JOIN sys_role_menu rm ON rm.role_id=r.id
 LEFT JOIN sys_menu m ON m.id=rm.menu_id GROUP BY r.code ORDER BY r.code;"
```

```
ADMIN	1	1
CS	0	1
FIN	0	0      ← FIN 无 quote:confirm ✔
MGR	1	1
QC	0	0
TECH	1	0     ← TECH 有 diagnosis:write ✔
WH	0	0
```

→ **37 / 111 基线与 `STATUS.md:17` 一致；`TECH.diagnosis:write=1`、`FIN.quote:confirm=0` 与 `T-P111` 验收口径一致。**

**判定：✅ 通过**。

---

### 2.7 HTTP 状态码真实性与统一异常出口

**真状态码（比 MockMvc 强的一层：真 socket + 真 Tomcat + 真 `/api` 前缀）**

```java
// AuthLiveHttpIT
assertThat(noToken.statusCode()).isEqualTo(401);            // 无 token
assertThat(badToken.statusCode()).isEqualTo(401);           // 伪 token
assertThat(probe.statusCode()).isEqualTo(403);              // FIN 调 needs diagnosis:write
assertThat(missing.statusCode()).isEqualTo(404);            // 未知路径
assertThat(health.statusCode()).isEqualTo(200);
```

并断言 `Content-Type` 含 `application/json`（不是 HTML 登录页跳转），`$.code` 与 HTTP 状态码一致（非"200 包 code"）。

**统一出口覆盖度**（`common/handler/GlobalExceptionHandler.java`），切片 `AuthErrorMappingTest` 9/9 通过：

| # | 场景 | 映射 | 行号 |
|---:|---|---|---|
| 1 | `ConflictException(4106)` | 409 | `:57-60` |
| 2 | `KeyReusedException(4202)` | 422 + `data.reason` | `:63-67` |
| 3 | `IdempotencyInProgressException` | 409 + `Retry-After` | `:70-75` |
| 4 | `BusinessException(4101)` | **200** + code | `:51-54` |
| 5 | `BadRequestException` / Bean Validation / 协议 | 400 | `:77-112` |
| 6 | `NotFoundException` / `NoResourceFoundException` | 404（JSON） | `:82-85, :115-118` |
| 7 | `UnauthorizedException` / `AuthenticationException` | 401 | `:87-91, :126-130` |
| 8 | `AccessDeniedException` | 403 | `:121-124` |
| 9 | 兜底 `Exception` | 500 + 仅 `traceId` | `:133-141` |

**500 不吐堆栈实证**（`AuthErrorMappingTest.shouldMapUnknownExceptionTo500WithoutLeaking`，故意往异常消息里塞 SQL 与假哈希与 secret）：

```
Tests run: 9, Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.slice.AuthErrorMappingTest
```

断言 `$.code=500`、`$.data.traceId` 存在、`$.msg` 不含 `SQL`/`secret`、`traceId` 不含 `leak`；堆栈只走 `log.error`（`:136-137`）。

**判定：✅ 通过**。

---

### 2.8 日志与审计的敏感信息面

**静态面**：

- SQL 参数不打印：`application.yml:38` `log-impl: NoLoggingImpl`（避免 `password_hash`/口令进日志）
- 审计脱敏：`common/audit/AuditSanitizer.java:16-17` 敏感子串集合 `password/passwd/pwd/token/secret/credential/authorization/jwt`；`LoggingAuditRecorder.java:20` 强制过一遍 `sanitize`
- 业务日志字段：login 只记 `username/roles/ip`（`AuthService.java:102`），拒绝只记 `username/reason/ip`（`:172`），refresh 记 `oldJti/ip`（`:133`），置备记 `database/users/rows`（`DevCredentialService.java:124-125`）

**动态面（对真实运行日志扫敏感值）**：

```bash
grep -c "ItTestPassw0rd" _qa115/mvn-it.log   # 0   ← 明文测试口令
grep -c '\$2a\$10\$'     _qa115/mvn-it.log   # 0   ← BCrypt 密文
grep -c "eyJ"            _qa115/mvn-it.log   # 0   ← JWT 形态串
```

三项均 **0 命中**（含 3 次 Spring 上下文启动 + 23 条集成用例的完整日志）。

**判定：✅ 通过**（无泄露）。但脱敏是"按 key"而非"按值"，且无端到端断言 → `QA115-D11`；`auth.logout` 审计字段缺失 → `QA115-D01`。

---

### 2.9 Flyway 自动迁移是否真关闭

| 检查 | 证据 | 结论 |
|---|---|---|
| `spring.flyway.enabled=false` | `backend/src/main/resources/application.yml:25-26` | ✔ |
| 依赖**仍在**（"禁用"是真的关掉本可生效的自动配置） | `backend/pom.xml:53` `spring-boot-starter-flyway` | ✔ |
| 启动只读校验 | `config/SchemaReadinessChecker.java:32-56`：只 `SELECT COUNT(*) FROM information_schema.TABLES`、`SELECT COUNT(*) ... WHERE success=0`、`SELECT MAX(version)` —— **零写入** | ✔ |
| 启动日志 | `grep "schema readiness OK" _qa115/mvn-it.log` → 3 条，均 `latest applied version=9` | ✔ |
| 未发生自动迁移 | `grep -E "Migrating schema|Successfully applied" _qa115/mvn-it.log` → **0 行** | ✔ |
| 迁移历史 diff | `wxxm_test.flyway_schema_history` 前后快照 `diff` → `WXXM_TEST_HISTORY_DIFF=0` | ✔ |

**判定：✅ 通过**（缺表/`success=0` 的拒绝启动分支无测试 → 归入 §2.15 第 8 项）。

---

### 2.10 数据库启动检查与连接隔离（fail-fast 实测）

**默认串只允许 `wxxm_test`**：

```yaml
# application.yml:15
jdbc:mysql://${WXXM_DB_HOST:127.0.0.1}:${WXXM_DB_PORT:3306}/${WXXM_DB_NAME:wxxm_test}?...
# application.yml:17  password: ${DB_PASSWORD}          ← 无默认值
# application-test.yml:6  同款默认 wxxm_test
```

`grep -nE "lims|${WXXM_DB_NAME" application.yml` → 只有注释行 `:4` 提到"禁止指向 wxxm/lims"，**无任何默认值指向 `wxxm`/`lims`** ✔

**缺 `WXXM_JWT_SECRET` 实测**：

```bash
env -u WXXM_JWT_SECRET mvn -o -B spring-boot:run -Dspring-boot.run.arguments="--spring.main.web-application-type=none"
```

```
EXIT=1
Caused by: java.lang.IllegalStateException: WXXM_JWT_SECRET 未设置或长度不足 32 字节（HS256 要求 >= 256 bit）
——拒绝以不安全默认值启动。请设置环境变量 WXXM_JWT_SECRET（不得写入仓库、日志或交接文档）。
BUILD FAILURE
```

**缺 `DB_PASSWORD` 实测**：

```
EXIT=1
java.lang.IllegalStateException: 数据库不可用或无权读取 information_schema：请检查 WXXM_DB_* / DB_PASSWORD
与网络连通性（本应用不会自动迁移）
BUILD FAILURE
```

两处均"红着失败"且错误信息点名缺失变量，无静默降级 ✔

**连接隔离基线复核**：

```bash
mysql -e "SELECT table_schema,COUNT(*) FROM information_schema.tables
 WHERE table_schema IN ('wxxm','lims','wxxm_test') GROUP BY table_schema;"
```

```
lims	28
wxxm_test	25
# wxxm 不出现在结果里 → COUNT=0；单查确认：
mysql -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='wxxm';"  → 0
```

**判定：✅ 通过**（`wxxm` = 0 表、`lims` = 28 表，全程未变）。

---

### 2.11 后端真实构建（单元 / 切片）

```bash
source /d/wxxm/_logs/env.sh
cd /d/wxxm/backend && mvn -o -B test
```

精确结果：

```
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.slice.AuthErrorMappingTest
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.unit.AuditSanitizerTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.unit.DevCredentialGuardTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.unit.DevProvisionGateTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.unit.IdempotencyServiceTest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.unit.JsonCanonicalizerTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.unit.JwtServiceTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.unit.PasswordPolicyTest
[INFO] Tests run: 37, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
EXIT=0
```

**判定：✅ 通过**（37 / 0 / 0 / 0，exit 0；与 `docs/test/2026-10-28-t-p104-backend-skeleton.md:61`、`STATUS.md:49`、`HANDOFF.md:43` 完全一致）。

---

### 2.12 集成测试（`-Pit`）

```bash
cd /d/wxxm/backend && mvn -o -B -Pit test
```

精确结果：

```
[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.it.AuthFlowIT
[INFO] Tests run: 6,  Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.it.AuthLiveHttpIT
[INFO] Tests run: 3,  Failures: 0, Errors: 0, Skipped: 0 -- in com.wxxm.it.DevProvisioningIT
[INFO] Tests run: 23, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
EXIT=0
```

**「是否有用例被跳过」：`Skipped: 0`，无跳过。** 说明：三个 IT 类都带 `@EnabledIfEnvironmentVariable(named="DB_PASSWORD", matches=".+")`（`AuthFlowIT.java:52` 等），本轮 `DB_PASSWORD` 已由 `_logs/env.sh` 装载，故**未触发**跳过分支。（`Skipped: 0` 同时证明该条件为真，否则会记 skipped。）

**口径提醒（非缺陷，防误读）**：`-Pit` 通过 `pom.xml:130-134` 把 `<groups>` 设为 `it` 且清空 `excludedGroups`，因此**只跑 `@Tag("it")` 的 23 条**，不包含 37 条单测/切片 —— 两个命令必须都跑才是全量 60 条，`STATUS.md:15` 的"37 单测 + 23 集成"表述无误。

**夹具残留复核**：`SELECT id,username FROM sys_user WHERE username LIKE 'it%'` → **0 行**；`SELECT COUNT(*) FROM customer` → **0**。证明 `@Transactional` 回滚 + `@AfterEach` 清理有效。

**判定：✅ 通过**。

---

### 2.13 `migrate.sh` 篡改态退出码（G-05 独立复现）

**隔离副本**（不改仓库内 `db/**`）：

```bash
rm -rf _qa115/g05b && mkdir -p _qa115/g05b && cp -r db _qa115/g05b/db && rm -rf _qa115/g05b/db/verify
sed -i "s/^TARGET_DB='wxxm_test'/TARGET_DB='wxxm_g05b'/; s/^DB_NAME=\"\${DB_NAME:-wxxm_test}\"/DB_NAME=\"\${DB_NAME:-wxxm_g05b}\"/" \
  _qa115/g05b/db/scripts/migrate.sh
grep -n "TARGET_DB='\|DB_NAME=\"" _qa115/g05b/db/scripts/migrate.sh
# 17:TARGET_DB='wxxm_g05b'
# 28:DB_NAME="${DB_NAME:-wxxm_g05b}"
```

（副本位于 `_qa115/g05b/db/` —— `db/pom.xml:60` 的 `<workingDirectory>${project.basedir}/..</workingDirectory>` + `filesystem:db/migrations` 因此仍能对齐，无需改动任何路径逻辑。）

**① 正常迁移（期望 exit 0）**

```bash
mysql -e "DROP DATABASE IF EXISTS wxxm_g05b; CREATE DATABASE wxxm_g05b CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
bash _qa115/g05b/db/scripts/migrate.sh ; echo "RUN1_EXIT=$?"
```

```
[INFO] Successfully applied 10 migrations to schema `wxxm_g05b`, now at version v9 (execution time 00:01.192s)
[INFO] BUILD SUCCESS
[DONE] 迁移链执行完毕（flyway:migrate exit=0）。
       对象计数（应 24 表 / 7 触发器）：
 tables=24  triggers=7  flyway_history=1
RUN1_EXIT=0
```

**② 制造 checksum 漂移**

```bash
printf '\n-- QA115 tamper line: appended comment to force checksum drift (isolated copy only)\n' \
  >> _qa115/g05b/db/migrations/V1__infra_branch_rbac.sql
bash _qa115/g05b/db/scripts/migrate.sh ; echo "RUN2_EXIT=$?"
```

```
RUN2_EXIT=1
[ERROR] Failed to execute goal org.flywaydb:flyway-maven-plugin:12.4.0:migrate (default-cli) on project wxxm-db:
  org.flywaydb.core.api.exception.FlywayValidateException: Validate failed: Migrations have failed validation
[ERROR] Migration checksum mismatch for migration version 1
[ERROR] -> Applied to database : 451518748
[ERROR] -> Resolved locally    : 722592181
[ERROR] Either revert the changes to the migration, or run repair to update the schema history.
[FAIL] flyway:migrate 失败（exit=1），脚本以该退出码结束。完整输出：…/.last-run.log.migrate
---- runbook（09 §6.5，顺序不可换）----
  ① 手工清掉半成品对象 ② mvn -f db/pom.xml flyway:repair ③ bash db/scripts/migrate.sh
```

**③ 三条证明**

| 证 | 结果 |
|---|---|
| 失败未被 shell 管道吞掉 | `RUN2_EXIT=1` 为**脚本真实退出码**；脚本 `set -euo pipefail`（`:15`）+ `if mvn …; then MIGRATE_STATUS=0; else MIGRATE_STATUS=$?; fi`（`:127-131`）→ `exit "${MIGRATE_STATUS}"`（`:176`）。原文含 `checksum mismatch` ✔ |
| 真实 `wxxm_test` 的历史**前后 diff = 0** | `WXXM_TEST_HISTORY_DIFF=0`（工作前后各取一次全量快照 `diff`） |
| 一次性库已清理 | `DROP DATABASE wxxm_g05b` → `DROPPED wxxm_g05b`；`SELECT SCHEMA_NAME FROM SCHEMATA WHERE SCHEMA_NAME LIKE 'wxxm%'` → `wxxm / wxxm_spike / wxxm_test`（`wxxm_spike` 为**开工前既有**库，见 `docs/test/2026-10-28-t-p104-backend-skeleton.md:180`，非本轮创建） |

**附带加固验证（库名硬断言，只读且在连接前 abort）**：

```bash
DB_NAME=lims bash db/scripts/migrate.sh ; echo "ASSERT_EXIT=$?"
```

```
[ABORT] 拒绝执行：目标库为 'lims'，本脚本只允许 'wxxm_test'。
        wxxm（应用库）与 lims（上游只读库）绝不允许被本脚本写入。
ASSERT_EXIT=1
```

（`db/scripts/migrate.sh:49-53` 的断言位于任何 `mysql` 调用（`:88`）之前，故 `lims` 零连接。）

**判定：✅ 通过**。

---

### 2.14 `shouldAllowTechSubmitDiagnosis` 三层口径现状

| 层 | 内容 | 本轮实测 | 判定 |
|---|---|---|---|
| 层 1 | DB 断言：TECH 持有 `diagnosis:write` | 真实 SQL 复核 `TECH diagnosis:write=1`（§2.6）；与 T-P111 记录一致 | ✅ 成立 |
| 层 2 | 登录 → 令牌 → `@PreAuthorize` → **真 200/403** | `AuthFlowIT.shouldLoginAndExposeTechPerms`（TECH→200）、`shouldNotGrantStaffPermsToFin`（FIN→403）、`AuthLiveHttpIT.shouldReturnReal403ForFinOnProbe`（真 socket 403） | ✅ 成立 |
| 层 3 | 真实业务端点 `POST /orders/{id}/actions` | **本版本确实无法完成**：`grep -rn "orders\|/actions" backend/src/main/java` → **0 命中**；全部 HTTP 端点只有 `/auth/{login,refresh,me,logout}`、`/probe/diagnosis-write`、`/health`。骨架期无任何业务端点 | ⏸ 依约未执行 |

**"确实无法完成"的证明**：

```bash
$ grep -rn "Mapping(" backend/src/main/java --include=*.java
AuthController.java:23/32/38/43/51
AuthorizationProbeController.java:26/30
HealthController.java:26
$ grep -rn "orders\|/actions" backend/src/main/java --include=*.java
(空)
```

因此层 3 不是"漏跑"，而是**没有可判定的对象**。`T-P104` 报告 §9 与 `STATUS.md:56` 把层 3 标 ⏸ 并挂到 `T-P108`，**该处置正确**。

**建议的门禁归属**：层 3 应作为 **`T-P108`（链路集成测试基线）的验收门禁**，理由：
1. `TODO.md:47` 已明确写死 `T-P108` 验收含「**必须含 `shouldAllowTechSubmitDiagnosis` 接口层用例**」，与本建议一致；
2. 层 3 的前置（能建单、能提交诊断动作）由 B3/B4 首批端点提供，而 B 批端点属 `T-P108` 之后的实施批次 —— 若把层 3 挂在 `T-P104` 会形成"验收对象不存在"的死结；
3. 建议在 `T-P108` 里把层 3 写成**可执行断言**：TECH 令牌 `POST /orders/{id}/actions`（`diagnosis:submit`）→ 200；FIN/CS 同调用 → 403；并把 `actions` 版本号/状态前置一并断言，避免退化成"只要非 403 就算过"。

---

### 2.15 未被任何测试覆盖的关键安全断言（清单）

方法：把 `backend/src/main/**` 的安全相关分支逐条对照 `backend/src/test/**` 的实际断言（测试方法名全量枚举 57 个），逐项判定"有/无断言"。

| # | 未被覆盖的安全断言 | 代码位置 | 风险 | 登记 |
|---:|---|---|---|---|
| 1 | **过期 refresh token → 401**（`parse` 抛 `ExpiredJwtException` 分支在 refresh 路径上） | `AuthService.java:110-116` | refresh 的过期分支无回归护栏；access 过期有测（`shouldRejectExpiredAccessToken`），refresh 没有 | D02 |
| 2 | **已停用 / 已软删主体的 refresh → 401** | `AuthService.java:121-124` | 停用账号在 refresh 路径上可被继续续期，这条防线无测试；`shouldRejectDisabledUser` 只覆盖 **login** | D02 |
| 3 | **refresh token 当 access 用 → 401**（互换只测了一个方向） | `JwtAuthenticationFilter.java:45` | 若有人把 `parse` 的 `expectedTyp` 改成可空/放宽，现有测试**全部照绿** | D03 |
| 4 | **`FilterRegistrationBean.isEnabled()==false`**（双重注册修复点本身） | `SecurityConfig.java:48-54` | 只有行为级间接守护（真 socket 全 200）；删掉 `setEnabled(false)` 后 `AuthErrorMappingTest`（`@WebMvcTest` 单测意图）**未必会红** | §2.4 / §3 D02 备注 |
| 5 | **BCrypt cost = 10** | `SecurityConfig.java:39` | 只断言 `$2` 前缀 + 长度 60 + `matches` 通过；strength 被改成 4 或 12 都绿 | D08 |
| 6 | **审计/日志不含口令与哈希**（端到端） | `AuditSanitizer`、`AuthService` 日志 | 只有 `AuditSanitizer` 纯函数单测（key 级）；"值级"泄露（如把 token 塞进非敏感 key）无断言 | D11 |
| 7 | **`SchemaReadinessChecker` 的拒绝启动分支**（缺 `flyway_schema_history` / 存在 `success=0`） | `SchemaReadinessChecker.java:43-52` | fail-loud 是核心安全默认值（ADR-0051 ④），负例零覆盖 | D14 |
| 8 | **`/auth/me` 忽略客户端 `userId`**（契约 ④ "禁止 userId"） | `AuthController.java:43-49` | 只由代码结构保证；若日后加了 `@RequestParam(required=false)` 无人报警 | D12 |

**结论：以上 8 项均属"当前行为正确、但无回归护栏"。** 其中 #1/#2/#3 在鉴权热路径上，优先级最高。

---

### 2.16 治理一致性（文档 vs 实际可复现结果）

**一致的部分**（逐条实测比对通过）：

| 文档声明 | 出处 | 本轮实测 | 一致 |
|---|---|---|---|
| 37 单测 / 23 集成 / 共 60 | `STATUS.md:15,49,50`、`HANDOFF.md:43,44`、`TODO.md:43`、T-P104 报告 `:61,62` | 37 / 23 / exit 0 | ✅ |
| 37 单测分项（9+2+4+3+4+6+5+4） | T-P104 报告 `:64` | surefire 逐类输出完全相同 | ✅ |
| 23 集成分项（14+6+3） | T-P104 报告 `:65` | 完全相同 | ✅ |
| RBAC 7 / 37 / 111 | `STATUS.md:17` | `sys_role=7 sys_menu=37 sys_role_menu=111` | ✅ |
| 25 表 / 7 触发器 / 65 CHECK | `STATUS.md:18` | `24 业务表 + history = 25`、`triggers=7`、`CHECK_CONSTRAINTS=65` | ✅ |
| `wxxm` 0 表 / `lims` 28 表 | `STATUS.md:38`、T-P104 报告 `:181,182` | `wxxm=0`、`lims=28` | ✅ |
| `admin/cs01/tech01` 已置备、`manager/qc01` 仍 `CHANGE_ME` | `STATUS.md:65`、T-P104 报告 `:190` | 前三个 `$2a$10$`/60，后两个 `CHANGE_`/9 | ✅ |
| api-spec 585 行 | `STATUS.md:16` | `git show HEAD:docs/api/api-spec.md \| awk 'END{print NR}'` = 585 | ✅ |
| G-05：正常 exit 0 / 篡改 exit 1 + `checksum mismatch` | `STATUS.md:53`、`HANDOFF.md:47` | 本轮独立复现完全一致 | ✅ |
| 双入口 `diff=0` + `latest applied version=9` | `STATUS.md:52`、T-P104 报告 `:148` | `WXXM_TEST_HISTORY_DIFF=0`，3 条 `latest applied version=9` | ✅ |
| `wxxm_spike` 为既有库（非本轮创建） | T-P104 报告 `:180` | 实测存在，与本轮无关 | ✅ |
| 独立 QA 未做、作者不自评 | `STATUS.md:57`、`HANDOFF.md:49`、`TODO.md:54` | 本报告即为补做 | ✅ |

**不一致的部分**（→ 缺陷）：

| 文档声明 | 出处 | 实测 | 缺陷 |
|---|---|---|---|
| 引用测试方法 `shouldReturnJson404ForUnknownPath` 为其证据 | T-P104 报告 `:102` | `grep -rn "shouldReturnJson404ForUnknownPath" backend/src/test` → **exit 1（不存在）** | **D04** |
| 分支 `docs/p0-archaeology`；`backend/` 为"未跟踪"；"领先 origin 1 个提交" | `HANDOFF.md:33,34,37` | 实际工作分支 `feat/p1-exit-p2-core`；`git ls-files backend` = 69 文件（已提交）；`git rev-list --count origin/docs/p0-archaeology..HEAD` = **3** | **D05** |
| `DECISIONS.md` 296 行 | `STATUS.md:67,101` | HEAD 版本 `awk 'END{print NR}'` = **295** | **D06** |
| 本轮提交 = `65e49a7` | `STATUS.md:20`、`HANDOFF.md:37`、T-P104 报告 `:7` | 冻结身份是 **`b6e9809`**（其父才是 `65e49a7`）；三处文档均未指向被审计的 HEAD | **D06 合并登记** |

**判定：⚠️ 不一致**（4 处，登记 D04/D05/D06）。

---

## 3. 缺陷清单

### 3.1 汇总表

| 编号 | 级别 | 标题 | 位置 |
|---|---|---|---|
| `QA115-D01` | **P1** | `auth.logout` 审计 `actor=null` 且缺契约要求的 `userId` | `security/JwtService.java:113-121` + `service/AuthService.java:160-167` |
| `QA115-D02` | P2 | 契约 §2.1 ⑬ 指定用例缺失 2 条（过期 refresh / 停用主体 refresh） | `docs/api/api-spec.md:125` vs `backend/src/test/java/com/wxxm/it/AuthFlowIT.java` |
| `QA115-D03` | P2 | refresh 当 access 用（反方向互换）无测试 | `security/JwtAuthenticationFilter.java:45` |
| `QA115-D04` | P2 | T-P104 报告引用不存在的测试方法作为证据 | `docs/test/2026-10-28-t-p104-backend-skeleton.md:102` |
| `QA115-D05` | P2 | `HANDOFF.md` 分支/跟踪状态/领先提交数三处事实错误 | `HANDOFF.md:33,34,37` |
| `QA115-D06` | P3 | `DECISIONS.md` 行数 + "本轮提交"指向与实际不符 | `STATUS.md:20,67,101`、`HANDOFF.md:37`、T-P104 报告 `:7` |
| `QA115-D07` | P3 | "七道闸门不可绕过"表述偏强（闸门 4 判据与闸门 2 同源配置） | `service/DevCredentialService.java:86` + `application.yml:54` |
| `QA115-D08` | P3 | `BCrypt(10)` 的 cost 因子无断言 | `security/SecurityConfig.java:39`、`DevProvisioningIT.java:67` |
| `QA115-D09` | P3 | 无 CORS 配置，前端直连会预检失败 | `security/SecurityConfig.java:61-76` |
| `QA115-D10` | P3 | `/health` 数据库 DOWN 仍回 HTTP 200 | `controller/HealthController.java:27-38` |
| `QA115-D11` | P3 | `AuditSanitizer` 仅按 key 脱敏；无端到端"日志无敏感值"断言 | `common/audit/AuditSanitizer.java:22-32` |
| `QA115-D12` | P3 | `/auth/me` 对 `?userId=` 静默忽略，与 login 未知字段 400 口径不一致 | `controller/AuthController.java:43-49, 58-70` |
| `QA115-D13` | P3 | `clientIp` 无条件信任 `X-Forwarded-For` → 审计 IP 可伪造 | `controller/AuthController.java:72-79` |
| `QA115-D14` | P3 | `SchemaReadinessChecker` 拒绝启动分支无测试 | `config/SchemaReadinessChecker.java:43-52` |

---

### 3.2 P1 详情

#### `QA115-D01`（P1）`auth.logout` 审计 `actor=null` 且缺契约要求的 `userId`

- **级别**：P1（契约违背：`api-spec` §2.1 logout ⑫ 明确要求日志含 `userId`、`jti`、`ip`）
- **位置**：
  - `backend/src/main/java/com/wxxm/security/JwtService.java:113-121` —— `parse()` 构造 `AuthPrincipal` 时把 `username`、`realName` 硬编码为 `null`（token 里本就没有 username claim，见 `ADR-0048`）
  - `backend/src/main/java/com/wxxm/service/AuthService.java:160-167` —— `logout()` 用 `principal.username()` 作 `actor`，`detail` 只有 `jti` 与 `ip`
- **复现**（照抄可跑，集成测试即触发）：

```bash
source /d/wxxm/_logs/env.sh
cd /d/wxxm/backend && mvn -o -B -Pit test
grep -n "action=auth.logout" _qa115/mvn-it.log
```

- **实际输出（原文，不是构造）**：

```
2026-10-28 15:21:50.119 INFO  [9dee7891403f4f21] wxxm.audit - audit actor=null action=auth.logout target=- detail={ip=127.0.0.1, jti=358a81d3-8841-4ecf-a0e1-695b7ac105e3}
```

对照组（同一份日志，同一批次）：

```
audit actor=it_tech action=auth.login target=it_tech detail={result=OK, roles=[TECH], ip=127.0.0.1}
audit actor=it_cs3 action=auth.refresh target=it_cs3 detail={oldJti=5a7e9fbc-…, ip=127.0.0.1}
```

- **预期**：`actor` 为可识别主体（至少 `STAFF:<userId>`），`detail` 含 `userId`（契约 §2.1 logout ⑫「应用日志：`userId`、`jti`、`ip`（用于"何时登出"追溯）」）。同理 `auth.refresh` ⑫ 要求 `userId` 与 `jti（旧/新）`，当前仅 `oldJti`。
- **实际**：`actor=null`、`target=-`、`detail` 无 `userId`、refresh 无 `newJti`。
- **影响范围**：
  1. **审计链断裂**：logout 事件无法回答"谁登出"，而 logout 恰恰是"契约明确说服务端不吊销、只靠审计留痕"的唯一抓手（§2 已知限制③）——审计失效等于该限制失去补偿手段。
  2. 该缺陷是**系统性**的：`JwtService.parse()` 恒不回填 `username`，任何依赖 `principal.username()` 的审计/日志代码都会退化为 `null`（当前 `AuthorizationProbeController.java:35-36` 已通过三元兜底规避，说明作者察觉过这个坑，但审计路径漏了）。
  3. **不影响鉴权正确性**：无越权、无绕过、无信息泄露（`jti` 与 `ip` 仍在，且不含敏感值）。
- **建议修复**（二选一，均为一处改动）：
  - 首选：`AuthService.logout()` 改为 `String actor = principal.isStaff() ? "STAFF:" + principal.id() : "CUSTOMER:" + principal.id();`，并把 `Map.of("userId", principal.id(), "jti", …, "ip", …)`；`refresh()` 同步补 `userId` 与 `newJti`。理由：契约要的就是 `userId`，而 `sub` 已经在 token 里，无需额外查库、不破坏无状态。
  - 备选：`JwtService.parse()` 增加 `CLAIM_USERNAME` claim 回填 `username`（代价：token 变大、多一个 claim 需进 `ADR-0048` 的口径表）。**不推荐** —— 与"契约 claims 表不含 username"冲突。
- **回归护栏建议**：新增一条断言 `audit line` 的单测或用 `ListAppender` 捕获 `wxxm.audit` logger，断言 logout 行 `actor` 非 `null` 且含 `userId`。

---

### 3.3 P2 详情

#### `QA115-D02`（P2）契约 §2.1 ⑬ 指定用例缺失 2 条

- **位置**：`docs/api/api-spec.md:125`（refresh ⑬：「`shouldRotateRefreshToken`、`shouldRejectExpiredRefresh`、`shouldRejectRefreshOfDisabledUser`」）vs `backend/src/test/java/com/wxxm/it/AuthFlowIT.java`
- **复现**：

```bash
cd /d/wxxm/backend/src/test && grep -rn "shouldRejectExpiredRefresh\|shouldRejectRefreshOfDisabledUser" . ; echo "exit=$?"
```

- **实际**：`exit=1`（两方法名均不存在）。
- **预期**：契约 ⑬ 逐字列出的 3 条测试中至少存在 2 条缺失项。
- **影响范围**：`AuthService.java:110-124` 的两个 401 分支（refresh 过期、停用主体 refresh）**行为正确但零回归护栏**。任何人把 `catch (JwtException …)` 改窄、或把 `user.getStatus()!=1` 判定删掉，现有 60 条测试**全绿**。这是"停用账号能否被继续续期"的关键防线。
- **建议修复**：在 `AuthFlowIT` 补 2 条（可完全复用现有夹具）：
  - `shouldRejectExpiredRefresh`：用 `TEST_SECRET` 手工签一个 `typ=refresh`、`exp` 已过期的 token（照抄 `shouldRejectExpiredAccessToken` `:170-182` 的写法，只改 `typ`）→ 断言 401。
  - `shouldRejectRefreshOfDisabledUser`：`createUser(…, status=0)` 拿到 refresh → 断言 401。
- **证据**：`api-spec.md:125` 原文 vs `grep` 的 `exit=1`。

#### `QA115-D03`（P2）refresh 当 access 用（反方向互换）无测试

- **位置**：`backend/src/main/java/com/wxxm/security/JwtAuthenticationFilter.java:45`
- **复现**：

```bash
cd /d/wxxm/backend/src/test && grep -rn "refreshToken" java/com/wxxm/it/*.java | grep -v "auth/refresh"
```

- **实际**：所有 `refreshToken` 出现处都只喂给 `/auth/refresh`；**没有一条**把 refresh 放进 `Authorization: Bearer` 去访问 `/auth/me`。
- **预期**：`Bearer <refresh>` 调 `/auth/me` → 401（`parse(raw, TYP_ACCESS)` 的 `typ` 不匹配）。
- **影响范围**：双向互换只测了"access→refresh"。若有人把 `JwtService.parse` 的 `expectedTyp` 校验改成"任一 typ 均通过"（一个常见的手滑），**现有测试全部照绿**，而后果是 refresh（7 天有效）可直接当 access 用，令牌有效期语义被拉长 336 倍。
- **建议修复**：`shouldRejectAccessTokenAsRefresh` 旁补一条 `shouldRejectRefreshAsAccess`：从 login 响应取 `refreshToken` → `GET /auth/me` `Bearer` → 断言 401。
- **证据**：`grep` 输出为空；代码层 `JwtAuthenticationFilter.java:45` 固定 `TYP_ACCESS`（说明当前**行为是对的**，缺的只是护栏）。

#### `QA115-D04`（P2）T-P104 报告引用不存在的测试方法作为证据

- **位置**：`docs/test/2026-10-28-t-p104-backend-skeleton.md:102`（"附加用例"列表中含 `shouldReturnJson404ForUnknownPath`）
- **复现**：

```bash
cd /d/wxxm/backend/src/test && grep -rn "shouldReturnJson404ForUnknownPath" . ; echo "exit=$?"
```

- **实际**：`exit=1`（无此方法）。真实的 404 用例是 `AuthLiveHttpIT.shouldServeHealthAndJson404`（`AuthLiveHttpIT.java:199`）。
- **预期**：报告引用的测试名必须真实存在（报告自己声明"所有数字都来自本轮真实命令输出"）。
- **影响范围**：证据链可信度受损 —— 后续接手者按名检索会找不到，进而怀疑整份报告；这正是"文档说谎"类缺陷的典型危害。
- **建议修复**：改为 `shouldServeHealthAndJson404`（或注明"`AuthLiveHttpIT` 内 404 断言"）。
- **证据**：`grep` 的 `exit=1`；`grep -rhn "    void should"` 全量枚举 57 个方法名，无此项。

#### `QA115-D05`（P2）`HANDOFF.md` 三处事实错误

- **位置**：`HANDOFF.md:33`（分支）、`:34`（`backend/` 未跟踪）、`:37`（领先 origin 1 个提交）
- **复现**：

```bash
cd /d/wxxm
git branch --show-current                       # feat/p1-exit-p2-core
git ls-files backend | wc -l                    # 69   → 已跟踪
git rev-list --count origin/docs/p0-archaeology..HEAD   # 3
```

- **实际**：工作分支 `feat/p1-exit-p2-core`；`backend/**` 69 个文件已提交；领先 origin **3** 个提交（`5195a4a`、`65e49a7`、`b6e9809`）。
- **预期**：`docs/p0-archaeology`、`backend/` 未跟踪、领先 1 个提交。
- **影响范围**：交接文档是下一轮"唯一入口"（`HANDOFF.md:71-81`）。分支名错会让接手者在一个不存在改动差异的分支上作业、误判"代码丢了"；"未跟踪"会让接手者以为 `backend/` 会被 `git clean` 抹掉而做多余操作。属治理可靠性问题，非代码问题。
- **建议修复**：三处改为实际值；并建议 `HANDOFF.md` 的"工作区 vs 已提交"表在**提交后**用脚本生成（避免人手抄写漂移）。
- **证据**：上述三条命令实际输出。

---

### 3.4 P3 详情（每条含"影响 + 处理计划 + 风险接受"三要素）

#### `QA115-D06`（P3）文档数字与提交号指向

- **位置**：`STATUS.md:20,67,101`、`HANDOFF.md:37`、T-P104 报告 `:7`
- **复现**：`git show HEAD:DECISIONS.md | awk 'END{print NR}'` → **295**（文档写 296）；`git log --oneline -2` → HEAD = `b6e9809`（文档写"本轮提交 65e49a7"，那是父提交）。
- **预期 / 实际**：296 行 / HEAD 号 → 295 行 / 父提交号。
- **影响**：低。行数偏差 1 行；提交号属于"自指提交"的固有难题（记录提交号的提交本身又产生新提交号），不指向 HEAD 会让审计者多一步确认。
- **处理计划**：下一轮文档同步时一并订正；建议此类"实际值"统一由脚本生成。
- **风险接受**：**接受**。理由：偏差不影响任何技术判定；本报告已用 HEAD 号作为冻结身份的唯一权威。

#### `QA115-D07`（P3）"七道闸门不可绕过"表述偏强

- **位置**：`service/DevCredentialService.java:86`（判据来自 `properties.getExpectedDatabase()`）+ `application.yml:54`（`expected-database: wxxm_test` 可被 `--wxxm.dev.provision.expected-database=…` 覆盖）
- **影响**：闸门 4 的"正确答案"与闸门 2 的"开关"同源于配置。能改启动参数的人可同时放宽两者（`--wxxm.dev.provision.enabled=true --wxxm.dev.provision.expected-database=wxxm`），因此"不可绕过"在**配置层**不成立。真实兜底仍是 `migrate.sh` 的硬编码 `TARGET_DB`（但那只管迁移、不管置备），根因是 `R16`（`root@localhost` + `ON *.*`）。
- **处理计划**：`T-P113`（迁移专用最小权限账号）落地后自然收敛；在此之前建议把 `expected-database` 改为只允许环境变量注入，或在代码里加一个硬编码常量兜底（非 `wxxm_test` 直接拒）。
- **风险接受**：**接受**（短期）。闸门 1（prod）+ 闸门 5（不建号）+ 「置备无 HTTP 入口」已把实际爆炸半径压到"能在本机改启动参数的人"，与 `R16` 同域。

#### `QA115-D08`（P3）`BCrypt(10)` cost 因子无断言

- **位置**：`security/SecurityConfig.java:39`；测试侧 `DevProvisioningIT.java:67` 只断言 `startsWith("$2")` + `hasSize(60)`。
- **影响**：strength 被改成 4（或 12）时测试全绿。属"安全参数应有断言"的常规范式缺口。
- **处理计划**：把 `:67` 改为 `startsWith("$2a$10$")`（一行改动），或注入 `BCryptPasswordEncoder` 断言 `getStrength()==10`。
- **风险接受**：**接受**（本轮）。实测库内三行均为 `$2a$10$`（§2.1），当前值正确。

#### `QA115-D09`（P3）无 CORS 配置

- **位置**：`security/SecurityConfig.java:61-76`（无 `.cors(...)`）；`grep -rn "cors\|Cors\|CrossOrigin" backend/src` → **0 命中**。
- **影响**：`OPTIONS /**` 虽 `permitAll`，但没有 CORS 响应头 → 浏览器预检仍失败。`frontend`（:5174）直连 `:8081` 会在浏览器层被拦。
- **处理计划**：`T-P105`（前端骨架）落地时二选一：① 后端加 `.cors(Customizer.withDefaults())` + `CorsConfigurationSource`（显式白名单 `http://localhost:5174`）；② 前端用 Vite proxy（`/api → 127.0.0.1:8081`，同源，无需 CORS）。**建议选 ②**，避免在骨架期引入跨域白名单这种容易过宽的安全面。
- **风险接受**：**接受**（本轮无前端，无法验证；且 ② 方案下该缺口自动消失）。

#### `QA115-D10`（P3）`/health` 数据库 DOWN 仍回 HTTP 200

- **位置**：`controller/HealthController.java:27-38`（`"status"` 恒 `UP`，DB 状态放 `data.database`）
- **影响**：任何基于 HTTP 状态码的探活（K8s probe、负载均衡健康检查）会把"库挂了"判为健康。
- **处理计划**：保持现状但明确文档（这是 `ADR-0044` 两层语义的刻意选择，`:14` 已注释）；若将来接编排，另加 `/health/ready` 返回真实状态码，不复用 `/health`。
- **风险接受**：**接受**。当前无编排环境，`/health` 是运维诊断端点而非编排探针。

#### `QA115-D11`（P3）`AuditSanitizer` 仅按 key 脱敏；无端到端断言

- **位置**：`common/audit/AuditSanitizer.java:22-32`（只替换 key 命中的 value；不扫描 value 内容）
- **影响**：若调用方把 token 放进 `Map.of("note", token)`，脱敏不生效。当前调用点均未违规（§2.8 日志扫描 0 命中），属"机制不充分但用法正确"。
- **处理计划**：① 为 `AuditEvent` 增加一条"允许的 detail key 白名单"断言（比黑名单更难绕过）；② 补一条 `ListAppender` 端到端断言：跑一次 login/logout 并断言日志行不含 `$2a$`、`eyJ`、明文口令。
- **风险接受**：**接受**（本轮）。现有日志经真实扫描无泄露。

#### `QA115-D12`（P3）`/auth/me` 对 `?userId=` 静默忽略

- **位置**：`controller/AuthController.java:43-49`（无参数绑定）vs `:58-70`（login 对未知字段显式 400）
- **影响**：同一服务内两种未知字段策略。契约 §2.1 me ④ 的"禁止 `userId`"目前靠"根本没绑参数"实现（**该口径本身正确**），但静默忽略与 login 的严格 400 不一致，前端可能误以为筛选生效。
- **处理计划**：口径统一——建议 me 也显式检查未知 query 参数并 400（与 login 对齐），或至少在 `api-spec` §2.1 me ④ 注一句"多余参数静默忽略，不参与判定"。
- **风险接受**：**接受**。安全上无风险（值确实被丢弃、只认 token 的 `sub`）。

#### `QA115-D13`（P3）`clientIp` 无条件信任 `X-Forwarded-For`

- **位置**：`controller/AuthController.java:72-79`
- **影响**：审计里的 `ip` 字段可被客户端随意伪造（`X-Forwarded-For: 1.2.3.4`），削弱"登录来源"追溯价值。当前无反向代理，直连时该头本不该被信任。
- **处理计划**：仅在"存在可信代理"时读该头（如 `server.forward-headers-strategy=native` + 代理白名单），否则走 `getRemoteAddr()`；或把该字段明确标注为"客户端自述，未校验"。
- **风险接受**：**接受**（无公网/无代理环境）。不构成鉴权风险（IP 不参与任何授权判定）。

#### `QA115-D14`（P3）`SchemaReadinessChecker` 拒绝启动分支无测试

- **位置**：`config/SchemaReadinessChecker.java:43-52`
- **影响**：`ADR-0051` ④ 的核心安全默认值（缺历史表 / 有 `success=0` 即拒启动）的**负例零覆盖**。若有人把 `throw` 改成 `log.warn`，无人报警。
- **处理计划**：用 `ApplicationContextRunner` + 指向空库/瑕疵库的配置做两条切片测试（`assertThat(context).hasFailed()` + 断言异常消息关键字）。
- **风险接受**：**接受**（本轮）。已通过"缺 `DB_PASSWORD` 实测 exit=1"间接证明 fail-fast 链路通（§2.10），但那是连接失败路径，非"库结构不合格"路径。

---

## 4. 未执行项（⏸，显式说明原因）

| # | 项 | 状态 | 原因 |
|---:|---|---|---|
| 1 | `shouldAllowTechSubmitDiagnosis` **层 3**（`POST /orders/{id}/actions`） | ⏸ **无法执行** | 本版本**不存在任何业务端点**（`grep` 证明只有 `/auth/*`、`/probe/*`、`/health`）。不是漏跑，是无判定对象；建议挂 `T-P108` §2.14 |
| 2 | `bash db/verify/run-verify.sh`（T-P111 的 PASS=11/FAIL=0） | ⏸ 未重跑 | ① 与 `-Pit` 同库互斥，本轮 `-Pit` 已占用窗口；② 属 `T-P111` 结论，非本轮审计面；`STATUS.md:55` 已标注"本轮未重跑"，与该声明一致 |
| 3 | `mvn dependency:tree` 依赖版本复算 | ⏸ 未重跑 | 技术栈版本已由 `pom.xml` 静态核对（`spring-boot-starter-flyway` 存在、`spring.flyway.enabled=false`）；依赖树属 `T-P109` spike 的结论，不在 16 项审计面内 |
| 4 | `java -jar` 独立进程置备（`WXXM_DEV_USERS=…`） | ⏸ 未重跑 | 置备结果的**终态**已由真库直接核验（§2.1：三账号 `$2a$10$`/60 字符、两账号 `CHANGE_ME`），与 T-P104 报告 §5 一致；重跑会改动共享库的种子账号口令，超出"只读审计"边界 |
| 5 | 前端 / 小程序 / B2~B8 业务端点 | ⏸ 未实现 | 明确不在 `T-P104` 范围 |

---

## 5. 对 P1 退出门禁的独立判定

### 判定：**修复后重审**

| 判据 | 结果 |
|---|---|
| P0 = 0 | ✅ 成立（无安全漏洞、无数据损坏、核心可用） |
| P1 = 0 | ❌ **不成立**（`QA115-D01` 一处） |
| 结论 | **修复后重审**（不阻塞） |

**理由（三层）**

1. **为什么不是"通过"**：`QA115-D01` 是**契约逐字可校验的违背** —— `api-spec` §2.1 logout ⑫ 明文要求日志含 `userId`，实测 `actor=null` 且无 `userId`。本轮任务书的退出门禁写死"P0 = 0 且 P1 = 0"，而按任务书给的级别定义「P1：契约违背」，该缺陷必须记 P1。若判"通过"，等于事后自行放宽作者未满足的验收条件，违背独立 QA 的立场。
2. **为什么不是"阻塞"**：该缺陷**不改变任何鉴权行为**（无绕过、无越权、无泄露），凭据/令牌/口令面经真实日志扫描 0 命中；修复是一处取值的替换（`principal.username()` → `"STAFF:" + principal.id()`），不需要改数据库、不需要改契约、不影响其它 15 项结论。把它判成"阻塞"会让一个 1 行修复否掉 60 条全绿的门禁，代价与风险不成比例。
3. **重审范围（最小化，不必重跑全量 16 项）**：
   - 必跑：`mvn -o -B test`（37）+ `mvn -o -B -Pit test`（23）全绿；
   - 必验：`grep "action=auth.logout" <日志>` 的输出中 `actor` 非 `null` 且 `detail` 含 `userId`；`action=auth.refresh` 同理；
   - 建议同时消化 `D02`/`D03`（补 3 条测试，成本约 30 行）与 `D04`/`D05`（改 4 处文档文字），使 P2 也归零 —— 这几项都属"改字/补测"，不引入新风险。
   - `D06`~`D14` 无需要求本轮修复，按 §3.4 的"处理计划 / 风险接受"逐条销项即可。

---

## 6. 本轮命令清单（可复现）

```bash
# 0) 环境（口令不回显）
source /d/wxxm/_logs/env.sh

# 1) 冻结身份
cd /d/wxxm && git rev-parse HEAD && git status --porcelain && git branch --show-current
#    聚合哈希复算见 §1.1 的 for 循环

# 2) 门禁
cd /d/wxxm/backend && mvn -o -B test        # 37 / 0 / 0 / 0，exit 0
cd /d/wxxm/backend && mvn -o -B -Pit test   # 23 / 0 / 0 / 0，exit 0（需 DB_PASSWORD）

# 3) fail-fast
env -u WXXM_JWT_SECRET mvn -o -B spring-boot:run -Dspring-boot.run.arguments="--spring.main.web-application-type=none"  # exit 1
env -u DB_PASSWORD     mvn -o -B spring-boot:run -Dspring-boot.run.arguments="--spring.main.web-application-type=none"  # exit 1

# 4) G-05 篡改态（隔离副本 + 一次性库）
cp -r db _qa115/g05b/db && sed -i "s/wxxm_test/wxxm_g05b/g" _qa115/g05b/db/scripts/migrate.sh
bash _qa115/g05b/db/scripts/migrate.sh                                  # exit 0
printf '\n-- tamper --\n' >> _qa115/g05b/db/migrations/V1__infra_branch_rbac.sql
bash _qa115/g05b/db/scripts/migrate.sh                                  # exit 1 + checksum mismatch

# 5) 数据面核对
mysql -N -B wxxm_test -e "SELECT COUNT(*) FROM sys_menu; SELECT COUNT(*) FROM sys_role_menu;"
mysql -N -B -e "SELECT table_schema,COUNT(*) FROM information_schema.tables
  WHERE table_schema IN ('wxxm','lims','wxxm_test') GROUP BY table_schema;"

# 6) 日志敏感面
grep -c "ItTestPassw0rd" _qa115/mvn-it.log   # 0
grep -c '\$2a\$10\$'     _qa115/mvn-it.log   # 0
grep -c "eyJ"            _qa115/mvn-it.log   # 0
grep -n "action=auth.logout" _qa115/mvn-it.log   # actor=null（D01）
```

**证据文件落盘位置**（未入库，`_qa115/` 本地）：

```
_qa115/files-backend.recomputed.txt / files-db / files-docs_api   冻结哈希复算
_qa115/mvn-test.log / mvn-it.log                                   门禁原始日志
_qa115/failfast-jwt.log / failfast-dbpw.log                         fail-fast 原始输出
_qa115/g05b-run1.log / g05b-run2.log                                G-05 原始输出
_qa115/history-before/-after-it/-after-g05b.txt                    迁移历史快照
```

---

## 7. 审计者声明

- 本报告**未修改** `backend/src/**`、`db/**`、`pom.xml` 任何一行；未删除或改写任何既有测试；`git status --porcelain -- backend/ db/ docs/api/` 在全程为空。
- 仅执行只读 Git 命令；未 `push` / `commit` / `checkout` / `reset` / `stash`。
- 只连接过 `wxxm_test` 与一次性库 `wxxm_g05b`（已 `DROP`）。`wxxm` 保持 **0 表**、`lims` 保持 **28 表**，前后一致。
- 未与 `db/verify` 并发运行；`-Pit` 串行独占窗口。
- 所有结论均有本轮真实命令输出支撑；未执行项已在 §4 显式标 ⏸ 并说明原因，**无一项以推测代替证据**。
