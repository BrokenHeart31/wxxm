# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-25 · 主理人 Agent · 产品迭代阶段一，应用基线 `60601ce`。
> 当前报告 `docs/maintenance/product-stage-1.md`，历史 Round-4 证据见 `docs/maintenance/ROUND-4-REPORT.md`。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | 产品迭代阶段一 · 能力、现状与验收基线（`T-P720`） |
| 本轮交付 | 【已核实】分角色实拍与问题分级、结构与授权候选、手机样板方案、项目视觉 QA 与设备资产技能 |
| 下一步 | `T-P721` 工单数据范围与保修裁决；`T-P722` 手机样板；`T-P723` 工作区与追溯体验 |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Vue 3.5 + Vite 7 + three 0.181 + gsap 3.13 |
| 后端 | `backend/`；端口 8081 |
| 数据库 | 【已核实】临时实例从空库迁移到 **V20 / 40 表 / 11 触发器**，演示种子 29 项核对通过 |
| 权限码 | 46 个（新增 `sys:ai:read` / `sys:ai:write`，仅 ADMIN） |

## 2. 环境矩阵【已核实·2026-11-25】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK | 2.56.0 / 3.8.8 / 21.0.12.1 | ✅ PowerShell 显式路径、Maven settings 匹配 |
| Node / Edge / Playwright | 22.23.5 / 157.0.4341.60 / 1.64.1 | ✅ 构建、截图与 axe |
| MySQL / Flyway | 8.0.44 / 12.4.0 | ✅ 独立 13376 空库，V20，应用运行及登录 |
| 三维工具 | Three r181 / GSAP 3.13.0 / glTF Transform 4.5.1 / glTF Validator 2.0.0-dev.3.10 | ✅ 自建夹具通过加载、时间轴与验证，离线工具保存在本机忽略目录 |
| Blender、FreeCAD | PATH 与常见安装位置未发现 | ⏸ 加工和 STEP 转换待验证 |
| 本地与云端生成 / ClamAV | 本次运行使用开发环境 Provider | ⏸ 真实推理、查毒未执行 |

## 3. 测试基线【已核实·2026-11-25】

| 门禁 | 命令或证据 | 结果 |
|---|---|---|
| 后端打包 | Maven 离线 package，显式缓存及 JDK 21 | ✅ BUILD SUCCESS |
| 后端单测 | Maven 离线 test，工作区 junit-tmp | ❌ 366 项，1 失败、0 错误、1 跳过，既有 ClamAV R124 |
| 前端 | build / typecheck / lint / Vitest | ✅ 退出 0，lint 36 warning，Vitest 82/82 |
| 迁移与数据 | 独立 MySQL 空库，`db/scripts/migrate.sh`，`scripts/reset-demo.sh` | ✅ V20，表 40、触发器 11，种子 29 项自检通过 |
| 截图与无障碍 | `docs/maintenance/product-stage-1.md` §6 | ❌ 视觉基线已采集，axe 2 serious、0 critical |
| 全量写入 E2E、双实例并发与集成测试 | 当前阶段只读业务页面审计 | ⏸ 本轮未复跑，前批次证据见 Round-4 报告 |

## 4. 本轮关键实现

| # | 内容 | 位置 |
|---|---|---|
| 1 | 操作能力计划（状态+权限+前置+主/次+风险） | `service/order/OrderCapabilityPlanner`、`vo/{OrderCapabilityVO,ActionCapabilityVO}` |
| 2 | 工单工作台（8 分区 / 单主操作 / 更多操作 / AI 侧栏） | `views/OrderDetailView.vue` |
| 3 | 加密密钥保险箱（AES-256-GCM，AAD 绑定，只写不读） | `common/secret/SecretVault`、`V19 sys_secret` |
| 4 | AI Provider 在线配置 + 健康探测 + 模型刷新 | `service/ai/AiProviderService`、`controller/AdminAiController`、`V19 ai_provider` |
| 5 | Provider 可热更新（配置写完即生效，不重启） | `service/model/Reloadable{Cloud,Local}ChatProvider`、`config/AssistantConfig` |
| 6 | 助手顶部双模型切换（不可用禁用 + 重新检测 + 切本地出口） | `components/domain/ModelSwitch.vue`、`AssistantConversationTab.vue` |
| 7 | 3D 部件 ↔ 工单关联（幂等落库，诊断权限） | `V20 order_fault_part`、`service/order/OrderFaultPartService` |
| 8 | 3D 工作台增强（搜索/状态标记/8 工具/四段轴/详情 7 段） | `components/domain/Device3DPanel.vue` |
| 9 | 系统管理首页三段式（核心/管理事项/健康） | `views/admin/AdminOverviewView.vue`、`/admin/system/home` |
| 10 | 系统配置重构（AI 服务可编辑 + 运行环境精简） | `views/admin/AdminSystemView.vue` |
| 11 | 全站文案清理（开发者词汇清零） | 12 个页面/组件，清单见报告 §4 |

## 5. 进行中（文件所有权）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| — | — | — | 阶段一审计文件与业务文件均释放 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| R92 | 授权代次生效 ≤3s，不是瞬时 | 极端窗口内旧权限可用 | 如实登记；瞬时需令牌黑名单 |
| R95 | 诊断提交依赖 MGR 先裁决保修 | TECH 单独不能推进该步 | 职责分离结果；页面已用阻断原因说明 |
| R103 | **P2-1**：DB 不可用时认证过滤器裸 500 | 故障期错误语义不清 | 未修（建议 503 + `Retry-After`） |
| R104 | **P2-2**：审计 `actor` 混用 `STAFF:1` 与用户名 | 按人检索可能漏 | 未修 |
| R105 | **P2-5**：migrator `UNLOCK→migrate→LOCK` 无脚本 | 迁移账号长期可登录 | 未修 |
| R109 | 演示账号口令与 `_logs/env-local.sh` 不一致 | 七角色真实 e2e 无法复跑 | 未改共享账号；需恢复口令或重建 |
| R110 | 主密钥文件（`data/secret-master.key`）丢失 | 已存 API Key 无法解密，需重填 | 页面已提示；部署文档需写备份要求 |
| R111 | 3D 无「拆卸/维修/更换」部件状态 | 3D 与库存台账未打通 | `T-P711` 待决策：需 `part.code ↔ componentId` 映射 |
| R112 | axe 发现 2 项 serious，移动导航 Escape 无效 | 键盘与辅助技术受限 | `T-P709` 门槛仍未通过，证据见阶段一报告，`T-P723` 修复 |
| R113 | DeepSeek 真实生成未验证 | 输出质量无证据 | `T-P710` 阻塞：本机无有效 Key |
| R114 | **前端 dev server 不可用**：`node_modules` 顶层链接大面积缺失（27 项 vs `.pnpm` 371 包），`esbuild` 无法解析，Vite 依赖预构建阻塞所有请求 | 无法用 HMR 开发，只能用 `vite preview` 跑构建产物 | 2026-11-12 本地启动实测；恢复需 `pnpm install --frozen-lockfile`（本机暂无 pnpm），见 `docs/journal/2026-11-12-main-agent-local-run.md`。**2026-11-12 16:20 复验**：在 5175 上用 `npx vite --port 5175` 起 dev server 正常（登录/列表/详情/抽屉均可交互），此前 5174 失败的直接原因是端口被 `vite preview` 占用，建议用 5175 复现后再判定是否仍需重装依赖 |
| R115 | 同一设备重复建单 | — | **已关闭（ADR-0090）**：建单事务内 `SELECT device ... FOR UPDATE` 再查活动工单，409 + 4202 + `ACTIVE_ORDER_EXISTS`；生成列+唯一索引作为目标态挂账（历史 2 处冲突需 owner 决策） |
| R116 | `order_fault_part.device_kind` 历史数据可能已含人工切错的值（3D 面板曾允许手动切换形态） | 故障部件与设备形态对不上 | 本轮只堵住新增（删除切换）；历史值需按 `repair_order.device` 型号重新推断后订正，未做 |
| R117 | 后端错误文案仍是技术口径（`payload.xxx 必填`） | 极端路径下用户看到字段名 | 正常 UI 路径不会触发；改文案会牵动 `M-ACT-*` 断言，留作独立任务 |
| R118 | ~~R115 双实例并发未实测~~ | — | **已关闭（Round-4）**：两个独立 JVM 90 轮实测全绿；过程中修掉两个真实缺陷——`SELECT` 文本块吞空格导致建单 500、RR 隔离级别下"加锁读不刷新快照"导致双双插入（`ADR-0090 §9`） |
| R119 | 手机/笔记本已重建，但仍是**程序化结构**，非 CAD/GLB（外网 blocked） | 与"真实设备"预期有差距 | 笔电 238 网格 / 手机 86 网格；接入点与授权登记见 `resource/models/`。外网恢复后按 `README §3` 换 GLB |
| ~~R120~~ | ~~`device.sn` 区分大小写~~ | — | **已撤销（Round-4 核实）**：`uk_device_sn` 排序规则是 `utf8mb4_0900_ai_ci`，大小写不敏感，本身就是一台设备 |
| R121 | 保修评估/裁决**没有界面**（只有后端接口） | 新单必卡在"提交诊断" | 未修；本轮以 MGR 会话走契约接口推进，需产品补裁决面板 |
| R122 | "质检通过"缺 `qcCheckId` → 必然 400 | 50→60 界面不可达 | **已修**（`OrderActionDrawer.vue`），复测通过 |
| R123 | 退出登录不吊销访问令牌 | 30 分钟内旧令牌仍可读 | 未修；建议 bump `auth_version` 或 `jti` 黑名单 |
| R124 | `ClamAvScanProviderTest` 1 项失败（既有 R69） | 单测非全绿 | 未修，与扫描探针/假服务器有关 |
| R125 | 客户侧无登录入口 | 客户确认只能客服代录 | 能力边界，文案已标注 |
| R126 | 真实 CAD/GLB 未引入 | 模型仍是示意件 | 见 R119 |
| R128 | 状态动作未复用工单数据范围守卫 | 静态审查确认缺口，运行时可达性待验证 | `T-P721` |
| R129 | 3D 标记缺阶段与目录约束 | 历史证据完整性、型号映射 | `T-P722` |
| R130 | 旧隔离库物理表与 Flyway V18 历史有差异 | 运行结果不能代表该库迁移完整 | 新临时 MySQL 空库已实测迁移 V20，旧库结构与业务数据保持原样 |
| R131 | 系统管理首页在干净 V20 上查询缺失的审计列 | 首页出现错误状态 | 阶段一已复现，待按 `target_type` / `target_id` 对齐现行迁移契约 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **数据库** | `V19__ai_provider_and_secret_vault.sql`、`V20__order_fault_part.sql` |
| **后端** | `common/secret/*`、`service/ai/AiProviderService`、`service/model/Reloadable*`、`service/order/{OrderCapabilityPlanner,OrderFaultPartService}`、`controller/{AdminAiController,OrderFaultPartController}` |
| **前端** | `views/OrderDetailView.vue`、`views/admin/{AdminOverviewView,AdminSystemView}.vue`、`views/LoginView.vue`、`components/domain/{ModelSwitch,Device3DPanel,AssistantConversationTab}.vue`、`api/ai.ts`、`motion/bentoEngine.ts`、`directives/bento.ts`、`styles/bento.css`、`components/domain/{OrderCreateDrawer,OrderImportDrawer}.vue`、`device-graph/catalog.ts`、`assets/device-graph/tablet-*-v1.svg` |
| **测试** | `unit/{OrderCapabilityPlannerTest,SecretVaultTest}`、`it/{OrderFaultPartIT,AiProviderConfigIT,AiProviderLiveIT}` |
| **决策** | `ADR-0089`（密钥加密 + 热更新 + 能力模型） |
| **报告** | `docs/maintenance/product-stage-1.md`、`docs/journal/2026-11-25-codex-product-stage-1.md` |
