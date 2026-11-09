# P6 第四轮 · 系统管理与 P6 缺陷集中修复 —— 交付报告

> 性质：**集中修复**（不是重新开发，也不是再次全面审测）。
> 基线：`f95af50`（三秒轮审测基线的 4 个纯文档提交之后）；本轮终态：`35177b8` + 收尾文档提交。
> 证据目录：`_logs/p6r4/`（gitignored）与 `_logs/p6r4-*.log`。

---

## A. Git

| 项 | 值 |
|---|---|
| 实际基线 | `f95af50471eb524e8bb1968cdea36a85ff4d4ba5`（`git rev-parse HEAD`，**不是**报告里的 `8fe1579`） |
| 基线核对 | `8fe1579..f95af50` 之间只有 4 个提交，全部是文档（journal / 报告 / 环境手册 / 三件套同步），无代码差异 |
| 最终 HEAD | `35177b8`（本轮 4 个功能提交）+ 本报告所在的收尾文档提交 |
| 分支 | `main` |
| 提交列表 | `86bb472` P0 最后管理员并发保护 · `36d923b` FIN 最小权限 + 设备类型 + V18 · `1c709fc` expectedVersion + 分页 + 审计分类 · `35177b8` 助手预填 + 390px + R__ + 配置来源 |
| 工作区 | 提交前 clean（仅本轮新增文档未跟踪） |
| 远端 | `main` 与 `feat/p3-frontend-experience` 均仍指向 `f95af50`，**未推送**（按任务要求） |
| P2 冻结差异 `9423db6..HEAD -- db/migrations scripts` | `db/migrations` 新增 **9** 个文件（V10…V18）；`scripts/` **零改动** |
| 遗留 journal | `docs/journal/2026-11-05-lead-local-run-and-demo.md` 未被删除/覆盖（仍是 `767e880` 那个版本） |
| QA worktree | `D:/wxxm-qa-p6r3` 未被写入；第三轮原始报告与脚本未修改 |

**未做**：未重写历史、未 `push`、未动 `_reference/`、未执行 T-P314、未清理历史隔离库。

---

## B. P0 最后管理员保护

**机制**：`LastAdminGuard` 以 `sys_role` 中 `code='ADMIN'` 的**稳定单行**做全局互斥（`SELECT id … FOR UPDATE`），
拿到锁后用 `SELECT u.id … FOR UPDATE`（**当前读**）取在用管理员集合，判断"排除目标后是否仍有人"，
判断与写入在**同一事务**内完成，锁随提交释放 → 多实例天然生效，不依赖 JVM 锁/本地缓存。
加锁顺序全仓统一：**先 ADMIN 角色行，再员工行**。

**覆盖的操作**：停用、降级（`setRoles` 移除 ADMIN）、提权、新建管理员（同一把锁，避免将来引入第二条顺序）。
**不变量**：`ACTIVE_ADMIN_COUNT >= 1`。

**审计口径**：审计改为**提交之后**写。此前 `DbAuditRecorder` 是 `REQUIRES_NEW`，业务回滚后仍留 `OK` 记录——
"审计说成功、账户没变"。现在成功 1 条 `OK`、被拒 1 条 `DENIED`，与账户状态一致。

**实测**（`_logs/p6r4/admin-concurrency.json`，17/17，两个实例 A=18196 / B=18197）：

| 场景 | 结果 |
|---|---|
| 互停 ×10 轮（请求分别打 A/B） | 每轮 `before=2 after=1`，**恰 1 个 200 + 1 个 400**，审计 `OK=1 DENIED=1` |
| 一名停用 + 一名降级 | 恰一成功（失败方 400「最后一个在用管理员」） |
| 两名同时被降级 | 恰一成功 |
| 停用与角色调整同时发生 | 恰一成功 |
| 数据库行锁被外部会话占用 1.5s | 请求实测等待 **1.43s** 后才执行（未绕过），结果正确 |
| 事务回滚 | 被拒方目标仍持 `ADMIN`、`admin_rows=1`（`replaceRoles` 的 DELETE 未半写），审计仅 `DENIED` |
| 收尾 | 有效管理员数 = 1 |

失败请求返回 **HTTP 400 + 明确中文原因**（业务前置不满足），锁竞争重试耗尽返回 **409**（可重试）。

---

## C. FIN 数据最小权限

**策略**（`AttachmentVisibilityPolicy`，下载与列表**共用同一白名单**）：

| bizType | 含义 | 纯财务岗 |
|---|---|---|
| 1 | 诊断照片 | ❌ 403 |
| 2 | 质检证据 | ❌ 403 |
| 3 | 交付签收 | ✅ 200（收款依据） |
| 4 | 售后凭证 | ✅ 200（退款依据） |
| 5 | 客户证件 | ❌ 403 |

"纯财务岗" = 持有 `FIN` 且不持有 `ADMIN/MGR/CS/TECH/QC/WH`（兼职做账的技师不受影响）。
类型闸门在**反查归属之前**执行（fail-closed）。

**订单详情投影**（`OrderService#detail`）：保留单号/状态/金额（检测费、实收、应收）/报价摘要/
客户名与脱敏手机号/设备识别信息/交付时间/保修状态；裁剪 `faultDesc`、`currentDiagnosis`、
`qcRounds`、`reports`、`nffApproval`、`blockedReason/Since`、内部保修依据、收件人 PII、`allowedActions`（空）。

**实测**（`_logs/p6r4/fin-access.json`，19/19）：

| 用例 | 结果 |
|---|---|
| FIN 下载 o1 诊断照片 / QC 证据 / 客户证件 | 403 / 403 / 403 |
| FIN 下载 o1 交付签收 / 售后凭证 | 200 / 200 |
| FIN 下载 o2（跨网点）诊断照片 / 交付签收 | 403 / 200 |
| 伪造附件 id（不存在） | 404 |
| 用另一工单的附件 id 冒充本单 | 403（按真实归属判定） |
| FIN 看订单详情 | 维修字段全空、附件仅 `[3]`、金额保留 |
| TECH/QC/CS/MGR/ADMIN 下载本单诊断照片 | 全部 200（不回归） |
| 异网点 CS 下载 | 403（不回归） |

---

## D. 系统管理

**D.1 员工 `expectedVersion`**：`V18` 增加 `sys_user.row_version`（与 `auth_version` 分工，ADR-0085）。
资料更新走 `UPDATE … WHERE row_version=?`（0 行即 409 + `currentVersion`）；角色整体替换先做版本 CAS，
失败整笔回滚；启停/重置口令无条件 +1 让并发编辑者感知。前端回传 `version`，409 时提示"已被他人修改"并刷新。

- IT：`AdminPermissionVersionIT#shouldRejectStaleUserRowVersion` —— 正常提交版本 +1；旧版本 409 且**资料仍是先写的那份**；不带版本 400；带旧版本改角色 409。

**D.2 分页插件**：注册 `MybatisPlusInterceptor` + `PaginationInnerInterceptor(DbType.MYSQL)`，
`maxLimit=100`、`overflow=false`；`pom` 补 `mybatis-plus-jsqlparser`（MP 3.5.9+ 拆出的模块，ADR-0086）。
`AdminPaginationIT` 8 条：页长/总数/页数/跨页不重复/最后一页/越界空页/空结果/稳定倒序/角色筛选/审计列表约束。

**D.3 审计分类**：`typeOf` 改二级前缀显式映射（`sys.user→USER`、`sys.role→ROLE`、`sys.branch→BRANCH`、
`sys.config→CONFIG`、`sys.audit→AUDIT`、`auth.*→SESSION`、其余 `UNKNOWN`）。
`DbAuditRecorderTypeOfTest` 覆盖全部 15 个真实动作码 + 未知码；`AdminPaginationIT` 断言
`targetType=USER` 能查到 `sys.user.status`，`targetType=CONFIG` 查不到。
另修一处**长期掩盖该问题的时序缺陷**：审计查询改独立只读事务（否则同事务快照看不到刚写的审计行）。

**实测**：`AdminPaginationIT` 8/8、`AdminPermissionVersionIT` 8/8。

---

## E. P6

**设备类型优先匹配**（`inferDeviceType`）：声明类型 → 平板/手表（明确不支持）→ 笔记本 → 手机 →
（仅当型号非空且品牌只覆盖一个类型时才用品牌推断类型）。`matchDeviceFamily` 只在**同类型族**内匹配型号与品牌。

| 设备 | 结果 | 证据 |
|---|---|---|
| iPhone 15 Pro / Xiaomi 14 / Mate 60 | 手机结构图 | 单测 + 浏览器 `PHONE-GENERIC` |
| iPad Pro 12.9 | **暂无结构图**（识别为平板） | 浏览器端到端：`unsupported=1 badge=0` |
| Watch Series 9 | **暂无结构图**（识别为手表/手环） | 同上 |
| Xiaomi Pad 6 / 小米平板 / MatePad 11 / Galaxy Tab S9 | 暂无结构图 | 单测 4 例 |
| MacBook Pro / ThinkPad X1 / Windows 笔记本 | 笔记本结构图 | 单测 + 浏览器 `LAPTOP-GENERIC` |
| 未识别（Zzz Unknown-X1） | 暂无结构图 | 单测 |
| 品牌为空 / 型号为空 | 按型号匹配 / 不猜类型 | 单测 2 例 |
| 未支持设备 | 不渲染任何可交互热点 | 浏览器 `hotspots=0` |

**助手预填**：新增 `useAssistSeed`（`immediate` + nonce 契约）；`RepairAssistantPanel` 带 seed 时初始落"对话"；
无会话时自动建**空**对话给预填落点（不发消息）。

浏览器实测（全新工单）：点显示屏 → 切内部视图点电池 → 打开助手 → 输入框含机型与两个部件名；
观察窗口内消息数保持 0（不自动发送）；改动后保留；手动发送后新增 2 条消息。

**窄屏**：根因是工单分区条（9 个 tab）把页面撑到 418px，**不是 SVG**。`.tabs` 改为自身横向滚动、
`.tab` 不换行不收缩（未使用全局 `overflow-x:hidden`）。实测 390/360：`scrollWidth == clientWidth`（选中部件后仍成立），
管理三页 390px 也无溢出。

---

## F. 配置与迁移

**配置来源模型**（ADR-0087）：`value_version=1` = 未被管理员接管 → 启动时把该行**对齐到部署配置**（页面 `source=ENV`）；
`>1` = 配置中心负责（`source=DB`，页面提示"部署值为 X"）；密钥类属 `SECRET_ENV`，永不进表。

五项云端配置实测（IT 库启动后）：`cloud.enabled=true`、日预算 `5000000`、月预算 `50000000`、
`per-user=30`、`routing=LOCAL_ONLY`，全部与测试 profile 的真实配置一致（此前被种子写死的 `false/0` 覆盖）。
效果：`AssistantBudgetConcurrencyIT` / `AssistantPiiEgressIT` / `AssistantRoutingIT` 三个类共 **19 项全绿**（其中此前失败的 7 项——2 预算并发 + 4 PII 出站 + 1 路由——全部转通过）。

**R__ 断言**：改为"R__ 自有表精确 + RBAC 结构不变量"（≥37 菜单/≥111 授权、无孤儿授权、ADMIN 持有全部权限码、
六个核心权限码在场），版本号只用于展示。R__ checksum 变化 → 已迁移库下次执行会重跑（幂等）。

**迁移实测**：

| 场景 | 结果 |
|---|---|
| 全新库 V1→V18 | 19 迁移成功，37 表 / 11 触发器 / `sys_menu=52` / `sys_role_menu=133` |
| `-Dflyway.target=16` | **成功**（49/130）——三轮的 `ERROR 3819` 不再出现 |
| V16→V17→V18 | 成功（52/133，`order_seq` 回填当日已用号） |
| 重复执行 | `Schema is up to date. No migration necessary.` |
| 触发器 DEFINER | 11/11 = `wxxm_migrator@localhost` |
| migrator 生命周期 | 迁移前 `LOCK` → `3118`；UNLOCK → migrate → LOCK；终态 `account_locked=Y` |
| 应用账号 | 仅 `SELECT/INSERT/UPDATE/DELETE`；`CREATE TABLE` → 1142；跨 schema → 1142 |

**V18 内容**：`order_seq`（全局单号计数器，ADR-0084）+ `sys_user.row_version`（ADR-0085）。V1~V17 未被修改。

---

## G. 测试

| 门禁 | 命令 | 结果 |
|---|---|---|
| 后端单测 | `mvn -o -B test` | **345** 项，1 失败（`ClamAvScanProviderTest`，**基线 f95af50 复跑同样失败**，本轮未触碰该类） |
| 全量集成 | `mvn -o -B -Pit test`（`wxxm_it_p6r4`） | **352** 项，0 失败 0 错误 10 跳过（3 需真实 Ollama、5 需真实 ClamAV、2 历史附件夹具） |
| 七角色业务闭环 | `python tools/tests/role-flows.py` | **62/62** |
| P0 并发 | `python tools/tests/p6r4-admin-concurrency.py` | **17/17** |
| FIN 权限 | `python tools/tests/p6r4-fin-access.py` | **19/19** |
| 浏览器 | `node frontend/scripts/p6r4-browser.mjs` | **18/18** |
| 前端单测 | `vitest run` | 60 项，4 失败（`client.spec` 3 + `route-registry.spec` 1，**均为基线既有**，本轮未改相关源码） |
| 前端类型/构建 | `vue-tsc --noEmit` / `vite build` | 0 错 / 成功（dist 73 文件 783 KB） |

**最终产物**：JAR `9c1c9a33ebae5a0eb8bd7f0d8295b1169819ba3878f2d6fe65dd8ee4d82768d5`（62,780,266 B）；
dist 聚合 `45b25660ed1fa211937f0f7d4955a3d0f4032e580440d620ced8350dd47beef3`。
**上述 P0/FIN/浏览器/七角色都是在最终 JAR + 最终 dist 上跑的**，不是修复前的 QA JAR。

**隔离证明**：`SELECT DATABASE(), CURRENT_USER()` → `wxxm_e2e_p6r4` / `wxxm_p6r4_app@localhost`；
`SHOW GRANTS` 只有 4 项 DML；`CREATE TABLE` → 1142；跨 schema 查询 → 1142；`wxxm` / `lims` / `wxxm_test` 零连接。

---

## H. 缺陷清单

| 原 ID | 内容 | 状态 | 证据 |
|---|---|---|---|
| **P0-1** | 并发互停清零管理员 | ✅ 关闭 | 双实例 10 轮 + 3 组组合场景，`active_admin` 恒 ≥1 |
| P1-1 | 审计 `sys.*` 全记 CONFIG | ✅ 关闭 | 单测 15 码 + IT `targetType` 过滤 |
| P1-2 | 分页插件未注册 | ✅ 关闭 | `AdminPaginationIT` 8/8 |
| P1-3 | 资料/角色并发静默覆盖 | ✅ 关闭 | `expectedVersion` + 409；IT 校验"不覆盖" |
| P1-4 | FIN 越权看附件/详情 | ✅ 关闭 | 19 项矩阵 + 角色回归 |
| P1-5 | 设备图品牌兜底误匹配 | ✅ 关闭 | 单测 13 + 浏览器 iPad/Watch/笔记本 |
| P1-6 | 助手预填断链 | ✅ 关闭 | 浏览器端到端（预填/不自动发/可编辑/手动发送） |
| P1-7 | R__ 断言写死终态 | ✅ 关闭 | target=16 / V16→V18 / 重复执行 |
| P1-8 | 配置 DB 覆盖 ENV 静默失效 | ✅ 关闭 | 5 键来源可查；原先失败的 7 项助手 IT 转绿（三类共 19 项全绿） |
| **新 P1-9** | `order_no` 全局唯一 vs 按网点发号 → 第二个网点当天建单 500 | ✅ 关闭（本轮新发现并修） | `V18 order_seq`；双网点建单实测成功 |
| P2-3 | 并发建同名账号返回 500 | ✅ 关闭（顺手） | `DuplicateKeyException` → 400 |
| P2-4 | 390px 横向溢出 | ✅ 关闭 | 390/360 实测 `scrollWidth == clientWidth` |
| P2-7 | `DevProvisioningIT` 只能在 `wxxm_test` 跑 | ✅ 关闭（顺手） | 全量 IT 352 项 0 失败 |
| P2-1 | DB 不可用时认证过滤器裸 500 | ⬜ 未处理 | 属 P2，任务未要求；已登记 |
| P2-2 | 审计 `actor` 混用 `STAFF:1` 与用户名 | ⬜ 未处理 | 需统一 Actor 模型，超出本轮 |
| P2-5 | migrator 生命周期无脚本化 | ⬜ 未处理 | 仍靠 DBA `UNLOCK → migrate → LOCK` |
| P2-6 | 管理 UI 建号未选角色时仅服务端报错 | ⬜ 未处理 | 纯体验项 |
| P2-8 | 远端无 `feat/p3-frontend-experience` | ⬜ 未处理 | 任务明确"不推送远端" |
| — | `ClamAvScanProviderTest#shouldReportNotReadyWhenStreamLimitTooSmall` | ⬜ 未处理（**基线既有**） | 在 f95af50 干净 worktree 复跑同样失败 |
| — | 前端 `client.spec`(3) / `route-registry.spec`(1) | ⬜ 未处理（**基线既有**） | 本轮未改 `api/client.ts` 与路由注册 |

**风险提示**：P2-1（认证依赖 DB 时的 500）与 P2-5（迁移窗口靠人工）仍是上线前的运维风险，建议下一轮处理。

---

## I. 最终阶段判定

**系统管理：达到交付要求。** 依据：最后管理员不变量可证（双实例并发）、资料/角色并发有 409 且不覆盖、
分页 `total/size` 真实、审计分类可检索、配置来源可解释。未完成的只有 P2 级运维/体验项（见 H）。

**P6：达到交付要求。** 依据：设备类型优先匹配在单测与浏览器双向验证（iPad/Watch/平板不再借用手机图）、
热点→知识→助手→诊断草稿链路端到端可用且不自动发送、390/360 无横向溢出、笔记本与手机交互正常。

**可放入后续优化阶段**：P2-1（认证故障语义）、P2-2（actor 归一）、P2-5（迁移窗口脚本）、P2-6（前端本地校验）、
P2-8（分支推送）、4 条基线既有测试失败、平板/穿戴结构图（P3-1）、3D（P3-2，本轮未做且不应做）。

**建议下一轮**（不在本轮范围）：P7 移动端规划；把 `tools/tests/p6r4-*.py` 与 `frontend/scripts/p6r4-browser.mjs`
纳入 CI 常规门禁；补平板/手表结构族时先补 SVG 与坐标，不要只加型号名。
