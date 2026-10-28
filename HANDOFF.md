# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**`T-P104` 后端公共骨架 + `T-P112` 开发期口令置备（2026-10-28）**。

---

## 0. 三十秒版

`backend/` 从零建成并**真跑通**：37 单测/切片 + 23 集成（含 6 条真 socket HTTP）全绿；login/refresh/`/auth/me`/logout 可用，401/403 是**真 HTTP 状态码**，RBAC 走 `sys_user_role -> sys_role_menu -> sys_menu.perm_code` 且**不过滤 `status`**（带反例测试）。`T-P112` 口令置备落地（七道闸门，只更新不建号），`CHANGE_ME` 永远 401。启动**不迁库**（`spring.flyway.enabled=false` + 启动前后 `flyway_schema_history` diff=0）；`migrate.sh` 篡改态实测 **exit=1**。`db/**` 零改动。

**下一轮唯一入口**：`T-P115`（独立 QA 复核本轮）→ `T-P107`（RBAC + 网点数据权限）→ 首批业务端点。

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | 后端工程（Boot 4.1.2 / Java 17 / MP 3.5.18 / Security 7.1.2 / jjwt 0.12.6） | `backend/pom.xml`、`backend/src/main/java/com/wxxm/**` |
| 2 | 统一响应 `R` + 业务码常量 + 7 类异常 + 单出口 `GlobalExceptionHandler` | `common/`、`common/handler/` |
| 3 | JWT（HS256，claims 见 `ADR-0048`）+ 真 401/403 处理器 + 方法级 ```PreAuthorize` | `security/` |
| 4 | login / refresh / me / logout（`/api/auth/**`） | `service/AuthService.java`、`controller/AuthController.java` |
| 5 | RBAC 读取（写死两条 SQL，无 `status` 过滤）+ `PermissionService` | `mapper/RbacMapper.java` |
| 6 | 审计扩展点（`AuditRecorder` + `AuditSanitizer` + `MetaObjectHandler`） | `common/audit/`、`config/MybatisPlusConfig.java` |
| 7 | 健康检查 `/api/health` + traceId 过滤器 + 启动期结构自检 | `controller/HealthController.java`、`config/SchemaReadinessChecker.java` |
| 8 | `T-P112` 置备（`PasswordPolicy` + `DevCredentialService` + dev-only runner） | `service/` |
| 9 | 幂等纯逻辑层（规范化 request_hash + KEY_REUSED 判定，**未挂端点**） | `service/IdempotencyService.java`、`common/JsonCanonicalizer.java` |
| 10 | 测试 60 条 + 验证报告 + 本轮 journal | 见第 3 节 |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | `docs/p0-archaeology`（开工 HEAD `5195a4a`，领先 `origin` 1 个提交） |
| 本轮改动 | `backend/` 新增（未跟踪）+ 治理文档（`DECISIONS/STATUS/TODO/HANDOFF`）+ `docs/test/` + `docs/journal/` + `docs/archive/decisions/` |
| `db/**` | **零改动**（`git status --porcelain -- db/` = 0 行；`V1..V9` 未动） |
| `frontend/**`、`_reference/**` | **零改动**；`_reference/lims` 的 `git status` 为空 |
| 提交 / 推送 | 本轮提交 **`65e49a7`**（本地 `docs/p0-archaeology`，**未推送**）；开工 HEAD `5195a4a`；提交后工作区 clean |

## 3. 测试真实运行情况

| 项 | 结果 |
|---|---|
| `cd backend && mvn -o test` | ✅ **37/37**，exit 0（含 8 条错误映射切片 + 1 条正例） |
| `cd backend && mvn -o -Pit test` | ✅ **23/23**，exit 0（`AuthFlowIT` 14 / `AuthLiveHttpIT` 6 / `DevProvisioningIT` 3） |
| 真 socket HTTP | ✅ 登录 200 / `/me` 200 / 无 token 401 / 伪 token 401 / 过期 token 401 / `CHANGE_ME` 401 / FIN 探针 403 / CUSTOMER 探针 403 / 未知路径 JSON 404 / `/health` 200 |
| Flyway 双入口 | ✅ 启动前后 `flyway_schema_history` `diff=0`；日志 `latest applied version=9` |
| G-05 篡改态 | ✅ 正常 exit=0；篡改 exit=**1**；原文 `Migration checksum mismatch for migration version 3`；4/4 断言 PASS |
| `shouldAllowTechSubmitDiagnosis` | **层 1 ✅（T-P111 DB 断言）/ 层 2 ✅（本轮：登录 -> 令牌 -> ```PreAuthorize` -> 真 200/403）/ 层 3 ⏸ 属 T-P108** |
| 独立 QA | ⏸ **未做**（登记 `T-P115`；作者不得自评） |

## 4. 未解决问题与风险（按优先级）

1. **无独立 QA**（`T-P115`）：本轮验收第 15 条未满足，不得对外宣称"QA 收敛 0 P0/P1"。
2. **后端默认连 `wxxm_test`**（`ADR-0050`）：与"应用库 `wxxm`"的长期口径不同；等 `T-P113` 专用账号后再切。
3. **无令牌吊销**（`R11`）：停用账号对 API 授权最坏 30 分钟生效；`/auth/me` 实时，不受影响。
4. **幂等拦截器未接线**（`R23`）：B 批首个幂等端点落地时才接线，骨架期只有纯逻辑 + 单测。
5. **`/api/probe/diagnosis-write` 是非契约探针**（`R24`）：仅 dev/test profile；B1 真实端点落地后删。
6. **本机 Git Bash 缺 `/d` 与 `/bin/sh`**（`R22`）：脚本/`mvn` 报错先排除环境，别误判产品缺陷。
7. `sys_menu.status=0` 语义仍未定义（`R17`）：鉴权不过滤 + 反例测试已就位，语义由 `T-P107` 写死。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| B2~B8 任何业务端点/Service/Mapper | 明确禁止提前实现 |
| 幂等拦截器挂端点 | 无端点可挂 = 无判据 |
| 令牌吊销表 / 登录失败计数 | 契约已披露限制；`V9-6` 候选 |
| 任何 `db/**` 改动（含 D-2/D-5/D-16） | 本轮冻结；已登记 `T-P113`/`T-P114`，结构类走 `V10` 立项 |
| 独立 QA | 单 Agent，作者不自评 |

## 6. 下一轮从哪开始（唯一入口）

```
T-P115（独立 QA 复核 T-P104，先冻结 LF 归一化哈希）
   |
   v
T-P107（RBAC + 网点数据权限；顺带写死 sys_menu.status 语义）
   |
   v
首批业务端点：B3 建单 -> B4 诊断/保修（层 3 在 T-P108 收口）
```

### 6.1 启动前必读（按序，≤30 分钟）

1. `docs/api/api-spec.md` **§2 / §2.1 / §3 / §4**（认证 14 项结构、HTTP 分层、权限注册表）
2. `backend/README.md`（怎么起、需要哪些环境变量、现有端点）
3. `DECISIONS.md`：`ADR-0047`（口令分层）、`ADR-0048`（Token）、`ADR-0049`（错误出口/409）、`ADR-0050`（测试库）、`ADR-0051`（安全默认值）
4. `docs/test/2026-10-28-t-p104-backend-skeleton.md` §3/§4（已有判据，别重复造）
5. `docs/journal/2026-10-28-qi-round9-t-p104.md` §4（9 条踩坑，尤其"过滤器双重注册"）

### 6.2 启动门禁（任一不满足不得宣称"骨架可用"）

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 单测/切片 | `mvn -o test` = **37/37** 绿 |
| 2 | 集成 | `mvn -o -Pit test` = **23/23** 绿（需 `DB_PASSWORD`） |
| 3 | 双入口 | 启动后 `flyway_schema_history` 无新行、无 `success=0` |
| 4 | 安全层状态码 | 401/403 是**真 HTTP 状态码**；`CHANGE_ME` 恒 401 |
| 5 | 反例 | `status=0` 菜单的权限码仍被加载（禁止加 `m.status` 过滤） |

## 7. 下一轮开工前必须知道的约束

1. **迁移唯一入口** `db/scripts/migrate.sh`；后端 `spring.flyway.enabled=false`，**启动不迁库**。
2. **`wxxm_test` 独占**：`-Pit` 与 `db/verify` **不得同时跑**（`ADR-0050`）；夹具一律自建 + 回滚/清理，禁止改种子行。
3. **凭据三件套**只走环境变量：`DB_PASSWORD` / `WXXM_JWT_SECRET` / `WXXM_DEV_PASSWORD`；仓库零命中。
4. **权限码只来自服务端**：不接受客户端传 `role`/`perms`/`operator`/`userId`；登录体带未知字段直接 400。
5. **动作只走 action 码**；金额、状态机、幂等口径照契约，不自行发明。
6. **切片夹具要 profile 隔离**（`Profile("slice")`），否则会被 `SpringBootTest` 扫进集成上下文。
