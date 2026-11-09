# 动效系统（Motion System）

> 目标：让全站的动效**有统一节奏、有明确目的、可被关闭、可被回收**。
> 不是"给每个组件加 transition"，而是建立一套可复用的编排规则。
>
> 令牌唯一来源：`frontend/src/styles/tokens.css`；关键帧与揭示规则：`frontend/src/styles/motion.css`；
> GSAP 唯一注册点：`frontend/src/motion/gsap.ts`。

---

## 1. 人格与三条底线

**人格：Premium（精密、克制、有重量）**。参考 motion-design 的 Premium 原型（350–600ms、无过冲），
但把缓动改为更适合深色场景的 `cubic-bezier(0.16,1,0.3,1)`（快出、慢入、无回弹）。

三条底线：

1. **不为动效牺牲可读性**：表格行、金额、状态徽标不做持续动画。
2. **不阻塞输入**：登录页镜头播放时，账号/口令输入框立即可用。
3. **可关闭**：`prefers-reduced-motion: reduce` 下，装饰动画关闭、信息性变化直接到终态。

---

## 2. 时长与缓动令牌

| 令牌 | 值 | 用途 |
|---|---|---|
| `--duration-instant` | 90ms | 按压、开关、hover 的即时反馈 |
| `--duration-fast` | 140ms | 退出、tooltip、tab 指示器 |
| `--duration-base` | 220ms | 卡片 hover、toast、下拉 |
| `--duration-slow` | 340ms | 卡片入场、页面切换 |
| `--duration-slower` | 480ms | 区块揭示、弹窗面板 |
| `--duration-cinematic` | 900ms | 仅登录/3D 镜头；不进数据页 |
| `--ease-standard` | `cubic-bezier(.2,0,0,1)` | 屏幕内状态变化 |
| `--ease-entrance` | `cubic-bezier(.16,1,.3,1)` | 入场（减速） |
| `--ease-exit` | `cubic-bezier(.4,0,1,1)` | 退场（加速） |
| `--ease-emphasized` | `cubic-bezier(.05,.7,.1,1)` | 进度条、分解展开 |
| `--ease-spring` | `cubic-bezier(.34,1.4,.64,1)` | 仅用于成功态的小回弹 |
| `--stagger-base` | 60ms | 标准级联（总预算 < 500ms） |
| `--motion-distance` | 14px | 揭示位移（不超过屏高 1/3） |

**禁止**：线性缓动做空间位移（spinner / progress 除外）；`duration > 600ms` 用在业务操作反馈上。

---

## 3. 页面动效分级

| 级别 | 页面 | 允许的动效 | 禁止 |
|---|---|---|---|
| L3 叙事 | 登录、Dashboard 首屏、3D 设备 | 镜头推进、背景光呼吸、数字滚动、分阶段拆解、共享元素 | 阻塞输入、自动循环播放超过 2 处 |
| L2 结构 | 工单列表/详情、设备、知识库 | 页面淡入位移、区块 stagger、表格骨架、抽屉/弹窗、状态徽标切换 | 大面积视差、滚动劫持 |
| L1 效率 | 系统管理、审计、配置、表单密集页 | 仅 hover/focus/press、toast、行高亮 | 入场 stagger、任何自动播放动画 |

> 判断标准：**用户来这里是"看"还是"干活"**。干活页面动效只做反馈，不做表演。

---

## 4. 组件级模式

### 4.1 页面切换

- `AppShell` 用 `<Transition name="page" mode="out-in">`，按 `route.path` 作 key。
- 进入：`opacity 0 → 1` + `translateY 12px → 0` + `blur 2px → 0`，340ms `ease-entrance`。
- 退出：`opacity 1 → 0` + `translateY -6px`，140ms `ease-exit`（比进入短，符合"进场比退场长"）。
- 不做全屏遮罩/黑场：维修系统要频繁跳页，遮罩会拖慢操作。

### 4.2 滚动揭示（`v-reveal`）

- 实现：共享 `IntersectionObserver` + CSS 类，**不是**每个元素一个 ScrollTrigger（列表页可能有上百个卡片）。
- 初态：`opacity 0 / translateY 16px / blur 4px`；`--reveal-index` 控制 stagger（`index % 8`）。
- 首屏元素在下一帧直接揭示，不等滚动。
- 只有 `document.documentElement.reveal-ready` 存在时才隐藏初态；脚本失败时内容保持可见。
- `reduced-motion` 下：全部直接终态。

### 4.3 数字滚动（`useCountUp`）

- 仅用于叙事数字（Dashboard 首屏的"全部工单"）。
- **KPI 卡片数字不滚动**：口径测试要读 `.stat__value`，滚动会造成读数为中间值。
- 数据到达后必须重新播放（`watch(target)`），否则首帧 target=0 会永远停在 0（本轮已实测并修复）。

### 4.4 微交互

| 元素 | 反馈 |
|---|---|
| 主按钮 | 顶部高光 + hover 时一道 620ms 斜向扫光；按压 `scale(.995)` |
| 次级按钮 | 背景 `surface-sunken`、边框加深、阴影从 xs → sm |
| 卡片 | `translateY(-1px)` + 阴影 sm → md；指标卡顶部色轨延展 |
| 输入框 | hover 边框加深；focus 主色边框 + 3px 柔光环 |
| 表格行 | 背景 `surface-sunken`；首列文字保持最深 |
| Toast | 从下 10px + `scale(.985)` 进入；退出向右 12px；底部 1px 计时条 |
| 弹窗/抽屉 | 面板 300–400ms 进入；遮罩 220ms 淡入；焦点进入与归还由组件负责 |

### 4.5 加载体系

| 场景 | 表现 |
|---|---|
| 页面数据 | 骨架与真实布局**同形同高**（表格 6 行 / KPI 6 格 / 调度 3 列） |
| 3D 模型 | 确定性进度条 + "构建结构模型…"，不是无限转圈 |
| 按钮提交 | 按钮内 14px spinner，宽度不变（不推动布局） |
| 图片/附件 | 缩略图骨架 + 上传进度（沿用既有逻辑） |

---

## 5. GSAP 使用规范

1. **唯一入口**：`ensureGsap()` 注册 `ScrollTrigger`、`Flip`；组件不自行 `registerPlugin`。
2. **默认值**：`ease: power3.out`、`duration: .5`、`overwrite: auto`。
3. **清理**：组件卸载必须 `kill()` 时间轴、取消 `requestAnimationFrame`、断开 `ResizeObserver/IntersectionObserver`。
   - `DeviceScene.dispose()`：几何体、克隆材质、环境贴图、PMREM、OrbitControls、renderer、canvas 全部释放。
   - `HeroScene.dispose()`：同上 + 移除 `pointermove` 监听。
4. **性能**：只动 `transform / opacity / filter`；`will-change` 只加在揭示元素上；3D 在 `document.hidden` 或不在视口时暂停渲染。
5. **降级**：`prefersReducedMotion()` 为真时，镜头/拆解/揭示一律 `set` 终态；`isLowPowerDevice()` 为真时 3D 降像素比、关阴影。

---

## 6. 3D 动效（设备拆解）

- **分阶段**而不是"同时飞 20 个件"：
  - stage 1（0–34%）：外壳/屏幕总成
  - stage 2（26–60%）：键盘/触控板/摄像头模组
  - stage 3（52–86%）：主板/散热/风扇/电池
  - stage 4（78–100%）：SSD/内存/接口/扬声器
- 每个阶段内部用 `smoothstep` 缓动，保证首尾速度为零。
- 相机：`frameModel`（取景）→ `resetView(preset)`（等距/前/后/顶）→ `focus(part)`（包围盒聚焦），
  全部 600–750ms `power3.inOut`；`reduced-motion` 下瞬时到位。
- 选中：材质自发光提升（克隆材质，避免串色），取消时精确还原原始 emissive。
- 隔离：非目标部件 `opacity .16`、关闭深度写入；保留空间参照，不直接隐藏。

---

## 7. 可访问性与验收

| 检查 | 方法 |
|---|---|
| 不因动效丢失信息 | 关闭动画后逐页对比截图（`reduced-motion` 上下文） |
| 焦点不被动画打断 | 弹窗/抽屉/命令面板的焦点进入、Esc 归还 |
| 无重复注册 | 路由往返 10 次后检查 `ScrollTrigger.getAll().length` 与 WebGL context 数量（本轮的 dispose 路径保证） |
| 无内存泄漏 | 3D 页面进出 5 次，`renderer.info.memory` 不持续增长（人工核对） |
| 键盘可用 | `keyboard.spec.ts`：Tab 顺序、焦点可见、可访问名 |
| 无障碍树 | `a11y-tree.spec.ts`：标题层级、tablist、live region、dialog |

> 已知限制：真人读屏测试未执行（作为开放验收项记录在 `FINAL-REPORT.md`）。
