# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-13 · 更新者：主理人 Agent（**Round-3：资产清理 / R115 行锁 / 平板 3D 重建**）
> 本轮正式报告 `docs/maintenance/ROUND-3-REPORT.md`（含未执行项与原因）。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P0 ✅ / P1 ✅ / P2 冻结 / P3 ✅ / P3.5 ✅ / P4 ✅ / P5 ✅ / P6 ✅ / P7 ✅ / **ROUND-2 ✅** |
| 本轮交付 | 操作能力模型、工单工作台、AI Provider 在线配置（加密密钥 + 热更新）、助手双模型切换、3D 故障部件关联、系统管理首页三段式、全站文案清理 |
| 任务状态 | `T-P701`~`T-P708` ✅；`T-P709` 待办；`T-P710` 阻塞（无 Key）；`T-P711` 待决策 |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Vue 3.5 + Vite 7 + three 0.181 + gsap 3.13 |
| 后端 | `backend/`；端口 8081 |
| 数据库 | **39 表 / 11 触发器 / V20**；全新库 20 迁移全通过 |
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
| 迁移 | V1→V20 顺序执行 | ✅ 39 表；V19/V20 断言通过 | 命令输出 |

### 3.1 UI 第三轮（2026-11-12，`T-P712`）

| 项 | 结果 |
|---|---|
| 新增组件 | `StarBorder.vue`（canvas 轨道光，懒建画布）· `AnimatedList.vue`（弹簧选中框）· `PromptBar.vue`（模型/指令/发送-停止） |
| 接入点 | `AppButton`（全站 236 处调用自动获得轨道光）· `CommandPalette` · `AssistantConversationTab`（对话列表 + 输入条）· `RepairAssistantPanel`（一次性分析输入条） |
| 登录页背景 | `MoltenMetal.vue`（WebGL2 熔融金属流，玉石配色）替换原 HeroScene；WebGL2 不可用静默降级；`HeroScene.ts` 已退出登录路由（保留备用） |
| 门禁 | `vue-tsc` 0 错 · `eslint src` 0 error · `vitest 67/67` · `vite build` 通过 |
| 未做 | 全站截图 / axe 复跑（`T-P709`，需完整后端实例）；本轮仅对新增组件与登录页做了截图核对 |

### 3.2 UI 第四轮（2026-11-12，`T-P714`）

| 项 | 结果 |
|---|---|
| 新增 | `motion/bentoEngine.ts`（单 rAF 引擎）· `directives/bento.ts`（`v-bento`）· `styles/bento.css`（图层与色调映射）· `tests/unit/bento.spec.ts`（4 项性质测试） |
| 全站表面 | `tokens.css` 新增 `--bento-*` 令牌；`.card` / `.stat` 改用 bento 表面（渐变 + 顶部高光 + 柔和阴影 + `--bento-shadow-hover`） |
| 运营总览 | hero、焦点卡、调度三列、KPI 六格、最近工单、状态分布、库存条带、口径折叠全部挂 `v-bento`；本页圆角放大到 18px（`--bento-radius`） |
| 系统管理首页 | 4 张核心状态卡 + 2 张卡挂 `v-bento`，圆角同步 18px |
| 交互 | 指针靠近：1px 边光沿轮廓点亮 + 卡内聚光跟随；点击：光沿边扩散；离开指数衰减到 0 后**自动停帧** |
| 降级 | 系统偏好或站内"减少动效"：**不注入任何图层**（CSS 侧同步 `display:none`） |
| 门禁 | `vue-tsc` 0 错 · `eslint` 0 error · `vitest 71/71` · `vite build` 通过 · axe（运营总览）0 违规 / 27 通过项 |
| 未做 | 未做全站自动挂载：`v-bento` 会给容器加 `isolation`，含 `position: fixed` 浮层的容器不适用（已写入引擎注释） |

### 3.3 业务闭环修复（2026-11-12，`T-P715`）

| 项 | 结果 |
|---|---|
| 撤销报错 | 根因是 `select` 把 `cancelReasonCode` 以字符串 `"3"` 发送，后端 `intOrNull` 只认数字。`ActionField.numeric` + 纯函数 `buildActionPayload` 修复；取消原因不再预填默认值 |
| 阶段收敛 | `STAGE_TABS` 按状态给分区：受理/检测无报价、报价阶段无质检、已交付只留查看与售后、已取消只剩记录；阶段推进后自动回落到第一个可用分区 |
| 新建维修单 | `OrderCreateDrawer`：已有客户搜索 / 新客户登记、设备（品牌/型号/SN/购买信息）、故障描述；成功后跳详情 |
| 批量导入 | `OrderImportDrawer`：CSV 粘贴或上传 → 本地逐行校验与预览 → 逐行提交（每行独立成败）→ 逐行结果；提供模板下载，单批上限 50 行 |
| 平板结构 | 新增 `tablet-front/inner-v1.svg` + `TABLET-GENERIC` 族（6 个部件热点）；`DeviceType` 增加 `TABLET`；3D 面板删除"笔记本/平板/手机"人工切换，改为按型号识别只读标注，识别不出兜底平板 |
| 文案 | 删除 `OrderActionDrawer` 的 `order_status_log`/`所需权限：xxx` 与总览"指标口径与数据边界"整段；改为"确认后立即生效…""这一步会发生什么"等人话 |
| 门禁 | `vue-tsc` 0 错 · `eslint` 0 error · **`vitest 82/82`** · `vite build` 通过 · 真实后端联调 0 console error |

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
| R118 | **R115 双实例并发实测未执行**：本地 `wxxm_test` 停在 V18（缺 `ai_provider`/`sys_config`），两实例启动即失败；`db/scripts/migrate.sh` 读取被安全策略拦截 | 行锁的并发正确性目前只有论证与单测，缺实测证据 | 需 owner 执行一次迁移后按 `ROUND-3-REPORT.md §5.1` 跑双实例 |
| R119 | 手机 / 笔记本 3D 仍是旧装配；平板虽重建但仍为程序化示意结构，非 CAD/GLB | 与"真实设备结构"的预期有差距 | 本机无外网与 Blender；接入点与授权登记规范已就绪（`resource/README.md`） |
| R120 | `device.sn` 区分大小写 | `abc`/`ABC` 会是两台设备 | 涉及存量归一，需单独 ADR |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **数据库** | `V19__ai_provider_and_secret_vault.sql`、`V20__order_fault_part.sql` |
| **后端** | `common/secret/*`、`service/ai/AiProviderService`、`service/model/Reloadable*`、`service/order/{OrderCapabilityPlanner,OrderFaultPartService}`、`controller/{AdminAiController,OrderFaultPartController}` |
| **前端** | `views/OrderDetailView.vue`、`views/admin/{AdminOverviewView,AdminSystemView}.vue`、`views/LoginView.vue`、`components/domain/{ModelSwitch,Device3DPanel,AssistantConversationTab}.vue`、`api/ai.ts`、`motion/bentoEngine.ts`、`directives/bento.ts`、`styles/bento.css`、`components/domain/{OrderCreateDrawer,OrderImportDrawer}.vue`、`device-graph/catalog.ts`、`assets/device-graph/tablet-*-v1.svg` |
| **测试** | `unit/{OrderCapabilityPlannerTest,SecretVaultTest}`、`it/{OrderFaultPartIT,AiProviderConfigIT,AiProviderLiveIT}` |
| **决策** | `ADR-0089`（密钥加密 + 热更新 + 能力模型） |
| **报告** | `docs/ui-overhaul/ROUND-2-REPORT.md`、`docs/journal/2026-11-10-lead-round2-business-ai-ux.md` |
