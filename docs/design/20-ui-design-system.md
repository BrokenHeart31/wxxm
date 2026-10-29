# P3 UI 设计系统规范

> 状态：**已落地**（令牌、组件、页面与验收证据见 `docs/test/2026-10-29-p3-frontend.md`）。
> 适用代码：`frontend/src/styles/tokens.css`、`frontend/src/components/**`、`frontend/src/layouts/AppShell.vue`。
> 与本文不一致的实现视为缺陷；计划中项必须显式标记"未实现"。

---

## 1. 产品定位、设计原则、视觉关键词

### 1.1 产品定位

**数码设备售后维修与质保追溯平台**（代号 `wxxm`）。使用者是客服、技师、仓管、质检、服务经理；核心任务不是"看报表"，而是**在合法状态下推进工单、核对库存、交付并留下可追溯证据**。因此界面优先服务"判断下一步该做什么"，而不是装饰。

### 1.2 五条设计原则

| # | 原则 | 具体做法 | 反面 |
|---|---|---|---|
| 1 | **状态先行** | 每个页面第一眼能回答"这单现在在哪、下一步谁能做"；状态徽标 + 文字 + 进度条三处一致 | 只靠颜色区分状态 |
| 2 | **数据密度优先** | 桌面端表格行高 48px、页边距 24–32px；统计卡不做巨型留白 | 大卡片挤压有效数据 |
| 3 | **证据可追溯** | 每个动作都有确认、错误码、requestId、操作人；不伪造成功 | Toast 写"已成功"但接口失败 |
| 4 | **克制表达** | 深青主色 + 灰阶 + 语义色；不使用渐变堆叠、玻璃拟态、无意义 3D | 为"现代"堆效果 |
| 5 | **边界诚实** | 没有 API 的模块显示"未开放"并注明任务号；不生成假数据 | 灰按钮假装能点 |

### 1.3 视觉关键词

**精密（precision）· 克制（restraint）· 可追溯（traceability）· 工作台（workbench）**

参考方向：Linear 的层级克制、Vercel 的中性底色、shadcn-vue 的组件一致性、Luma 的排版节奏；**不复制品牌、插图或页面结构**。业务辨识度来自"仪器指示灯"式的深青主色、状态进度轨、时间线证据链，而不是装饰图案。

---

## 2. 信息架构、导航分组、路由与页面关系

> 完整 IA 与 API 映射见 `docs/design/21-ui-information-architecture.md`。本节只给骨架。

```
登录 /login
└─ AppShell（侧边栏 + 顶栏 + 面包屑 + 内容区）
   ├─ 运营   运营总览        /
   ├─ 业务   维修工单        /orders
   │         └─ 工单详情    /orders/:id（隐藏导航）
   ├─ 业务   配件库存        /parts
   ├─ 业务   客户档案        /customers
   ├─ 业务   设备档案        /devices
   ├─ 知识   知识助手        /knowledge（规划中，显式未开放）
   ├─ 系统   系统管理        /system（规划中，显式未开放）
   ├─ 错误   无权限          /403
   └─ 兜底   页面不存在      /:pathMatch(.*)*（最后注册）
```

- 路由表是**显式注册表**（`frontend/src/router/routes.ts`），侧边栏菜单从同一数组派生；禁止 `import.meta.glob` 自动扫描。
- 每个业务路由声明 `meta.perms`；路由守卫按"任一权限满足"判定，失败跳 `/403`，不是空白页/404。
- `catch-all` 永远最后注册；动态路由不存在"刷新 404"问题（本项目无动态 addRoute）。

---

## 3. 设计令牌

所有令牌定义在 `src/styles/tokens.css`；**组件禁止硬编码色值和间距**（lint/评审检查）。

### 3.1 色彩

| 组 | 令牌 | 值 | 用途 |
|---|---|---|---|
| 底色 | `--color-bg` | `#f5f7f8` | 页面底色 |
| 表面 | `--color-surface` | `#ffffff` | 卡片/表格 |
| 下沉 | `--color-surface-sunken` | `#f2f5f6` | 表头、只读框 |
| 边框 | `--color-border` / `--color-border-strong` | `#e2e8ea` / `#c7d2d6` | 分隔/输入框 |
| 正文 | `--color-text` | `#10201e` | 主文字 |
| 次要 | `--color-text-secondary` | `#47585c` | 说明 |
| 三级 | `--color-text-tertiary` | `#5f7075` | 时间/提示（AA 达标） |
| 主色 | `--color-primary` | `#0b6b5f` | 主按钮、当前态 |
| 主色悬停 | `--color-primary-hover` | `#08584e` | hover |
| 主色浅 | `--color-primary-soft` | `#e3f2ef` | 选中/当前徽标 |
| 侧栏 | `--sidebar-bg` | `#0d1b1a` | 深色工作区 |
| 侧栏辅助 | `--sidebar-text-strong` / `--sidebar-user-text` / `--sidebar-lead-text` / `--sidebar-point-text` | `#f4fbf9` / `#e8f2f0` / `#b9cbc7` / `#d5e5e1` | 品牌/用户/登录页正文 |
| 遮罩 | `--overlay-backdrop` / `--overlay-backdrop-strong` | `rgba(11,26,24,.40)` / `.45` | Modal/Drawer 背景 |
| 登录网格 | `--login-grid-line` | `rgba(95,208,189,.06)` | 仅登录页背景网格 |

### 3.2 语义状态色

状态色统一"浅底 + 同色边框 + 深色文字"三件套；**禁止只用色点表达状态**。

| 语义 | 文字色 | 浅底 | 边框 |
|---|---|---|---|
| success | `#0a7a4a` | `#e6f5ec` | `#b7e2c8` |
| warning | `#a15c00` | `#fdf3e2` | `#f0d19b` |
| danger | `#b42318` | `#fdecea` | `#f3b8b2` |
| info | `#175cd3` | `#e9f0fc` | `#bcd0f5` |
| neutral | `#475467` | `#f0f2f5` | `#d8dee6` |

工单八态映射（`src/utils/orderStatus.ts`）：

| 状态 | 中文 | tone | 说明 |
|---|---|---|---|
| 10 | 已受理 | neutral | 等待技师接单 |
| 20 | 诊断中 | info | 技师检测 |
| 30 | 待客户确认 | warning | 报价已发 |
| 40 | 维修中 | primary | 报价已确认 |
| 50 | 待质检 | info | 维修完成 |
| 60 | 待交付 | success | 质检通过/NFF |
| 70 | 已交付 | success | 终态 |
| 80 | 已取消 | neutral | 终态 |

### 3.3 对比度（实测，WCAG 2.1）

| 前景 / 背景 | 比值 | 判定 |
|---|---:|---|
| 正文 `#10201e` / 表面 `#ffffff` | 16.84:1 | AAA |
| 次要 `#47585c` / 表面 | 7.45:1 | AAA |
| 三级 `#5f7075` / 表面 | 5.17:1 | AA |
| 三级 `#5f7075` / 页面底 `#f5f7f8` | 4.81:1 | AA |
| 白字 / 主色 `#0b6b5f` | 6.40:1 | AA |
| 主色字 / 主色浅底 | 5.55:1 | AA |
| success 字 / success 底 | 4.78:1 | AA |
| warning 字 / warning 底 | 4.72:1 | AA |
| danger 字 / danger 底 | 5.75:1 | AA |
| info 字 / info 底 | 5.23:1 | AA |
| 侧栏正文 / 侧栏底 | 11.81:1 | AAA |
| 侧栏弱化 / 侧栏底 | 6.78:1 | AAA |

规则：**正文 ≥ 4.5:1，大字号（≥ 18.66px 粗体或 24px）≥ 3:1**。图表颜色只作辅助，图例/数值必须带文字。

### 3.4 字体与字号

| 令牌 | 值 | 用途 |
|---|---|---|
| `--font-sans` | Inter / SF Pro / Segoe UI / PingFang SC / Microsoft YaHei | 全部中文与 UI |
| `--font-mono` | JetBrains Mono / Cascadia Code / Consolas | 单号、哈希、金额、时间 |
| `--text-xs` | 12px | 辅助信息、表头、时间 |
| `--text-sm` | 13px | 表格正文、按钮 |
| `--text-base` | 14px | 页面正文 |
| `--text-md` | 16px | 卡片标题 |
| `--text-lg` | 18px | 弹窗标题 |
| `--text-xl` | 22px | 页面标题（紧凑） |
| `--text-2xl` | 28px | 页面 H1 |
| `--text-display` | 34px | 登录页标题 |

行高：`tight 1.25 / snug 1.4 / normal 1.6`。金额与工单号使用 `font-variant-numeric: tabular-nums`。

### 3.5 间距、圆角、边框、阴影、层级、动效

| 类别 | 令牌 | 值 |
|---|---|---|
| 间距 | `--space-1..11` | 4 / 6 / 8 / 12 / 16 / 20 / 24 / 32 / 40 / 48 / 64 px（4px 网格） |
| 圆角 | `--radius-xs..xl` | 4 / 6 / 8 / 12 / 16 px；`pill=999px` |
| 边框 | `--border-width` | 1px；`--border-default` / `--border-strong` |
| 阴影 | `--shadow-xs..lg` | 仅浮层使用 md/lg；数据卡片用 xs |
| 层级 | `--z-sticky` 20 / header 30 / drawer 40 / modal 50 / toast 60 |
| 动效 | `--duration-fast/base/slow` | 120 / 180 / 260 ms；`--ease-standard = cubic-bezier(0.2,0,0,1)` |

动效只用于：抽屉滑入、Toast 进出、骨架屏微光、进度条宽度。**≤ 450ms**，并在 `prefers-reduced-motion: reduce` 下关闭。

---

## 4. 主色、辅助色、语义状态色、图表色

- **主色深青** `#0b6b5f`：主按钮、当前步骤、链接、侧栏强调线。
- **辅助蓝** `#1f5fa8`：信息/诊断/次要图表系列，不与主色争夺主动作。
- **语义色**：见 §3.2；成功/失败/警告必须有文字。
- **图表色顺序**：`chart-1 #0b6b5f` → `chart-2 #1f5fa8` → `chart-3 #a15c00` → `chart-4 #6d5bd0` → `chart-5 #0a7a4a` → `chart-6 #98a2b3`；图例必须给"名称 + 数值 + 单位"。
- 禁止：纯红绿对立、仅靠颜色的通过/不通过、无单位坐标轴。

---

## 5. 组件清单（实现状态）

### 5.1 基础控件（已实现）

| 组件 | 路径 | 说明 |
|---|---|---|
| `AppIcon` | `components/ui/AppIcon.vue` | 内联 stroke 图标；`aria-hidden`，必须与文字同用 |
| `AppButton` | `components/ui/AppButton.vue` | primary / secondary / ghost / danger / link；sm/md；loading/block |
| `FormField` | `components/ui/FormField.vue` | label / required / hint / error（`role=alert`） |
| `StatusBadge` | `components/ui/StatusBadge.vue` | 色点 + 文字 + 语义浅底 |
| `PageHeader` | `components/ui/PageHeader.vue` | eyebrow / H1 / 描述 / 动作区 |
| `StatCard` | `components/ui/StatCard.vue` | 指标值 + 口径提示 + 左侧语义线 |
| `FilterBar` | `components/ui/FilterBar.vue` | `role=search`，Enter 提交 |
| `PaginationBar` | `components/ui/PaginationBar.vue` | 页码/每页条数/总数 |
| `DataTable` | `components/ui/DataTable.vue` | 表头、滚动容器、加载/空/错误四态 |
| `LoadingState` | `components/ui/LoadingState.vue` | 表格/卡片/详情三种骨架 |
| `EmptyState` | `components/ui/EmptyState.vue` | 空数据（不是错误） |
| `ErrorState` | `components/ui/ErrorState.vue` | 错误 + 重试 |
| `AppModal` | `components/ui/AppModal.vue` | `role=dialog`、焦点陷阱、ESC、滚动锁 |
| `AppDrawer` | `components/ui/AppDrawer.vue` | 右侧抽屉、焦点陷阱、ESC、滚动锁 |
| `ConfirmDialog` | `components/ui/ConfirmDialog.vue` | 危险操作二次确认 |
| `ToastHost` | `components/ui/ToastHost.vue` | `aria-live=polite`、自动消失、可手动关闭 |
| `BarChart` | `components/ui/BarChart.vue` | 水平条形图；每个值有文字、`role=img` 摘要 |

### 5.2 业务组件（已实现）

| 组件 | 路径 | 说明 |
|---|---|---|
| `OrderStatusStepper` | `components/domain/OrderStatusStepper.vue` | 八态进度轨；80 单独显示"已取消" |
| `TimelineList` | `components/domain/TimelineList.vue` | 只追加流水；事件类型色 + 原因 + 操作人 + requestId |
| `OrderActionDrawer` | `components/domain/OrderActionDrawer.vue` | 按 `allowedActions` 渲染；payload 白名单 + 校验 + 错误分支 |
| `AppShell` | `layouts/AppShell.vue` | 侧栏/顶栏/面包屑/移动端抽屉导航 |

### 5.3 计划中（未实现，禁止在文档里说成已实现）

| 组件 | 计划 | 阻塞原因 |
|---|---|---|
| 质检提交表单 | T-P302 | 详情未返回 `qcCheckId`，无法安全提交 `POST /qc` 后的动作 |
| 交付表单 | T-P302 | 无附件列表/签名上传 UI，`signatureAttachmentId` 无法取得 |
| 库存流水表 | T-P302 | 后端无 `GET /parts/{id}/txns` 端点（契约也未定义） |
| 知识助手面板 | P4 | `knowledge_*` 接口未实现 |
| 用户/角色管理 | 未排期 | 无用户管理端点 |

---

## 6. 交互规范

### 6.1 按钮

- 高度：sm 28px / md 36px；圆角 6px；主按钮深青底白字；危险按钮仅用于不可逆动作。
- 加载中：按钮内 spinner + `aria-busy=true` + 禁用；**不改变按钮宽度**（避免布局跳动）。
- 同一区域最多一个 primary；次级动作用 secondary/ghost。
- 危险操作（拒修、撤单、回退、签发）必须经 `ConfirmDialog` 二次确认。

### 6.2 输入框与校验

- 输入框高 34–38px，边框 `--color-border-strong`；focus 时主色边框 + 3px 浅色光环。
- 错误显示在字段下方（`role=alert`），同时给字段加错误边框；**禁止只用 Toast 报字段错误**。
- 数字/金额：后端金额为字符串，前端不转 float；ID 输入必须正整数，提交前校验。
- 表单提交按钮在请求中禁用，防重复提交；失败后保留已填内容。

### 6.3 表格

- 表头 sticky（滚动容器内），12px、`--color-text-tertiary`、字重 600。
- 行高 48px；hover 浅底；首列用 `<th scope="row">`。
- 长文本：工单号/SN 用 mono，列内换行；表格容器横向滚动，页面不横向滚动。
- 行操作放最右列；整行可点只用于"进入详情"，不用于危险动作。
- 空表显示 `EmptyState`（带"清除筛选"），不是空白区域。

### 6.4 筛选与分页

- 筛选项变化不自动请求；点"查询"或按 Enter 才请求（避免每敲一个字打一次库）。
- 状态多选用 `aria-pressed` 的 chip；"全部"清除全部状态。
- 筛选条件同步到 URL query（`status/orderNo/deviceSn/createdFrom/createdTo/page/size`），可分享/刷新保持。
- 分页统一 `current/size`；size ∈ {10,20,50}；翻页保留筛选。

### 6.5 弹窗与抽屉

- Modal：`role=dialog` + `aria-modal=true` + 标题 id 关联；打开时焦点进入第一个可聚焦元素；Tab 循环；ESC 关闭；关闭后焦点回到触发元素。
- Drawer：右侧滑入，内容可滚动；同样焦点陷阱/ESC/滚动锁。
- 嵌套（抽屉里开确认框）：滚动锁用引用计数，最后一个关闭才恢复页面滚动。
- 点击遮罩关闭可禁用（提交中不可关闭）。

### 6.6 时间线

- 固定 `operated_at ASC, id ASC`；不提供前端排序。
- 每条：动作中文名 + 事件类型（正向/退回/回退/异常/字段变更）+ 时间 + from→to + 原因 + 操作人 + requestId。
- 原因用浅底引用块；不截断关键原因（长文本换行）。

### 6.7 状态标签

- 必须"文字 + 颜色 + 形状/点"三重编码；色盲用户可读。
- 八态文案与后端 `OrderStatus.displayName` 一致；不得前端自造状态。
- 终态（70/80）不显示"下一步"动作；`allowedActions` 为空即不渲染按钮。

### 6.8 Toast 与反馈

- 成功：绿色，5.2s 自动消失；失败：红色，可手动关闭；同一操作不重复弹多条。
- 业务失败（HTTP 200 + code≠0）按 `code` 与文案提示；**不得**显示"操作成功"。
- 409/4106：提示"订单已被修改"，提供刷新详情；422：提示请求构造缺陷，不重试。
- 网络异常：提示检查连接 + 重试；不把网络错误显示成"无权限"。

### 6.9 确认危险操作

| 动作 | 确认文案要点 | 二次确认 |
|---|---|---|
| 回退 `ROLLBACK_STEP` | 可能作废报价/释放预留；原因必填 | 是 |
| 拒修 `REFUSE_REPAIR` | 进入终态，检测费规则 | 是 |
| 撤单 `CANCEL_EARLY` | 不可恢复；原因码必填 | 是 + `secondConfirm` |
| 确认报价 `CONFIRM_QUOTE` | 客户已同意、报价冻结 | 是 |
| 签发报告 | 内容冻结、只能新版本更正 | 是 |

---

## 7. 状态设计（加载 / 空 / 错误 / 无权限 / 网络 / 重复提交）

| 状态 | 组件/文案 | 规则 |
|---|---|---|
| 加载 | 骨架屏（表格/卡片/详情），`role=status` | 不用全屏 spinner；保留页面结构 |
| 空数据 | `EmptyState` + 清除筛选/新建入口（若可用） | "没有数据" ≠ "加载失败" |
| 错误 | `ErrorState` + 重试；保留 HTTP/code 语义 | 不吞异常、不显示假数据 |
| 无权限 | `/403` 或页面内 `EmptyState icon=shield` | 必须与"空数据"区分；文案说明后端授权 |
| 网络异常 | `NetworkError` 文案 + 重试 | 与业务拒绝分开 |
| 重复提交 | 按钮 loading + 禁用；幂等键每次请求新生成 | 不因双击产生第二条流水 |
| 版本冲突 | 409/4106 提示 + 刷新详情 | 不自动重试写操作 |
| 幂等处理中 | 409/4202 + Retry-After | 退避重试，不刷新版本 |

---

## 8. 响应式、键盘、可访问性、长文本

### 8.1 响应式

| 断点 | 布局 |
|---|---|
| ≥ 1280px | 侧栏 240px；指标 6 列；详情 1.4fr + 0.8fr |
| 1024–1279px | 指标 3 列；详情单列 |
| ≤ 1024px | 侧栏离屏抽屉（汉堡按钮）；内容全宽 |
| ≤ 720px | 指标 2 列；页边距 16px；表格横向滚动；筛选纵向堆叠 |

### 8.2 键盘

- 所有交互元素可 Tab 到达；`focus-visible` 2px 主色环 + 2px offset。
- Modal/Drawer：焦点陷阱、ESC 关闭、关闭后焦点归还。
- 表格行本身不是焦点目标；操作链接/按钮可聚焦。
- 侧栏折叠按钮有 `aria-expanded`；移动端菜单有 `aria-expanded`。
- 登录页提供"跳到主要内容" skip link（全局 `index.html`）。

### 8.3 可访问性

- 图标 `aria-hidden`，必须配文字标签；纯图标按钮必须有 `aria-label`。
- 状态不只靠颜色；图表有 `role=img` 的文字摘要；表格有 `caption`（视觉隐藏）。
- 弹窗标题/描述通过 `aria-labelledby`/`aria-describedby` 关联。
- 表单错误 `role=alert`；Toast 区域 `aria-live=polite`。
- 报告正文在 `sandbox=""` 的 iframe 中渲染，**不 v-html 注入主文档**。

### 8.4 长文本

- 工单号/SN/哈希：mono + `overflow-wrap:anywhere`；哈希可 `title` 查看全文。
- 故障描述/原因：`white-space: pre-line` 或正常换行；不强制单行省略。
- 表格列设最小/最大宽度；超长内容换行而不是撑破页面。

---

## 9. 页面与真实 API 映射、能力边界

| 页面/动作 | API | 状态 |
|---|---|---|
| 登录 | `POST /api/auth/login` | 已接入 |
| 会话恢复 | `GET /api/auth/me` | 已接入（实时权限） |
| 401 续期 | `POST /api/auth/refresh` | 已接入（单飞锁 + 重放） |
| 登出 | `POST /api/auth/logout` | 已接入 |
| 运营总览 | `GET /api/orders`（按状态取 total）、`GET /api/parts`、`GET /api/parts/{id}/stock` | 已接入；**无** `/stat/overview` 聚合端点 |
| 工单列表 | `GET /api/orders` | 已接入（状态/单号/SN/时间/分页） |
| 工单详情 | `GET /api/orders/{id}` | 已接入 |
| 时间线 | `GET /api/orders/{id}/timeline` | 已接入 |
| 报价版本 | `GET /api/orders/{id}/quotes` | 已接入（只读） |
| 状态动作 | `POST /api/orders/{id}/actions` | 已接入；仅提交前端能安全构造 payload 的动作 |
| 报告查看 | `GET /api/reports/{id}/content` | 已接入（sandbox iframe） |
| 报告签发 | `POST /api/orders/{id}/reports/{vid}/issue` | 已接入（确认弹窗） |
| 配件库存 | `GET /api/parts`、`GET /api/parts/{id}/stock` | 已接入 |
| 客户/设备 | `GET /api/customers`、`GET /api/devices` | 已接入（只读） |
| 知识助手 / 系统管理 | 无 | 规划中，页面显示"未开放" |

**动作开放边界**（详情页）：

| 动作 | 页面 | 原因 |
|---|---|---|
| START_DIAGNOSIS / SUBMIT_DIAGNOSIS / CONFIRM_QUOTE / COMPLETE_REPAIR / ROLLBACK_STEP / REQUEST_MORE_DIAGNOSIS / REFUSE_REPAIR / CANCEL_EARLY / CANCEL_DIAGNOSING | 开放 | payload 可从详情安全取得 |
| PASS_QC / QC_RETURN | 未开放 | 详情未返回 `qcCheckId` |
| DELIVER | 未开放 | 无签名附件 id 的可读来源 |
| NFF_CLOSE | 未开放 | 无审批记录查询接口，不能安全取得 `approvalId` |

未开放动作在页面显式列出原因，**不渲染可点击按钮**；后续任务见 `docs/design/21-ui-information-architecture.md §5`。
