# UI / Motion 技能盘点（2026-11-10）

> 来源：只读遍历 `C:\Users\142005\Desktop\skill`，核对每个仓库的 `SKILL.md`、核心说明、示例目录与 `LICENSE`。
> 本文不是技术方案副本；设计系统与动效规范仍以 `docs/ui-overhaul/MOTION-SYSTEM.md` 为权威。
> 边界：本轮未修改该个人目录，也未执行来源不明的安装脚本。下列“采用”只表示本项目允许的职责。

| 技能 | 本地版本 | 许可 | 运行条件 | 本项目采用方式 | 不承担 |
|---|---|---|---|---|---|
| `motion-design` | `f9a8a04` | MIT | 纯知识包 | **采用**：Premium 人格、时长/缓动、stagger 预算、三层动效、减动 | 不直接生成业务页面 |
| `gsap` | `aed9cfd` | MIT | 项目内已有 `gsap@3.13.0` | **采用**：Timeline、ScrollTrigger、清理与性能原则 | 不引入 Club 插件 |
| `hyperframes` | `cbe5dcb` | Apache-2.0 | Node + 独立渲染工程，需逐帧确定性 | **候选**：产品宣传片、登录/设备拆解镜头 | 不进入 Vue 运行时；本轮未产出成片 |
| `remotion` | `a2824c6` | 需独立核对 Remotion 许可 | React/Node 独立工程 | **候选**：程序化视频；主应用非 React，不进运行时 | 不作为业务依赖 |
| `video-shotcraft` | `1266a3e` | Apache-2.0 | Remotion 工程 + 镜头卡 + 素材 | **候选**：真实系统截图分镜、节奏与音效规划 | 不伪造功能，不使用真实 PII |
| `pixel2motion` | `e9faedb` | MIT | Python/Playwright + 位图 Logo | **不采用**：品牌标记已是手写 SVG，无需位图矢量化 | 不用于设备 3D、不引入运行时 |
| `hallmark` | `407fa68` | MIT | 设计评审 + sloplint | **参考**：反模板化、层级与页面整体性检查 | 不在既有设计系统上另起一套主题 |
| `openspec` | `3e4d5f0` | 核实仓库许可后使用 | CLI/工作流 | 不采用：本轮沿用项目既有 TODO/ADR 流程 | — |
| `social-analyzer` | `1ba0905` | 见仓库 LICENSE | Python + 网络检索 | 不采用：与本项目无关 | — |
| `tencentdb-agent-memory` | `2002196` | 见仓库 LICENSE | Docker/数据库 | 不采用：现有记忆治理已足够 | — |

## Motion.Lab

- 来源：`https://motionlab.uanx.online/skill`，站点声明 160 个动效、4 类（basic/text/interaction/advanced），提供 HTML/CSS/JS 与参数区间。
- 采用：`blur-in` 的“对焦式入场”、可参数化 distance/duration、`prefers-reduced-motion` 直接终态。
- 明确不采用：marquee、typewriter、持续 shake、neon 等干扰数据判读的效果；不逐字拷贝源码。
- 与 Apple 参考、现有设计系统的取舍见 `reference-research.md`。

## Craft Anything

- 本机 `Desktop/skill` 未发现 Craft Anything；当前环境也没有对应 MCP/CLI。
- 处理：不阻塞。以真实 Edge + Playwright 截图、computed style 取样和响应式尺寸检查替代，详见研究文档。
- 结论：Craft Anything 只适合 Clean Room 对照，不应成为产品依赖。

## 本轮实际接入

- `three@0.181.1`（MIT）与 `gsap@3.13.0` 已在 `package.json`，按需动态加载（`ADR-0088`）。
- 未新增任何运行时依赖。
- HyperFrames/Remotion/Video-Shotcraft 属于独立视频工程，如后续产出必须单独目录、单独渲染，不得塞进 Vue 业务页面。
