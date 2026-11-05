# 归档：ADR-0046 ~ ADR-0058 正文

> 归档日期：2026-11-05（P5 二轮）。原因：`DECISIONS.md` 达到 300 行预算，
> 按 `AGENTS.md §3.4` 将被取代/已稳定落地的早期决策正文移入本文件，
> 正文**原样保留**（未改写），`DECISIONS.md` 留一行指针。
> 涉及：附件归属、开发期口令、令牌策略、错误出口、集成测试库、安全默认值、
> 非法迁移 400、菜单状态语义、演示数据、质保常量、迁移账号最小权限、前端栈。

## ADR-0046 · 附件单归属采用"`biz_id` 三态哨兵"（方案 A）：数据库只保证单值，不保证语义
- **Status**: Accepted · **Date**: 2026-10-28 · 语义细节见 `api-spec §1.1`
- **现行约束**: 零 DDL；`biz_type=1` 三态 `0 → order.id → revision.id`；绑定走单语句 CAS（`WHERE biz_id=:from AND uploaded_by=:me`），0 行即 `403`。**数据库只保证 `biz_id` 单值**，不保证引用存在/属于本单/方向合法/权限——**不得**宣称"数据库已保证单归属语义"。
# 第七轮：后端公共骨架与开发期口令（2026-10-28 `T-P104` / `T-P112`，验证见 `docs/test/2026-10-28-t-p104-backend-skeleton.md`）

## ADR-0047 · 开发期口令分两层：演示口令与测试口令互不混用
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: 种子 `password_hash='CHANGE_ME'` 不是合法 BCrypt（登录必 401，刻意）。但演示要能登录、测试要可复现——两类混用会与"秘密不进仓库"直接打架。
- **Decision**: **演示口令**（人工联调）：只经环境变量 `WXXM_DEV_USERS` / `WXXM_DEV_PASSWORD` 由 `DevCredentialService` 置备，口令与哈希**均不入库不入日志**；只更新既有账号（不建号，避免 `R__` 的 5 行断言漂移）；七道闸门＝prod profile / 未启用 / 口令策略（拒 `CHANGE_ME` 与弱口令）/ `SELECT DATABASE()` 库名断言 / 账号存在 / BCrypt(10) / 不落日志。**测试口令**（自动化）：夹具自建 `it*` 账号 + 公开测试口令常量，`@Transactional` 回滚。
- **Consequences**: 仓库零凭据、演示口令由使用者自设；代价是首次联调必须先跑一次置备（否则一律 401）。
- **排除**: 种子写死可用密文（等于公开口令）；两类共用同一口令（泄密面＝测试代码）；置备时建号（破坏种子行数契约）。

## ADR-0048 · 令牌策略：权限码进 claims，/auth/me 实时查库
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: 契约 §2 定"无状态 JWT、最坏 30 分钟吊销延迟"；§2.1 `me` 第 5 项又要求 `perms` 每次实时查库。两处必须同时成立。
- **Decision**: ① 端点方法级鉴权（`@PreAuthorize`）用令牌 claims 里的 `perms[]`（快路径，≤30 分钟生效延迟，契约已披露）；② `GET /api/auth/me` **每次实时查库**重算 roles/perms，且拒绝客户端传 `userId`；③ access 30 分钟、refresh 7 天轮换、服务端不存旧摘要、**不实现令牌吊销表**。**refresh 按契约 §2 / §2.1 实现**——任务书"契约未定义"与 §2/§2.1 冲突，以契约为准并在此留痕。
- **Consequences**: 权限变更对 API 授权 ≤30 分钟、对 UI 立即可见；被窃 refresh 在 7 天内可用（首版接受，`V9-6`）。
- **排除**: 每请求查库（与"无状态"矛盾、每请求多 3 次 JOIN）；只认 claims（`/me` 不实时，违反 `M-AUTH-07`）；不做 refresh（契约已定义，跳过即违约）。

## ADR-0049 · 统一错误出口 + 409 由"条件更新 0 行"产生
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: 要求单一出口；而 MP `OptimisticLockerInnerInterceptor` 的失败路径是**返回 0 不抛异常**，与契约"0 行 → 409 + 4106"不同构。
- **Decision**: ① 异常一律经 `RestControllerAdvice` 翻译（业务拒绝＝HTTP 200 + code；409＝`ConflictException`；422＝`KeyReusedException` + `data.reason`），service **不返回 Result 对象**；② 骨架期**不用** MP 乐观锁插件，统一"手写 `WHERE version=?` 条件更新 + 影响 0 行即抛 `ConflictException`"；③ 500 只回 traceId，堆栈只进服务端日志。
- **Consequences**: 切片测试对象单一；409 判据是受影响行数，不依赖插件内部行为。
- **排除**: service 返回 Result 与抛异常并存（两套风格）；依赖 MP 乐观锁插件（0 行静默成功）。

## ADR-0050 · 后端集成测试沿用 wxxm_test（不新建 wxxm_it）
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: 任务书建议选 B（新建 `wxxm_it`）。但 `migrate.sh` 硬断言库名 `wxxm_test`（`db/README.md §6`），本轮 `db/**` 冻结且"唯一迁移入口"是 P0——选 B 只能改 `db/**` 或绕过脚本直调 `flyway:migrate`，两者都违规。
- **Decision**: 选 **A**：集成测试连 `wxxm_test`；能回滚的一律 `@Transactional`；确需提交的夹具（真 socket 用例）用 `itlive_*` 前缀 + `@AfterEach` 显式清理；**禁止**与 `db/verify` 同时运行（窗口互斥沿用 `db/README.md §9-14`）。
- **Consequences**: 与撞库风险共存，由"夹具自建 + 事务回滚 + 串行执行"三重约束兜住；`T-P113` 建专用账号后可升级为 B。
- **排除**: 改 `migrate.sh` 支持任意库名（本轮冻结，且放宽断言会让误连 `lims` 成为可能）；`-Ddb.name=wxxm_it` 绕过脚本（P0 禁令）。

## ADR-0051 · 后端骨架的运行期安全默认值（缺配置即失败）
- **Status**: Accepted · **Date**: 2026-10-28
- **Decision**: ① `WXXM_JWT_SECRET` 缺失或 <32 字节 → `JwtService` 构造即抛异常、启动失败（不提供默认密钥）；② `DB_PASSWORD` 只走环境变量，`application.yml` 不写任何缺省口令；③ 默认连接串**只允许** `wxxm_test`，`wxxm` / `lims` 不得出现在默认值或注释示例中；④ 启动时只读校验 `flyway_schema_history`（缺失或有 `success=0` → 拒绝启动），`spring.flyway.enabled=false` 保证启动不迁库。
- **Consequences**: 新环境首次启动必然"红着失败"，错误信息点名缺哪个变量/哪张表；杜绝静默降级成不安全默认模式。
- **排除**: 代码里给默认密钥/空口令（等于无认证）；启动自动迁移（形成第二入口、checksum 漂移）。

# 第九轮：P2 前置契约裁决（2026-10-28 架构师，设计与任务图见 `docs/design/11-p2-core-loop-arch.md`、增量见 `docs/design/12-p2-contract-deltas.md`）

## ADR-0052 · 非法状态迁移返回真实 HTTP 400（收窄 `ADR-0044 ①`）
- **Status**: Accepted · **Date**: 2026-10-28 · **正文已归档**（`docs/archive/decisions/implemented-0042-0052.md`）· 现行约束：判据只看 `(action, 当前 status)`——非法迁移（`4101`/`4102`）= **HTTP 400**，仅限 `/orders/{id}/actions` 迁移入口，单一异常出口翻译；需读其它业务数据才能判定的前置不满足仍 `200 + code`；非迁移端点的 `41xx` 保持 200；`data` 含 `currentStatus/allowedActions[]`；校验顺序不变。

## ADR-0053 · `sys_menu.status` 只管渲染，`sys_role.status=0` 授权整体失效
- **Status**: Accepted · **Date**: 2026-10-28 · 反例测试见 `AuthFlowIT`
- **现行约束**: `sys_menu.status` **不参与鉴权**（只影响前端渲染）；`sys_role.status=0` → 该角色授权整体失效（`RbacMapper` 两条 SQL 均 `JOIN sys_role ... AND r.status=1`）。想临时禁用接口必须删 `sys_role_menu` 授权，不能改菜单状态。
# 第八轮：P2 演示数据的所有权（2026-10-28，草案评审，`T-P207` 开工前定）

## ADR-0054 · 演示数据不得进 Flyway 链：`db/seed/demo/` + 独立脚本 + 非种子配件
- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: `11-p2-core-loop-arch.md` 的 `T-P207` 初稿把演示数据写成"在 `db/seed/R__seed_reference.sql` 末尾追加演示段"。`R__` 是**可重复迁移**，每次 `migrate` 都会重跑，而它末尾有 fail-loud 断言 `customer=0 / device=0 / repair_order=0 / part_stock_txn=0 / part=3 / part_stock=3`（`R__seed_reference.sql:96-121`）。一旦库里有演示数据，下次 `migrate.sh` 会因断言不成立直接失败（`ERROR 3819`）——**即"重建演示数据"会把"迁移链"打死**。
- **Decision**: ① 演示数据**不进** `db/migrations/**`、**不进** `db/seed/R__seed_reference.sql`，放 `db/seed/demo/`（幂等 SQL 夹具）+ 入口脚本 `scripts/reset-demo.sh`；② 幂等靠**业务唯一键**（`sys_user.username`、`part.code`、`device.sn`）`INSERT … ON DUPLICATE KEY UPDATE`，不靠 `id`；③ **不新增 `part` 行**——`R__` 断言 `part=3`，多插一行就把迁移打死；若要"库存不足"场景，用 `UPDATE part_stock` 把 `qty_on_hand` 压低，验收后**必须回滚到基线**；④ 夹具标识用可机检前缀（`order_no` 以 `DM` 开头 + `customer.remark` 标记 + `part.code` 前缀），**禁止用 `id` 区间**（自增值受历史数据污染，不可预测）；⑤ 清理只删带标识的行，**禁止全库 `TRUNCATE`**，且必须先断言 `SELECT DATABASE() = 'wxxm_test'`。
- **Consequences**: `migrate.sh` 可反复执行不受演示数据影响；演示数据可随时重建。代价：演示数据与迁移链彻底解耦，若将来 DDL 变更，`db/seed/demo/*.sql` 需同步维护（这是必须付出的成本，不是可选项）。
- **排除**: 写进 `R__`（会打死迁移链，已由 `T-P207` 草案实测断言证明）；写成 `V10` 迁移（演示数据不是结构，且不可重复执行）；用 `id` 区间清理（不可预测）；全库 `TRUNCATE`（违反"不得操作 `wxxm`/`lims` 原有数据"且会清掉 RBAC 基线）。

## ADR-0055 · 交付质保期取"维修质保政策常量"，不取设备出厂质保
- **Status**: Accepted · 2026-10-28 · **正文已归档**（`docs/archive/decisions/implemented-0055-0059.md`）· 现行约束：`WarrantyPeriodCalculator.REPAIR_WARRANTY_MONTHS = 3`（日历月）；**禁止**用 `device.warranty_months` 充当交付质保期；`payload` 不接受客户端传质保月数。

# 第十轮：迁移账号最小权限化（2026-10-29 `T-P113`，设计与实测见 `docs/design/13-db-migrator-least-privilege.md`）

## ADR-0056 · 迁移改用 schema 级最小权限账号，且账号置备与迁移执行分离
- **Status**: Accepted · **Date**: 2026-10-29
- **Context**: `R16`：迁移与日常操作共用 `root@localhost`（`ON *.* WITH GRANT OPTION` + `SUPER`/`FILE`/`CREATE USER`），隔离只靠脚本里的库名断言。真实 SQL 反推显示迁移只需要 8 项 schema 级权限，其中 `CREATE TEMPORARY TABLES`（33 处 fail-loud 临时表）与 `INDEX`（Flyway 历史表二级索引）最易漏。
- **Decision**: ① 新建 `wxxm_migrator@localhost`，只授 `SELECT,INSERT,UPDATE,DELETE,CREATE,CREATE TEMPORARY TABLES,INDEX,TRIGGER ON <目标库>.*`；**不授** `ON *.*`、`GRANT OPTION`、`SUPER`、`CREATE USER`、`DROP`、`ALTER`；只允许 `wxxm_test` 与一次性 `wxxm_t113`。② 置备走独立管理员脚本 `provision-migrator.sh`（含三条反向断言），`migrate.sh` 硬拒绝 `DB_USER=root` 并断言 `CURRENT_USER()=wxxm_migrator`、只读 `WXXM_MIGRATOR_PASSWORD`。③ 触发器权限**不给 SUPER**：改用实例级 `log_bin_trust_function_creators=1`（`SET PERSIST`），代价见 `R2`。
- **Consequences**: 迁移不再具备删库/建号/跨库能力，15 条越权尝试全部被拒；隔离库证明 V1–V9 在新账号下结构等价（25 表/65 CHECK/86 索引/7 触发器）。代价：① 换机必须重设该服务器变量；② 触发器 `DEFINER` 落为 `wxxm_migrator`，**该账号不可删除**；③ 半成品 DDL 清理只能由 DBA 做。
- **排除**: 给迁移账号 `SUPER`（把 R16 换个名字）；授 `ALL PRIVILEGES ON wxxm_test.*`（含 `DROP`/`ALTER`，超出真实 SQL）；继续用 root + 库名断言（无账号级边界）；为通过测试而预先授 `ALTER`（未来 `V10+` 需要时按 §6.1 单独扩权并留痕）。
# 第十一轮：P3 前端与演示数据（2026-10-29）

## ADR-0057 · P3 前端栈：Vue 3 + TS + Vite + Pinia + Router，自建令牌组件
- **Status**: Accepted · **Date**: 2026-10-29
- **Context**: 仓库此前**没有 frontend**（`T-P105` 长期挂起）；P3 要求正式设计系统与可运行页面，不能只交文档。
- **Decision**: 采用 Vue 3.5 + TypeScript 5.9（strict）+ Vite 7 + Pinia 3 + Vue Router 4；自建 `tokens.css` 与 17 个 UI + 3 个业务组件；**不引入** Element Plus / Tailwind / 图表库。新增 devDependencies：Vitest、jsdom、@vue/test-utils、ESLint 9、typescript-eslint、playwright-core（仅截图 QA）；版本锁定在 `frontend/pnpm-lock.yaml`。
- **Consequences**: 令牌/可访问性/包体完全可控（首屏 gzip ≈60KB）；代价是基础组件需自己维护。`playwright-core` 复用本机 Edge，不下载浏览器。
- **排除**: Element Plus（无存量可复用，且覆盖设计令牌成本高）；Tailwind（多一层构建与类名治理）；ECharts（当前只有状态条形图）；无 ADR 直接加依赖。

## ADR-0058 · 演示数据使用独立受限账号，逐表授权 + 业务键幂等
- **Status**: Accepted · **Date**: 2026-10-29
- **Context**: `T-P207` 需要可重复的业务数据，但迁移账号有 `CREATE/TRIGGER`、root 有全局权限；演示脚本一旦复用它们，等于把 DDL 能力带进日常数据灌入。
- **Decision**: 新建 `wxxm_demo@localhost`，只授 18 条**表级**权限（14 表 SELECT/INSERT/DELETE；`part/branch/sys_user` 只读；`part_stock` SELECT/UPDATE），**不授** `ON *.*`/`GRANT OPTION`/`CREATE`/`DROP`/`ALTER`/`CREATE USER`；口令只读 `WXXM_DEMO_PASSWORD`。演示 SQL 的业务行全部 `INSERT ... SELECT ... WHERE NOT EXISTS`（业务键幂等），另有 3 条带守卫的 `part_stock` 余额推进 UPDATE；清理只删 `DM2026*/DM-SN-/DEMO:DM-SEED` 范围并恢复 `part_stock` 基线。
- **Consequences**: 演示写入无 DDL/跨库能力，6 类越权实测全部被拒；连续两次运行 0 重复。代价：演示与 `-Pit` 共享 `wxxm_test`，必须互斥；已签发报告不可删（清理前检测并失败）。
- **排除**: 复用 root/迁移账号；`GRANT ALL ON wxxm_test.*`；用 `TRUNCATE`/重建库实现"可重复"；把演示数据写进 `R__seed_reference.sql`（会打死迁移断言）。
# 第十二轮：P3 写操作的前置补口（2026-10-29 `T-P302`）
