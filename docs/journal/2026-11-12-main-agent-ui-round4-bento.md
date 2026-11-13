# 2026-11-12 · 主理人 · UI 第四轮：Bento 卡片表面（MagicBento 移植）

> 范围：新增 `frontend/src/motion/bentoEngine.ts`、`frontend/src/directives/bento.ts`、`frontend/src/styles/bento.css`、
> `frontend/tests/unit/bento.spec.ts`；改造 `src/styles/{tokens,base}.css`、`src/main.ts`、
> `src/components/ui/StatCard.vue`、`views/DashboardView.vue`、`views/admin/AdminOverviewView.vue`。
> 无后端改动、无新依赖、无 ADR（只换展示层，不动技术栈）。

## 目标

把 React Bits 的 `<MagicBento />` 视觉语言落到本项目，并且**不是做一个演示页**：

1. **所有卡片/容器**统一到同一套表面（渐变 + 顶部 1px 高光 + 柔和阴影 + 一圈跟指针走的边光）；
2. **运营总览**作为主战场：hero 首屏、调度三列、KPI 六格、最近工单、状态分布、库存条带、口径折叠全部套用；
3. 交互效果必须有**停帧条件**，不能因为"卡片多了"就让数据页掉帧；
4. 减少动效（系统偏好 + 站内开关）时**一个图层都不留**，而不是"动画时长设为 0"。

## 关键判断（为什么这样做）

| 判断 | 依据 | 排除了什么 |
|---|---|---|
| 移植成**指令** `v-bento`，不做 `<BentoCard>` 组件 | 现有容器已有语义（`<section class="card">`、`<article class="stat">`、`<details>`），换成组件会把类名、可访问性树与 e2e 选择器全部推倒 | 新建组件 + 逐页替换 |
| **一个全局 rAF + N 个元素**，不做每实例引擎 | 上游每个 `<MagicBento>` 实例自带循环与每卡 4 组弹簧积分器；运营总览一屏 15 张卡就是 15 套循环 | 照搬上游 `useLayoutEffect` 结构 |
| **颜色不进 JS**，由 CSS `--bento-glow-rgb` 决定 | 色调 = 状态色，改主题/改状态不该重建任何实例；也避免每帧读 `getComputedStyle` | 在 JS 里解析 hex → rgb |
| 图层用 `z-index:-1` + `isolation:isolate`，靠负层叠让光在**内容之下** | 不包一层 `.content`，就不改动既有 DOM 结构（表格、details、slot 全部原样） | 重建卡片内部结构 |
| 边光用 `mask-composite: exclude` 裁 1px 圈 | 只有裁成边圈，"沿边框发光 + 点击涟漪"才成立 | 整块径向渐变（会糊住内容） |
| 涟漪半径由 JS 逐帧写 `--bs-wr/--bs-wa` | 自定义属性做关键帧动画需要 `@property`，兼容面更窄且难调 | CSS `@property` 动画 |
| `v-bento` 只用于总览页与统计卡，**不全站自动挂载** | `isolation` 会改变层叠上下文；表单页/弹窗密集页存在 `position: fixed` 浮层，批量挂载是拿正确性换一致性 | MutationObserver 全站自动 attach |
| 全站 `.card` 改用 bento 表面（纯 CSS） | "所有卡片统一"用 token 就能做到，不需要 JS 参与；没有脚本时外观也成立 | 每页手动加类 |

## 踩坑（现象 → 根因 → 处理）

1. **首屏完全看不到边光**：探针读到 `--bs-near: 0.99` 却看不到亮边。
   → 读的是 `hero.querySelector('.bento__ring')`，命中的是嵌套的焦点卡（`--bento-glow-rgb` 也因此被读成焦点卡的色）。
   改用 `:scope > .bento__ring` 后确认边光正常，问题在**取样**不在实现。
2. **挂载后第一帧不量尺寸**：`measure()` 被 `now - lastMeasure >= 120ms` 挡住，`lastMeasure` 初值为 0。
   → 改成 `lastMeasure === 0 || 间隔够` 才跳过；同时卸载到 0 个目标时把 `lastMeasure/dirty` 复位。
3. **单测里第二次挂载永远不量**：模块级 `lastMeasure` 残留上一轮的时钟。
   → 同上（卸载即复位）；单测的假时钟也改为跨用例单调递增。
4. **站内"减少动效"开关对已挂载的卡片无效**：只在 `attach` 时判过一次。
   → `frame()` 每帧判一次，命中就把 `near/hot/wa` 清零并停帧；`bento.css` 再用
   `html[data-reduced-motion="true"]` 把图层 `display:none`，CSS/JS 两条腿都收。
5. **指针离开后光要 3 秒才归零**：指数衰减（τ=0.4s）本身就这样，不是 bug；
   但停帧条件必须写对，否则这 3 秒会一直跑 rAF。`busy` 只在 `|target - current| >= 0.002` 时为真。
6. **窄屏（≤1280）首屏右侧出现大片空白**：`.hero__inner` 变单列后 `.focus` 仍被 `max-width:520px` 限宽。
   → 单列时 `max-width: none`，焦点卡铺满面板宽度。
7. **节点顺序偶尔错**：`el.append(light, ring)` 后，ring 必须在 light 之后才能在边圈上盖住聚光。
   两者同为 `z-index:-1`，DOM 顺序即绘制顺序，注释里写死这条约束。

## 验证（本轮真实执行）

| 项 | 命令 | 结果 |
|---|---|---|
| 类型 | `npm run typecheck` | 0 error |
| Lint | `npm run lint` | 0 error（34 条既有 warning，均在未改动页面） |
| 单测 | `npm run test` | **71 / 71**（14 文件；新增 `bento.spec.ts` 4 项） |
| 构建 | `npm run build` | 通过（DashboardView 23.59 kB / gzip 8.36 kB） |
| axe | 真浏览器 + `@axe-core/playwright`（运营总览） | **0 违规 / 27 通过项** |
| 截图 | 1440×900、1600×1000、860×900；悬停/点击态 | 边光、聚光、涟漪均可见；0 console error |

### 单测锁死的四条性质（`tests/unit/bento.spec.ts`）

1. 挂载只追加两个 `aria-hidden` 装饰图层，不改文案、不加可聚焦元素；
2. 减少动效时**一个图层都不注入**；
3. 指针靠近写入 `--bs-near/--bs-hot`，离开后收回 0（假 rAF 队列推进，不依赖真实时间）；
4. 卸载后类名、图层、`--bs-*` 与 `--bento-spot-size` 全部还原。

## 可复用结论

- "卡片表面"与"卡片交互"要分层：表面用 token（CSS）就能全站统一，交互才需要 JS。
  这样"没有脚本 = 少了光，但样子仍然对"，也避免把视觉效果绑死在某个框架的组件里。
- 一屏 N 个元素做指针跟随，正确做法是**一个循环 + 逐元素早退**：
  先算到矩形的距离，超出衰减半径直接 `continue`，只有真正发光的元素才写样式。
- 负 `z-index` + `isolation` 是"不侵入 DOM 的装饰层"的通用手法；
  代价是容器成为层叠上下文，**含 `position: fixed` 浮层的容器不能套**，这条要写进使用限制。
