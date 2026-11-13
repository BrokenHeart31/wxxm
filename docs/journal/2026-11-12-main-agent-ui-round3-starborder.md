# 2026-11-12 · 主理人 · UI 第三轮：按钮轨道光 / 弹性列表 / 助手输入条

> 范围：`frontend/src/components/ui/{StarBorder,AnimatedList,PromptBar}.vue`（新增）
> 与 `AppButton.vue`、`CommandPalette.vue`、`AssistantConversationTab.vue`、`RepairAssistantPanel.vue`（改造）。
> 无后端改动、无新依赖、无 ADR（不改变技术栈，只替换展示层实现）。

## 目标

把三份 React Bits 组件（StarBorder / AnimatedList / PromptBar）落到 Vue 3 项目里，并且**不是贴一个示例页**：

1. 全站按钮获得统一的"沿轮廓跑的光"交互，而不是新增一个只有演示页在用的组件；
2. 命令面板与对话列表换成弹簧选中框的列表；
3. AI 助手输入条换成能承载"模型来源 / 指令模板 / 发送-停止"的输入条。

## 关键判断（为什么这样做）

| 判断 | 依据 | 排除了什么 |
|---|---|---|
| 组件重写，不引 React 运行时 | 项目是 Vue 3 + TS，引 React 会同时带来运行时与两套生命周期 | 用 React 微前端嵌三个按钮 |
| 不新增任何依赖 | 上游依赖 `motion` 与 `@hugeicons/*`；本项目已有 `AppIcon` 与 rAF 能力 | 为两处动画引入 motion / 图标库 |
| StarBorder 只画"光"，不画底色 | scoped 样式同权重相撞时由打包顺序决定胜负；底色/内边距必须留在 AppButton | 让 StarBorder 自带 surface，再在 AppButton 里逐条覆盖 |
| 默认 `hover="reveal"`，首次悬停才建画布 | 一屏几十个按钮 × 2x 画布 ≈ 每按钮 400KB；不悬停不该付这笔内存 | 照搬上游"常亮巡航"默认值 |
| `link` 变体不套光 | 文字链接没有边框，画一圈光会变成噪声 | 为统一而统一 |
| PromptBar 裁剪语音/附件 | 助手接口不支持附件；造一个点了没反应的入口比没有入口更糟 | 保留全部上游 props |
| PromptBar 保留 `/` 命令 | 命令只是"插入文本模板"，后端协议零改动 | 让前端伪造后端不存在的指令 |
| 模型选择接 `assistantApi.models()` 的结果 | 服务端已探测在线状态；前端不自己猜 | 前端硬编码"本地/云端"两项 |

## 踩坑（现象 → 根因 → 处理）

1. **所有按钮可能丢失内边距/底色**：`.star-border` 与 `.btn` 同为 `(0,2,0)` 权重，谁后注入谁赢。
   → StarBorder 基础类只保留"形状 + 画布"，底色/内边距/字体全部交给调用方；独立使用时才走 `--painted`。
2. **`@click` 在 AppButton 上静默失效**：组件有两个根（有光 / 无光的链接），Vue 不再自动透传 attrs。
   → `inheritAttrs: false` + 两个根显式 `v-bind="$attrs"`。
3. **禁用按钮仍在跑光**：`hover="none"` 在上游语义里是"不响应悬停"，不是"不画"。
   → 新增 `inert`，并在 `frame()` 里对 `disabled || inert` 清画布且不排帧。
4. **模型菜单点开即关**：按钮点击后 `focusInput()` 触发 textarea 的 `focus`，而 `focus` 又调用 `closeMenus()`。
   → 加 `selfFocus` 标志区分"工具按钮主动聚焦"与"用户自己点进输入框"。
5. **列表选中框不出现**：`syncRing()` 在 `setState()` 同一 tick 读 `el.dataset.state`，DOM 还没打补丁。
   → 选中框状态改为计算属性（读响应式 `states`），删掉读 DOM 的同步函数。
6. **画布遮罩把最后一行整行吃掉**：上游用 16 个 `calc()` 停点拼渐变，缩放窗口时容易算错。
   → 改成 4 停点单渐变（`transparent → #000 top → #000 100%-bottom → transparent`）。
7. **首次悬停光点从左上角开始**：懒初始化时 `state.width/height` 还是 0，`project()` 得到 0 号位。
   → 首次 `pointerenter` 先同步量一次尺寸，再投影指针位置。

## 验证（本轮真实执行）

| 项 | 命令 | 结果 |
|---|---|---|
| 类型 | `vue-tsc --noEmit` | 0 error |
| Lint | `eslint src` | 0 error（34 条既有 warning，均为未改动页面的换行规则） |
| 单测 | `vitest run` | 67/67 通过（13 文件） |
| 构建 | `vite build` | 通过；`AppButton` chunk 14.17 kB（gzip 5.63） |
| 视觉 | Playwright + 本机 Edge，`vite preview` | 登录页按钮：静止无光 / 悬停出光 / 按下双向扩散；列表选中框；PromptBar 的 `/`、`@`、模型菜单、发送→停止形变均截图核对 |
| 控制台 | 上述页面 | 0 pageerror / 0 console.error |

> 说明：全站截图（`T-P709`）仍需完整后端实例，本轮未跑；已用临时验页覆盖三个新组件的关键形态，验收后已删除该页面（`git status` 无残留）。

## 可复用结论

- **移植第三方交互组件的第一原则**：先判断"它的默认值是否为本项目的默认场景"。上游默认常亮、项目默认数据密集，直接照抄就是把性能债写进设计系统。
- **scoped 样式不是隔离**：子组件根节点同时带父子两个 scope id，权重相同时靠注入顺序。跨组件皮肤要么提权，要么分工（谁画形状、谁画表面）。
- **多根组件必须显式转发 attrs**，否则事件会静默消失——这类 bug 没有报错，只有"点了没反应"。

---

# 追加（同日）· 登录页背景：熔融金属（`T-P713`）

## 目标

登录页背景从"3D 设备舞台"换成 `MoltenMetal`（WebGL2 熔融金属流），配色必须落在项目色板内
（石墨底 + 玉石主色），且**不能压住标题与登录卡**。

## 做法

1. 新增 `components/ui/MoltenMetal.vue`：把上游的 React + WebGL2 组件重写为 Vue 3。
   - 顶点/片元着色器原样移植（折叠金属流 + 16 点鼠标热痕 + 8 个点击火团 + 开场点火）；
   - `settings` 由**原始值**（颜色 join 成 key、数值 props）派生，避免父组件每次重渲染都新建对象、
     把上游"无变化就停画"的优化打掉；
   - WebGL2 不可用 / 编译失败 → 静默移除 canvas，页面回落到原有的深色渐变；
   - `disabled` 语义之外新增 `paused`（站内"减少动效"开关）与 `prefersReduced()`（OS）双通道冻结；
   - 容器 `pointer-events: none`，永不拦截登录表单。
2. `LoginView` 移除 HeroScene（three.js 动态导入）改用它：
   - 全页 `-14%/-8%` 外扩铺底，`z-index:-3`；`mask` 从左到右淡入淡出；
   - 左侧加一层"必到 transparent"的压暗遮罩，保证标题 AA 对比；
   - `paused = ui.reducedMotion`；"重播动效"通过换 `key` 让金属重新点火。
3. `HeroScene.ts` 保留但标注"当前未被引用"：它是一套可复用的无交互产品舞台，删除走 git 历史即可。

## 踩坑（现象 → 根因 → 处理）

1. **背景几乎全黑，以为 shader 没跑**：其实是 CSS 的 `radial-gradient` 在最后一站之后会把该颜色
   **铺满整个元素**，于是"局部压暗"变成了"全屏 0.9 黑"。→ 所有压暗层的最后一站必须显式 `transparent`。
2. **同一套参数在 600×420 的验收页里很亮，在 1440×900 的登录页里很暗**：不是分辨率问题，是
   那一次登录页还留着上一轮试验的 `scale=1.5 / detail=3`（低折叠层数=几乎没有高光丝）。
   → 定位手段：在 `render()` 里临时把实际 uniform 写进 `dataset`，两边对比，5 分钟排掉"玄学"。
3. **亮部过曝、右上角一团白**：`brightness` 与 `glow` 同乘，调一个没用。→ 以参考示例
   （glow 1.8 / thickness 1.37 / brightness 1.5）为基线，再压到 1.65/1.3，并补一层顶部压暗。
4. **移动端背景抢卡片**：媒体查询里把 `opacity` 降到 0.52 并扩大外扩范围。

## 验证

- `vue-tsc` 0 错；`eslint src` 0 error；`vite build` 通过；`vitest 67/67`。
- Playwright + Edge（SwiftShader）截图：桌面 1440×900、移动 390×844、站内"减少动效"、OS `reduced-motion`
  四种状态，背景均正常（冻结而非空白），0 console error。
- 登录页不再加载 three.js（`HeroScene` 退出登录路由），`DeviceScene` chunk 只在工单工作台加载。

## 可复用结论

- **CSS 渐变没有"边界"概念**：最后一站之后颜色继续铺满。任何"局部压暗"都必须以 `transparent` 收尾。
- **效果调不出来时先量参数，不要继续猜**：把运行期 uniform 打到 `dataset` 上对比，比反复改数值快一个数量级。
- **背景特效的验收标准不是"好看"，是"文字还读得清"**：先定遮罩与对比度，再调亮度。
