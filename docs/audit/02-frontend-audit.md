# 前端工程审计报告（Vue3 + TS + Vite + Element Plus）

> 审计对象：`D:/wxxm/_reference/lims/frontend`（只读，未做任何修改、未执行任何 npm 脚本）
> 代码规模：58 个 `.vue` / 33 个 `.ts` / 4 个 `.css`，`src` 合计约 28,052 行
> 审计方式：静态阅读 + 行号引用；本机无 JDK/Maven/MySQL，未运行后端，未重新执行构建
>
> **判定口径**
> - 【已核实-代码】：已直接读到该文件该行，结论由代码本身决定
> - 【文档记载-未复验】：仓库内 `docs/`、`STATUS.md`、`DECISIONS.md` 有明确记载，本次未重跑命令
> - 【架构推断】：由代码结构推断出的结论，未逐点动态验证
> - 【待确认】：证据不足以定论，需要跑起来才能确认

---

## 0. 总体印象

这是一个**工程化程度明显高于常见"后台模板二开"项目**的前端：

| 维度 | 结论 | 依据 |
|---|---|---|
| 架构骨架 | 动态路由 + 菜单同源，做得比多数脚手架干净 | `router/dynamicRoutes.ts:185-227` |
| 样式体系 | 设计令牌落地彻底，`.vue` 内几乎零硬编码色值 | 全仓 `.vue` 中 6 位 hex 仅 4 处（2 处为 JS fallback，2 处为注释） |
| 请求层 | 401 静默续期有单飞锁、防重放死循环、防递归 | `utils/request.ts:78-140` |
| 类型化 | `strict: true` + 全仓几乎无 `any` | `tsconfig.json:18-21`；`grep` 仅命中 1 处注释 |
| 测试 | **前端零测试**（无 vitest/Jest、`package.json` 无 test 脚本） | `package.json:7-14` |
| 体积 | 未做依赖级分包，Element Plus 全量引入，主包 1.27 MB / gzip 412 KB | 【文档记载-未复验】`STATUS.md:30` |

一句话结论：**机制层值得整体复用，工程配置层需要重做（构建分包、按需引入、测试）。**

---

## 1. 启动与工程化

### 1.1 npm scripts（`frontend/package.json:7-14`）

```json
"dev": "vite",
"build": "vue-tsc --noEmit && vite build",
"preview": "vite preview",
"typecheck": "vue-tsc --noEmit",
"lint": "eslint .",
"lint:fix": "eslint . --fix"
```

- 【已核实-代码】`build` 把类型检查前置为构建门禁（`vue-tsc --noEmit &&`），这是一个**有效约束**：类型错就无法出包。很多项目只把 `vue-tsc` 放在 CI 里，容易被绕过。
- 【已核实-代码】**没有 `test` 脚本**，且 `devDependencies` 中无任何测试框架（`package.json:24-36`）。整个前端 0 自动化测试。
- 【已核实-代码】依赖只有 7 个运行时包（`@element-plus/icons-vue` / `axios` / `echarts` / `element-plus` / `pinia` / `vue` / `vue-router`），无 lodash / dayjs / unplugin 系列 —— 依赖面极窄，可迁移性好。

### 1.2 `vite.config.ts`（全 34 行）

| 关注点 | 实际情况 | 行号 |
|---|---|---|
| 别名 | `@` → `./src`，用 `fileURLToPath(new URL(...))`（ESM 安全写法） | `:8-12` |
| 代理 | 仅 `/api` → `http://localhost:8080`，`changeOrigin: true` | `:13-22` |
| 分包策略 | **无 `build.rollupOptions.manualChunks`**，唯一的分包手段是路由级 `() => import()` 懒加载 | `:23-33` |
| sourcemap | `false`（生产关闭） | `:25` |
| outDir | `process.env.LIMS_BUILD_OUTDIR || \`dist-${Date.now()}\`` | `:32` |

【已核实-代码】`outDir` 用时间戳是**沙箱环境妥协**，注释写得很直白（`:26-31`）：构建前 `emptyDir` 触发批量删除守卫。这是环境适配债务，**新项目不应继承**（应恢复固定 `dist`）。副作用：`ls dist/assets` 这类验证脚本全部失效。

【已核实-代码】`changeOrigin` 拼写为 `changeOrigin`（正确键名就是 `changeOrigin`，非 `changeOrigin: true` 笔误）——此项无误，可放心复用。

### 1.3 TypeScript（`tsconfig.json`）

- 【已核实-代码】`strict: true` + `noUnusedLocals` + `noUnusedParameters` + `noFallthroughCasesInSwitch`（`:18-21`），比 Vite 默认模板严。
- 【已核实-代码】`moduleResolution: "bundler"` + `allowImportingTsExtensions`（`:10-11`），但**全仓未使用 `.ts` 后缀导入** —— 该开关属于冗余授权（低危）。
- 【已核实-代码】`types: ["element-plus/global"]`（`:30`）：换来模板里 `<el-button>` 的全局类型提示。代价是 Element Plus 类型被强制加载，与"未来去 EP"目标相冲突（见 §11.6）。
- 【已核实-代码】`baseUrl` + `paths` 手写了一份与 Vite `alias` 平行的映射（`:24-27`）—— 两处必须同时改，属"双源配置"，是常见漂移点（低危，但新项目建议用 `vite-tsconfig-paths`）。

### 1.4 ESLint（`eslint.config.js`，ESLint 9 flat config）

- 【已核实-代码】`tseslint.config(...)` 组合 + `vue-eslint-parser` 双层解析（`:9-32`），Vue SFC 的 `<script>` 交给 TS parser，配置正确。
- 【已核实-代码】`'no-console': ['warn', { allow: ['warn','error'] }]`（`:44`）；实际全仓仅 1 处 `console.warn`（`router/dynamicRoutes.ts:218`，且是刻意的 fail-loud）。**这条规则被执行得很干净**。
- 【已核实-代码】`'@typescript-eslint/no-unused-vars': 'off'`（`:48`），理由注释为"交由 tsconfig `noUnusedLocals` 管控"。合理，但要注意 `noUnusedLocals` 对模板内变量不生效，边界略窄。

### 1.5 入口 `src/main.ts`（37 行）

```
:11-13  import './styles/tokens.css' → './styles/base.css' → './styles/element-override.css'
:20     document.documentElement.classList.add('dark')
:26     app.use(ElementPlus, { locale: zhCn })
:32-34  for (const [key, component] of Object.entries(ElementPlusIconsVue)) app.component(key, ...)
```

- 【已核实-代码】样式导入顺序带硬约束注释（`:9-10`）：令牌 → 基础 → 组件覆盖。这是**必须保留的约定**，顺序颠倒会让 EP 覆盖失效。
- 【已核实-代码】`document.documentElement.classList.add('dark')` 在 `createApp` 前执行 —— 避免首帧闪白，正确做法。
- 【已核实-代码】**`ElementPlus` 全量注册 + 图标全量注册**（`:26`、`:32-34`）。这与 `layout/MainLayout.vue:63-67` 的注释形成**明确自相矛盾**：那里论证"动态取图标会把 400+ 图标拉进产物、Vite 无法 tree-shake"，但 `main.ts` 已经把它们全部注册了。这是主包 1.27 MB 的主因之一（记入 §11.1）。

### 1.6 环境变量（`.env.development` / `.env.production`）

【已核实-代码】两个文件都把 `VITE_API_BASE_URL=/api`，差异只体现在注释（dev 走 Vite 代理 / prod 走 Nginx 同源反代）。**这是正确选择**：前端不感知后端主机名，换部署拓扑不改代码。

---

## 2. 布局与导航（`layouts/MainLayout.vue`，1640 行）

### 2.1 结构

```
.lims-shell (display:flex, height:100%, overflow:hidden)          :1033-1038
├── aside.shell-aside  flex:0 0 var(--lims-sidebar-w) (224px)     :1041-1052
│   ├── .brand（品牌区，渐变 mark + 渐变文字）                     :493-502
│   ├── nav.nav  ← v-for navMenus（两级，默认全展开）              :505-578
│   └── .aside-foot（折叠按钮）                                    :581-599
└── .shell-body (flex column)
    ├── header.shell-header  height:var(--lims-header-h) (64px)   :1256-1267
    │   ├── 左：AppBreadcrumb                                     :607
    │   └── 右：搜索⌘K / 待办铃铛 / 帮助 / 用户菜单                 :610-780
    ├── <router-view>（带 lims-fade 过渡）
    └── <AiFloatingAssistant />（唯一宿主，自身 Teleport 到 body） :1006
```

- 【已核实-代码】侧栏宽度 224px / 折叠 68px，顶栏 64px，内容 padding 24px，全部来自令牌 `--lims-sidebar-w` / `--lims-sidebar-w-collapsed` / `--lims-header-h` / `--lims-content-px`（`styles/tokens.css:280-283`）。
- 【已核实-代码】**侧栏不是 `el-menu`**：全仓 `grep el-menu` 零命中。导航是手写 `<button class="nav-item">` + `isActive(path)` 自行判活（`:133-136`、`:543-576`）。好处：完全受控、无 EP 内部样式对抗；代价：键盘导航（上下键）、`aria-current`、折叠态子菜单浮层都要自己实现（当前折叠态下子项直接 `v-show="!collapsed"` 隐藏，折叠后**无法访问二级菜单**，见 §11.3）。
- 【已核实-代码】`collapsed` 是 `ref(false)`（`:101`），**未持久化**（无 localStorage）——刷新即展开。属体验小瑕疵。
- 【已核实-代码】`expandedIds` 由 `watch(navMenus, ..., {immediate:true})` 默认全展开（`:107-118`），理由注释为"LIMS 菜单仅两级，默认全展开比反复点开更省事"。判断合理。

### 2.2 菜单数据来源

【已核实-代码】唯一来源是 `authStore.navMenus`（`:104`），而它由 `router/index.ts:133` 的 `authStore.setNavMenus(menuTree)` 在注册动态路由时回填。**菜单与路由同源，不是两份配置** —— 这是本项目最值得复用的设计之一（详见 §3）。

### 2.3 面包屑（`:156-182`）

【已核实-代码】`breadcrumbItems` computed：
1. 首项固定「工作台」→ 可点回 `/dashboard`；
2. `findMenuGroup(route.path)` 在菜单树里找所属顶层分组（`node.path` 前缀匹配或子节点匹配）；
3. 分组名与页面标题相同 / 等于「工作台」时不重复；
4. 末项不可点。

【已核实-代码】分组项**刻意不给链接**（`:152-153` 注释）：目录 path 多为不可路由的虚拟前缀，给了就是 404。这是"知道自己在什么数据上操作"的表现。

### 2.4 全局搜索 ⌘K（`:184-226`）

- 【已核实-代码】只在**已登记导航页**里检索（`searchablePages` 由 navMenus 摊平），按 title / path 做 `includes` 过滤；**不搜业务数据**（注释明示"不编造业务数据"）。
- 【已核实-代码】`window.addEventListener('keydown', handleSearchKey)` 写在 `<script setup>` 顶层（`:220`），**没有对应的 `removeEventListener`**（全文件 `grep removeEventListener` 零命中）。组件销毁后监听仍存活，HMR 或未来多布局切换会累积。记入 §11.2。

### 2.5 通知铃铛 = 真实待办聚合（`:228-370`）

【已核实-代码】这不是装饰性通知中心，而是**用既有分页接口的 `total` 汇总各域待办**：

```
todoSources: [{key,label,path,tone,load: () => Promise<number>}, ...]   :273-323
loadTodos(): Promise.allSettled(...)  // 403/网络失败跳过该项           :300-360 附近
零值不展示（count===0 直接不出现）                                      :注释 :241
todoBadge = todos.reduce(sum) → >99 显示 '99+'                          :361-365
```

三条设计约束写在注释里（`:238-243`）：① 权限容错（allSettled 逐项包）；② 零值不展示；③ 不做"已读"（待办是派生数据，存已读会与事实不符）。

【架构推断】这是**可直接复用的产品级模式**：把"通知"实现为"真实计数派生"，从根上消灭假数据。代价是打开铃铛会并发 6 个分页请求（每域一个），高延迟环境下需要合并接口——但按"不编造"原则，这个代价是值得的。

---

## 3. 动态路由（本项目最核心的机制）

### 3.1 三个文件的职责切分

| 文件 | 职责 | 行数 |
|---|---|---|
| `router/routeRegistry.ts` | **组件来源唯一真相**：`path → 组件 + title + permissions`，显式登记表 + 别名表 | 317 |
| `router/dynamicRoutes.ts` | **纯函数**：`menus[] + permissions[]` → `{routes, standaloneRoutes, menuTree, unresolved}` | 227 |
| `router/index.ts` | **副作用**：注册/清理路由、守卫、404 重排 | 214 |

【已核实-代码】三者边界非常清晰：`dynamicRoutes.ts` 不 import `router`，`index.ts` 不含业务判断，`routeRegistry.ts` 只有数据。这是可单测的结构（可惜实际没测）。

### 3.2 `routeRegistry.ts` 显式登记表（`:83-278`）

21 条登记，其中 2 条特殊（`standalone` / `autoRegister`）。完整清单：

| path | name | title | permissions | 特殊 |
|---|---|---|---|---|
| `/dashboard` | dashboard | 工作台 | —（登录即可） | |
| `/task` | supervise-task | 监抽任务 | — | |
| `/sample` | sample-register | 样品登记 | — | |
| `/item/decompose` | item-decompose | 项目分解 | `item:decompose` | |
| `/assign/index` | assign-index | 任务安排 | `assign:confirm` | |
| `/result/entry` | result-entry | 结果录入 | `result:entry` | |
| `/result/my-tasks` | result-my-tasks | 我的检验任务 | `result:entry` | |
| `/report/audit` | report-audit | 报告审核 | `report:audit` \| `report:sign` | |
| `/report/generate` | report-generate | 报告生成 | `report:generate` | |
| `/query/testing` | query-testing | 在检样品 | `query:testing` | |
| `/query/history` | query-history | 历史样品 | `query:history` | |
| `/query/lib` | query-library | 项目库查询 | `base:lib:list` | |
| `/query/analysis` | query-analysis | 质量分析 | `stat:view` | |
| `/base/product-lib` | base-product-lib | 项目标准库 | `base:lib:list` | |
| `/base/tester-method` | base-tester-method | 方法资质 | `base:tester-method:list` | |
| `/export/province` | export-province | 省平台上报 | `export:province` | |
| `/sys/user` | sys-user | 用户管理 | `sys:user:list` | |
| `/sys/role` | sys-role | 角色管理 | `sys:role:list` | |
| `/sys/menu` | sys-menu | 菜单管理 | `sys:menu:list` | |
| `/sys/dept` | sys-dept | 部门管理 | `sys:dept:list` | |
| `/ai/kb` | ai-kb | AI 助手 | `ai:kb:query` \| `ai:kb:import` | |
| `/ai/conversations` | ai-conversations | AI 会话审计 | `ai:log:view` | `navVisible:false` + `autoRegister:true` |
| `/report/print` | report-print | 报告打印 | `report:generate` \| `report:print` | `standalone:true` + `navVisible:false` |

- 【已核实-代码】表头那 30 行注释（`:1-35`）是**一份完整的设计说明书**：为什么不让 DB 存组件路径（3 条理由：构建期概念/无法 tree-shaking/安全上等于把代码执行入口交给数据）、为什么不用 `import.meta.glob`（4 条实测不一致：`/sample` 对应 `views/sample/index.vue`、`/assign/index` 保留 index 段、`/report/print` 要在布局之外、meta 拿不到）。
- 【已核实-代码】`PATH_ALIAS`（`:300-303`）只有 2 条：`/sample/register → /sample`、`/assign → /assign/index`。注释明确"别名表是兼容层，不是常态；优先改 DB"。**这个自我约束很重要**，否则别名表会腐化成第二套路由。
- 【已核实-代码】`normalizeMenuPath`（`:311-317`）先剥查询串和尾斜杠，再查别名，再校验是否在注册表内，**不在则返回 `null`** 而不是猜一个路径。
- 【已核实-代码】`autoRegister`（`:63-73`）解决了一个真实矛盾：`/ai/conversations` 在权限种子里只有按钮权限（`ai:log:view`）、没有目录/菜单节点，菜单驱动注册不到它，页面内跳转会 404。加一个 flag 让它"命中权限就注册"。

### 3.3 `buildNavigation` 如何"路由+菜单同源产出"（`dynamicRoutes.ts:185-227`）

```
buildNavigation(menus, permissions)
├─ ① for menu of menus: buildNode(...)            // 递归，产出 menuTree + routes + unresolved
├─ ② for entry of ROUTE_REGISTRY where standalone && canAccess → standaloneRoutes   // :199-204
├─ ③ for entry of ROUTE_REGISTRY where autoRegister && canAccess → routes           // :208-214
└─ ④ unresolved.length > 0 → console.warn(fail-loud)                                // :217-224
```

`buildNode` 的三种情况（`:99-177`）：

- **情况 A（叶子/伪叶子，path 命中注册表）**：先 `canAccess` 判权（无权整枝丢弃，**连子节点一起**，`:120`），再按 `name` 去重（防历史重复菜单导致 vue-router `duplicate named routes`，`:124-136`）。
- **情况 B（path 为空或不在注册表，但有子节点）**：降级为目录容器，`path: undefined`，侧栏渲染为不可点分组。
- **情况 C（既非页面又无子节点）**：`unresolved.push({path,title})` 并返回 `null`，最后由 `console.warn` 统一喊出来。

【已核实-代码】`canAccess` 的口径（`:86-89`）：未声明 permissions = 登录即可；声明了 = 任一命中。与守卫（`index.ts:196-199`）完全一致 —— **单一判断口径**，这是避免"菜单里有、点进去 403"的关键。

【已核实-代码】权限判断**不做角色硬编码**（`:83-85` 注释）：特权角色 R100 的全量权限由**后端**扩容，前端只认 `permissions` 集合。角色调整只改一处。

### 3.4 守卫五步（`index.ts:159-202`）

| 步 | 逻辑 | 行号 | 为什么不能省 |
|---|---|---|---|
| ① | `to.name === 'login'` → 放行 | `:162` | 否则未登录访问登录页会被踢回登录页死循环 |
| ② | `!isLoggedIn` → `/login?redirect=fullPath` | `:164-166` | 带上回跳地址 |
| ③ | `!navReady` → `await fetchMe()` | `:169-182` | 拿菜单/权限**必须先于**任何 meta 判断 |
| ④ | `registerDynamicRoutes()` → `return {path, query, hash, replace:true}` | `:172-177` | 当前导航可能已按 catch-all 解析成 `not-found`，必须**重新解析** |
| ⑤ | `to.meta.public` 放行（含 404→403 语义修正）；`meta.permissions` 不满足 → `/403` | `:184-199` | 最后一道 |

【已核实-代码】两个细节值得抄：

1. **重建导航对象而不是扩展 `to`**（`:174-177` 注释）：扩展会保留 `name='not-found'`，`replace` 仍锁 404；把 `fullPath` 塞进 `path` 会丢查询串。所以显式 `{path, query, hash}`。
2. **404 改判 403**（`:185-192`）：未授权页面根本不会被注册，因此会命中 `public` 的 catch-all 404，用户看到"页面不存在"以为是功能缺失。回查 `ROUTE_BY_PATH`，路径确实登记过 → 判定"无权限"跳 403。这条修正源于真实反馈（检验员点工作台硬编码入口撞 404）。

### 3.5 catch-all 注册顺序陷阱

【已核实-代码】`staticRoutes` 里**刻意不放** 404（`:50-54` 注释解释：vue-router 4 先注册者优先，catch-all 先注册会吃掉所有动态路由，表现为"刷新即 404"）。

规避手段是 `registerNotFound()`（`:72-83`）：每次先把 `not-found` `removeRoute` 再 `addRoute`，保证它永远在末尾：

```
:83   应用启动即注册一次           // 保证未登录访问任意地址得到 404 而非空白
:130  registerDynamicRoutes 末尾再调一次  // 动态路由刚追加到它后面，必须重排
```

【架构推断】这是 vue-router 4 动态路由里最容易被踩的坑，能被写成文档 + 函数化规避，说明作者真实踩过。**该模式可直接复用**。

### 3.6 动态路由生成流程（Mermaid）

```mermaid
flowchart TD
    A["用户访问 /report/audit 或刷新页面"] --> B{"守卫①: to.name === 'login'?"}
    B -- 是 --> B1["直接放行"]
    B -- 否 --> C{"守卫②: authStore.isLoggedIn?"}
    C -- 否 --> C1["跳 /login?redirect=fullPath"]
    C -- 是 --> D{"守卫③: navReady?"}
    D -- "false（首次/刷新/换账号）" --> E["await authStore.fetchMe()<br/>GET /api/auth/me → user+permissions+menus"]
    E --> F["registerDynamicRoutes()"]
    F --> F1["buildNavigation(menus, permissions)"]
    F1 --> F2["① 递归 buildNode: 规范化 path（PATH_ALIAS）<br/>→ 注册表命中? → canAccess 判权 → 去重"]
    F1 --> F3["② standalone 条目按权限主动注册<br/>（/report/print）"]
    F1 --> F4["③ autoRegister 条目按权限主动注册<br/>（/ai/conversations）"]
    F1 --> F5["④ unresolved 非空 → console.warn fail-loud"]
    F2 --> G["router.addRoute('root', record) × N<br/>router.addRoute(standalone) × M"]
    G --> H["registerNotFound(): remove → add<br/>把 /:pathMatch(.*)* 挪回末尾"]
    H --> I["authStore.setNavMenus(menuTree)<br/>侧栏与路由同源"]
    I --> J["navReady = true<br/>return {path, query, hash, replace:true}"]
    J --> K{"守卫⑤: to.meta.public?"}
    D -- 已就绪 --> K
    K -- 是 --> L{"to.name==='not-found' 且 ROUTE_BY_PATH.has(to.path)?"}
    L -- 是 --> L1["改判 → /403（无权限，不是不存在）"]
    L -- 否 --> L2["放行"]
    K -- 否 --> M{"meta.permissions 任一命中?"}
    M -- 是 --> M1["放行，渲染 MainLayout + 页面"]
    M -- 否 --> M2["→ /403"]
    E -.->|"fetchMe 抛错（token 过期）"| N["return true 放行走兜底<br/>（401 已由请求层处理）"]
```

---

## 4. 状态与请求

### 4.1 `stores/auth.ts`（98 行，Pinia setup store）

【已核实-代码】状态只有 4 个：

| 名称 | 类型 | 行号 | 说明 |
|---|---|---|---|
| `token` | `ref<string>(getAccessToken())` | `:31` | 初值来自 sessionStorage，刷新后不丢 |
| `me` | `ref<MeResult \| null>` | `:32` | user / permissions / menus |
| `navMenus` | `shallowRef<MenuTreeNode[]>` | `:35` | 侧栏树，由 router 回填 |
| `navReady` | `ref(false)` | `:37` | 动态路由是否已注册 |

- 【已核实-代码】`shallowRef` 用于 `navMenus`（`:35`）：整棵菜单树只在注册时**整体替换**，不需要深层响应式。这是有意识的选择。
- 【已核实-代码】`login()` 后主动清 `me/navMenus/navReady`（`:60-62`），注释点明"切换账号必须清空旧导航状态，否则会沿用上一个角色的菜单/路由"。**换账号串菜单**是动态路由方案的高发 bug，这里提前堵了。
- 【已核实-代码】`logout()` 调 `clearAuthTokens()` + `resetDynamicRoutes()`（`:71-78`），单向依赖 `store → router`（只 import 清理函数），避免 `router → store → router` 循环依赖。`:21-26` 有明确注释约束。
- 【架构推断】`navReady` 是普通 `ref` 而非派生状态，存在一个理论窗口：`fetchMe()` 成功但 `registerDynamicRoutes()` 抛错时，`navReady` 保持 `false`，下次导航会重试。行为可接受。

### 4.2 `utils/request.ts`（195 行）

| 机制 | 实现 | 行号 |
|---|---|---|
| 实例 | `axios.create({ baseURL: env, timeout: 15000 })` | `:39-42` |
| 请求拦截 | 从 `authStorage` 取 token，`headers.set('Authorization', 'Bearer ...')` | `:45-51` |
| 业务码解包 | `body.code === 0` 才放行，否则 `ElMessage.error(msg)` + reject `ApiError` | `:150-154` |
| 401 双通道 | 业务码 401（`:146-149`）+ HTTP 401（`:157-164`）**都**走续期 | 两处 |
| 单飞锁 | `let refreshPromise: Promise<string\|null>\|null`，`finally` 归零 | `:78`、`:109-116` |
| 防递归 | 续期用**裸 axios**（`axios.post`），不走本实例拦截器 | `:86-106` |
| 防死循环 | `_retry` 标记 + 认证端点白名单 `['/auth/login','/auth/refresh']` | `:34-37`、`:54-59`、`:128-131` |
| 硬登出 | `clearAuthTokens()` + `window.location.href = '/login?redirect=' + encodeURIComponent(...)` | `:62-68` |

【已核实-代码】`refreshAccessToken` 成功后**同时写回两个 token**（`:98-101`），即 refresh 轮换（rotation）。安全性优于"refresh 永久不变"。

【已核实-代码】`_retry` 置位后 `return instance.request(retriable)`（`:138-139`），请求拦截器会用新 token 重新附加 `Authorization` —— 这里依赖了"拦截器覆盖旧头"的行为，`headers.set` 是覆盖语义，成立。

【架构推断】缺口有三处（均非致命）：
1. **无请求取消/去重**：切页时在飞请求不会被 abort，页面卸载后 `ElMessage.error` 仍可能弹出（对已卸载组件而言是无主提示）。
2. **无 request-id / 链路追踪**：错误提示只有后端 `msg`，排障只能靠时间对齐。
3. **`handleUnauthorized` 是整页跳转**（`:66`），SPA 状态全丢。这是**刻意的简单化**（避免与守卫互相打架），但用户体验上会"闪一下"。

### 4.3 `utils/authStorage.ts`（88 行）

【已核实-代码】核心决策：**用 sessionStorage 而不是 localStorage**（`:4-10` 长注释）。理由写得很扎实：
- localStorage 是同源共享 → 多标签页登录不同账号互相覆盖；任一标签页 `removeItem` = 全部掉线。
- sessionStorage 是标签页私有 → 天然会话隔离，关标签即清。

【已核实-代码】`purgeLegacyLocalStorage()`（`:30-40`）在**模块加载时**幂等清掉旧版遗留的 localStorage 键，且**刻意不做迁移**（`:15-16`）：令牌属会话数据，升级后应重新登录，静默迁移会把历史会话带进新作用域。

【已核实-代码】所有读写都包 `try/catch`（隐私模式下 storage 可能抛），失败降级为"无 token，交后端 401 兜底"。**没有一处裸 `sessionStorage.getItem`** 散落在业务代码里（`grep` 验证：仅本文件出现）。

### 4.4 `api/` 模块划分（13 个文件）

【已核实-代码】按**后端限界上下文**切，而不是按页面切：`auth / sample / item / assign / result / report / query / base / stat / system / task / rollback / exportApi / ai`。命名统一 `xxxApi()` 后缀（`loginApi` / `pagePendingAuditApi` / `exportMyTasksApi`）。每个文件顶部有契约注释（如 `api/auth.ts:1-11` 列出 5 个端点）。

端点覆盖（`grep` 提取）：

- `auth`: `/auth/login` `/auth/refresh` `/auth/me` `/auth/change-password`
- `sample`: `/sample/page` `/sample/import` `/sample` `/sample/confirm`
- `item`: `/item/pending` `/item/save` `/item/confirm`
- `assign`: `/assign/pending` `/assign/auto` `/assign/reassign` `/assign/confirm`
- `result`: `/result/pending` `/result/save` `/result/judge` `/result/submit`
- `report`: `/report/audit/pending` `/report/sign/pending` `/report/audit/approve` `/report/audit/return` `/report/sign` `/report/generate/pending` `/report/generate` `/report/detail`
- `query`: `/query/testing/page` `/query/history/page` `/query/library/page`
- `base`: `/base/lib/page` `/base/lib/item` `/base/lib/import` `/base/tester-method/page` `/base/tester-method/import`
- `stat`: 9 个 `/stat/*`（overview / sample-status / inspect-type / top-clients / category / tester-workload / dept / unqualified-items / monthly-trend）
- `system`: `/sys/user|role|menu|dept|log/*`
- `task`: `/task/page` `/task`
- `rollback`: `/rollback/preview|execute|recover|history` `/report/void`
- `exportApi`: `/export/province` `/export/my-tasks`
- `ai`: 19 个 `/ai/*`（详见报告二）

【已核实-代码】**两处越界**：`views/dashboard/index.vue:16` 与 `views/result/my-tasks.vue:17` 直接 `import { get } from '@/utils/request'` 并在页面里写路径（`my-tasks.vue:90`：`get('/query/my-tasks/page', ...)`）。api 层因此不是唯一出口。记入 §11.5。

### 4.5 `types/`

【已核实-代码】`types/api.ts` 只有 2 个类型（`ApiResponse<T>`、`PageResult<T>`），`types/ai.ts` 374 行 / 28 个 interface、`types/report.ts`、`types/rollback.ts` 299 行。**类型与后端 VO 一一对应**（如 `MeResult { user, permissions, menus }` 对应 `MeVO`）。

【已核实-代码】`types/api.ts:2` 注释里的分页契约写的是 `pageNum`，但实际 `PageResult` 字段是 `current`/`size`（`:13-18`），后端用 `current`/`size`（`AiController.java:75-76`）。**注释与实现不一致**（注释是旧契约残留），低危但会误导。

---

## 5. 权限

### 5.1 `directives/permission.ts`（27 行）

```ts
export const vPermission: Directive<HTMLElement, string | string[]> = {
  mounted(el, binding) {
    const required = binding.value
    if (!required || (Array.isArray(required) && required.length === 0)) return   // :17-19
    const need = Array.isArray(required) ? required : [required]
    const permitted = need.some((code) => authStore.hasPermission(code))          // :22
    if (!permitted) el.style.display = 'none'                                     // :24
  },
}
```

- 【已核实-代码】支持单值与数组（任一命中），语义与路由守卫一致。
- 【已核实-代码】只隐藏、不移除：`display:none`（而非 `el.remove()`）。对 `el-button` 而言，DOM 仍在，本意是"前端只做显隐，安全由后端 `@PreAuthorize` 兜底"（`:11`）。这个分工表述正确。
- 【已核实-代码】**只有 `mounted` 钩子**。若权限在组件挂载后变化（同一会话内权限被管理员改），指令不会重算；当前靠"换账号 → logout → 全量重挂载"绕过。属已知简化。
- 【已核实-代码】使用密度：9 个页面共 35 处（`ai/kb` 6、`base/product-lib` 7、`system/dept|menu|user` 各 4 …）。业务页（sample/item/result）用得偏少（sample 3、result/my-tasks 1），**权限控制更多落在路由级而非按钮级**。

### 5.2 守卫如何按 `/me` 权限过滤

【已核实-代码】两处、一个口径：
1. **构建期过滤**（`dynamicRoutes.ts:120`）：无权限的路由**压根不注册** → 访问即 404 → 再由守卫⑤改判 403。
2. **运行期校验**（`index.ts:196-199`）：兜住"路由注册后权限又变"的边角。

【架构推断】"不注册"比"注册了再拦"更强：未授权页面的组件代码不会被下载（懒加载不触发），既有安全收益也有体积收益。

---

## 6. 设计系统

### 6.1 `styles/tokens.css`（363 行）真实令牌清单

**底色 / 表面（5 层实色阶梯，`:29-47`）** —— 明确禁止"纯黑打底"，用实色阶梯表达空间：

| 令牌 | 值 | 用途 |
|---|---|---|
| `--lims-layer-page` | `#080c10` | 页面底 |
| `--lims-layer-sidebar` | `#0d1218` | 侧栏 |
| `--lims-layer-header` | `#10161d` | 顶栏 |
| `--lims-layer-card` | `#131a22` | 卡片/面板 |
| `--lims-layer-card-hover` | `#171f28` | 卡片 hover |
| `--lims-layer-elevated` | `#1b2530` | 下拉/弹窗/抽屉 |

**文本（`:52-60`）**：`--lims-ink #f5f7fa` / `--lims-ink-2 #cbd5e1` / `--lims-muted #94a3b8` / `--lims-faint #64748b` / `--lims-on-accent #ffffff`。
`--lims-on-accent` 的注释很有价值（`:57-59`）：不要用 `--lims-ink` 代替它 —— 前者语义是"深底上的浅字"，后者是"彩色块上的反白字"。

**发丝边框（`:66-68`）**：`--lims-hair rgba(255,255,255,.06)` / `--lims-hair-2 .08` / `--lims-hair-strong .12`。

**品牌色（`:77-101`）**：`--lims-accent #18d6c5`、`--lims-accent-rgb 24,214,197`、`--lims-accent-hover #20e5d3`、`--lims-accent-deep #0ea5a0`、`--lims-accent-soft 10%/12%/16%` 三档、`--lims-blue #4ea1ff`、`--lims-blue-deep #1b5cf0`、`--lims-gold #f5b942`。

【已核实-代码】品牌渐变 `--lims-brand-gradient: linear-gradient(135deg, #0b7f7a 0%, #1b5cf0 55%, #1f4fd8 100%)`（`:95`）。注释解释深端压暗的原因（`:91-94`）：「深端刻意压暗（#0b7f7a）以保证白字对比度 ≥ 4.4:1 —— 直接拿浅青 #18D6C5 做底会因对比度不足而看不清」。**这是把可访问性写进令牌定义的正面样例。**

**语义色（`:116-123` + `:310-326`）**：success `#35d49a`、warning `#f5b942`、danger `#f06472`、info `#4ea1ff`、purple `#9b7cff`，每色带 `-rgb` / `-soft`(14%) / `-line`(42%) 三档。
四态结论令牌（`:330-333`）：`--lims-conclusion-pass/fail/pending/blank`，其中 `pending`(橙) 与 `blank`(紫) **必须不同色**（`:329` 注释：业务裁决 T-912 的视觉落点）。

**圆角（两套并存，`:163-169` + `:301-303`）**：

| 第一套（比例尺） | 第二套（语义） |
|---|---|
| `--lims-r-xs 8px` / `-sm 10px` / `-md 14px` / `-lg 18px` / `-xl 24px` / `-2xl 28px` | `--lims-r-card 12px` / `--lims-r-ctrl 8px` |
| `--lims-r-pill 999px` | `--lims-r-pill 999px`（重复定义） |

**字级（`:179-185`）**：`--lims-fs-xs 12` / `-sm 13` / `-base 14` / `-lg 16` / `-xl 20` / `-title 24` / `-hero clamp(30px,3.6vw,46px)`。
**字体（`:174-177`）**：`--lims-font-sans` 带 `Noto Sans SC → PingFang SC → HarmonyOS Sans SC → Microsoft YaHei` 回退链；`--lims-font-mono` 用 `JetBrains Mono` 并配 `font-variant-numeric: tabular-nums`（`base.css:90-93`）。

**间距（`:190-196` + `:288-298`）**：4 的倍数，`--lims-sp-1..12`（4/8/12/16/20/24/28/32/40/48）。⚠️ `--lims-sp-1..8` **被定义了两次**（第一段与第二段），值相同但属重复定义。

**动效（`:204-206`）**：`--lims-dur-fast .17s` / `--lims-dur .28s` / `--lims-dur-slow .45s`，配 3 条曲线 `--lims-ease-out cubic-bezier(.16,1,.3,1)` / `-swift (.2,.8,.2,1)` / `-long (.22,1,.36,1)`。注释写明"办公系统预算 ≤ .45s；氛围动画 4–9s 循环"（`:199`）。

**阴影（`:356-359`）**：`--lims-shadow-card` 被**降级为几乎不可见的 1px 内发光**（`:351-355` 注释：Card 不用阴影，靠背景层级 + Border；Shadow 只用于 Dropdown/Modal/Drawer/Floating Panel）。这条约束在"AI 味设计"泛滥的当下很少见。

**z-index（`:211-215`）**：`--lims-z-bg 0` / `shell 10` / `sticky 20` / `drawer 2000` / `overlay 3000`。

### 6.2 `styles/element-override.css`（568 行）

【已核实-代码】策略是"**把 EP 的中性色拉进本项目色系**"（`:9-13` 注释：EP 暗色默认 `#141414` 纯灰，与本项目 `#080c10` + 光斑完全不搭，会出现"灰盒子贴彩色背景"的廉价感）。

- 品牌色**双轨制**（`:21-33`）：`--el-color-primary: #0ea5a0`（略暗的可用青，用于文字/描边/焦点环）；按钮填充由 `.el-button--primary` 的品牌渐变覆盖（`:141-156`）。**同一语义拆成两种用法，两边各取所需** —— 这是 EP 主题化里最实用的一个技巧。
- 逐组件覆盖：Button（`:132-180`）/ Card（`:191-207`）/ Table（`:215-310`，含表头、斑马纹、固定列、行 hover、空文本）/ 后续还有 Dialog、Drawer、Input、Select、Pagination 等。
- 【已核实-代码】约 568 行覆盖代码是**深度耦合成本**：升级 EP 大版本时，这些选择器大概率部分失效（EP 内部类名变更史上有先例）。记入 §11.6。

### 6.3 三类表面的差异（`styles/base.css`）

| 类 | 定义 | 视觉构造 | 允许用在 |
|---|---|---|---|
| `.lims-glass` | `:103-120` | 渐变背景 + `backdrop-filter: var(--lims-glass-blur)`(blur 18px saturate 1.24) + 双层阴影 + 1px 白内发光；hover 提亮描边 | **仅** hero / 登录卡 / 氛围卡 |
| `.lims-glass-refract` | `:128-131` | 仅当 `html.lims-glass-svg-ok` 时，用 `backdrop-filter: url(#lims-glass-refract-filter)` 替换 blur（SVG 位移折射 + RGB 色差） | 第一眼表面（登录卡、品牌区、抽屉头部） |
| `.lims-panel` | `:142-146` | **实色** `--lims-layer-card` + 1px `--lims-hair`，**无 backdrop-filter** | 表格/表单等数据密集区（硬约束） |

【已核实-代码】`.lims-panel` 的强制理由写得很到位（`:134-141`）：「强模糊 + 位移扭曲会降低小字号数字的可读性，长时间录入极易疲劳」；并补了性能理由：「去掉 blur 后数据密集页滚动时不再每帧重算背景模糊」。

【已核实-代码】`GlassFilter.vue`（`components/GlassFilter.vue:1-40`）做渐进增强探测：`CSS.supports` + UA 正则 → 通过才给 `<html>` 加 `.lims-glass-svg-ok`。参数刻意保守（`scale 12` / 色差 ±1.2px，对比 Mineradio 的 `scale 160–180`），理由是"我们是办公系统不是全屏视觉舞台"。**性能红线写在注释第一段**。

### 6.4 动效预算与暗色策略

- 【已核实-代码】动效全部走 `--lims-dur-*`，无裸写 `0.3s`。全仓唯一的"长动效"是氛围光斑（4–9s 循环，仅登录页）。
- 【已核实-代码】`@media (prefers-reduced-motion: reduce)` 全局把 `transition/animation` 压到 `0.01ms`（`base.css:268-277`）。无障碍到位。
- 【已核实-代码】暗色策略：**默认即暗色**（`main.ts:20` 硬加 `html.dark`），浅色只留令牌槽位 `html.lims-theme-light`（`tokens.css:223-262`，覆盖 25 个令牌）但**没有任何 UI 入口切换**，注释写"预留，尚未启用"。启用方式写在注释里（`document.documentElement.classList.add('lims-theme-light')`）。
- 【架构推断】因为所有颜色都走 `var(--lims-*)`，浅色主题实际"只差一个开关 + 一轮视觉验收"。这是令牌化最直接的回报。

### 6.5 令牌化执行度（实测）

【已核实-代码】全仓 `.vue` 文件中 6 位十六进制色值仅 4 处：
- `components/common/LimsChart.vue:91`、`:93` —— `token('--lims-muted', '#8a9099')` 的 **JS fallback**（合理，CSS 变量取不到时的兜底）
- `layouts/MainLayout.vue:1026-1027` —— 注释里的色值说明

即：**组件样式层零硬编码色值**。真正的漂移在 CSS 内部与 TS fallback，见 §11.4。

---

## 7. 组件体系

### 7.1 `components/common/`（11 个）

| 组件 | 行数 | 职责 | 关键 API |
|---|---|---|---|
| `PageHeader.vue` | 144 | 页面标题/副标题/图标/右侧操作区，统一页头节奏 | `title`(必填) / `subtitle` / `icon` / 默认插槽放操作按钮 |
| `AppCard.vue` | — | 内容卡片（玻璃表面） | 见 `:48-52` 用 `--lims-glass-*` |
| `StatCard.vue` | 185 | KPI 卡：标签/主数值/后缀/同比/方向/图标 | `label` `value` `suffix` `delta` `deltaTone` `icon` |
| `StatusBadge.vue` | — | 状态徽标：色调映射 + 可选圆点 + size | `tone` `showDot` `size`；与 `utils/sampleStatus.ts` 的 `SampleTone` 对齐 |
| `AppEmpty.vue` | — | 空态（标题 + 提示 + 自定义图标 + 插槽） | `title` `hint` |
| `AppLoading.vue` | — | 加载占位（含 `min-height`，防抖动） | `minHeight` `text` |
| `AppSkeleton.vue` | — | 骨架屏（KPI / 表格 / 详情三种形态） | — |
| `DataFilter.vue` | — | 筛选栏布局壳（查询/重置由页面决定） | 默认插槽 + `@search` / `@reset` |
| `DataTable.vue` | — | **表格状态 + 分页外壳**（泛型 `generic="T"`） | `rows` `loading` `error` `keepMounted` `total` `current` `pageSize` `pageSizes` `pagination` `emptyTitle` + 5 个 emit |
| `LimsChart.vue` | 141 | ECharts 封装（见 §10） | `option` `height` `empty` `loading` `error` + `@retry` |
| `AppBreadcrumb.vue` | — | 面包屑 | `items: {title, to?}[]` |

【已核实-代码】`DataTable.vue:3-5` 的设计取舍值得抄：「`keepMounted` 保留表格实例及 `reserve-selection`；错误只隐藏旧表，不清空选择」。即**出错时不清空用户勾选** —— 这在批量操作页面（报告审核、任务安排）是刚需。

【已核实-代码】但 `DataTable` 只有 6 个页面使用（assign/base-tester-method/item/report-generate/sample/task），另有 **12 个页面自己写 `el-pagination`**（ai/conversations, ai/kb, base/product-lib, query/history, query/library, query/testing, report/audit, result/index, result/my-tasks, system/role, system/user, base/tester-method）。**封装存在但渗透率不足 50%**，见 §11.5。

### 7.2 `components/report/`（3 个）

【已核实-代码】`ReportCover.vue` / `ReportPage1.vue`(249 行) / `ReportPage2.vue` —— 报告版式（封面 + 两页正文），配合 `styles/report-print.css`(402 行) 与 `views/report/print.vue`（独立于 MainLayout，`standalone:true`）。这是**"打印页不共享外壳"**决策的落地：打印 CSS 里不需要反向隐藏侧栏/顶栏。

### 7.3 `components/ai/`（9 个）

| 组件 | 行数 | 职责 |
|---|---|---|
| `AiFloatingAssistant.vue` | 154 | 悬浮窗宿主：Pointer Events 拖拽 + 视口钳制 + 位置记忆（localStorage）+ 三态调度；`Teleport to="body"` 不影响三区布局 |
| `AiBubble.vue` | 134 | 收起态气泡（纯展示 + 点击/拖动手势出口） |
| `AiPanel.vue` | 466 | 展开态面板（头部拖拽手柄、输入区离线禁用并给原因、生成中可用「停止」） |
| `AiMessageList.vue` | 344 | 消息列表：`answer` 按 `\n` 拆段（**不支持 Markdown**）、引用卡片、每条回答固定「仅供参考」、`refused=true` 用中性样式（非红色） |
| `AiCitationCard.vue` | 131 | 引用卡片（标准号/条款号/标题/片段/出处）；**无 citations 即无卡片** |
| `AiSourceTag.vue` | 72 | 来源标签：`ocrDerived=false` → 「文本版」；`true` → 「扫描件 OCR · 可能有识别误差」+ tooltip |
| `AiValueAnchor.vue` | 169 | 数值对齐卡片：数值只展示、**无「填入/提交」按钮**，有权限才给只读跳转 |
| `AiFlowGuideCard.vue` | 276 | 流程引导卡：事实层确定性装配，`hasPermission=false` 的步骤灰显 + 「需 X 权限」说明，不诱导越权 |
| `AiCompanionBar.vue` | 170 | 标准伴随建议条：默认折叠、不自动展开会话、不自动聚焦、不遮挡操作区；只有「查看」与「×」，**无「填入」** |
| `AiStatusBadge.vue` | 201 | 服务状态指示 + 启动指引 popover；离线不是错误 |

【已核实-代码】这 9 个组件贯穿了一条产品红线：**助手不代用户操作**（无"填入/提交/执行"按钮）、**引用是结构性必然**（无引用即无卡片）、**数值不由模型断言**（`AiValueAnchor` 只读系统标准库）。这三点在代码里是"组件层面无法绕过"的，而不是靠提示词约束。

### 7.4 `components/rollback/`（5 个）

| 组件 | 行数 | 职责 |
|---|---|---|
| `RollbackEntryButton.vue` | 170 | 环节内嵌回退入口（同状态校验、目标步选择、影响预览都下沉到 Dialog） |
| `RollbackDialog.vue` | 585 | 回退确认框（含敏感链路提示、逐条结果） |
| `RollbackTimeline.vue` | 462 | 回退时间线 |
| `RollbackTraceDrawer.vue` | 138 | 样品流程留痕抽屉（就地查看 + 撤销回退） |
| `ReportVoidButton.vue` | 222 | 报告作废/召回（S80/S90 治理动作） |

【已核实-代码】路由注册表里**刻意不再登记** `/rollback`（`routeRegistry.ts:258-263` 注释）：回退能力下沉到各业务页面内嵌，"哪个环节能回退，入口就只出现在哪个环节"；侧栏菜单 id=13 已在 `db/migrations/V11` 删除，权限位 131~134 保留。实际挂载点：`sample/index.vue:25`、`item/index.vue:18`、`assign/index.vue:38`、`result/index.vue:45`、`report/audit.vue:40`、`report/generate.vue:25`（`ReportVoidButton`）。

【架构推断】这是一个**成熟的功能治理决策**：把"全局回退中心"拆成"环节上下文动作"，消除了"用户在错误的地方发起回退"的可能。代价是 5 个页面各引一次组件。

---

## 8. 页面清单与接口映射

### 8.1 全部页面（24 个 view，含 2 个错误页）

| 页面 | 行数 | API 模块 | 主要接口 | 权限标识 |
|---|---|---|---|---|
| `dashboard/index.vue` | 862 | `api/stat`（+裸 `get`） | `/stat/overview` `/stat/sample-status` `/stat/inspect-type` `/stat/top-clients` `/stat/category` `/stat/tester-workload` `/stat/dept` `/stat/unqualified-items` `/stat/monthly-trend` | 无（登录即可） |
| `task/index.vue` | 653 | `api/task` | `/task/page` `/task`(POST/PUT) | 无声明 |
| `sample/index.vue` | 1089 | `api/sample` | `/sample/page` `/sample/import` `/sample`(POST/PUT) `/sample/confirm` | 无声明 |
| `item/index.vue` | 895 | `api/item` | `/item/pending` `/item/save` `/item/confirm` | `item:decompose` |
| `assign/index.vue` | 814 | `api/assign` | `/assign/pending` `/assign/auto` `/assign/reassign` `/assign/confirm` | `assign:confirm` |
| `result/index.vue` | 1012 | `api/result` + `api/item` + `api/exportApi` | `/result/pending` `/result/save` `/result/judge` `/result/submit` | `result:entry` |
| `result/my-tasks.vue` | 452 | 裸 `get` + `api/exportApi` | `GET /query/my-tasks/page` `/export/my-tasks` | `result:entry` |
| `report/audit.vue` | **1347** | `api/report` | `/report/audit/pending` `/report/sign/pending` `/report/audit/approve` `/report/audit/return` `/report/sign` `/report/detail` | `report:audit` \| `report:sign` |
| `report/generate.vue` | 471 | `api/report` | `/report/generate/pending` `/report/generate` `/report/detail` | `report:generate` |
| `report/print.vue` | — | `api/report` | `/report/detail` | `report:generate` \| `report:print`（standalone） |
| `query/testing.vue` | 436 | `api/query` + `api/sample` | `/query/testing/page` | `query:testing` |
| `query/history.vue` | 444 | `api/query` + `api/sample` + `api/result` | `/query/history/page` | `query:history` |
| `query/library.vue` | 347 | `api/query` | `/query/library/page` | `base:lib:list` |
| `query/analysis.vue` | 455 | `api/stat` | 同 dashboard 的 9 个统计端点（子集） | `stat:view` |
| `base/product-lib.vue` | 894 | `api/base` | `/base/lib/page` `/base/lib/item` `/base/lib/import` | `base:lib:list` |
| `base/tester-method.vue` | 637 | `api/base` | `/base/tester-method/page` `/base/tester-method/import` | `base:tester-method:list` |
| `export/province.vue` | 160 | `api/exportApi` | `/export/province` | `export:province` |
| `system/user.vue` | 711 | `api/system` | `/sys/user/page` `/sys/user` `/sys/role/list` | `sys:user:list` |
| `system/role.vue` | 532 | `api/system` | `/sys/role/page` `/sys/role/list` `/sys/menu/tree` | `sys:role:list` |
| `system/menu.vue` | 569 | `api/system` | `/sys/menu/tree` `/sys/menu` | `sys:menu:list` |
| `system/dept.vue` | 410 | `api/system` | `/sys/dept/tree` `/sys/dept/list` `/sys/dept` | `sys:dept:list` |
| `ai/kb.vue` | 949 | `api/ai` | `/ai/kb/*`（7 个）+ `/ai/kb/scan/jobs`（3 个） | `ai:kb:query` \| `ai:kb:import` |
| `ai/conversations.vue` | 322 | `api/ai` | `/ai/conversations` `/ai/conversations/{id}/messages` | `ai:log:view`（autoRegister） |
| `login/index.vue` | 277 | 裸 `api/auth` 经 store | `/auth/login` | public |
| `error/403.vue` `error/404.vue` | — | — | — | public |

### 8.2 最复杂的 5 个页面（按行数）

| 排名 | 页面 | 行数 | 复杂度来源（判断依据） |
|---|---|---|---|
| 1 | `views/report/audit.vue` | 1347 | 双队列（待审核 / 待签发）+ 审核通过/退回/签发三种动作 + `RollbackEntryButton` 内嵌 + `confirm({input:true})` 退回原因 + 敏感链路提示 |
| 2 | `views/sample/index.vue` | 1089 | 列表 + 导入（Excel）+ 编辑表单 + 确认流转 + 回退入口 |
| 3 | `views/result/index.vue` | 1012 | 结果表格内联编辑 + 判定（`/result/judge`）+ 提交 + 异常行高亮（`--lims-danger-row`）+ 导出 |
| 4 | `views/ai/kb.vue` | 949 | 导入任务表 + 已入库文档表 + 检索 + OCR 任务（3 个端点）+ 6 处 `v-permission` |
| 5 | `views/item/index.vue` | 895 | 项目分解（一样品多项目）+ 批量保存 + 确认 + 回退入口 |

【架构推断】最大的单页 1347 行，说明**页面级复杂度尚未拆分**（无 composable 抽取，无子组件切分）。这是可维护性的主要风险点，也是"新项目不要照抄页面"的信号 —— 该抄的是 `router/`、`utils/`、`components/common/`，页面需按新领域重写。

---

## 9. 交互完备性

| 维度 | 实现 | 证据 |
|---|---|---|
| 加载态 | 三档：`AppLoading`（页面级）/ `v-loading`（EP 指令）/ `AppSkeleton`（骨架） | `components/common/AppLoading.vue`、`AppSkeleton.vue` |
| 空态 | `AppEmpty`，且**区别于错误态** | `DataTable.vue:57-80`（`error` 分支 vs `empty` 分支分离） |
| 错误态 | 组件级 `error` prop + `@retry` 重试按钮；请求级 `ElMessage.error` | `LimsChart.vue:109-121`、`request.ts:150-167` |
| 确认弹窗 | 统一 `utils/confirm.ts`：`tone`(primary/success/warning/danger) + `input` + `inputValidator` + `confirmText` | `utils/confirm.ts:16-30` |
| 表单校验 | EP `el-form` rules（各页面内联定义）；`confirm` 的 `inputValidator` 兜住"退回原因必填" | `utils/confirm.ts:26` |
| 分页 | `DataTable` 受控分页（`update:current` / `update:pageSize`）+ 12 处裸 `el-pagination` | 见 §7.1 |
| 导出下载 | `utils/download.ts`：File System Access API「另存为」+ 自动降级 | 见下 |

### 9.1 `utils/download.ts`（244 行）的降级逻辑

【已核实-代码】这是全仓**技术含量最高的工具模块**，核心是三个真实踩坑：

1. **瞬时用户激活态（transient activation）**（`:14-17` 注释）：`showSaveFilePicker()` 依赖用户手势，任何 `await` 之后激活态失效并抛 `SecurityError`。
   → 因此 API 接受的是**数据工厂函数** `() => Promise<Blob>` 而非已完成的 Blob：**先弹对话框、再取数据**（`:182-224`）。
   ```ts
   export async function saveBlobAs(source: Blob | (() => Promise<Blob>), suggestedName, type?): Promise<SaveOutcome>
   ```
2. **三种结局显式建模**（`:26-32`）：`'saved' | 'cancelled' | 'fallback'`，配 `notifySaveOutcome()` 统一文案（`:232-244`）。`AbortError` → `cancelled`（不报错）；其它异常 → 降级到 `downloadBlob` 并回 `fallback`（"保证文件一定能拿到"）。
3. **dev server 对 `.xlsx` 返回空 Content-Type**（`:19-21`）：所以模板下载一律 fetch-as-blob 再写，而不是 `<a href download>` 直链。
4. 文件名解析支持 RFC 5987（`filename*=UTF-8''` 优先，回落 `filename="..."`）（`:96-113`）；`WeakMap<Blob, string>` 做"随 Blob 记住文件名"且不阻止 GC（`:76-90`）；`suggestedExportName()` 带 `yyyyMMddHHmmss` 时间戳（`:115-136`）。

【架构推断】这个模块**几乎可以原样搬走**：约束是浏览器平台事实，不是业务假设。

---

## 10. ECharts 封装

### 10.1 `components/common/LimsChart.vue`（141 行）

| 机制 | 实现 | 行号 |
|---|---|---|
| 按需引入 | `import * as echarts from 'echarts/core'` + `echarts.use([BarChart, LineChart, PieChart, GaugeChart, GridComponent, TooltipComponent, LegendComponent, TitleComponent, DatasetComponent, CanvasRenderer])` | `:4-12` |
| 延迟初始化 | `resize()` 里判断 `clientWidth/clientHeight > 0` 才 `echarts.init` | `:44-54` |
| ResizeObserver | `render()` 中 `observed !== el.value` 时重建 observer，避免重复 observe | `:72-77` |
| 整体替换 | `setOption(props.option, true)` —— `notMerge=true`，避免图例/维度残留 | `:50`、`:80` |
| 三态优先 | `loading` / `error` / `empty` 时先 `destroy()`，不渲染画布 | `:64-69` |
| keep-alive | `onActivated(resize)` | `:84` |
| 取色 | `token(name, fallback)` 从 `getComputedStyle(document.documentElement)` 读 CSS 变量 | `:40-42` |
| 对外 | `defineExpose({ resize, palette: { axis(), split(), ink() } })` | `:88-95` |

【已核实-代码】`render()` 是 `async` 且有 `await nextTick()`（`:70`），配合 `mounted` 标志位，避免 `onBeforeUnmount` 后仍 init（`:83-85` 置 `mounted=false` + `destroy()`）。这是"组件已卸载但异步回调还在跑"的标准防御。

### 10.2 `utils/chartOptions.ts`（256 行）的分层

【已核实-代码】注释把三层职责写清了（`:3-6`）：`stat.ts` 只取数、页面只管布局、本文件只把数变图形。"新增一个图表 = 新增一个工厂函数 + 页面加一个卡片，不动接口层"。

- `palette()`（`:22-33`）：8 色循环，全部 `token('--lims-*')`
- `chrome()`（`:36-42`）：axis / split / ink / surface 四个取色
- `tooltipBase()`（`:45-55`）：`extraCssText: 'border-radius:10px;backdrop-filter:blur(10px);'`
- 工厂：`pieOption(data, name)`（`:58`）等，每个返回 `EChartsCoreOption`
- 【已核实-代码】取色时机在**函数调用时**而非模块加载时（`:10-11` 注释），保证主题切换后重新取色。

### 10.3 按需引入与分包实测

- 【已核实-代码】"按需引入"属实：`echarts/core` + 显式 `use([...])`，没有 `import * as echarts from 'echarts'`。
- 【已核实-代码】**但 `vite.config.ts` 没有 `manualChunks`**。ECharts 之所以不进主包，靠的是"只有统计页 import 它"→ 路由级懒加载自动分 chunk。
- 【文档记载-未复验】体积实测结论（多份文档一致）：
  - `analysis-*.js` ≈ **542.83 kB / gzip 183.12 kB**，为独立 chunk
  - 主包 `index-*.js` ≈ **1.27 MB / gzip 412 KB**，"按需引入后主包零增长"
  - 出处：`docs/journal/2026-09-13-glm-t105-107-603-803.md:123-124`、`docs/knowledge/2026-09-13-echarts-integration.md:20`、`STATUS.md:30`、`STATUS.md:558`
- 【文档记载-未复验】验证方法也记了（`docs/knowledge/2026-09-13-echarts-integration.md:211-226`）：不能只看构建日志，要 `ls dist/assets | grep analysis` 确认独立 chunk。**方法论比结论更值得抄**。

---

## 11. 前端技术债与风险

> 排序：影响面 × 修复成本

### 11.1 Element Plus 全量与图标全量注册 → 主包 gzip ≈412 KB

- **位置**：`src/main.ts:3`（`import ElementPlus from 'element-plus'`）、`:26`（`app.use(ElementPlus)`）、`:32-34`（`Object.entries(ElementPlusIconsVue)` 全量注册）
- **反证**：`layouts/MainLayout.vue:63-67` 明确论证"动态取图标会把 400+ 图标拉进产物、Vite 无法 tree-shake"，但 `main.ts` 已经全量注册，白名单 `ICON_MAP`（`:69-91`）因此**只节省了"取哪个"的判断，没有节省体积**。
- **影响**：首屏 JS 成本高（gzip 412 KB），弱网/内网环境首屏白屏时间明显；且与"未来换 shadcn-vue"目标强冲突（EP 已深度绑定）。
- **建议**：① 图标改为显式按需注册（只注册 `ICON_MAP` 里那 21 个，`unplugin-icons` 或手写 import）；② Element Plus 引入 `unplugin-vue-components` + `ElementPlusResolver` 做组件级按需；③ 加 `manualChunks`（`vendor-vue` / `vendor-element` / `vendor-echarts`）让主包与第三方可独立缓存。
- **预期收益**：主包可降 40–60%（按 EP 全量 gzip ≈250 KB 估算），【架构推断】未实测。

### 11.2 `MainLayout.vue` 全局键盘监听未移除

- **位置**：`layouts/MainLayout.vue:214-220`
  ```ts
  function handleSearchKey(e: KeyboardEvent): void { ... }
  if (typeof window !== 'undefined') window.addEventListener('keydown', handleSearchKey)
  ```
- **证据**：全文件 `grep -n "removeEventListener\|onBeforeUnmount\|onUnmounted"` **零命中**。
- **影响**：每次挂载（HMR、未来多布局切换、路由把 `MainLayout` 重建）都会**叠加**一个监听器。每个监听器都会操作 `searchDialogOpen`（已卸载组件的 ref），不会崩但会泄漏 + 反复 `preventDefault`。当前生产路径下 `MainLayout` 只挂一次，所以是**潜伏 bug**。
- **建议**：`onBeforeUnmount(() => window.removeEventListener('keydown', handleSearchKey))`；或改用 `@vueuse/core` 的 `useEventListener`（自动清理）。

### 11.3 侧栏折叠后二级菜单不可达

- **位置**：`layouts/MainLayout.vue:539-541`（`v-show="!collapsed && expandedIds.has(group.id)"`）
- **影响**：折叠态下 `nav-children` 整块隐藏，目录节点按钮点下去只切换 `expandedIds`（`:521`），**没有任何浮层/弹出子菜单**。用户必须展开侧栏才能进二级页面。且折叠时目录按钮只显示一个图标（`:523-529`），同类目录图标相同则无法区分。
- **建议**：折叠态改为 `el-tooltip` 包一个 `el-popover`（hover 弹出子项）；或直接用 `el-menu` + `collapse` 模式（但会引入 EP 菜单样式对抗）。
- **性质**：可访问性/可用性缺陷，不是崩溃级。

### 11.4 设计令牌的两处真实漂移（比硬编码更隐蔽）

- **位置 A**：`styles/tokens.css:190-196` 与 `:288-298` **重复定义** `--lims-sp-1..8`（值相同）。第二段覆盖第一段，当前无害，但改一处会失效。
- **位置 B**：两套圆角语义并存 —— 比例尺 `--lims-r-md 14px` / `-lg 18px`（`:165-166`）与语义 `--lims-r-card 12px` / `-ctrl 8px`（`:301-302`）。`base.css:106` 的 `.lims-glass` 用 `--lims-r-lg`(18px)，`base.css:144` 的 `.lims-panel` 用 `--lims-r-card`(12px) —— **同一屏内两种圆角**。
- **位置 C**：`utils/chartOptions.ts:24-31` 的 fallback 色值是**旧版**：`#00f5d4`（现行 `#18d6c5`）、`#2442ff`（现行 `#4ea1ff`）、`#22c55e`（现行 `#35d49a`）、`#ff5367`（现行 `#f06472`）。CSS 变量取不到时（如 SSR/测试环境）图表会退回旧配色。
- **位置 D**：`styles/base.css:191` `.lims-text-gradient` 硬编码 `linear-gradient(96deg, #f5f7fa 0%, #7ce8dc 48%, #9cc6ff 100%)`，是全仓**唯一**未令牌化的渐变。
- **建议**：删除重复段落；圆角收敛为「语义优先」（`-card`/`-ctrl`/`-pill`），比例尺仅内部用；fallback 改为与令牌一致；`--lims-text-gradient` 提取为令牌。

### 11.5 封装渗透率不足：`DataTable` 只覆盖 6/18 个列表页，2 个页面绕过 api 层

- **位置**：使用 `DataTable` 的 6 个页面 vs 手写 `el-pagination` 的 12 个页面（清单见 §7.1）。
- **位置**：`views/dashboard/index.vue:16`、`views/result/my-tasks.vue:17` 直接 `import { get } from '@/utils/request'`，其中 `my-tasks.vue:90` 写死 `get('/query/my-tasks/page', ...)`。
- **影响**：① 分页交互/空态/错误态在各页表现不一致（这是"同一个系统像几个系统拼起来"的典型成因）；② api 层不再是唯一出口，改路径/加拦截要满仓搜。
- **建议**：把 12 个裸 `el-pagination` 页面迁到 `DataTable`；`my-tasks` 的接口收进 `api/query.ts`（或 `api/result.ts`）。

### 11.6 Element Plus 与 shadcn-vue 并存的可行性评估

- **现状约束**（【已核实-代码】）：
  1. `styles/element-override.css` **568 行** EP 深度覆盖（Button/Card/Table/Dialog/Drawer/Input/Select/Pagination…）；
  2. `tsconfig.json:30` `types: ["element-plus/global"]`；
  3. `main.ts:26` 全量 `app.use(ElementPlus)`，全局组件名（`el-*`）**无前缀隔离**；
  4. **项目未引入 Tailwind CSS**（`package.json` 无 `tailwindcss`/`postcss`，`vite.config.ts` 无相关插件）—— 而 shadcn-vue 的前提就是 Tailwind + CSS 变量语义（`--background`/`--foreground`/`--ring`/`--radius`）。
  5. 表单/表格/弹窗/日期选择/上传/树 全部依赖 EP（`el-table` 出现在 20+ 页面）。
- **结论（【架构推断】）**：**技术可行，工程上不划算，建议不要并存。**
  - 并存的最小成本路径：先引入 Tailwind（preflight 会与 EP 的 reset 打架，需要 `corePlugins.preflight: false` 或限定 scope）→ 建立令牌桥接层（`--lims-*` → shadcn 变量）→ 新页面用 shadcn，老页面留 EP → 两套弹窗/两套表格样式长期共存。**视觉一致性会先崩，收益是零**。
  - 更优路径：**只复用本项目的令牌层（`tokens.css` 的语义命名 + 5 层实色阶梯 + 动效预算）和结构层（动态路由/请求封装/下载工具），组件层用 shadcn-vue 重写**。即"抄设计系统，不抄组件实现"。
  - 若必须并存，务必先做一件事：**给 EP 加前缀**（`ElConfigProvider` 无法改前缀，需 `unplugin-vue-components` 的 `directives`/`importStyle` 配置 + 自建 resolver），否则 `el-*` 与服务端组件命名空间迟早冲突。

### 11.7 前端零测试

- **位置**：`package.json:7-14`（无 `test` 脚本）、`devDependencies`（无 vitest / @vue/test-utils / playwright）。
- **影响面最大的三个模块**（恰恰是最需要测试的）：
  1. `router/dynamicRoutes.ts`（纯函数，**天生适合单测**：`buildNavigation(menus, perms)` → 断言 routes/menuTree/unresolved）
  2. `utils/request.ts` 的单飞续期（并发 401 只发一次 refresh、`_retry` 防死循环）
  3. `utils/download.ts` 的降级三分支（saved/cancelled/fallback）
- **建议**：先补这 3 个模块的 vitest 单测（都不需要浏览器/DOM，成本极低），再考虑组件级测试。**注意**：本次审计环境无 JDK，前端测试不受影响，可独立推进。

---

## 12. 复用价值评级（前端）

> 评级口径：**直接复用** = 拷走即可用（最多改常量）；**保留机制重写领域** = 保留架构与设计取舍，业务内容重写；**扩展增强** = 能用但要补关键缺口；**重新设计** = 不建议继承。

| 资产 | 评级 | 一句话理由 |
|---|---|---|
| **布局（MainLayout）** | 保留机制重写领域 | 224/68 + 64 的贴边三区 + 实色层级 + 面包屑/搜索/待办聚合的组织方式值得保留；但 1640 行单文件、手写 nav 无键盘导航、折叠态二级菜单不可达、监听器泄漏，需重写为"AppShell + SidebarNav + HeaderBar"三个组件 + `useCollapsed`/`useTodos` composable |
| **动态路由（routeRegistry + dynamicRoutes + 守卫）** | **直接复用** | 三文件职责切分干净、纯函数可测、"路由与菜单同源"从根上消除双配置漂移、catch-all 末尾重排 + 404→403 改判都是踩坑后的正确解；唯一建议是把 `PATH_ALIAS` 这类兼容层当临时件（注释已经这么要求了） |
| **请求封装（request + authStorage + ApiError）** | 扩展增强 | 单飞锁 + 裸 axios 防递归 + `_retry` 防死循环 + sessionStorage 标签页隔离 + 令牌轮换，这套组合是硬功夫；缺请求取消/去重、request-id、统一 loading 计数，补上即可 |
| **设计令牌（tokens.css）** | **直接复用**（需清理） | 语义命名（ink/muted/faint/hair/layer-*/on-accent）、5 层实色阶梯、对比度写进注释、动效预算 + `prefers-reduced-motion`，是"能换肤的系统"而不是"一堆颜色"；需删重复的 `--lims-sp-*` 段、圆角收敛为语义单套、补全 fallback 一致性 |
| **通用组件库（components/common）** | 扩展增强 | `DataTable`（泛型 + keepMounted + 错误不清选择）/`AppEmpty`/`AppLoading`/`StatCard`/`StatusBadge`/`PageHeader` 边界清晰、props 有默认值，是合格的内部组件库；缺 Table 列配置化、Form 封装、Permission 指令的响应式更新，且渗透率需拉到 100% |
| **ECharts 封装（LimsChart + chartOptions）** | **直接复用** | 按需 `use([...])` + 容器可见才 init + ResizeObserver 重建判定 + `setOption(opt, true)` notMerge + 三态优先 + CSS 变量取色 + `onActivated` 兼容 keep-alive，六件事全做对的封装不多；只需修正 fallback 色值 |
| **AI 悬浮窗（components/ai 9 件套 + stores/aiAssistant）** | 保留机制重写领域 | 三态状态机、`Teleport` 不扰动布局、Pointer Events 拖拽 + 视口钳制 + 位置记忆、离线禁用并给启动指引、"助手不代操作 / 引用是结构性必然 / 数值不由模型断言"三条红线都落在组件 API 上，是**产品级设计**；但引用卡片/引导卡/数值卡/伴随条的领域语义强，换领域必须重写内容层 |
| **下载/导出（utils/download.ts）** | **直接复用** | 约束全部来自浏览器平台（transient activation 必须先弹框后取数、`.xlsx` 空 Content-Type 需 fetch-as-blob、RFC 5987 文件名），与业务无关；`saved/cancelled/fallback` 三结局 + 统一文案，可直接搬 |
| **权限（v-permission + 守卫 + canAccess）** | 扩展增强 | "未声明=登录即可、声明=任一命中"的口径在构建期与运行期**只写一次**（`canAccess` 与守卫同源）是正确做法；但指令只 `mounted`、只 `display:none`，需补 `updated` 钩子与 `disabled`/`移除` 模式 |
| **工程配置（vite/tsconfig/eslint）** | 重新设计 | 无 `manualChunks`、无按需引入、`outDir` 时间戳（沙箱妥协）、`baseUrl+paths` 与 `alias` 双源、无测试框架；只值得继承 `strict` 全开 + `build` 前置 `vue-tsc` + ESLint flat config 的严格度 |

> AI 侧（Ollama 客户端 / 领域护栏 / 检索器）的评级见 `04-knowledge-module-audit.md` 文末总表。
> （2026-10-27 勘误：原文误写为 `03-ai-rag-audit.md`，仅修正文件名，内容未改；见 `06-round-1-report.md §3.2 C7`。）
