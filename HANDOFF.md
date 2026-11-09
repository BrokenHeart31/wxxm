# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接见 `docs/archive/handoff/`（上一轮：P6 四轮）。
> 规模预算 ≤ 150 行。本轮：**P7 · UI/UX 视觉系统重构 + 3D 设备拆解**，2026-11-09。
> 正式报告：`docs/ui-overhaul/FINAL-REPORT.md`；参考研究：`REFERENCE-STUDY.md`；
> 动效规范：`MOTION-SYSTEM.md`；过程与踩坑：`docs/journal/2026-11-09-agent-p7-ui-overhaul.md`。

---

## 0. 三十秒版

在 `8da7cbd`（P6 四轮终态）之上做了一轮**完整视觉与交互重构**：
设计令牌 v2、17 个共享组件重写、应用外壳 + 命令面板、登录页 3D 主视觉、
Dashboard 首屏重构、15 条路由全量换肤、Three.js 设备拆解（笔记本/平板/手机）。
**业务契约、权限、状态机、API、数据库结构均未改动**；仅修了一个既有后端 NPE（审批人为空导致工单详情 500）。

| 项 | 值 |
|---|---|
| 基线 | `8da7cbd`（工作区 clean，未推送） |
| 本轮改动 | 前端 60+ 文件 + 1 处后端空指针修复 + 4 份文档 + 2 个验证脚本 |
| 构建 | `vue-tsc --noEmit` 0 错；`vite build` 成功（3D 动态块 `builders` 517KB，仅按需加载） |
| 浏览器 | Dashboard 4/4；keyboard + a11y-tree 16/17（唯一失败为 ClamAV 未装导致上传 503） |
| 全量 e2e | 49 passed / 31 failed，失败逐条归因见报告 §7（环境项为主） |
| 响应式 | 1920/1440/1024/768/390/360 六档 × 15 页，0 横向溢出 |
| 截图 | `frontend/run-artifacts/ui/final/`（90 张）、`.../ui/3d/`（4 态）、`.../ui/before/`（基线） |

**下一轮第一件事**：装 ClamAV（或启用测试替身）后重跑附件相关 e2e，把 31 项失败的 30 项环境噪音清掉；
再决定是否把示意模型替换为合法授权的 GLB（接口已在 `DeviceScene`/`DeviceModelAdapter` 预留）。

---

## 1. 本轮改了什么

| 组 | 关键文件 | 一句话 |
|---|---|---|
| 设计系统 | `styles/tokens.css`、`components.css`、`motion.css` | paper/ink 双层语义；控件皮肤收敛；揭示/转场/环境光统一 |
| 动效 | `motion/gsap.ts`、`directives/reveal.ts`、`motion/interactions.ts` | GSAP 单点注册；共享 IO 揭示；计数/倾斜/磁吸可卸载 |
| 组件 | `components/ui/*`（17 个）+ `CommandPalette.vue` | 全部重写视觉与状态；新增 ⌘K 命令面板 |
| 外壳 | `layouts/AppShell.vue` | 侧栏/顶栏/面包屑/页面转场/移动抽屉 |
| 登录 | `views/LoginView.vue`、`three/HeroScene.ts` | 3D 笔记本 + 镜头推进 + 可跳过/重播 + reduced-motion |
| 总览 | `views/DashboardView.vue` | 深色首屏 + 最久等待 + 处理链路 + KPI + 表格/图表（口径不变） |
| 3D | `three/*`、`components/domain/Device3DPanel.vue` | 程序化三设备；四阶段爆炸、拾取、聚焦、隔离、显隐、正交、热点 |
| 页面接入 | `OrderDetailView.vue`（设备结构分区）、`DevicesView.vue`（3D 预览） | 3D 与原 2D 图谱并存，WebGL 不可用自动回退 |
| 后端 | `OrderService.toNffApproval` | 审批人空值不再对不可变 Map 取 null 键（原会 500） |
| 工具 | `scripts/ui-shot.mjs`、`scripts/ui-3d-shot.mjs` | 可重复的六档截图 / 3D 交互验证（真实登录，不 mock） |

**新增 ADR**：`0088`（three + gsap 按需加载）。`DECISIONS.md` 299 行，仍在预算内。

---

## 2. 验证与证据（可复现）

```bash
# 环境（本轮实测）
# MySQL 8.0.44 @ 127.0.0.1:3306（独立数据目录 _data/mysql-ui，17 迁移 + 演示数据）
# 后端 dev profile，端口 8081；前端 vite preview，端口 5174

cd frontend
corepack pnpm typecheck                 # 0 错
corepack pnpm build                     # 成功
node scripts/ui-shot.mjs --out run-artifacts/ui/final --width 1440 --height 900
node scripts/ui-3d-shot.mjs             # canvas=1、选中/拆解/隔离/换机型、0 console error
npx playwright test e2e/dashboard-data.spec.ts
npx playwright test e2e/keyboard.spec.ts e2e/a11y-tree.spec.ts
```

**已知环境限制（不是本轮引入）**：
- ClamAV 未安装 → 所有附件上传 503（`SCAN_UNAVAILABLE`），连带 30 项 e2e 失败。
- 本机文件守卫会拦截 Playwright 批量清理产物（`SAFE_DELETE_BULK_CONFIRM_REQUIRED`），会污染失败报告。
- 云端模型凭据 absent → 助手测试依赖 fake/hashing，不测真实生成质量。

---

## 3. 不能动的东西（下一轮接手必读）

1. `POST /api/orders/{id}/actions` 的错误语义（ADR-0052）、八态状态机与四类白名单。
2. 逻辑删除 + `active_flag` 唯一键定式（ADR-0038）；`deleted_at` 不得进唯一键。
3. 令牌只存 sessionStorage；401/403 真实 HTTP 状态。
4. e2e 依赖的可访问名/ID：`#login-username`、`#login-password`、`heading 运营总览`、
   `heading 待处理调度`、`.stat__value`、`.dispatch__*`、tab 名称、按钮名称。
5. 3D 页面必须保留"示意模型"标注与 2D 图谱回退路径——不得把程序化模型宣传为真实机型结构。

---

## 4. 未完成 / 风险

| 项 | 状态 | 说明 |
|---|---|---|
| 产品演示视频 | ❌ 未产出 | HyperFrames/Remotion 未接入；理由与替代方案见 `REFERENCE-STUDY.md` §6 |
| 真实 GLB 模型 | ❌ 未接入 | 当前为程序化示意模型；接口与释放路径已就绪 |
| 真人读屏 | ⏳ 开放项 | 仅做 axe + 可访问性树 + 键盘自动化 |
| Lighthouse | ⏳ 未在本轮执行 | `scripts/lighthouse.mjs` 可跑，但需稳定 preview + 无代理环境 |
| 全量 IT | ⏳ 未重跑 | 本轮未改业务逻辑；只跑了前端门禁与浏览器 |
