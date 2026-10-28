# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-10-28 14:34 (GMT+8) · 更新者：主理人 Agent（`T-P104`/`T-P112` 收尾）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | **P1 进行中**：`T-P104` 骨架 + `T-P112` 口令置备完成 -> 下一轮 `T-P107` / 首批业务端点 |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK 21 编译）+ MyBatis-Plus 3.5.18（`ADR-0020`）；Flyway 12.4.0（`ADR-0043`）；Spring Security 7.1.2；jjwt 0.12.6 |
| 后端工程 | **`backend/` 已存在**（`com.wxxm`，37 单测 + 23 集成全绿）；端口 8081，context-path `/api` |
| 契约版本【已核实】 | `v2.1`（`docs/api/api-spec.md` 585 行，LF 归一化 `sha1=dddff5b6…` 未变） |
| **RBAC 数据基线**【已核实】 | `sys_role` 7 / `sys_menu` **37**（5 目录 + 32 权限行）/ `sys_role_menu` **111** |
| 数据库基线【已核实】 | 24 业务表 + `flyway_schema_history` = **25 表** / 7 触发器 / 65 `CHECK` |
| 领域模型【已核实】 | 8 态 + `VALID/RETURN/ROLLBACK/EXCEPTION` 四张边表 |
| 本轮提交 | `65e49a7`（本地，**未推送**；开工 HEAD `5195a4a`） |

## 2. 环境矩阵【已核实·2026-10-28】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 `D:\lims-tools\jdk-21…` | ✅ |
| MySQL | **8.0.44** @ `127.0.0.1:3306`；`CHECK` 强制生效（`ERROR 3819`） | ✅ |
| **Flyway** | **12.4.0**（= Boot 4.1.2 托管版本） | ✅ |
| **Spring Security** | **7.1.2**（Boot 4.1.2 托管）；```PreAuthorize` 已在真链路验证 | ✅ |
| **Jackson** | **3.1.7**（业务 JSON）+ **2.21.7**（jjwt 内部，包名不同不共用） | ⚠️ 并存但已隔离 |
| Docker / MySQL `VECTOR` | 未安装 / 不支持 | ❌（`ADR-0025`/`0026` 已归档） |
| **Git Bash 环境** | `/@ 挂 `D:/Program Files`，盘符在 `/cygdrive/d`；**无 `/bin/sh`** | ⚠️ 见 R22 |

### 2.1 本地运行基线（改则三处同改）

| 项 | 值 |
|---|---|
| 应用库（将来） | `wxxm` @ `127.0.0.1:3306`（**0 表**，本轮仍未触碰） |
| **后端默认连接库** | **`wxxm_test`**（`ADR-0050`；`wxxm`/`lims` 不得出现在默认值或注释示例） |
| 迁移命令 | `cd db && bash scripts/migrate.sh`（需 `export DB_PASSWORD=...`、JDK 21；**禁止绕过脚本**） |
| 后端启动 | `cd backend && java -jar target/wxxm-backend-0.1.0-SNAPSHOT.jar`（需 `DB_PASSWORD` + `WXXM_JWT_SECRET`） |
| 后端 / 前端端口 | `:8081` / `:5174`（`ADR-0018`/`0010`） |
| 凭据 | 只在环境变量 `DB_PASSWORD` / `WXXM_JWT_SECRET` / `WXXM_DEV_PASSWORD`；仓库内 grep 零命中 |

## 3. 测试基线（三种状态如实记录）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| **后端单测/切片** | `cd backend && mvn -o test` | ✅ **37/37**，exit 0 | `docs/test/2026-10-28-t-p104-backend-skeleton.md` §2 |
| **后端集成（真库）** | `cd backend && mvn -o -Pit test` | ✅ **23/23**，exit 0 | 同上 §2/§4 |
| **真 socket HTTP** | 集成内 `AuthLiveHttpIT`（`RANDOM_PORT` + 真 Tomcat + `/api`） | ✅ 6/6（200/401/403/404/health） | 同上 §4 |
| **Flyway 双入口** | 启动前后取 `flyway_schema_history` 快照对比 | ✅ `diff=0`；日志 `latest applied version=9` | 同上 §6 |
| **G-05 篡改态** | 隔离副本 + 一次性库 `wxxm_g05` | ✅ 正常 exit=0 / 篡改 exit=**1** + `checksum mismatch` 原文 | 同上 §7 |
| **T-P112 置备** | `java -jar … --wxxm.dev.provision.enabled=true --spring.main.web-application-type=none` | ✅ 二跑 `rows=3` 不重复 | 同上 §5 |
| **T-P111 历史基线** | `bash db/verify/run-verify.sh` | ✅ PASS=11/FAIL=0（`T-P111` 记录，本轮未重跑） | `docs/test/2026-10-28-t-p111-qa-audit.md` |
| `shouldAllowTechSubmitDiagnosis` | 三层口径 | **层 1 ✅（T-P111）/ 层 2 ✅（本轮）/ 层 3 ⏸ 挂 T-P108** | 报告 §4、§9 |
| 独立 QA（作者不得自评） | — | ⏸ **未做**（登记 `T-P115`） | — |

## 4. 本轮关键修订（均已落 `backend/` 与 `docs/`）

| # | 修订 | 结果 |
|---|---|---|
| 1 | 建 `backend/`：统一响应/异常/校验/审计扩展点/JWT/RBAC/健康检查 | 37 + 23 测试全绿 |
| 2 | `spring.flyway.enabled=false` + 启动期只读 `SchemaReadinessChecker` | 启动前后 `flyway_schema_history` diff=0 |
| 3 | `T-P112` 开发口令置备（七道闸门，只更新不建号） | `admin/cs01/tech01` 已置备；`manager/qc01` 仍 `CHANGE_ME` |
| 4 | 两处真实缺陷修复：过滤器双重注册（全员 401）、MyBatis 一级缓存（`/me` 不实时） | 已加注释与回归测试 |
| 5 | 5 条新 ADR：口令分层 / Token 策略 / 错误出口与 409 / 测试库选 A / 运行期安全默认值 | `DECISIONS.md` **296** 行（先归档 5 条后置 ADR） |
| 6 | 契约口径核对：路径是 `/api/auth/me` 而非 `/api/me`；refresh 契约已定义故实现 | `ADR-0048` 留痕 |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| — | — | — | 本轮已收尾。下一轮开工前须在此声明 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| R11 | 无状态 JWT **无法即时吊销** access token | 停用账号有 ≤30 分钟窗口 | 首版接受；权限变更对 `/me` 立即生效（实时查库） |
| R15 | ~~T-P112 未做 -> 登录必 401~~ | — | ✅ 本轮关闭（`ADR-0047`） |
| R16 | 迁移以 `root@localhost` + `ON *.*` 执行（QA D-2） | 隔离只靠脚本库名断言 | `T-P113` |
| R17 | `sys_menu.status=0` 语义未定义 | "菜单隐藏但接口仍通" | 鉴权只查 `sys_role_menu`、不过滤 `status`；反例测试已加（`shouldLoadPermsOfDisabledMenu`）；`T-P107` 写死 |
| R18 | `V9` 用 `VALUES()`（8.0.44 弃用告警） | 未来版本可能移除 | 不改 `V9`；`V10+` 用行别名 |
| R19 | `04-transaction-and-concurrency.sh` 直接改种子行 | 基线不可复现 | `T-P114` |
| **R20** | 后端默认连 `wxxm_test`（不是应用库 `wxxm`） | 与"应用库 `wxxm`"的长期口径不同 | `ADR-0050`：`wxxm` 0 表且"禁止默认指向 wxxm"；等 `T-P113` 专用账号后再切 |
| **R21** | 本轮**无独立 QA** | 验收第 15 条未满足 | 登记 `T-P115`（冻结 LF 归一化哈希后交 QA） |
| **R22** | 本机 Git Bash 无 `/d` 挂载、无 `/bin/sh` | 脚本/`mvn` 报错会被误判为产品缺陷 | 用 `/cygdrive/d` + ```#!/Git/bin/bash` wrapper；见 journal 坑 7 |
| **R23** | 幂等拦截器**未接任何端点** | B 批首端点落地时才会接线 | `IdempotencyService` 纯逻辑 + 单测已就位 |
| **R24** | `/api/probe/diagnosis-write` 是**非契约**探针（仅 dev/test） | 生产 profile 下不存在 | 属骨架期验证载体；B1 真实端点落地后删除 |
| **R25** | PowerShell 行数统计与 `read` 工具不一致 | 可能报错行数 | 一律以 `read` / Node 统计为准（journal 坑 9） |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **后端** | `backend/`（`pom.xml` / `src/main/java/com/wxxm/**` / `src/test/java/com/wxxm/**` / `README.md`） |
| **契约** | `docs/api/api-spec.md`（585，`v2.1`，未改动）、三分册、`api-acceptance-matrix.md` |
| **数据库** | `db/migrations/V1..V9`、`db/seed/R__seed_reference.sql`、`db/verify/`、`db/README.md`（**本轮零改动**） |
| 测试 | **`docs/test/2026-10-28-t-p104-backend-skeleton.md`**、`docs/test/2026-10-28-t-p111-qa-audit.md` |
| 治理 | `DECISIONS.md`（296 行；`ADR-0047..0051` 新增，5 条后置 ADR 归档）、`TODO.md`、`HANDOFF.md` |
| 经验 | `docs/journal/2026-10-28-qi-round9-t-p104.md`（9 条踩坑） |
