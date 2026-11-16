# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-16 · 更新者：主理人 Agent（**Round-4 交付后修复 R127：重新构建导致的旧页面分包 404 自愈**）
> 本轮正式报告 `docs/maintenance/ROUND-4-REPORT.md`（含未完成项与原因）；上一轮见 `ROUND-3-REPORT.md`。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P0 ✅ / P1 ✅ / P2 冻结 / P3 ✅ / P3.5 ✅ / P4 ✅ / P5 ✅ / P6 ✅ / P7 ✅ / **ROUND-2 ✅** |
| 本轮交付 | R118 双实例并发（90 轮，全绿）、EGO 8 空间/7 角色桌面端业务链 A~G、笔电 238 网格与手机 86 网格结构重建、4 处缺陷修复（建单 500 / 并发双双插入 / 质检通过 400 / 横向溢出 19px）、**R127 分包失效自愈**（`main.ts` 双入口重载 + `vite preview` 静态资源如实 404） |
| 任务状态 | `T-P701`~`T-P708` ✅；`T-P709` 待办；`T-P710` 阻塞（无 Key）；`T-P711` 待决策 |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Vue 3.5 + Vite 7 + three 0.181 + gsap 3.13 |
| 后端 | `backend/`；端口 8081 |
| 数据库 | **40 表 / 11 触发器 / V20**；空库、V15、V18 三条升级路径本轮均实测通过 |
| 权限码 | 46 个（新增 `sys:ai:read` / `sys:ai:write`，仅 ADMIN） |

## 2. 环境矩阵【已核实·2026-11-10】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306 | ✅（本轮手工启动 `mysqld --datadir=D:/lims-tools/mysql-data`） |
| Node / npx | v22.22.2 / 11.x | ✅ |
| 本地生成模型 | `qwen3:4b-instruct`（Ollama 11434） | ✅ 真实探测 87ms；真实生成 49.7s |
| DeepSeek 凭据 | **无** | ❌ 真实生成未验证（探测链路已验证：401 → 「API Key 无效」） |
| ClamAV | 未安装 | ❌ `R69`，单测 1 项失败为基线既有 |

### 2.1 隔离环境

| 用途 | schema | 版本 |
|---|---|---|
| 本轮迁移验证（全新库） | `wxxm_r2` | **V20** / 39 表 |
| 全量集成测试 | `wxxm_it_p6r4` | **V20**（本轮手补 GRANT 给 `wxxm_it`） |
| 浏览器 / 演示 | `wxxm_e2e_p6r4` | V20（本轮未起实例） |

## 3. 测试基线（本轮真实跑过）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| 后端单测 | `mvn -o -B test` | **362 项 / 1 失败 / 1 跳过**（失败为 `ClamAvScanProviderTest`，环境项） | `/tmp/unit-final.log` |
| 全量集成 | `mvn -o -B -Pit test`（`wxxm_it_p6r4`） | ✅ **365 / 0F / 0E / 13S** | `/tmp/it-full2.log` |
| 双模型真实联调 | `WXXM_LIVE_AI=true` `AiProviderLiveIT` | ✅ **3/3** | Ollama `ok=true` 87ms；DeepSeek `API Key 无效或已过期`；`selectable=false` |
| 本地真实生成 | `WXXM_ASSISTANT_LIVE=true` `AssistantLiveIT` | ✅ **3/3** | 49.7s，prompt 253 / eval 242 tok |
| 前端类型 | `vue-tsc --noEmit` | ✅ 0 错 | `/tmp/tsc7.log` |
| 前端构建 | `vite build` | ✅ 成功 | `/tmp/build2.log` |
| 前端单测 | `vitest run` | ✅ **82 / 82** | `/tmp/vitest.log` |
| 迁移 | V1→V20 顺序执行 | ✅ 40 表；V19/V20 断言通过 | 命令输出 |

### 3.4 Round-4 基线（2026-11-16）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| 后端单测 | `mvn -o -B test` | 366 项 / **1 失败**（`ClamAvScanProviderTest`，既有 R69 环境项） | `_logs/r4/backend-test.log` |
| 后端集成 | `mvn -o -B -Pit test`（干净库 `wxxm_it_r4it`） | ✅ **365 / 0F / 0E / 13S** | `_logs/r4/backend-it2.log` |
| 前端三件套 | `vue-tsc` / `eslint` / `vitest` | ✅ 0 错 / 0 错 / **82 项** | `_logs/r4/fe-*.log` |
| 双实例并发 | `tools/concurrency/run-all.sh` | ✅ **90 轮 + 锁等待**，`ACTIVE_DUP=0` | `_logs/r4/conc-*.jsonl` |
| 桌面端 | `tools/qa/round4/*.mjs`（ego 0.6.3.12） | ✅ 流程 A~G、权限 8/9、四档分辨率 0 溢出 | `docs/qa/round-4/` |

### 3.1~3.3 历史 UI 轮次（Round-2/3，细节见 `docs/journal/`）

| 轮次 | 结论（一行） |
|---|---|
| UI 第三轮（`T-P712`） | `StarBorder`/`AnimatedList`/`PromptBar` 接入；登录页换 `MoltenMetal`；门禁 0 错 / vitest 67 |
| UI 第四轮（`T-P714`） | `bentoEngine` + `v-bento` 全站表面；减动效不注入图层；vitest 71 / axe 0 违规 |
| 业务闭环（`T-P715`） | 撤销报错（`cancelReasonCode` 字符串）、阶段分区收敛、导入抽屉、平板 SVG 族；vitest 82 |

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
| — | — | — | 本轮已收尾，`frontend/**` 与 `backend/**` 均释放 |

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
| R112 | 全路由截图与 axe 未在本轮执行 | 视觉回归缺证据 | `T-P709` 待办 |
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

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **数据库** | `V19__ai_provider_and_secret_vault.sql`、`V20__order_fault_part.sql` |
| **后端** | `common/secret/*`、`service/ai/AiProviderService`、`service/model/Reloadable*`、`service/order/{OrderCapabilityPlanner,OrderFaultPartService}`、`controller/{AdminAiController,OrderFaultPartController}` |
| **前端** | `views/OrderDetailView.vue`、`views/admin/{AdminOverviewView,AdminSystemView}.vue`、`views/LoginView.vue`、`components/domain/{ModelSwitch,Device3DPanel,AssistantConversationTab}.vue`、`api/ai.ts`、`motion/bentoEngine.ts`、`directives/bento.ts`、`styles/bento.css`、`components/domain/{OrderCreateDrawer,OrderImportDrawer}.vue`、`device-graph/catalog.ts`、`assets/device-graph/tablet-*-v1.svg` |
| **测试** | `unit/{OrderCapabilityPlannerTest,SecretVaultTest}`、`it/{OrderFaultPartIT,AiProviderConfigIT,AiProviderLiveIT}` |
| **决策** | `ADR-0089`（密钥加密 + 热更新 + 能力模型） |
| **报告** | `docs/ui-overhaul/ROUND-2-REPORT.md`、`docs/journal/2026-11-10-lead-round2-business-ai-ux.md` |
