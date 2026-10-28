# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-10-28 10:2x (GMT+8) · 更新者：主理人 齐活林（`T-P111` 收尾）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | **P1 进行中**：`T-P111` 完成 → 下一轮 `T-P104`（第 0 步 `T-P112`） |
| 技术栈 | Spring Boot 4.1.2 + Java 17 + MyBatis-Plus 3.5.18（`ADR-0020`）；**Flyway 12.4.0**（`ADR-0043`） |
| 下一轮首个任务 | **`T-P104` 后端骨架**；开工前先完成 **`T-P112`**（开发期口令置备），否则登录必 `401` |
| **契约基线**【已核实】 | **37 端点**（首批 `B1`~`B8` = 36，`POST /api/mini/auth/login` 后置）；**13 个动作码 / 17 条边**；**35 个权限码（其中 32 个进 `sys_menu`）**；**16 个幂等 `scope`**；`data.reason` 4 值 |
| 契约版本【已核实】 | `v2.1`（`T-P111` 只订正 §11.3 `N-2` 的"34"→**32** 与 §4.3 的"待补"表述；注册表/矩阵/端点**零改动**） |
| 契约冻结身份【已核实】 | 见 `docs/api/README.md` 末行（**四个 LF 归一化内容哈希** `tr -d '\r' \| sha1sum`）；`api-spec` 本轮变更为 `dddff5b6…`，其余三册与 `T-P103` 一致 |
| **RBAC 数据基线**【已核实】 | `sys_role` 7 / `sys_menu` **37**（5 目录 + 32 权限行）/ `sys_role_menu` **111**；与 `api-spec §4.2` 逐码零差集 |
| 数据库基线【已核实】 | 24 业务表 + `flyway_schema_history` = **25 表** / 7 触发器 / 6 生成列 / 65 `CHECK` / 24 唯一键（`V9` 为纯 DML，未新增对象） |
| 领域模型【已核实】 | 8 态 + `VALID/RETURN/ROLLBACK/EXCEPTION` 四张边表 |

## 2. 环境矩阵【已核实·2026-10-28】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21 @ `D:\lims-tools\jdk-21.0.12.1+1` | ✅ |
| MySQL | **8.0.44** @ `127.0.0.1:3306`；`CHECK` 强制生效（`ERROR 3819`） | ✅ |
| **Flyway** | **12.4.0**（= Boot 4.1.2 托管版本，Apache-2.0） | ✅ |
| GitHub | 可达，`origin=github.com/BrokenHeart31/wxxm.git` | ✅ |
| Docker / MySQL `VECTOR` | 未安装 / 不支持 | ❌（`ADR-0025`/`0026`） |

### 2.1 本地运行基线（改则三处同改）

| 项 | 值 |
|---|---|
| 应用库 | `wxxm` @ `127.0.0.1:3306`（**0 表**，`T-P104` 才迁移） |
| **测试库** | **`wxxm_test`**（**25 表 / 7 触发器 / 37 菜单 / 111 授权**，停在 `V9` 全绿状态） |
| 迁移命令 | `cd db && bash scripts/migrate.sh`（需 `export DB_PASSWORD=...`、JDK 21；**禁止绕过脚本直调 `flyway:migrate`**） |
| 后端 / 前端 | `:8081` / `:5174`（`ADR-0018`/`0010`） |
| 凭据 | 只在环境变量 `DB_PASSWORD`；仓库内 `grep` 零命中 |

## 3. 测试基线（三种状态如实记录）

| 门禁 | 命令/方式 | 结果 | 证据 |
|---|---|---|---|
| **T-P111·全新库迁移** | `bash db/scripts/migrate.sh`（空库） | ✅ `Successfully applied 10 migrations`（V1–V9 + R__） | `docs/test/2026-10-28-t-p111-qa-audit.md §③` |
| **T-P111·存量库路径** | 先 `target=8` + 旧种子 → 再全量 | ✅ 13/23 → 37/111；双路径 `(role_code, perm_code)` **diff 空** | 同上 §③ |
| **T-P111·二跑** | 迁移器二跑 + 手工重跑 `V9` | ✅ `No migration necessary`；全列 MD5 不变 | 同上 §③ |
| **T-P111·断言失败原子性** | 故意让 A1 失败 | ✅ 迁移失败且 `sys_menu` **0 残留** | 同上 §③ |
| **T-P111·六段验收** | `bash db/verify/run-verify.sh` | ✅ **PASS=11 / FAIL=0** | 同上 §⑦ |
| **T-P111·独立 QA** | QA 独立复跑（R1→R4 四轮；R4 为最终冻结） | **P0=0 / P1=0 / P2=5**（`D-2~D-5` + `D-16`，均已定级登记；`D-1` 撤回不成立） | `docs/test/2026-10-28-t-p111-qa-audit.md` |
| 集成测试 `-Pit` | — | ⏸ **未执行**（属 `T-P104`/`T-P108`） | — |
| `shouldAllowTechSubmitDiagnosis` | — | ⏸ **未运行**（无后端骨架）；本轮只交 DB 层断言 | `HANDOFF §3` |
| 本仓库（wxxm） | — | **N/A（仍无业务代码）** | — |

## 4. 本轮关键修订（均已落 `db/**` 与 `docs/**`）

| # | 修订 | 结果 |
|---|---|---|
| 1 | `V9` 收敛 RBAC：纠错 → canonical upsert → 授权集合差 + 白名单 | 13/23 → **37/111**，无清空重建 |
| 2 | `R__` 交出 `sys_role/sys_menu/sys_role_menu`，只留只读断言 | `ADR-0045`；`db/README §1.1` |
| 3 | `TECH` 补 `diagnosis:write`、`FIN` 去 `quote:confirm` | DB 断言 1 / 0 |
| 4 | 附件单归属：`biz_id` 三态哨兵（零 DDL），只声明"单值 + CAS" | `ADR-0046` |
| 5 | 配件退回：不加 `released_qty`，未结预留走台账聚合 | `V9-3` 关闭；`ADR-0023` 订正笔误 |
| 6 | 契约 `N-2` 的"34"→**32**（`C-31` 的残留同类项） | `api-spec v2.1` |
| 7 | `T-P112` 定为 `T-P104` **第 0 步门禁**（不加依赖边，否则成环） | `HANDOFF §0/§6.2` |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| — | — | — | 本轮已收尾。下一轮开工前须在此声明 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| R5 | **无外键**：DB 不拒绝非法关联 | 关联有效性全靠服务层 | 契约已把每条关联写成"服务端校验 + 错误码" |
| R9 | 引用数字必须自数并贴输出 | 文档可信度 | 本轮沿用：所有计数均贴命令输出 |
| R11 | 无状态 JWT **无法即时吊销** access token | 停用账号有窗口期 | 首版接受；`V9-6` 评估 `sys_token` |
| R13 | `07-domain-arch.md` **619 行 > 600 预算** | 治理门禁 | 下一轮等量压缩或归档 |
| R14 | 契约"冻结"期间曾 8 次修订；`core.autocrlf=true` 使裸 `sha1sum` 不稳定 | 审计结论/冻结身份可能失效 | **冻结 = LF 归一化内容哈希 + 作者停手**；本轮已按此重冻结 |
| **R15** | **`T-P112` 未做 → 登录必 401** | `T-P104` 联调第一步卡死 | `T-P104` **第 0 步**，`HANDOFF §6.2` 门禁 1 |
| **R16** | 迁移以 `root@localhost` + `ON *.*` 执行（QA `D-2`） | 隔离只靠脚本内库名断言 | 登记 `T-P113`；短期禁止绕过 `scripts/*.sh` |
| **R17** | `sys_menu.status=0` 语义未定义 | 可能出现"菜单隐藏但接口仍通" | 鉴权只查 `sys_role_menu`、不过滤 `status`；`T-P107` 写死 |
| **R18** | `V9` 用 `VALUES()`（8.0.44 弃用告警） | 未来版本可能移除该语法 | 不改 `V9`（checksum 漂移）；`V10+` 用行别名 |
| **R19** | `db/verify/04-transaction-and-concurrency.sh` **直接改种子行** `part_stock(3)` 且 `cleanup` 不复位 `version`（QA `D-16`） | 每跑一次验收，种子 `version` +2 → "10.00/0.00/0" 的基线不可复现 | 数量结果幂等、不影响业务；`T-P114` 改为自有夹具配件（`part_id ≥ 9900`）。**沿用 `T-P102` 既有实现，本轮不改** |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **契约** | `docs/api/api-spec.md`（585，`v2.1`）、`endpoints-order.md`（357）、`endpoints-quote-part.md`（319）、`endpoints-qc-report.md`（253）、`api-acceptance-matrix.md`（200 条） |
| **数据库** | `db/migrations/V9__rbac_reconcile.sql`、`db/seed/R__seed_reference.sql`、`db/verify/{01,05,06}`、`db/README.md`（所有权 §1.1） |
| 设计 | `docs/design/10-rbac-v9-design.md`（230）、`09-db-schema.md`（行数口径已按 V9 更新） |
| 测试 | **`docs/test/2026-10-28-t-p111-qa-audit.md`**（独立 QA，含 R2 复审）；`…-t-p102-*.md`、`…-t-p103-*.md`（不变） |
| 治理 | `DECISIONS.md`（296 行；`ADR-0045/0046` 新增，7 条旧 ADR 折叠为归档索引）、`TODO.md`（`T-P113` 新增）、`HANDOFF.md`（107） |
| 经验 | `docs/journal/2026-10-28-qi-round8-t-p111.md` |
