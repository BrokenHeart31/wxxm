# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-10 · 更新者：主理人 Agent（**P7 精修：七角色工作台 + 用户减动 + 3D 可靠性**）
> 规模预算 ≤ 150 行。本轮报告 `docs/test/2026-11-09-p6-round4-report.md`；上一轮审测 `docs/test/2026-11-06-p6-round3-qa.md`。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅ / P2 冻结（`9423db6`）/ P3 ✅ / P3.5 进行中 / P4 ✅ / P5 结项 / P6 一轮 ✅ / 二轮 ✅ / 三轮审测 ✅ / **四轮修复 ✅** |
| 本轮交付 | 最后管理员并发保护（DB 行锁 + 当前读）、FIN 最小必要、设备类型优先匹配、员工 `expectedVersion`、分页插件、审计分类、助手预填、390px、R__ 断言、配置来源模型；新发现并修「多网点单号撞号」 |
| 任务状态 | `T-P620`~`T-P630` 全部 ✅（见 `TODO.md`）；P2 级遗留 6 项见 §6 |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18（含 `mybatis-plus-jsqlparser`）；Vue 3.5.44 + Vite 7 |
| 后端 | `backend/`；端口 8081（本轮验证用 18196/18197 双实例） |
| 数据库 | **37 表 / 11 触发器 / V18 `success=1`**；全新库 19 迁移、DEFINER 11/11 = `wxxm_migrator` |
| 权限码 | 44 个；`sys_menu` 52 行 / `sys_role_menu` 133 对 |

## 2. 环境矩阵【已核实·2026-11-09】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306 | ✅ |
| Node / pnpm | v22.22.2 / 12.18.0 | ✅ |
| 浏览器 | 系统 Edge（Playwright `channel: msedge`） | ✅ 本轮 18 条全通过 |
| 本地生成模型 | `qwen3:4b-instruct` + `bge-m3` | ✅（本轮用 fake/hashing，不做生成式联调） |
| 云端凭据 | 8 个变量仍 absent | ❌ 真实云端未联调；配置来源问题已修（ADR-0087） |
| ClamAV | 未安装 | ❌ `R69` |

### 2.1 数据库与隔离环境

| 用途 | schema | 版本 |
|---|---|---|
| 应用共享库（**只读参照**） | `wxxm_test` | V15（未触碰） |
| 四轮运行 + 浏览器 | `wxxm_e2e_p6r4` | **V18** / 37 表 / 11 触发器（应用账号仅 4 项 DML） |
| 四轮 IT | `wxxm_it_p6r4` | **V18** / 37 表 / 11 触发器 |
| 四轮升级演练 | `wxxm_up_p6r4`（V16 起） | **V18** |
| 四轮全新安装 | `wxxm_it_p6r4fresh` | **V18** |
| 三轮/历史隔离库 | `wxxm_e2e_p6r3`、`wxxm_it_20261106` 等 | 未清理、未复用 |

## 3. 测试基线（只写本轮真实跑过的）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| 后端单测 | `mvn -o -B test` | **345 项 / 1 失败**（`ClamAvScanProviderTest`，基线既有） | 命令输出 |
| 全量集成 | `mvn -o -B -Pit test`（`wxxm_it_p6r4`） | ✅ **352 / 0F / 0E / 10S** | `_logs/p6r4-it-full2.log` |
| 七角色业务闭环 | `python tools/tests/role-flows.py` | ✅ **62/62** | 命令输出 |
| P0 并发（双实例） | `python tools/tests/p6r4-admin-concurrency.py` | ✅ **17/17** | `_logs/p6r4/admin-concurrency.json` |
| FIN 最小权限 | `python tools/tests/p6r4-fin-access.py` | ✅ **19/19** | `_logs/p6r4/fin-access.json` |
| 浏览器（最终 JAR+dist） | `node frontend/scripts/p6r4-browser.mjs` | ✅ **18/18** | `_logs/p6r4/browser/result.json` |
| 前端单测 | `vitest run` | ✅ **67 / 67**（2026-11-10 修复 4 项历史测试债） | 命令输出 |
| 前端类型/构建 | `vue-tsc --noEmit` / `vite build` | ✅ 0 错 / 成功 | 命令输出 |
| 迁移 | 全新 V1→V18、target=16、V16→V18、重复执行 | ✅ 全部通过 | 报告 §F |

**最终产物**：JAR `9c1c9a33…d82768d5`（62,780,266 B）；dist 聚合 `45b25660…d47beef3`（73 文件 / 783 KB）。

## 4. 本轮关键实现

| # | 内容 | 位置 |
|---|---|---|
| 1 | 最后管理员 DB 行锁 + 当前读 + 提交后审计 + 锁重试 | `service/admin/LastAdminGuard`、`AdminUserService`、`AdminQueryMapper` |
| 2 | 附件按 bizType + 岗位白名单（下载与列表同源） | `service/attachment/AttachmentVisibilityPolicy`、`AttachmentService` |
| 3 | 订单详情按角色投影（FIN 最小必要） | `service/order/OrderService#detail` |
| 4 | 设备类型优先匹配（品牌不得跨类型） | `frontend/src/device-graph/catalog.ts`、`DeviceRepairPanel.vue` |
| 5 | `sys_user.row_version` + `expectedVersion`（资料/角色） | `V18`、`AdminUserService`、`AdminUsersView.vue` |
| 6 | 分页拦截器（MySQL / maxLimit 100 / overflow=false） | `config/MybatisPlusConfig`、`pom.xml` |
| 7 | 审计二级前缀映射 + 审计查询独立只读事务 | `common/audit/DbAuditRecorder`、`service/admin/AdminAuditService` |
| 8 | 助手预填 composable（immediate + 空对话落点） | `composables/useAssistSeed.ts`、`RepairAssistantPanel/AssistantConversationTab` |
| 9 | 分区条自身横向滚动（390/360 无溢出） | `views/OrderDetailView.vue` |
| 10 | 全局单号计数器 `order_seq`（替代按网点发号） | `V18`、`mapper/OrderSeqMapper`、`OrderNoGenerator` |
| 11 | 配置来源模型（部署值初始化未接管行） | `service/admin/ConfigCenterService`、`SysConfigMapper` |
| 12 | R__ 断言改结构不变量（可分段升级） | `db/seed/R__seed_reference.sql` |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| T-P631~634 | — | — | 本轮已收尾，`frontend/**` 已释放 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| R92 | 授权代次生效 ≤3s，不是瞬时 | 极端窗口内旧权限可用 | 如实登记；要瞬时需令牌黑名单（另立 ADR） |
| R93 | 无 `ver` 的旧令牌跳过校验 | 最长一个 access TTL 窗口 | 兼容窗口；重新登录即消失 |
| R94 | ADMIN 角色不可在线编辑 | 权限集只能靠迁移变更 | 刻意保留：防自我提权 |
| R95 | 诊断提交依赖 MGR 先裁决保修 | TECH 单独不能推进该步 | 职责分离结果 |
| R103 | **P2-1**：DB 不可用时认证过滤器裸 500（空 body） | 故障期错误语义不清 | 未修（P2，建议下轮：503 + `Retry-After`） |
| R104 | **P2-2**：审计 `actor` 混用 `STAFF:1` 与用户名 | 按人检索可能漏 | 未修（需统一 Actor 模型） |
| R105 | **P2-5**：migrator `UNLOCK→migrate→LOCK` 无脚本 | 忘 LOCK = 迁移账号长期可登录 | 未修（建议 `db/scripts/migrate-window.sh`） |
| R106 | ~~4 条前端单测基线失败~~ | — | ✅2026-11-10 修复 fetch mock headers 与过期 planned 断言；67/67 通过；ClamAV 单测仍为环境项 |
| R107 | `branch.seq_value` 已停用但未删除 | 读者可能误以为仍生效 | 代码注释 + `ADR-0084` 说明；删列会破坏可回滚性 |
| R108 | 平板/手表无结构图 | 该类设备只能显示"暂无结构图" | 刻意：宁可缺图不可错图（P3-1） |
| R109 | 当前 8081 演示实例与 `_logs/env-local.sh` 口令不一致（dev/demo/IT 三类均 401） | 无法复跑真实七角色 e2e | 不改共享账号；在隔离 schema 或由用户恢复口令后重跑 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **数据库** | `V18__order_seq_and_user_row_version.sql`、`db/seed/R__seed_reference.sql` |
| **后端** | `service/admin/{LastAdminGuard,AdminUserService,AdminAuditService}`、`service/attachment/AttachmentVisibilityPolicy`、`service/order/OrderService`、`config/MybatisPlusConfig`、`mapper/{AdminQueryMapper,OrderSeqMapper}`、`common/audit/DbAuditRecorder` |
| **前端** | `device-graph/catalog.ts`、`composables/useAssistSeed.ts`、`components/domain/{RepairAssistantPanel,AssistantConversationTab,DeviceRepairPanel}.vue`、`views/{OrderDetailView,admin/AdminUsersView,admin/AdminSystemView}.vue` |
| **测试** | `tools/tests/p6r4-admin-concurrency.py`、`tools/tests/p6r4-fin-access.py`、`frontend/scripts/p6r4-browser.mjs`、`it/AdminPaginationIT`、`unit/LastAdminGuardTest`、`unit/DbAuditRecorderTypeOfTest`、`frontend/tests/unit/{device-graph,assist-seed}.spec.ts` |
| **决策** | `ADR-0084`（单号全局）、`ADR-0085`（row_version）、`ADR-0086`（分页模块）、`ADR-0087`（配置来源） |
| **报告** | `docs/test/2026-11-09-p6-round4-report.md`、`docs/journal/2026-11-09-lead-p6-round4-fix.md` |

## 7. P7 UI/UX 重构（2026-11-09）【已核实】

| 项 | 结果 |
|---|---|
| 设计系统 | `tokens.css` v2（paper/ink 双层语义 + 动效/布局/层级令牌）；新增 `components.css`（控件皮肤）、`motion.css`（揭示/转场/环境光） |
| 共享组件 | 17 个 UI 组件全部重写视觉（按钮/表格/筛选/指标/徽章/表单/弹窗/抽屉/Toast/空错载/分页/图表/图标/命令面板） |
| 页面 | 15 条路由全部套用新骨架；登录、运营总览、工单详情设备分区、设备档案做结构重做 |
| 3D | `three@0.181` 程序化模型：笔记本 15 件 / 手机 11 件 / 平板 7 件；四阶段爆炸、拾取、聚焦、隔离、显隐、正交切换、热点投影 |
| 动效 | `v-reveal` + GSAP 镜头/计数；`prefers-reduced-motion` 全量降级；低性能设备降精度 |
| 构建 | `vue-tsc --noEmit` 0 错；`vite build` 成功；three/gsap 动态 import（`builders` 517KB 仅在 3D 场景加载） |
| 浏览器 | Dashboard 数据口径 **4/4**；axe **12/12（违规 0）**；keyboard + a11y-tree **16/17**（唯一失败：附件上传因 ClamAV 未装返回 503，环境项） |
| 全量 e2e | **49 passed / 31 failed**：30 项根因为 ClamAV 未安装（fail-closed 503）与 Playwright 产物清理守卫；1 项为附件 live region（同上） |
| 响应式 | 1920/1440/1024/768/390/360 六档 × 15 页 = 90 张截图，**横向溢出 0**；11-10 布局复核后复跑仍为 0 |
| 截图 | `frontend/run-artifacts/ui/final/`；3D 四态 `frontend/run-artifacts/ui/3d/`；布局复核后 `run-artifacts/ui/fix/` |
| 未完成 | 未产出 HyperFrames/Remotion 成片（理由见 REFERENCE-STUDY §6）；模型为示意结构，未接真实 GLB；真人读屏未测 |

## 8. P7 UI 精修（2026-11-10）【已核实】

| 项 | 结果 |
|---|---|
| 角色 | 七角色独立工作台配置（ADMIN/MGR/CS/TECH/QC/WH/FIN）；FIN 无 `part:read` 时零配件请求，队列/KPI/快捷入口按权限过滤 |
| 动效 | 用户级“减少动态效果”持久化并与 OS 偏好取或；登录/顶栏双入口；3D canvas 即时销毁 |
| 3D | 平板四扬声器真实网格；正交 raycast/聚焦统一相机；模型切换清理全部 tween；上下文丢失暂停渲染并隐藏工具条；移除假进度 |
| 登录 | 3D 舞台限制右侧、提亮材质；卡片空间化；移动端保留低透明度场景；1440/390/360 无溢出 |
| 门禁 | `vue-tsc` 0 错；`vite build` 成功；单测 **67/67**；lint 0 error/7 既有 warning |
| 浏览器 | 七角色 × 七分辨率 **49 张、横向溢出 0**；3D 脚本 canvas=1、正交选中、平板选中、切机清空、context lost 降级、console 0 error |
| 边界 | 角色截图为受控 fixture 视觉验收；真实 e2e 因 R109 未跑；视频与真实 GLB 未产出 |
| 报告/证据 | `docs/design/ui-revamp/{FINAL-REPORT.md,skill-inventory.md,reference-research.md,screenshots/}` |
