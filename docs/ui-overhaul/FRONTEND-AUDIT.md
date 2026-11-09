# 前端基线审计（Phase 0 · 改造前）

> 证据优先级：本轮真实命令输出 > 代码/DDL > 历史文档。
> 基线提交：`8da7cbd`（`git log -1`，工作区 clean）。改造前截图：`frontend/run-artifacts/ui/before/`（15 张，1440×900）。

---

## 1. 运行基线（实测）

| 项 | 实测结果 |
|---|---|
| Node | v22.22.2 |
| 包管理 | `corepack pnpm`（PATH 上无独立 pnpm） |
| 前端依赖 | **只有** `vue 3.5.44` / `vue-router 4.6.4` / `pinia 3.0.4`；**无** UI 框架、无 Tailwind、无 GSAP、无 Three.js |
| 构建 | Vite 7.3.7；`vue-tsc --noEmit` 通过 |
| 后端 | Spring Boot JAR，`/api/health` = `{status:UP,database:UP}` |
| 数据库 | MySQL 8.0.44（本轮在 `_data/mysql-ui` 起独立实例，端口 3306，17 个迁移 + 演示数据） |
| 浏览器 | Playwright + 系统 Edge（`channel: msedge`） |
| 既有测试 | e2e 18 个 spec / 80 项；后端 IT 基线 352 项（历史记录，本轮未重跑全量 IT） |

**结论**：这是一个"自研组件 + 手写 CSS"的前端。改造必须自建设计系统，不能靠换主题包。

---

## 2. 路由与页面清单（改造范围）

| 路由 | 页面 | 权限 | 行数（改造前） |
|---|---|---|---|
| `/login` | 登录 | 匿名 | 187 |
| `/` | 运营总览 | `order:read` | 518 |
| `/orders` | 维修工单 | `order:read` | 359 |
| `/orders/:id` | 工单详情（10 个分区） | `order:read` | 878 |
| `/parts` | 配件库存 | `part:read` | 228 |
| `/customers` | 客户档案 | `customer:read` | 148 |
| `/devices` | 设备档案 | `device:read` | 169 |
| `/knowledge` | 知识库 | `kb:read` | 462 |
| `/knowledge/:id` | 知识文档 | `kb:read` | 142 |
| `/assistant-stats` | 助手调用统计 | `assistant:admin` | 208 |
| `/system` | 系统管理 | `sys:config:read` | 155 |
| `/system/users` | 员工账户 | `sys:user:read` | 609 |
| `/system/roles` | 角色与权限 | `sys:role:read` | 527 |
| `/system/branches` | 网点管理 | `sys:branch:read` | 461 |
| `/system/audit` | 操作审计 | `sys:audit:read` | 269 |
| `/system/config` | 系统配置 | `sys:config:read` | 614 |
| `/403`、`*` | 无权限 / 404 | 登录 | 46 + 62 |

页面/组件总量：**57 个 `.vue`，约 13,140 行**（views + components + layouts）。
共享 UI 组件 17 个、业务域组件 19 个、布局 1 个（`AppShell`）。

---

## 3. 改造前的主要问题（逐条有据）

### P1 · 视觉语言过时且不统一

- 侧边栏 240px、顶栏 56px、页面最大宽度 1440px、卡片圆角 12px、输入框圆角 6px，但**页面内大量局部样式各自定义控件**：
  `.control` 在 4 个文件里各写一遍（高度 34px / 圆角 6px / focus 阴影各不相同）。
- 令牌文件只有 150 行，缺少 z-index 之外的布局/动效/描边层级；`--duration-*` 只有 3 档。

### P2 · 基础排版失控

- 页面标题 28px，但详情页标题、卡片标题、表格标题之间没有稳定比例；`PageHeader` 的 eyebrow 与描述间距靠 `margin-top` 手调。
- 表格行高 48px、卡片间距 20px、页面内边距 24px 混用；表单字段间距由各页面 `gap` 决定。
- **依据**：改造前 `orders-1440x900.png` 中筛选区与表格之间 24px，而表格与分页之间 0（分页贴在表内）；同一页三种圆角。

### P3 · 登录页缺乏产品感

- 左文右表单的常规布局，右侧 40% 是纯白留白；没有任何产品视觉主体。
- 背景只有 32px 网格 + 径向遮罩；动效为零。
- **依据**：`before/login-1440x900.png`。

### P4 · Dashboard 信息密度失衡

- 首屏只有三列调度卡（每列 1~4 条），大量空白；6 个 KPI 是一条 76px 的窄带，数字 20px，不构成视觉锚点。
- 状态分布用 10px 圆角条，颜色语义依赖色块；右侧卡片高度不齐。
- **依据**：`before/dashboard-1440x900.png`。

### P5 · 组件只有静态样式，没有交互状态

- `AppButton` 只有 hover/active 背景色，没有 loading 之外的按压反馈、没有 focus-visible 统一环（依赖浏览器默认）。
- `DataTable` 没有空/错/载三态的视觉分层（骨架与真实行高不一致时会跳）。
- 无 Toast 的进入/退出编排（只有 180ms 淡入）。
- 无 Command Palette、无 Tooltip/Popover 组件、无 Skeleton 的统一语法。

### P6 · 动效体系缺失

- 全站只有 `transition: background-color 180ms` 级别的反馈；页面切换是硬切。
- 没有滚动揭示、没有 stagger、没有镜头语言；`prefers-reduced-motion` 只有一条全局 `duration: 0.01ms`。
- 没有 GSAP/Three.js 依赖，动效无法编排。

### P7 · 设备展示是 2D 示意图，无法支撑"结构诊断"

- 只有 `DeviceDiagram.vue`（SVG 热点，375 行）+ 两张通用结构图（手机正/内、笔记本正/内）。
- 平板、手表没有结构图；部件点击只能检索知识，无法表达"拆解顺序/空间关系"。
- **机会**：`device-graph/catalog.ts` 已给出稳定的 `componentId` 契约（display/battery/mainboard…），可直接作为 3D 部件的业务主键。

### P8 · 硬编码与重复

- `.vue` 中 66 处十六进制色值；12 处硬编码 `height: 3x px`；`refresh-time` 的样式在两个文件里重复定义。
- 输入框在 `LoginView`、`DeliverDialog` 各写一套 `.input`，其余页面裸用未定义样式的 `.input`/`.control`。

### P9 · 响应式是"整体缩小"

- 断点只有 1024/900/720/640；1024 以下侧边栏直接抽屉化，但内容区仍按桌面栅格排，表格横向溢出依赖滚动。
- 移动端登录页直接隐藏品牌区，没有任何替代信息。

### P10 · 可访问性基线尚可，但有真实缺陷

- 已有 skip-link、focus-visible、语义化表格、tab 键盘漫游。
- 但：`index.html` 与布局各有一个 skip-link（重复）；skip-link 用 `top` 过渡，首次 Tab 时会被判为不可见；部分弹窗焦点归还依赖 `setTimeout(0)`。

---

## 4. 不能动的东西（本轮硬约束）

1. `POST /api/orders/{id}/actions` 的错误语义（`ADR-0052`）：非法迁移真实 HTTP 400 + `allowedActions[]`；业务前置 200 + code。
2. 十态/八态状态机与四类流转白名单；前端只按状态渲染，不新增"看起来能点"的入口。
3. 逻辑删除 `deleted_at` + `active_flag` 生成列的唯一键定式（`ADR-0038`）。
4. 令牌只存 `sessionStorage`；401/403 必须是真实 HTTP 状态。
5. e2e 依赖的可访问名与 id：`#login-username`、`#login-password`、`heading 运营总览`、`heading 待处理调度`、`.stat__value`、`.dispatch__*`、tab 名称、按钮名称。
6. 所有既有页面入口与权限过滤（菜单从路由表派生）。

---

## 5. 改造策略（一句话）

> 先用**令牌 + 全局组件皮肤 + 共享组件重写**把 57 个页面的"平均观感"抬起来，
> 再对**登录 / Dashboard / 工单详情设备分区 / 设备档案**做结构性重做，
> 最后用 **Three.js 设备拆解**把"设备"从图片变成可交互对象。

对应落地见：`MOTION-SYSTEM.md`、`FINAL-REPORT.md`。
