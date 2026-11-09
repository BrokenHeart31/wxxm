# 参考研究（Phase 0 · 设计研究）

> 目的：本轮不是"换配色"，而是重建视觉语言。研究必须先于编码，且要留下**可复核的证据**：
> 看过什么、用什么方式看、提取了哪条原则、用在哪里、哪些明确不用。
>
> 研究时间：2026-11-09。执行者：单一 Agent（主理人兼实现）。

---

## 1. 研究方法与边界

| 来源 | 方式 | 证据 |
|---|---|---|
| Motion.Lab | 站点 `/skill` 页 + 本地技能库 `skill/` 交叉核对 | 抓取 SKILL 预览：160 个动效 / 4 分类 / HTML+CSS+JS 三段式 / 参数区间 |
| motion-design（LottieFiles） | 本地完整阅读 `SKILL.md`（315 行）与子文档目录 | 时长表、缓动族、stagger 预算、1/3 规则、三层动效 |
| GSAP 技能库 | 本地 `skill/gsap/skills/*` 目录与 `llms.txt` | 插件清单（ScrollTrigger/Flip/Timeline/Utils）与性能建议 |
| Apple 官网 | **真实浏览器**（Playwright + Edge）访问 `/macbook-pro/`，1440×900，取样 DOM 计算样式并截图 | `h1=34px/600/-0.374px`，产品区高 2073px，首屏无 sticky、无 video/canvas（懒加载），正文 `SF Pro Text` |
| HyperFrames / Remotion | 本地技能目录 + 官方文档结构 | 用于产品演示视频的可行性判断（见 §6，本轮未产出成片） |

**没有做的事（如实记录）**：
- 未逐条运行 Motion.Lab 全部 160 个动效（只按分类抽样读源码结构与参数），因此不声称"完整掌握 160 个"。
- Craft Anything Early Alpha 未接入：其收益主要是"复刻对照"，本轮用 Playwright 截图 + 计算样式取样达到同等目的，避免在工具配置上耗时。
- Apple 页面为动态站点，首屏 DOM 中产品图未全部加载；结论只基于已渲染部分与计算样式。

---

## 2. Motion.Lab：动效库的"组织方式"比单个效果更值得学

### 2.1 它的结构

- 每个动效 = `id` + 中文名 + 难度 + 参数表 + HTML/CSS/JS 三段代码 + 在线预览。
- 分类：basic（42）/ text / interaction / advanced（Canvas、Three.js、GLSL、物理）。
- 参数通过 CSS 自定义属性（`--duration`、`--distance`）或 JS 变量暴露，默认值可直接跑。

### 2.2 取样到的具体参数（原文可复核）

| 动效 | 关键实现 | 参数 |
|---|---|---|
| `fade-in-up` | `@keyframes fadeInUp` + `translateY(var(--distance))` | duration 0.2–3s（默认 0.8），distance 10–80px（默认 20） |
| `zoom-bounce` | `cubic-bezier(0.34, 1.56, 0.64, 1)` 缩放 | duration 0.3–2s（默认 0.8） |
| `blur-in` | `filter: blur()` → 0 | — |
| `pulse` | `scale(1 → 1+intensity)` | 周期 0.5–3s，强度 0.05–0.4 |
| `shake` | 左右位移 ±8px | 0.2–1.5s |
| `marquee` | `translateX(0 → -50%)` 线性无限 | 5–30s |

### 2.3 采用 / 不采用

| 决策 | 内容 | 理由 |
|---|---|---|
| 采用 | `blur-in` 的"模糊→清晰"作为页面/卡片的**主入场**（不是纯淡入） | 在深色场景中比透明度更有"对焦"感，且只动 filter/transform |
| 采用 | 参数化的距离与时长（`--reveal-distance`、`--reveal-blur`） | 让同一套揭示逻辑适配首屏/列表/弹窗 |
| 采用 | `prefers-reduced-motion` 下"直接终态"的思路 | 与项目无障碍基线一致；装饰性动画直接关闭 |
| 不采用 | `marquee`、`typewriter`、`shake`、`heartbeat`、`neon` 类效果 | 维修系统需要稳定阅读；滚动文字与闪烁会干扰数据判读 |
| 不采用 | 逐字复制的 CSS/JS 代码 | Motion.Lab 用于**学习参数关系**；本项目按自己的令牌重写，避免许可与风格混杂 |

---

## 3. motion-design：把"动画"提升为"编排"

### 3.1 直接落到令牌的结论

- **Premium 人格**：350–600ms、`cubic-bezier(0.4,0,0.2,1)`、无过冲。本项目取 340–480ms 作为卡片/页面区间，缓动改为更"快出慢入"的 `cubic-bezier(0.16,1,0.3,1)`（entrance）。
- **时长表**：微反馈 80–120ms；按钮 120–180ms；卡片 200–350ms；弹窗 300–400ms；页面切换 400–600ms；叙事揭示 600–1200ms。→ 本项目的 `--duration-instant/fast/base/slow/slower/cinematic` = 90/140/220/340/480/900。
- **进场比退场长 30–50%**：退场统一 140ms，进场 340–480ms。
- **stagger 预算**：微级联 20–40ms、标准 50–100ms、戏剧 100–200ms，总时长 < 500ms。→ `--stagger-base: 60ms`，且 `v-reveal` 用 `index % 8` 限制总量。
- **1/3 规则**：同屏同时运动元素不超过 1/3；单次位移不超过屏高 1/3。→ 页面揭示最多 8 个元素分批，位移 14–28px。
- **三层动效**：primary（内容入场）+ secondary（阴影/图标跟随）+ ambient（背景光/网格）。→ Dashboard 首屏与登录页按三层实现，表格页只保留 primary。

### 3.2 明确拒绝的做法

- 全站统一的"每个卡片都浮起来"（廉价感，且影响表格扫读）。
- 线性缓动做空间位移（只允许 spinner / progress 使用 linear）。
- 用 opacity 单独表达状态变化（必须搭配位移或缩放，避免"闪烁式"反馈）。

---

## 4. Apple 官网：学"叙事与留白"，不学"品牌素材"

### 4.1 真实取样（1440×900，`/macbook-pro/`）

- `h1`：34px / 600 / 字距 −0.374px / 行高 50px。标题并不巨大，**视觉重量来自产品图与留白**。
- 首屏结构：极窄的全局导航（约 44px 高）+ 一整块产品舞台（section 高度 2073px）+ 居中文本栈。
- 文本栈顺序：橙色 "New" 眉标 → 产品名 → 技术副标（PROLED XDR Display）→ 一句话价值 → 价格/分期 → 蓝色胶囊 CTA → 文字链接。
- 颜色：纯黑背景 + 白字 + 单一强调色（橙/蓝），没有渐变边框、没有发光卡片。
- 首屏无 sticky、无 video/canvas（滚动后才加载），说明**动效是渐进的，不是首屏堆满**。

### 4.2 提取并落地的五条原则

1. **一屏只讲一件事**：登录页只讲"设备 + 可追溯"，Dashboard 首屏只讲"现在谁在等"。
2. **图像承担叙事，文字承担信息**：登录页 3D 设备不是背景装饰，而是"我们在修什么"的说明；Dashboard 首屏的深色面板只放标题 + 两个真实数字 + 一条最久等待工单。
3. **留白是结构，不是空白**：页面最大宽度 1560px，栅格用 12 列思维；内容区左右 28px 起步，模块间距 18px，标题与正文 8px 节奏。
4. **克制的强调色**：玉石绿只用于主操作、当前状态、3D 光；警告/危险各自成对（底色+文字），不做"彩虹后台"。
5. **CTA 收敛**：一个区域最多一个主按钮（胶囊/实色），其余为次级或文字链接。

### 4.3 明确不做

- 不复制 Apple 的图片、视频、字体文件、布局模板与文案。
- 不在数据页做"滚动劫持"（scroll-jacking）；Apple 的产品页可以，工单列表不可以。
- 不为每个页面加大视频/大 3D；3D 只在登录、设备结构、Dashboard 首屏三处出现。

---

## 5. 本地技能库清单（实读，不是只看名字）

| 技能 | 能做什么 | 本轮用法 |
|---|---|---|
| `motion-design` | 动效原则、节奏、stagger、层级、无障碍 | 直接决定 Motion Token 与 `v-reveal` 规则 |
| `gsap`（core/timeline/scrolltrigger/plugins/performance） | 时间轴、滚动触发、Flip、性能与清理 | 统一 `motion/gsap.ts` 注册；场景与镜头用 timeline；不做全站 ScrollTrigger |
| `hallmark` | 网站设计评审与风格体系 | 用于检查"设计语言是否统一"（标题/间距/强调色） |
| `hyperframes` | 页面逐帧渲染成视频 | 评估后本轮**未产出**成片（见 §6） |
| `remotion` | React 合成视频 | 主项目非 React，不引入运行时；仅评估独立工具链 |
| `video-shotcraft` | 分镜、镜头、节奏 | 同上，未产出成片 |
| `pixel2motion` | Logo 动效/品牌动效 | 仅借鉴"标记动画"的节奏，不引入依赖 |
| `openspec` / `social-analyzer` / `tencentdb-agent-memory` | 与本轮视觉无关 | 未使用 |

---

## 6. 视频能力的真实结论

- **HyperFrames / Remotion 本轮未产出可播放成片**。原因不是"不会用"，而是：
  1. 二者都需要独立的 Node/React 工具链与浏览器渲染管线，接入会显著扩大本轮改动面；
  2. 本轮优先级是"系统本身可交互的 3D 与动效"，静态录屏式宣传片对验收价值低于真实交互；
  3. 仓库不引入未验证的重依赖。
- 已交付的替代物：`ui-shot` / `ui-3d-shot` 脚本可重复产出**真实运行截图**（登录、Dashboard、3D 拆解四态），
  并在 `docs/ui-overhaul/screenshots/` 留档。它们不是"宣传片"，但可复核、可重放，符合"可验证优先"。
- 后续若要成片：以 `vite preview` 的稳定页面为源，HyperFrames 逐帧渲染 12–15 秒登录/拆解镜头，
  单独放在 `tools/video/`，不进入前端运行时。

---

## 7. 许可与合规

- **Motion.Lab**：仅学习分类、参数区间与实现思路，未逐字拷贝代码或素材。
- **GSAP**：标准版免费（含 ScrollTrigger/Flip），商用需遵守其标准许可；本项目未使用 Club 插件（SplitText/MorphSVG 等）。
- **three.js**：MIT。
- **Apple**：仅做设计研究与截图分析，截图不入库、不随产品发布。
- **本项目 3D 模型**：程序化生成，无第三方模型/贴图；页面明确标注"示意模型"。
