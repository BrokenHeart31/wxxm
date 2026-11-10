# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接见 `docs/archive/handoff/`。
> 本轮：**P7 UI 精修 · 七角色工作台 / 用户减动 / 3D 可靠性**，2026-11-10。
> 正式报告：`docs/design/ui-revamp/FINAL-REPORT.md`；技能盘点：`skill-inventory.md`；参考研究：`reference-research.md`；
> 过程：`docs/journal/2026-11-10-agent-ui-premium-refinement.md`。

---

## 0. 三十秒版

在既有 P7 全站设计系统上做了第二轮**产品化精修**，不推倒重写、不改后端契约：

| 项 | 结果 |
|---|---|
| 基线 | `main@1db7ce0`（本地领先远端 12），分支 `feat/ui-premium-refinement` |
| 角色 | 七个角色拥有不同标题/队列/KPI/快捷入口；FIN 无配件权限时零 `/api/parts` 请求 |
| 登录 | 3D 舞台右侧化、材质提亮、文案收敛；移动端保留低透明度设备 |
| 动效 | 登录与顶栏“减少动效”开关；localStorage + OS 偏好取或；3D canvas 即时销毁 |
| 3D | 平板四扬声器真实网格；正交拾取/聚焦一致；切模型清 tween；context lost 暂停并隐藏控件；无假进度 |
| 单测 | **67 / 67 通过**（修复 4 项历史测试债） |
| 构建 | `vue-tsc` 0 错；`vite build` 成功；lint 0 error / 7 既有 warning |
| 响应式 | 七角色 × 七分辨率 **49 张、横向溢出 0**（fixture 视觉验收） |
| 3D 浏览器 | 5 项交互全通过、console 0 error |
| 未跑 | 真实七角色 e2e（当前 8081 演示口令与 environment 不一致）；视频、真实 GLB、Lighthouse、真人读屏 |

**下一轮第一件事**：恢复 8081 演示账号口令来源，或在隔离 schema 重跑七角色真实 API + e2e，清掉 R109；再决定是否接合法授权 GLB。

---

## 1. 具体完成

1. `utils/dashboardRole.ts`：七角色配置纯函数 + 单测；多角色按固定优先级取工作台。
2. `DashboardView.vue`：动态队列/KPI/quick actions；队列接口按角色所需状态请求；配件请求与库存区按 `part:read` 条件化；库存错误不再拖垮整页；未知库存不再误报缺货。
3. `LoginView.vue`：右侧 3D 舞台、轻盈遮罩、收敛文案、可跳过/重播、减动按钮、timer 清理。
4. `stores/ui.ts` + `motion/gsap.ts` + `AppShell.vue`：用户减动偏好持久化并接入 CSS/3D；顶栏交互。
5. `DeviceScene.ts`：统一 activeCamera、正交 raycast/focus、相机 tween 集合化、上下文丢失暂停、模型切换清理。
6. `builders.ts`：平板四扬声器真实网格；`device-builders.spec.ts` 结构不变量。
7. `Device3DPanel.vue`：props 变化重解析设备类型；真实加载态；上下文丢失隐藏工具条；知识入口按权限。
8. 测试债：`client.spec` mock Response 补 `headers`；`route-registry.spec` 过期 `planned` 断言更新。
9. 文档：技能盘点、参考研究、最终报告、14 张关键截图归档。

## 2. 未提交/未做

- 改动目前在工作区（撰写报告时尚未 commit）；提交时只加源文件、测试、文档与截图，不加 `_logs/`、`run-artifacts/`、凭据、数据库文件。
- 未改 backend/db/API/RBAC/状态机。
- 未产出 HyperFrames/Remotion/Video-Shotcraft 成片：真实业务页面无法登录采集，拒绝用 fake 画面充当真实宣传片。
- 未接真实 GLB：无合法授权素材；现有模型持续标注“示意模型”。
- 未重跑全量 e2e/Lighthouse；原因见风险。

## 3. 测试的真实结果

```bash
cd frontend
corepack pnpm typecheck        # 0 错
corepack pnpm exec vitest run  # 13 files / 67 tests passed
corepack pnpm lint             # 0 error / 7 既有排版 warning
corepack pnpm build            # 成功；index 177.34KB(gzip69.21)，builders 517.40KB 按需
```

- 七角色 × 七分辨率：49 张，`overflow` 全部 0；FIN `/api/parts` 请求 0。
- 3D 浏览器：`canvas=1`；正交点击选中“主板”；平板选中“四扬声器系统”；切手机清空；context lost 显示降级且工具条 0；console/http API errors 0。
- 减动浏览器：点击后 localStorage=1、html 属性 true、canvas=0；刷新后仍生效且表单立即可见。

## 4. 风险 / 阻塞

| 项 | 说明 |
|---|---|
| R109 | 当前 8081 的演示账号与 `_logs/env-local.sh` 不一致；dev/demo/IT 三类口令均 401。未擅自重置共享账号 |
| 角色截图性质 | 使用受控 API fixture 做视觉验收，不能替代真实权限/数据 e2e |
| 视频 | 未产出，不得把截图脚本说成宣传片 |
| 3D | 通用示意模型，外形与部件布局不代表任何厂商真机 |
| a11y | axe/键盘沿用上一轮材料；本轮未重跑，真人读屏按 ADR-0063 豁免 |
| lint warning | 7 个既有 `vue/no-template-shadow` / 换行 warning，非本轮新增；0 error |

## 5. 下一轮从哪继续

- 唯一编号：**R109 收口 / T-P635（待建）**。
- 首选文件：`_logs/env-local.sh` 的口令来源与当前 8081 启动环境核对；或新建隔离 schema 的启动脚本。
- 恢复后先跑 `frontend/e2e/dashboard-data.spec.ts` 与七角色矩阵，再考虑追加真实 GLB。
- 3D 接口入口：`frontend/src/three/DeviceScene.ts` 的 `load()`、`Device3DPanel.vue` 的 `boot()`。
- 角色配置入口：`frontend/src/utils/dashboardRole.ts`；不要按角色名写 API 权限判断，必须用权限码。

## 6. 不能动的约束

1. `POST /api/orders/{id}/actions` 错误语义（ADR-0052）、八态状态机与四类白名单。
2. 逻辑删除 `deleted_at` + `active_flag` 唯一键（ADR-0038）。
3. 令牌只存 sessionStorage；401/403 真实 HTTP。
4. e2e 登录 id：`#login-username`、`#login-password`、提交按钮；Dashboard 旧口径选择器 `.stat__value`、`.dispatch__*` 仍保留。
5. 3D 必须保留“示意模型”标注与 2D 图谱回退。
6. 不得用视觉 fixture 取代真实权限回归，也不得把未跑测试写为通过。
