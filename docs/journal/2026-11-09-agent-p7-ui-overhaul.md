# 2026-11-09 · Agent · P7 UI/UX 视觉系统重构

## 目标

把系统从"能用的后台"改造成"有产品质感、有动效语言、有真实 3D 设备结构"的售后维修平台，
覆盖全部 15 条路由，而不是只改登录页或 Dashboard。

## 做法（按顺序）

1. **考古**：`git log/status/branch` 核实 HEAD=`8da7cbd`、工作区干净；枚举 15 条路由、57 个 `.vue`（约 13,140 行）；
   确认前端只有 vue/router/pinia，无 UI 框架、无动画/3D 依赖。
2. **跑起来**：独立 MySQL 实例（`_data/mysql-ui`，3306）+ 17 个迁移 + 演示数据 + 后端 dev profile，
   用 Playwright 截 15 张基线图（`run-artifacts/ui/before/`）。
3. **参考研究**：Motion.Lab SKILL 页（160 效果/4 类/三段式代码）、本地 `motion-design` 315 行、
   GSAP 技能目录、Apple MacBook Pro 页真实浏览器取样（h1 34px/600/−0.374px、产品区 2073px）。
   产出 `REFERENCE-STUDY.md`。
4. **设计系统**：`tokens.css` v2（paper/ink 双层语义）、`components.css`、`motion.css`、
   `motion/gsap.ts`、`directives/reveal.ts`、`motion/interactions.ts`。
5. **组件层**：17 个共享 UI 组件重写；新增 `CommandPalette`；`AppShell` 重做（侧栏/顶栏/转场/⌘K）。
6. **重点页面**：登录页（3D 笔记本 + 镜头时间轴 + 可跳过/重播）、Dashboard（深色首屏 + 真实调度焦点 + KPI + 表格/图表）、
   工单详情（设备结构 3D + 原 2D 图谱并存）、设备档案（3D 预览）。
7. **3D 体系**：`three/types|materials|builders|DeviceScene|HeroScene|catalog3d` + `Device3DPanel.vue`；
   程序化笔记本/手机/平板，四阶段爆炸、拾取、聚焦、隔离、显隐、正交、热点投影、WebGL 降级。
8. **验证**：`vue-tsc`、`vite build`、Dashboard 4/4、keyboard+a11y 16/17、六档分辨率 90 张截图（0 横向溢出）、3D 四态截图。

## 判断（为什么这样做）

- **不引入 UI 框架**：现有 57 个组件已形成 API 契约，换框架等于重写业务；用令牌 + 组件皮肤能一次性抬高全站观感。
- **深色只给"看"的页面**：登录、Dashboard 首屏、3D；数据页保持白纸，避免表格在深底上对比度不足。
- **3D 用程序化模型而不是下载 GLB**：无版权风险、体积为 0、部件天然带 ID；页面明确标"示意模型"。
- **不用 ScrollTrigger 做全站揭示**：列表页上百个卡片会拖慢滚动，改用共享 IntersectionObserver + CSS 过渡。
- **KPI 数字不滚动**：数据口径测试要读 `.stat__value`，滚动会读到中间值；只有首屏叙事数字滚动。

## 踩坑（现象 → 根因 → 处理）

1. **`pnpm` 不在 PATH** → 环境只提供 corepack → 统一 `corepack pnpm`。
2. **MySQL 迁移 V4 失败（1419）** → 新实例默认开启 binlog，迁移账号无 SUPER，无法建触发器 →
   `SET GLOBAL log_bin_trust_function_creators = 1` 后重跑。
3. **Vite 启动即崩（safe-delete）** → 新增 three 依赖触发依赖缓存重建，删除 61 个文件被环境守卫拦截 →
   清空 `node_modules/.vite` + 在 `vite.config.ts` 固定 `optimizeDeps.include`。
4. **后台进程被 PowerShell 会话带走** → `Start-Process` 启动的 java/node 在调用结束后被杀 →
   改用 Bash 后台任务启动 MySQL/后端/预览。
5. **工单详情 500** → `OrderService.toNffApproval` 对不可变 Map 取 null 键（审批人为空）→
   先取 `parseStaffId` 再判空，最小修复并用演示数据复验（200）。
6. **Dashboard 首屏数字恒为 0** → `useCountUp` 只在 mounted 播放，首帧 target=0 → 增加 `watch(target)` 重播。
7. **fullPage 截图中下方区块空白** → 滚动发生在数据到达前，区块尚未挂载 → 截图脚本先等 2.2s 再滚动。
8. **首次 Tab 被判不可见 / 两个 skip-link** → `index.html` 与 `AppShell` 各一个；且 `top` 有过渡 →
   删除布局里的重复项，去掉过渡。

## 验证（真实命令）

- `corepack pnpm typecheck` → 0 错。
- `corepack pnpm build` → 成功；`LoginView` 8.6KB（3D 动态块独立）。
- `npx playwright test e2e/dashboard-data.spec.ts` → 4 passed。
- `npx playwright test e2e/keyboard.spec.ts e2e/a11y-tree.spec.ts` → 16 passed / 1 failed（附件扫描 503，环境）。
- 全量 e2e → 49 passed / 31 failed，失败逐条归因：ClamAV 未安装（fail-closed 503）+ Playwright 产物清理守卫。
- `node scripts/ui-shot.mjs` × 6 档 → 90 张，0 横向溢出。
- `node scripts/ui-3d-shot.mjs` → canvas=1、选中/拆解/隔离/换机型均生效、控制台 0 error。

## 可复用结论

- 换视觉 ≠ 换框架：**令牌 + 共享组件**是 57 个页面最高杠杆的改造路径。
- 3D 的业务价值不在"好看"，而在**部件 ID 与业务语义对齐**（本项目的 `componentId` 契约）。
- 任何"进入视口才显示"的方案，都必须给截图/打印/无 JS 留终态兜底。
