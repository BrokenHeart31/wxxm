# STATUS.md · 当前可验证状态

> **只写"现在有效"的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-10 · 更新者：主理人 Agent（**第二轮：业务流程闭环 + 双模型 + 全站 UX**）
> 规模预算 ≤ 150 行。本轮报告 `docs/ui-overhaul/ROUND-2-REPORT.md`；上一轮 `docs/design/ui-revamp/FINAL-REPORT.md`。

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
| 前端单测 | `vitest run` | ✅ **67 / 67** | `/tmp/vitest.log` |
| 迁移 | V1→V20 顺序执行 | ✅ 39 表；V19/V20 断言通过 | 命令输出 |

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

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **数据库** | `V19__ai_provider_and_secret_vault.sql`、`V20__order_fault_part.sql` |
| **后端** | `common/secret/*`、`service/ai/AiProviderService`、`service/model/Reloadable*`、`service/order/{OrderCapabilityPlanner,OrderFaultPartService}`、`controller/{AdminAiController,OrderFaultPartController}` |
| **前端** | `views/OrderDetailView.vue`、`views/admin/{AdminOverviewView,AdminSystemView}.vue`、`views/LoginView.vue`、`components/domain/{ModelSwitch,Device3DPanel,AssistantConversationTab}.vue`、`api/ai.ts` |
| **测试** | `unit/{OrderCapabilityPlannerTest,SecretVaultTest}`、`it/{OrderFaultPartIT,AiProviderConfigIT,AiProviderLiveIT}` |
| **决策** | `ADR-0089`（密钥加密 + 热更新 + 能力模型） |
| **报告** | `docs/ui-overhaul/ROUND-2-REPORT.md`、`docs/journal/2026-11-10-lead-round2-business-ai-ux.md` |
