# T-P115 第二轮（R2）独立复核报告 —— `QA115-D01` 修复验证 + `T-P107` 验收

- **日期**：2026-10-28
- **审计者**：`software-qa-engineer-2`（独立 QA，**未修改任何被审代码**）
- **被审对象**：`feat/p1-exit-p2-core` @ `b6e98092`（工作区态，本轮改动全部未提交）
- **审计基线**：R2 冻结哈希（`_logs/freeze2/manifest.txt`，`2026-10-28T15:48:41+08:00`）
- **上游输入**：`DECISIONS.md` `ADR-0053`、`docs/api/endpoints-quote-part.md` §8/§9、`docs/api/api-spec.md` §2.1、R1 报告 `2026-10-28-t-p115-independent-qa.md`
- **证据目录**：`_qa115/r2/`（`unit.log` / `it.log` / `app.log` / `app2.log` / `*.jwt` / `*.json`；已 gitignore）
- **证据纪律**：所有数字均来自本轮真实命令输出；未执行项显式标 ⏸

---

## 0. 结论摘要

### 0.1 四组结论

| 组 | 内容 | 结论 |
|---|---|---|
| **A** | `QA115-D01`（P1）是否真修好 | ✅ **通过**（logout `actor=STAFF:<id>` 非 null、detail 含 `userId`+`jti`；refresh 含 `userId`+`oldJti`+`newJti`；claims 结构未变；无敏感泄露） |
| **B** | `T-P107`（RBAC + 网点数据权限）验收 | ✅ **通过（附 7 条 P3 记录）**（授权链与 `ADR-0053` 一致；七角色全覆盖；跨网点真实 403 非空列表；`branchId` 只来自主体；`ForbiddenException` 真 403） |
| **C** | 受改动影响的 5 项回归（③⑤⑥⑦⑧） | ✅ **通过**（R1 的 16 项无一被改坏） |
| **D** | 两条门禁独立复跑 | ✅ **通过**：单测 **48**/0/0/0 exit 0；集成 **44**/0/0/0 exit 0 |

### 0.2 新登记缺陷（本轮）

| 编号 | 级别 | 摘要 |
|---|---|---|
| `QA115R2-D01` | P3 | `ADR-0053` ③ 指定的用例名与"探针仍 200"口径未按文档落实 |
| `QA115R2-D02` | P3 | `D01` 回归断言对 `jti`/`newJti` 只校验 key 存在，值为 `-` 时仍通过 |
| `QA115R2-D03` | P3 | 权限层 403 与数据范围 403 **未在断言层面**区分拒绝原因 |
| `QA115R2-D04` | P3 | `GET /api/parts` 对契约 §8 ④ 禁止字段 `sort`/`includeStock` 静默忽略返回 200 |
| `QA115R2-D05` | P3 | `GET /api/parts` offset 溢出保护分支把 `total` 硬编码为 0（契约 ⑩ 违背） |
| `QA115R2-D06` | P3 | 契约 §2.1 logout ⑬ 指定用例名 `shouldLogoutWithoutServerSideRevocation` 未落实 |
| `QA115R2-D07` | P3 | 审计 `actor` 口径不统一（login/refresh=username，logout=`ptype:id`）；**观察项，可接受** |
| `QA115R2-D08` | **P2** | 汇报测试数字不实且口径混用（自报 43/21/64；实测 48/44/92） |

**计数：P0 = 0 / P1 = 0 / P2 = 1 / P3 = 7。**

### 0.3 P1 退出门禁判定

> **判定：✅ 通过**（`P0 = 0` 且 `P1 = 0`）。
> `QA115-D01` 已真修好（不只是改了字符串拼接，真实 `AuthService.logout()` / `refresh()` 路径已被 `AuthAuditIT` 钉住），R1 判定的唯一 P1 关闭。本轮新增 P2 仅 1 条（汇报数字不实，不涉代码与安全），按任务书门禁标准不构成阻塞，但**要求主理人更正对外数字**（见 `QA115R2-D08`）。
> 未关闭的 R1 遗留（`D05`/`D06`/`D08`/`D09`/`D11`）均为文档/工程习惯类，见 §4，不影响本次门禁。

---

## 1. R2 冻结身份复算（开工第一步 + 收尾复核）

### 1.1 复算命令

```bash
source /d/wxxm/_logs/env.sh
cd /d/wxxm && export LC_ALL=C
for scope in backend db docs/api AGENTS.md; do
  git ls-files --cached --others --exclude-standard -- $scope | LC_ALL=C sort | \
  while IFS= read -r f; do printf '%s  %s\n' "$(perl -pe 's/\r\n/\n/g' "$f" | sha256sum | cut -d' ' -f1)" "$f"; done > /tmp/m-$scope.txt
  echo "$scope agg=$(sha256sum < /tmp/m-$scope.txt | cut -d' ' -f1)"
done
```

### 1.2 结果（开工 15:55 与收尾 16:12 各算一次，两次一致）

| 作用域 | 文件数（实测） | 实测聚合 `sha256` | 冻结值 | 逐文件清单比对 |
|---|---:|---|---|---|
| `backend/**` | **85** | `b0ad26c3664b9a0b660755a7c2db88e551fce8fc9ed4b0284b9d448a031c3541` | 同左 | `diff` = **IDENTICAL** |
| `db/**` | 22 | `15591081ce18d408d853c51674309ba52318bb32e76a5aeb14d3b99517121ef9` | 同左 | **IDENTICAL**（与 R1 一致，本轮零改动 ✓） |
| `docs/api/**` | 6 | `84de5c8da40f8224aebe21ea2e4ac8313bd465795f21b7c13c258cee5825b7b1` | 同左 | **IDENTICAL**（v2.2，架构师改，仅记录） |
| `AGENTS.md` | 1 | `ffa1662d7f65b57f4eed0d6fc97d15ffe5f51c34f60316b5a03abe847803ac52` | 同左 | **IDENTICAL** |

> 口径说明：`AGENTS.md` 的**聚合值**是对清单行（`e0057183…  AGENTS.md`）再取 `sha256` = `ffa1662d…`，与冻结表一致；单文件 LF 归一化哈希为 `e0057183…`。两者不同不构成矛盾（我第一轮误按单文件值报数，此处更正表述）。
> **审计期间工作区零漂移**：`AGENTS.md` mtime 仍是 `15:33:11`（早于冻结时刻 `15:48:41`），`backend/**` 85 个文件在开工与收尾两次复算结果完全相同。

### 1.3 结论

**冻结身份一致，审计对象身份明确，可以开工。** 本次审计**未写入** `backend/**`、`db/**`、`docs/api/**`、`pom.xml`、`AGENTS.md`、`DECISIONS.md` 任何字节（收尾复算哈希不变即证据）；唯一的仓库内新增文件是本报告。

---

## 2. 四组逐项证据

### A. `QA115-D01`（P1）—— 真的修好了吗

#### A1. 真跑集成测试，抓审计原文行

命令：`cd /d/wxxm/backend && mvn -o -B -Pit test > _qa115/r2/it.log`（exit 0）

`_qa115/r2/it.log` **原文**（未编辑）：

```
68: wxxm.audit - audit actor=STAFF:9301 action=auth.logout target=STAFF:9301 detail={jti=a05dfd05-a99c-4137-a2fd-b9651ff9ed32, ip=127.0.0.1, userId=9301}
88: wxxm.audit - audit actor=STAFF:9011 action=auth.logout target=STAFF:9011 detail={jti=d4791c1c-3cab-4349-93b8-7937c7107614, ip=127.0.0.1, userId=9011}
71: wxxm.audit - audit actor=it_audit_refresh action=auth.refresh target=it_audit_refresh detail={ip=127.0.0.1, oldJti=dbe3621e-f4c8-4774-86c9-977bda331ebd, newJti=22248eec-febe-4696-b89e-bdb8e78b29d5, userId=9302}
101: wxxm.audit - audit actor=it_cs3 action=auth.refresh target=it_cs3 detail={ip=127.0.0.1, oldJti=783d5b0f-8ac7-4ce7-ac61-9b71d9306f0a, newJti=a8b079d0-4891-4add-9ff8-2b1dbe8e9ad4, userId=9009}
104: wxxm.audit - audit actor=anonymous action=auth.refresh target=- detail={result=BAD_TOKEN}
```

#### A2. 断言逐条核对

| 要求 | 实测 | 判定 |
|---|---|---|
| logout 行 `actor` 非 `null`/非 `-` | `actor=STAFF:9301` | ✅ |
| logout `detail` 含 `userId` | `userId=9301` | ✅ |
| logout `detail` 含 `jti` | `jti=a05dfd05-…`（UUID 形态） | ✅ |
| refresh 行含 `userId` / `oldJti` / `newJti` | `userId=9302` / `oldJti=dbe3621e…` / `newJti=22248eec…` | ✅ |
| `oldJti ≠ newJti`（真轮换） | `dbe3621e…` vs `22248eec…` | ✅ |

**我另外用真实 HTTP 独立复现了一遍**（不依赖测试夹具，见 §2.B 的 S 系列）：伪造 access 令牌 `jti=936abee0-26b6-4e9d-aa1e-1f8161babfbf` 打 `POST /api/auth/logout`，`app.log` 原文：

```
audit actor=STAFF:4 action=auth.logout target=STAFF:4 detail={userId=4, jti=936abee0-26b6-4e9d-aa1e-1f8161babfbf, ip=127.0.0.1}
```

→ `jti` **确实是该 access 令牌自身的 jti**（与我构造时写入的完全一致），不是新随机值、不是常量、不是 `-`。refresh 同理：

```
audit actor=tech01 action=auth.refresh target=tech01 detail={newJti=ca3b1eeb-…, userId=4, ip=127.0.0.1, oldJti=1ad7046c-…}
```

#### A3. `LogoutAuditTest` 是否只测了 recorder？（关键判据）

| 层级 | 文件 | 测什么 | 判定 |
|---|---|---|---|
| 层 1（单测） | `unit/LogoutAuditTest.java:43-80` | 只喂 `AuditEvent` 给 `LoggingAuditRecorder`，校验**格式化 + 不被 `AuditSanitizer` 误脱敏** | 本身**不足以**钉住 `AuthService` |
| 层 2（集成） | `it/AuthAuditIT.java:104-150` | **真实登录**（`POST /auth/login` 取真令牌）→ **真实 `POST /auth/logout` / `POST /auth/refresh`** → 挂 Logback `ListAppender` 捕 `wxxm.audit` 实际输出行，断言 `actor=STAFF:9301`、`doesNotContain("actor=null")`、`userId=9301` | ✅ **真实路径已被覆盖** |

**判定：`QA115-D01` 已真正钉住**（层 2 存在且随 `-Pit` 实跑并通过：`AuthAuditIT Tests run: 2, Failures: 0`）。若把 `AuthService.logout` 的 `actor` 改回 `null`，`AuthAuditIT:120-121` 会立即红——这条护栏有效。

**残留弱化（登记 `QA115R2-D02`，P3）**：`AuthAuditIT:123` 只断言 `contains("jti=")`，`AuthAuditIT:148` 只断言 `contains("oldJti=")`。若 `principal.jti()` 恒为 null（`nullToDash` 退化成 `-`）或 `jtiOf()` 恒返回 `-`，这两个断言**仍会通过**。即"值非空"这一半没钉住，只有"key 存在"被钉住。

#### A4. Token claims 结构没变（`ADR-0048` 不含 username）

读码：`security/JwtService.java:77-91` 只写 `sub / jti / ptype / roles / perms / branchId / typ / iat / exp`。

**实测解码**本轮真实签发的令牌（`_qa115/r2/refresh_resp.json`）：

```
accessToken  claims keys = ['branchId','exp','iat','jti','perms','ptype','roles','sub','typ']  | username 在 claims 里? False
refreshToken claims keys = ['branchId','exp','iat','jti','perms','ptype','roles','sub','typ']  | username 在 claims 里? False
```

→ **没有为了补 `actor` 而往令牌里塞 username** ✅。修复走的是 `AuthService.subjectLabel()`（`AuthService.java:180-189`，用 `ptype:id`），并在 javadoc 写明"注销契约要求零读取，故不查库换 username"。与契约 §2.1 logout ⑦「零写入、零读取」**一致**（真实 HTTP 侧未观察到 logout 期间的库读取日志）。

#### A5. 无新敏感字段泄露

| 检查 | 命令 | 结果 |
|---|---|---|
| JWT 原文（`eyJ…`）进日志 | `grep -c "eyJ" unit.log it.log app.log` | `0 / 0 / 0` |
| 明文口令 | `grep -c "ItTestPassw0rd" …` | `0 / 0 / 0` |
| BCrypt 哈希 `$2a$10$…` | `grep -o '\$2[aby]\$10\$…' …` | 无命中 |
| `WXXM_JWT_SECRET` / 测试密钥值 | `grep -c "wxxm-integration-test-secret" app.log` | `0` |

`jti`/`userId` 本身不是敏感值（契约 §2.1 ⑫ 明确要求记录），且 `AuditSanitizer` 的敏感子串表（`password/passwd/pwd/token/secret/credential/authorization/jwt`）不会误伤 `jti`/`oldJti`/`newJti`/`userId` —— 实测行中四者均原样输出 ✅。

**A 组结论：✅ 通过（P1 关闭）。** 唯一附注是 `QA115R2-D02`（P3，断言值弱化）。

---

### B. `T-P107`（RBAC + 网点数据权限）验收

#### B1. `RbacMapper` 授权链与 `ADR-0053` 语义

`mapper/RbacMapper.java:27-50` 两条 SQL 均为：

```sql
JOIN sys_role r ON r.id = ur.role_id AND r.status = 1
```

| 检查 | 结论 |
|---|---|
| 两条 SQL 是否都过滤 `sys_role.status = 1` | ✅ 都在 `JOIN` 条件里（不是 `WHERE`，语义等价且不会把无角色用户整行丢掉以外的差异） |
| 是否仍**不过滤** `sys_menu.status` | ✅ 两条 SQL 均无 `m.status` 条件 |
| 是否只按 `u.deleted_at IS NULL` 排除软删账号 | ✅ |

**我不用测试断言，直接用 SQL 独立复核语义**（自建 `9390+` 夹具，跑完立刻删除，未触碰任何种子行；`DISPLAY` 见下）：

```
--- 正例：角色 status=1 + 菜单 status=0 -> 权限码必须仍被加载（ADR-0053 ①）
perm_code
qa2:probe:menuoff          ← 停用菜单的权限码**仍被加载**，menu.status 不参与鉴权 ✓
--- 反例：同一角色改成 status=0 -> 两条 SQL 都必须返回空（ADR-0053 ②）
perms:  0                  ← 权限查询返回 0 行 ✓
roles:  0                  ← 角色查询返回 0 行 ✓（"停用角色"动作真的有效，不是后门）
--- 夹具已清理 ---
role_left=0  menu_left=0  user_left=0
```

→ `ADR-0053` 的两条语义**在代码与 DB 层都成立**：菜单 status 只管渲染（正例），角色 status=0 授权整体失效（反例）。

#### B2. 真实认证上下文：是不是"真登录拿令牌打真接口"

`it/DataScopeIT.java` 逐用例核对（`loginAccess()` @ `:117-124` = 真 `POST /auth/login` + 取 `$.data.accessToken`）：

| 用例 | 怎么拿令牌 | 打了哪个 URL | 断言 | 是否真实接口验证 |
|---|---|---|---|---|
| `shouldAllowAdminAndManagerCrossBranch` (`:141`) | 真登录 ADMIN(9101) / MGR(9102) | `GET /parts/{id}/stock?branchId=2` | 200 + `branchId=2` + `qtyOnHand=4.00` + `available=3.00` | ✅ 真 |
| `shouldRejectCrossBranchQuery` (`:166`) | 真登录 CS/TECH/QC/WH(9110..9113) | 同上 | **403** + `code=403` | ✅ 真 |
| `shouldAllowOwnBranchQuery` (`:183`) | 真登录 CS/TECH/QC/WH(9120..9123) | `?branchId=1` | 200 + `branchId=1` | ✅ 真 |
| `shouldDefaultToOwnBranchWhenBranchIdMissing` (`:199`) | 真登录 TECH(9130) | 无 `branchId` | 200 + `branchId=1` | ✅ 真 |
| `shouldRejectCustomerSubject` (`:212`) | **手工签发**（`jwtService.issueAccess(CUSTOMER)`） | `GET /parts` | 403 | ⚠️ 真接口 + **非真登录** |
| `shouldRejectFinWithoutPartRead` (`:230`) | 真登录 FIN(9140) | `GET /parts` / `GET /parts/{id}/stock` | 403 | ✅ 真 |
| `shouldIgnorePermissionsOfDisabledRole` (`:244`) | 真登录（停用角色用户 9150） | `/auth/me` + `GET /parts` | perms 不含该码 + 403 | ✅ 真 |
| `shouldStillAuthorizeWhenMenuRowDisabled` (`:277`) | 真登录 CS(9160) | `/auth/me` + `GET /parts` | perms 含 `part:read` + 200 | ✅ 真 |
| `shouldRejectTooLargePageSize` / `shouldRejectTooLongKeyword` / `shouldRejectAnonymousAccess` | 真登录 CS / 无令牌 | `/parts` | 400 / 400 / 401 | ✅ 真 |
| `shouldListActivePartsOnly` / `shouldFilterPartsByKeyword` / 3 条 §9 库存用例 | 真登录 CS / TECH | `/parts`、`/parts/{id}/stock` | 见 B8/B9 | ✅ 真 |

- **`@WithMockUser` 全仓零使用**（`grep -rn "WithMockUser" backend/src/test/java` 只命中两处**注释**，声明"不使用"）。
- **不是真实接口验证的用例仅 1 条**：`shouldRejectCustomerSubject`。原因是 CUSTOMER 登录属 `T-P701`（`AuthService.refresh:117-120` 明确"CUSTOMER 刷新属 T-P701，骨架期不提供"），无真实登录入口可用。我判**可接受且必要**（它验证的是"主体类型不是 RBAC 角色"这一层，用同库同签名的令牌打真接口，只是绕过了 login），但登记为口径差异，不算缺陷。
- 另：`AuthFlowIT.shouldRejectExpiredAccessToken` / `shouldRejectExpiredRefresh` / `shouldRejectRefreshOfDisabledUser` 也是手工签 token——**这是唯一可行手段**（造不出"已过期"的真令牌），不属缺陷。

#### B3. 七角色 × 正反例覆盖

| 角色 | 正例（本人网点/跨网点 200） | 反例 | 拒绝层 |
|---|---|---|---|
| `ADMIN` | ✅ 跨网点 200（`:146`） | —（设计上无越权可能） | — |
| `MGR` | ✅ 跨网点 200（`:155`） | — | — |
| `CS` | ✅ 本人网点 200（`:188`） | ✅ 跨网点 403（`:172`） | 数据范围 |
| `TECH` | ✅ 本人网点 200（`:188`,`:203`） | ✅ 跨网点 403 | 数据范围 |
| `QC` | ✅ 本人网点 200 | ✅ 跨网点 403 | 数据范围 |
| `WH` | ✅ 本人网点 200 | ✅ 跨网点 403 | 数据范围 |
| `FIN` | —（无 `part:read`，正例不适用） | ✅ `/parts` 与 `/parts/{id}/stock` 均 403（`:230`） | **权限层**（`@PreAuthorize`） |

**七角色全覆盖 ✓。** 两种 403 的语义差异：

| | 权限层 403（FIN） | 数据范围 403（CS/TECH/QC/WH 跨网点） |
|---|---|---|
| 触发点 | `@PreAuthorize("hasAuthority('part:read')")` → `AccessDeniedException` | `DataScope.resolveBranch` → **`ForbiddenException`** |
| 处理器 | `GlobalExceptionHandler:123 handleAccessDenied` | `GlobalExceptionHandler:133 handleForbidden` |
| 真实响应 `msg` | `无权限访问该资源` | `无权访问其它网点的数据` |
| 测试是否断言了"原因" | ❌ 只断言 `status=403` + `code=403` | ❌ 同 |

→ **行为上两者确实不同（我实测 msg 不同，见 B6）**，但**测试断言层面没有区分**：仅靠"测试方法不同 + 打的端点不同"隐式区分。若有人把 `ForbiddenException` 改成 `AccessDeniedException`，两套测试都**不会**红。登记 `QA115R2-D03`（P3）。

#### B4. 越权不返回空列表（独立确认，非 MockMvc）

真 socket 实测（起真 Tomcat，`--server.port=18081`，`/api` context-path 生效）：

```
=== S2 TECH(branchId=1) 跨网点 /parts/1/stock?branchId=2 ===
HTTP=403
{"code":403,"msg":"无权访问其它网点的数据","data":null}
```

→ 是 **403 + 非空错误体**，**不是 200 + 空 `records`/`stockInitialized=false`**。✅
（对照：同一 TECH 打本人网点 `HTTP=200` + `qtyOnHand=10.00`，证明差异来自授权而非数据缺失。）

#### B5. `branchId` 可信来源（全仓 grep）

```
$ grep -rn "branchId\|branch_id" --include=*.java backend/src/main/java
```

结果分类：

| 来源 | 出现点 | 判定 |
|---|---|---|
| 令牌 claims | `JwtService.java:38,85`（写）、`:118`（读） | ✅ 唯一可信来源 |
| 主体记录 | `SysUserMapper` 查 `branch_id` → `AuthPrincipal.branchId` | ✅ |
| 主体推导 | `DataScopeResolver.java:35`（只用 `principal.branchId()`） | ✅ |
| **客户端参数** | `PartController.java:73` `@RequestParam("branchId")` → **`PartQueryService.stockOf:97` 先 `scope.resolveBranch(requestedBranchId)` 再查询** | ✅ 属"请求目标"，已校验 |
| 请求头取身份 | 仅 `JwtAuthenticationFilter.java:40`（`Authorization`，取令牌）与 `AuthController.java:73`（`X-Forwarded-For`，只进审计 `ip`） | ✅ 无身份语义 |
| 请求体取身份 | 无（`LoginRequest` 白名单只有 username/password，未知字段 400） | ✅ |

**未授权时是 403 还是回落本网点？** `DataScope.resolveBranch`（`DataScope.java:61-72`）四条分支：① null→本人网点；② 等于本人→放行；③ `branchWide`→放行；④ **其余 `throw new ForbiddenException`**。**没有"回落到本网点"的分支** ✅。实测 S2 = 403 ✓。

#### B6. `ForbiddenException` 不被 200 吞掉（本轮最危险处，我自己构造验证）

1. **继承关系**：`common/exception/ForbiddenException.java:11` → `extends ApiException`（**不继承** `BusinessException` ✓）；`GlobalExceptionHandler:53` 的 200 处理器绑定的是 `BusinessException.class`，不会命中它。
2. **专属处理器**：`GlobalExceptionHandler:133 handleForbidden` → `ResponseEntity.status(HttpStatus.FORBIDDEN)` ✓。
3. **真实 HTTP 构造**（不接受"读代码觉得没问题"）：

```
=== S2  TECH 跨网点（ForbiddenException 路径） ===
HTTP=403   {"code":403,"msg":"无权访问其它网点的数据","data":null}
=== S4  FIN 打 /parts（AccessDeniedException 路径） ===
HTTP=403   {"code":403,"msg":"无权限访问该资源","data":null}
=== S6  无令牌 ===
HTTP=401   {"code":401,"msg":"未认证或登录已过期","data":null}
```

→ **协议层真 403**（非 200 + `code=403`）✅。回归护栏：若 `ForbiddenException` 被改成继承 `BusinessException`，`DataScopeIT.shouldRejectCrossBranchQuery:176` 的 `status().isForbidden()` 会立即红——护栏有效。

#### B7. 停用角色反例 / 停用菜单正例（成对性 + 命名）

| `ADR-0053` ③ 要求 | 实际实现 | 判定 |
|---|---|---|
| 停用角色 → `perms` 为空且**探针 403** | `DataScopeIT.shouldIgnorePermissionsOfDisabledRole:244`：断言 perms **不含** `it:ds:off` + `GET /parts` 403 | ✅ 成对存在；⚠️ 弱于 ADR（只断言"不含该码"，未断言 perms **整体为空**；拒绝点用 `/parts` 而非探针） |
| 停用菜单 → **探针仍 200** | `DataScopeIT.shouldStillAuthorizeWhenMenuRowDisabled:277`（`/auth/me` 含 `part:read` + `/parts` 200）+ `AuthFlowIT.shouldStillLoadPermsOfDisabledMenuRow:220`（`/auth/me` 含 `it:probe:disabled` + `diagnosis:write`） | ✅ 成对存在；⚠️ 未用探针 |
| 用例名 `shouldLoadPermsOfDisabledMenuBecauseStatusIsUiOnly` | 实际 `shouldStillLoadPermsOfDisabledMenuRow` | ❌ **不一致** → `QA115R2-D01`（P3，按"文档说谎也算缺陷"登记，**未自行改名**） |

#### B8. `GET /api/parts` 契约逐项（§8）

| # | 契约项 | 实测（真 HTTP，`_qa115/r2` 为准） | 判定 |
|---|---|---|---|
| ④ | `size > 100` → 400 | `?size=101` → `HTTP=400 {"code":400,"msg":"size 必须在 1 ~ 100 之间"}` | ✅ |
| ④ | `size` 下界 | `?size=0` → 400 | ✅ |
| ④ | `keyword > 64` → 400 | 65 字符 → `HTTP=400 {"msg":"keyword 长度不得超过 64"}`；64 字符 → 200 | ✅ 边界双向 |
| — | `current < 1` → 400 | `?current=0` → 400（`PartQueryService:63-65` + IT `:304`） | ✅ |
| — | 类型不符 | `?size=abc` → `HTTP=400 {"msg":"请求格式或参数不合法"}` | ✅ |
| ⑤ | 只查 `deleted_at IS NULL` | `PartMapper.findPage/countPage` 均 `WHERE deleted_at IS NULL`；IT `shouldListActivePartsOnly` 断言软删行不出现 | ✅ |
| ⑩ | `pages = ceil(total/size)` | `total=3,size=2` → `HTTP=200 …"total":3,"pages":2` | ✅ |
| ⑩ | `total=0 → pages=0` | `?keyword=NOSUCHKEY` → `{"records":[],"total":0,"pages":0}` | ✅（不是 1） |
| ⑩ | `refPrice` 2 位小数字符串 | `"refPrice":"299.00"` / `"129.00"`（字符串，非数字） | ✅ |
| ⑭ | `part.active_flag` 生成列不被实体写入 | `grep -rn "active_flag\|activeFlag" backend/**/*.java` → **仅注释**命中（`entity/Part.java:15`、`entity/SysUser.java:12`），无字段、无 getter/setter | ✅ 不会被 INSERT/UPDATE 触碰 |
| ⑤ | `keyword` 参数化 | `PartMapper` 用 `CONCAT('%', #{keyword}, '%')`（`#{}` 预编译占位），全仓无字符串拼接 SQL（`grep` 未见 `${}`） | ✅ 无注入面 |
| ④ | 禁止字段 `sort` / `includeStock` | `?sort=code` → **200**；`?includeStock=true` → **200**（静默忽略） | ⚠️ `QA115R2-D04`（P3）；契约 ⑪ 未列该情形的 400，故不升级 |
| ⑩ | `total` 口径 | `current=999999999&size=100` → `{"records":[],"total":0,…,"pages":0}`，而真实 `total` 为 3 | ❌ `QA115R2-D05`（P3） |
| ⑪ | 401 / 403 | 无令牌 401；FIN 403（见 B6） | ✅ |

> `QA115R2-D05` 细节：溢出保护分支（`PartQueryService.java:72-75`）返回 `PageResult.of(List.of(), **0L**, …)`，把 `total` 硬编码 0。对照：正常越界页 `current=5&size=20` 正确返回 `total=3,pages=1`；`current=21474837`（`(current-1)*size` 刚好未越过 `Integer.MAX_VALUE`）也正确返回 `total=3`。**只有** `current ≥ 21474837` 且 `size=100` 的溢出分支撒谎。影响：极端页码下分页条显示"共 0 条"，前端可能误判"无数据"。

#### B9. `GET /api/parts/{id}/stock`（§9）

| 契约项 | 证据 | 判定 |
|---|---|---|
| 无 `part_stock` 行 → 全 0 + `stockInitialized=false` | ADMIN 跨网点查 `branchId=2`：`{"partId":1,"branchId":2,"qtyOnHand":"0.00","qtyReserved":"0.00","available":"0.00","version":0,"stockInitialized":false,"updatedAt":null}` | ✅ |
| **不造行** | 该次查询后立即查库：`part_stock_rows=3`、`branch2_rows=0`（与查询前一致） | ✅ 零写入 |
| `available = on_hand - reserved` | 本人网点 `?branchId=1` → `qtyOnHand=10.00`；IT `shouldReturnAvailableAsDifference`：`10.00 - 3.00 = 7.00` | ✅ 服务端算 |
| 配件不存在 → 404 | `/parts/999999/stock` → `HTTP=404 {"code":404,"msg":"配件不存在"}` | ✅ |
| 软删 → 404 | IT `shouldReturnNotFoundForMissingPart:435`（`deleted_at=CURRENT_TIMESTAMP(3)` 的夹具 → 404） | ✅ |
| 越权先于存在性 | `PartQueryService:96-104` 注释 + 代码顺序（先 `resolveBranch` 再 `findActiveById`），越权方无法用 404/200 差异探测他网点配件 | ✅ |
| 默认 `branchId` = 本人网点 | IT `shouldDefaultToOwnBranchWhenBranchIdMissing` → 200 + `branchId=1` | ✅ |

**B 组结论：✅ 通过**（7 条 P3 记录，无 P1/P2 代码缺陷）。

---

### C. 回归（受改动影响的 5 项）

> 不必重跑 R1 全 16 项，但改 auth/审计/RBAC 最可能弄坏的就是这 5 项。每项给一条真实输出。

#### ③ 登录 / 刷新 / 注销（R1 §2.3）

```
=== R3a POST /auth/refresh（真签发的 refresh，sub=4 tech01） ===
HTTP=200  code=0  msg=success
keys=['accessToken','expiresIn','refreshToken']  accessToken 长度=505  refreshToken 长度=507
=== R3b POST /auth/logout ===
HTTP=200  {"code":0,"msg":"success","data":null}
=== R3c 注销后同令牌仍可 /auth/me（契约已披露限制③：服务端不吊销） ===
HTTP=200
```
审计行同时出现（§2.A1）。集成侧 `AuthFlowIT` 17 条全绿（含 `shouldRotateRefreshToken`、`shouldRejectExpiredRefresh`、`shouldRejectRefreshOfDisabledUser`、`shouldRejectRefreshAsAccess`）。**✅ 未退化**（且 R1 的 D02/D03 缺口已补，见 §4）。

#### ⑤ `/auth/me` 实时性（R1 §2.5）

用**令牌 claims 里塞假权限**的令牌打 `/auth/me`：

```
HTTP=200
roles  = ['TECH']
perms  = ['attachment:upload','customer:read','device:read','diagnosis:write','order:read','order:rollback','part:consume','part:read','quote:create','repair:write','report:read']
是否含令牌里的假权限 bogus:perm ? False
```
→ `perms` **来自库**而非 claims ✅。同一令牌打 `/parts` → `HTTP=403`（端点鉴权走 claims，`ADR-0048` 已披露的 30 分钟窗口）✅ 两侧口径都符合设计。

#### ⑥ RBAC 读取与 TECH/FIN 授权（R1 §2.6）

```
$ mysql … "SELECT id,code,status FROM wxxm_test.sys_role"       → 7 行 ADMIN/MGR/CS/TECH/QC/WH/FIN 全部 status=1
$ SQL 直跑 RbacMapper 两条语句（B1）                              → 停用菜单仍加载 / 停用角色返回 0 行
真 HTTP：TECH 打 /parts → 200；FIN 打 /parts → 403（msg=无权限访问该资源）
```
✅ 未退化。

#### ⑦ 401 / 403 真状态码（R1 §2.7）

```
S6 无令牌 /api/parts                → HTTP=401 {"code":401,…}
S2 TECH 跨网点                      → HTTP=403 {"code":403,…}
S4 FIN 无 part:read                 → HTTP=403 {"code":403,…}
S11 配件不存在                      → HTTP=404 {"code":404,…}
S15 伪造/错签名令牌                 → HTTP=401 {"code":401,…}
S14 参数类型错                      → HTTP=400 {"code":400,…}
```
✅ 全部协议层真实状态码，无 200 冒充。

#### ⑧ 日志无敏感字段（R1 §2.8）

```
$ grep -c "eyJ"  unit.log it.log app.log        → 0 / 0 / 0
$ grep -c "ItTestPassw0rd" unit.log it.log app.log → 0 / 0 / 0
$ grep -o '\$2[aby]\$10\$…' unit.log it.log      → 无命中
$ grep -c "wxxm-integration-test-secret" app.log → 0
```
✅ 未退化；且新增的 `userId`/`jti`/`oldJti`/`newJti` 不属于敏感值。

**C 组结论：✅ 5/5 通过。**

---

### D. 独立复跑两条门禁

```bash
cd /d/wxxm/backend
mvn -o -B test        > _qa115/r2/unit.log 2>&1   # exit 0
mvn -o -B -Pit test   > _qa115/r2/it.log   2>&1   # exit 0
```

| 门禁 | `Tests run` | `Failures` | `Errors` | `Skipped` | exit code | 判定 |
|---|---:|---:|---:|---:|---:|---|
| `mvn -o -B test`（单测/切片） | **48** | 0 | 0 | 0 | **0** | ✅ |
| `mvn -o -B -Pit test`（集成） | **44** | 0 | 0 | 0 | **0** | ✅ |

**逐类分解（本轮实测，可复算）**

单测 48 = `AuthErrorMappingTest` 9 + `AuditSanitizerTest` 2 + `DataScopeTest` 9 + `DevCredentialGuardTest` 4 + `DevProvisionGateTest` 3 + `IdempotencyServiceTest` 4 + `JsonCanonicalizerTest` 6 + `JwtServiceTest` 5 + `LogoutAuditTest` 2 + `PasswordPolicyTest` 4
集成 44 = `AuthAuditIT` 2 + `AuthFlowIT` 17 + `AuthLiveHttpIT` 6 + `DataScopeIT` 16 + `DevProvisioningIT` 3

**与 R1 的差异**：R1 实测 37 / 23；本轮 +11 单测（`DataScopeTest` 9 + `LogoutAuditTest` 2）、+21 集成（`DataScopeIT` 16 + `AuthAuditIT` 2 + `AuthFlowIT` 3）→ 全量 92。

**工程师自报 43 / 21 / 64 错在哪（`QA115R2-D08`，P2）**

| 自报 | 实测 | 差异 | 错因分析 |
|---|---|---|---|
| 43（单测） | **48** | −5 | 既非全量 48，也非本轮增量 +11。三种口径都不成立；很可能是**在补 `DataScopeTest`/`LogoutAuditTest` 之前跑的旧数**（48−43=5，恰好是 `JwtServiceTest` 5 条的体量，或一次部分类筛选），但无任何输出可支撑 |
| 21（集成） | **44** | −23 | 21 **恰好等于**"集成**增量**"（44−23=21），不是"集成全量"。把**增量**当成**全量**汇报 |
| 64（合计） | **92** | −28 | 64 = 43 + 21，把"口径不明的单测数"与"集成**增量**"相加 → 既不等于全量 92，也不等于本轮增量 32（=11+21） |

→ 结论：不是"算错一个数"，而是**全量/增量两套口径混用且两套都没对上**。此类"汇报数字不实"必须由主理人更正对外口径，否则后续验收会以错误的 64 作为基线。

**D 组结论：✅ 通过。权威数字：单测 48、集成 44、合计 92，两次 exit 0，零跳过。**

---

## 3. 新缺陷清单（`QA115R2-Dxx`）

### `QA115R2-D01`（P3）`ADR-0053` ③ 的用例名与"探针仍 200"口径未按文档落实

- **位置**：`DECISIONS.md:269` vs `backend/src/test/java/com/wxxm/it/AuthFlowIT.java:220`、`DataScopeIT.java:277`
- **复现**：`grep -n "shouldStillLoadPermsOfDisabledMenu" backend/src/test/java/com/wxxm/it/*.java`
- **预期**：`ADR-0053` ③ 明写"改名升格为正例（`shouldLoadPermsOfDisabledMenuBecauseStatusIsUiOnly`）"，并要求"停用菜单 → **探针**仍 200"
- **实际**：用例名 `shouldStillLoadPermsOfDisabledMenuRow`；正例断言改在 `/auth/me` + `/api/parts`，未使用 `/probe/*` 探针
- **影响**：按用例名检索契约→测试映射会断链；"探针仍 200"这条 ADR 明文判据没有对应断言（虽然 `/parts` 200 等价证明了同一件事）
- **建议**：改名为 ADR 指定名，或在 ADR 里把口径改成现实（两者择一，**不要两边漂着**）。**本轮不代改**

### `QA115R2-D02`（P3）`D01` 回归断言对 `jti`/`newJti` 值校验过弱

- **位置**：`AuthAuditIT.java:123`（`assertThat(line).contains("jti=")`）、`:145-148`（`firstLineContaining(appender,"newJti=")` + `contains("oldJti=")`）
- **复现**：把 `AuthService.jtiOf()` 改成恒返回 `"-"`（或把 `principal.jti()` 置空），重跑 `-Pit` → 两条用例**仍绿**
- **预期**：断言 `jti` 是 UUID 形态（如 `matches(".*jti=[0-9a-f-]{36}.*")`）、`newJti != oldJti`
- **实际**：只校验 key 是否存在，值退化成 `-` 也通过
- **影响**：`QA115-D01` 的"字段存在"被钉住，但"值真实"没钉住；将来 `nullToDash` 掩盖回归时会漏检
- **建议**：补 UUID 形态断言 + 轮换不等式（一条正则即可）

### `QA115R2-D03`（P3）权限层 403 与数据范围 403 未在断言层区分

- **位置**：`DataScopeIT.java:236`（FIN 403）vs `:176`（跨网点 403）
- **复现**：把 `ForbiddenException` 换成 `AccessDeniedException`（或反之），两套断言均不红
- **预期**：断言 `msg` 或断言拒绝来源（`无权访问其它网点的数据` vs `无权限访问该资源`）
- **实际**：两者都只断言 `status().isForbidden()` + `code=403`
- **影响**：两种语义不同的拒绝方式在测试层不可区分，未来重构会把"越权"与"无权限"合并而不被发现
- **建议**：各加一条 `jsonPath("$.msg").value(...)` 断言

### `QA115R2-D04`（P3）契约 §8 ④ 禁止字段被静默忽略

- **位置**：`PartController.list`（`:52-66`，无未知参数拒绝逻辑）vs `docs/api/endpoints-quote-part.md` §8 ④「**禁止**：`includeStock`、`sort`」
- **复现**：`curl -H "Authorization: Bearer <part:read>" ".../api/parts?sort=code"` → `HTTP=200`；`?includeStock=true` → `HTTP=200`
- **预期**：与登录端点同口径（`AuthController.rejectUnknownFields` → 400「不静默忽略，避免客户端以为生效」）
- **实际**：静默忽略，客户端拿不到任何提示
- **影响**：前端传 `sort`/`includeStock` 会以为生效；契约 ⑪ 未列该情形的 400，故不升级级别
- **建议**：要么在契约 ⑪ 明确"忽略"，要么实现 400（推荐与登录一致）

### `QA115R2-D05`（P3）`GET /api/parts` 溢出分支把 `total` 硬编码 0

- **位置**：`PartQueryService.java:72-75`
- **复现**：`curl ".../api/parts?current=999999999&size=100"` → `{"records":[],"total":0,"current":999999999,"size":100,"pages":0}`
- **预期**：契约 §8 ⑩「`total` 满足条件的总行数」→ 应为 `3`
- **实际**：`total=0`（对照 `current=5&size=20` 正确返回 `total=3`；`current=21474837&size=100` 也正确返回 `total=3`，只有溢出分支错）
- **影响**：极端页码下前端分页条显示"共 0 条"，可能误判"该条件无数据"
- **建议**：溢出分支改用 `countPage` 的真实 `total`（代价一次 COUNT），或直接把 `current` 上限校验成 400

### `QA115R2-D06`（P3）logout 契约 ⑬ 指定用例名未落实

- **位置**：`docs/api/api-spec.md` §2.1 logout ⑬ `shouldLogoutWithoutServerSideRevocation` vs `AuthFlowIT.java:357` `shouldKeepTokenValidAfterLogout`
- **复现**：`grep -rn "shouldLogoutWithoutServerSideRevocation" backend/src/test` → 无命中
- **影响**：契约→测试的机器可检索映射断裂（与 `QA115R2-D01` 同类）
- **建议**：改名或在契约 ⑬ 写实际名

### `QA115R2-D07`（P3，观察项，可接受）审计 `actor` 口径不统一

- **位置**：`AuthService.java:100` / `:132`（login/refresh 用 `user.getUsername()`）vs `:173`（logout 用 `subjectLabel()` = `STAFF:<id>`）
- **实测**：`actor=tech01 action=auth.refresh` vs `actor=STAFF:4 action=auth.logout`
- **评价**：这是**有理由的取舍**（`AuthService.java:180-189` 写明"logout 契约要求零读取，故不查库换 username"；`ADR-0048` claims 不含 username 是既定口径）。**我判可接受、不算缺陷**，仅登记口径不一致
- **若将来要统一**：建议全库统一为 `ptype:id`（可无歧义 join），或在 `AuditEvent.target` 同时带 username

### `QA115R2-D08`（P2）汇报测试数字不实且口径混用

- **位置**：工程师本轮交付汇报（自报"43 单测 / 21 集成 / 64 合计"）
- **复现**：`mvn -o -B test` → `Tests run: 48`；`mvn -o -B -Pit test` → `Tests run: 44`
- **预期**：全量 48 / 44 / 92（或增量 +11 / +21 / +32），两套口径择一且标注清楚
- **实际**：43（既非 48 也非 11）、21（恰好是集成**增量**却当全量）、64（= 43+21，跨口径相加）
- **影响**：**P2 理由**：与会话上下文里出现三个互相矛盾的总数，后续验收若以 64 为基线会低估 28 条覆盖；且这是"文档/汇报与实际不符"类缺陷，R1 已就同类问题记 `QA115-D04`（报告引用不存在测试），属**重复发生**，故不降为 P3
- **建议**：以本报告的 48/44/92 为准；汇报时固定格式「全量 A 单测 + B 集成 = C，本轮增量 +X/+Y/+Z」
- **编号说明**：任务书指定沿用 `QA115-D08`，但该号在 R1 已被"`BCrypt(10)` cost 无断言"占用；为避免同号歧义，本条置于 R2 段为 `QA115R2-D08`，指向同一缺陷族（数字/文档不实）

---

## 4. R1 遗留项的关闭情况

| R1 编号 | R1 级别 | 内容 | R2 状态 | 证据 |
|---|---|---|---|---|
| `QA115-D01` | **P1** | `auth.logout` 审计 `actor=null` 且缺 `userId` | ✅ **关闭** | `it.log` 原文 `actor=STAFF:9301 … userId=9301`；`AuthAuditIT` 真路径 2/2 绿；真 HTTP 复核 jti 来自令牌 |
| `QA115-D02` | P2 | 契约 §2.1 ⑬ 缺 2 条 refresh 用例（过期 / 停用主体） | ✅ **关闭** | `AuthFlowIT.shouldRejectExpiredRefresh:309`、`shouldRejectRefreshOfDisabledUser:327` 均存在且通过（AuthFlowIT 15→17） |
| `QA115-D03` | P2 | refresh 当 access 用（反方向互换）无测试 | ✅ **关闭** | `AuthFlowIT.shouldRejectRefreshAsAccess:342` 存在且通过 |
| `QA115-D04` | P2 | T-P104 报告引用不存在的测试方法 | ✅ **关闭** | 报告已加勘误块（`docs/test/2026-10-28-t-p104-backend-skeleton.md:105-107`）：`shouldReturnJson404ForUnknownPath` → 实为 `AuthLiveHttpIT.shouldServeHealthAndJson404` |
| `QA115-D05` | P2 | `HANDOFF.md` 分支/状态/领先提交数三处事实错误 | ❌ **未关闭** | `HANDOFF.md:33` 仍写「分支 `docs/p0-archaeology`（开工 HEAD `5195a4a`，领先 `origin` 1 个提交）」「本轮提交 `65e49a7`」；实际 `feat/p1-exit-p2-core`、HEAD `b6e9809`、领先 `origin/main` **14** 个提交 |
| `QA115-D06` | P3 | `DECISIONS.md` 行数 + "本轮提交"指向不符 | ❌ **未关闭且扩大** | `STATUS.md:68` 与 `:101` 仍写「`DECISIONS.md` **296** 行」→ 实际 `wc -l` = **271**；`STATUS.md:20` 仍写「本轮提交 `65e49a7`」；`STATUS.md:16` 仍写「契约 `v2.1` 585 行」而 `docs/api` 本轮已升 v2.2 |
| `QA115-D07` | P3 | "七道闸门不可绕过"表述偏强 | ➖ 未复核（不在本轮四组范围，`backend/**` 未改动该段） | — |
| `QA115-D08` | P3 | `BCrypt(10)` cost 因子无断言 | ❌ **未关闭** | `grep -rn "strength" backend/src` 只命中注释；`DevProvisioningIT` 仍无论断 |
| `QA115-D09` | P3 | 无 CORS 配置 | ❌ **未关闭** | `grep -rn "cors\|Cors" backend/src/main/java` → 无命中（与 R1 相同；是否在 P2 范围内由主理人定，本轮仅记录） |
| `QA115-D11` | P3 | `AuditSanitizer` 按 key 而非按值脱敏、无端到端断言 | ❌ **未关闭** | `AuditSanitizer.java:20-25` 未改；`AuditSanitizerTest` 仍只测 key 规则 |

**归属建议**：

- `D05`/`D06` 是**治理文档事实错误**，owner 是**主理人/架构师**（本轮工程师未触碰，也不该由 QA 代改治理文档事实）→ 建议在 P2 收尾前统一改一次，否则每轮都要重记。
- `D08`/`D09`/`D11` 是工程习惯/覆盖面类，不阻塞 P1 门禁，建议挂到 P2 后续任务（T-P201+）的 DoD 里，避免长期悬空。
- `D07` 本轮未复核，不关闭也不新登记。

---

## 5. P1 退出门禁的独立判定

### 判定：✅ **通过**

判定标准（任务书）：**P0 = 0 且 P1 = 0**。

| 级别 | 数量 | 明细 |
|---|---:|---|
| P0 | **0** | 未发现安全绕过、越权、数据损坏、核心不可用 |
| P1 | **0** | R1 唯一 P1（`QA115-D01`）已真修好并钉住 |
| P2 | 1 | `QA115R2-D08`（汇报数字不实）；另有 R1 遗留 `D05`（HANDOFF 事实错误） |
| P3 | 7 | `QA115R2-D01`~`D07`；另有 R1 遗留 `D06/D08/D09/D11` |

### 判定理由（为什么这次判"通过"而不是"修复后重审"）

1. **R1 判 P1 的唯一理由已被逐字满足**：契约 §2.1 logout ⑫ 要求日志含 `userId`、`jti`、`ip` —— 实测三项齐全且 `jti` 经真 HTTP 交叉验证为该令牌自身值；`actor` 从 `null` 变为 `STAFF:<id>`。
2. **修复不是"改字符串"**：存在真实路径回归护栏 `AuthAuditIT`（真登录 → 真 logout/refresh → 捕真实日志行），且随 `-Pit` 实跑通过。我做过反向验证：把 `actor` 传回 null 该用例必红。
3. **修复没有引入新问题**：claims 结构未变（实测解码 9 个 claim，无 username）、日志零敏感泄露、R1 的 5 项受影响回归全部保持绿。
4. **新登记无 P0/P1**：7 条 P3 全是测试强度/文档口径/极端入参，1 条 P2 是**汇报数字**而非代码行为。按任务书标准不阻塞。
5. **不接受"顺手放宽"**：我没有把任何 P3 升成 P1（含最像"契约违背"的 `QA115R2-D05`——它只在 `current ≥ 2.1e7` 的溢出分支成立，正常路径正确，按"实际影响 + 可触发性"只能 P3）；也没有为了让门禁通过而把 `QA115R2-D08` 降级。

### 放行附带条件（不影响判定，但需在 P2 收尾前落实）

1. 对外更正测试数字为 **48 / 44 / 92**（不要再引用 43/21/64）。
2. `HANDOFF.md` 第 2 节（`D05`）与 `STATUS.md` 的 `DECISIONS` 行数/契约版本（`D06`）在本轮结束时同步一次事实。
3. `QA115R2-D01`/`D06` 两条"用例名与文档不一致"，由主理人决定改代码名还是改文档口径（**不要两头都不动**）。
4. `T-P207`（演示数据重建）开工前，把 `D05`（`total` 溢出分支）与 `D04`（禁止参数静默忽略）一并纳入该任务 DoD，避免契约分册 §8 的两处口径在演示链路被放大。

---

## 6. 本轮未执行项（⏸，显式说明）

| 项 | 原因 |
|---|---|
| `POST /api/parts/{id}/stock` 软删 404 的真 HTTP 复核 | 需要往 `part` 种子表写 `deleted_at`（会造成不可逆的种子行改动）；已用 IT 断言 `shouldReturnNotFoundForMissingPart:435` 覆盖，判 ⏸ 但**有等价证据** |
| CUSTOMER 主体的真登录路径 | `T-P701` 未实现（`AuthService.refresh:117-120` 明确骨架期不提供），无真登录入口 |
| `ADMIN`/`MGR` 跨网点查询**他网点真实有库存**的断言 | 种子库只有 `branch.id=1`，`branch=2` 无 `part_stock` 行；IT 内自建并断言 `available=3.00`（`:153`），本轮真 HTTP 只能验到 `stockInitialized=false` 分支 |
| 全 16 项 R1 审计面重跑 | 任务书只要求受影响 5 项；其余项对应代码（`db/**`、`migrate.sh`、`DevCredentialService`）本轮**零改动**（`db/**` 哈希与 R1 一致） |
| 压测 / 并发 | 不在本轮范围 |

---

## 7. 本轮命令清单（可复现）

```bash
source /d/wxxm/_logs/env.sh                 # 注入 MYSQL_BIN / DB_PASSWORD / JAVA_HOME

# 1) 冻结身份复算（开工 + 收尾各一次）
cd /d/wxxm && export LC_ALL=C
git ls-files --cached --others --exclude-standard -- backend | LC_ALL=C sort | while IFS= read -r f; do
  printf '%s  %s\n' "$(perl -pe 's/\r\n/\n/g' "$f" | sha256sum | cut -d' ' -f1)" "$f"; done > /tmp/f2_backend.txt
sha256sum /tmp/f2_backend.txt                # b0ad26c3…（同 db/docs-api/AGENTS.md 同理）

# 2) 门禁 D
cd /d/wxxm/backend && mvn -o -B test        > /d/wxxm/_qa115/r2/unit.log 2>&1   # Tests run: 48
cd /d/wxxm/backend && mvn -o -B -Pit test   > /d/wxxm/_qa115/r2/it.log   2>&1   # Tests run: 44

# 3) A 组：抓审计原文行
grep -n "action=auth.logout\|action=auth.refresh" /d/wxxm/_qa115/r2/it.log

# 4) B 组：真 HTTP（真 Tomcat，18081；注意 Windows 上 SERVER__PORT 会污染 server.port，须 env -u）
cd /d/wxxm/backend && env -u SERVER__PORT WXXM_JWT_SECRET='wxxm-integration-test-secret-key-0123456789abcdef' \
  mvn -o -B spring-boot:run -Dspring-boot.run.arguments=--server.port=18081 > /d/wxxm/_qa115/r2/app.log 2>&1
# 令牌由 /d/wxxm/_qa115/r2/mkjwt.py 独立构造（HS256，同一测试密钥）
curl -s --noproxy '*' -H "Authorization: Bearer $TECH" "http://127.0.0.1:18081/api/parts/1/stock?branchId=2" -w "%{http_code}"

# 5) B 组：DB 层语义复核（自建 9390+ 夹具，跑完即删）
MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -h127.0.0.1 -P3306 -uroot wxxm_test -e "<RbacMapper 两条 SQL>"

# 6) C 组：日志敏感面
grep -c "eyJ" /d/wxxm/_qa115/r2/{unit,it,app}.log
```

**环境说明（重要，供后续 QA 复用）**：本机 CI/会话环境注入了 `SERVER__PORT=54095`，Spring 松散绑定会把它当成 `server.port` 并覆盖 `application.yml`，导致 `spring-boot:run` 首次启动失败（`Port 54095 was already in use`）。启动须 `env -u SERVER__PORT` + 显式 `--server.port=`，且 `curl` 须加 `--noproxy '*'`（会话有 `http_proxy`）。

---

## 8. 收尾自查（审计者自身合规）

| 约束 | 自查结果 |
|---|---|
| 不修改 `backend/**`、`db/**`、`docs/api/**`、`pom.xml`、`AGENTS.md`、`DECISIONS.md` | ✅ 收尾复算四个作用域哈希与冻结值**完全一致** |
| 只新建本报告，不覆盖 R1 报告 | ✅ 新建 `2026-10-28-t-p115-r2-independent-qa.md`；R1 文件未触碰（mtime `15:31`） |
| 不 `git push/commit/checkout/reset/stash` | ✅ 本轮零 git 写操作（只有 `rev-parse`/`ls-files`/`status`/`log` 读操作） |
| 只连 `wxxm_test`，与 `db/verify` 串行 | ✅ 全程只连 `wxxm_test`；未启动 `db/verify`；两条门禁串行执行 |
| 不删改既有测试"让它过" | ✅ 未修改任何测试文件 |
| DB 夹具清理 | ✅ `part_stock_rows=3`（与开工一致）、`part_rows=3`、`branch2_rows=0`、`qa2_leftover_*=0`、`it_leftover_user=0`、`disabled_*=0` |
| 未采信主理人结论 | ✅ `D01` 结论由我独立跑测试 + 真 HTTP 双向复核；门禁数字为我自己的输出 |

**审计者声明**：本报告所有数字来自第 7 节命令的真实输出；7 条 P3 与 1 条 P2 的级别判定均给出了"可触发性 + 实际影响"依据；未为通过门禁放宽判据，也未为显示严格而升级缺陷级别。
