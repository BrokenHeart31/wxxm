# 2026-11-10 · P7 UI 精修：角色工作台、动效偏好与 3D 可靠性

## 启动清单

- 执行：主理人 Agent；任务 `T-P631`~`T-P634`；分支 `feat/ui-premium-refinement`。
- A1 ✅ `/d/wxxm`，remote `BrokenHeart31/wxxm.git`。
- A2 ✅ 开工时 `main@1db7ce0` clean，随后新建任务分支；无未跟踪业务改动。
- A3 ✅ 最近提交为既有 P7 UI/布局修复；STATUS 无占用，无冲突。
- A4 ✅ `_reference/lims@f557e0c` porcelain 为空。
- A5 ✅ `bash scripts/preflight.sh`：工具链与预算通过；8081/5174/3306/11434 为既有服务；PATH Java 8 仅后端编译风险，本轮不改后端。
- B6 ✅ 读记忆 INDEX；其新鲜度与 HANDOFF 有旧描述，当前态以代码/本轮命令为准。
- B7~B10 ✅ 读 STATUS/HANDOFF/DECISIONS/TODO；保留 ADR-0052/0060/0083/0088 与 P2 冻结边界。
- C11~C13 ✅ 检索 `.agents/skills`、`docs/knowledge`、P7/P6 journal；复用现有设计系统与截图脚本，不重建框架。
- C14 ✅ 实读 Motion.Lab `/skill` 与本地 motion-design/hyperframes/pixel2motion/video-shotcraft 核心说明。
- D15~D18 ✅ 定位 `DashboardView`、`DeviceScene`、`builders`、`Device3DPanel`、登录与动效入口；测试复用 `dashboard-data.spec`、`dashboard.spec`、UI 截图脚本；不改 backend/db/API/RBAC/状态机。
- E19~E22 ✅ 已在 STATUS 声明文件 Owner 与 DoD。

### 三句话现状

1. 【已核实】仓库已有一套 P7 设计系统和三类程序化 3D，不是从零开始；本轮以修正真实缺口为主，避免重复重写。
2. 【已核实】`FIN` 有 `order:read` 但无 `part:read`，Dashboard 的无条件库存请求会把整页拖入错误态；其他角色也共用同一套运营队列，未形成角色工作入口。
3. 【已核实】3D 平板扬声器为空 Group、正交拾取仍用透视相机、相机 tween 未统一回收；登录页动效只读 OS 偏好，缺少用户开关。

## 目标与范围

- 七角色以现有真实 API/权限得到不同队列、指标和快捷入口；不伪造负责人或财务汇总。
- 增加持久化“减少动态效果”开关，并精修登录页层级和主视觉，登录始终立即可用。
- 修复平板空部件、正交拾取/聚焦、模型切换 tween 残留、上下文丢失降级与假进度。
- 不修改历史 journal，尤其保留 `2026-11-05-lead-local-run-and-demo.md`；不修改 backend/db。

## 检索与取舍

- Motion.Lab：采用分类和参数化思路；不导入 160 个效果，不采用跑马灯/打字机/持续摇晃。
- motion-design：沿用 Premium 人格、三层动效与 stagger 预算；业务表不持续运动。
- HyperFrames/Remotion/video-shotcraft：本地资料可用，但视频需要独立渲染链；本轮先修产品真实功能，若未形成成片必须如实登记，不以截图冒充视频。
- Pixel2Motion：适合品牌矢量标志动画，不适合设备模型或业务运行时；本轮品牌已 SVG 化，无需再引入转换工具。
- Craft Anything：本地目录未发现，不阻塞；采用真实浏览器截图与 computed style 复核。

## 验证与收尾

- `corepack pnpm typecheck`：0 错。
- `corepack pnpm build`：成功；主包 177.34KB(gzip69.21)，`builders` 517.40KB 按需。
- `corepack pnpm exec vitest run`：13 文件 / **67 通过**。新增 role/builders/ui-preferences 单测；修复 client.spec 的 mock `headers` 与 route-registry 过期 `planned` 断言。
- `corepack pnpm lint`：0 error / 7 既有排版 warning（非本轮新增）。
- 浏览器：七角色 × 七分辨率 49 张 fixture 视觉检查，横向溢出 0；FIN `/api/parts` 请求 0。
- 3D 浏览器：canvas=1；正交点击命中“主板”；平板四扬声器真实选中；切手机清空；WebGL context lost 显示降级且工具条隐藏；console/http API error 0。
- 减动：localStorage=1、html data 属性 true、login canvas=0；刷新后保持且登录表单立即可见。
- 登录：1440/390/360 无横向溢出；3D 舞台右侧化，移动端保留低透明度场景。

### 踩坑

- `run-artifacts` 下探针脚本被 ESLint 纳入 → 加入 ignore；这些是生成产物，不是源码。
- 本机 5174 实际服务是 `vite preview`，不热更新；只改源码截图会误判，必须重新 build。
- 现有 8081 演示实例与 env 口令不一致（dev/demo/IT 均 401）；没有擅自重置共享账号，改用隔离 fixture 做**视觉**验收，并在报告中明确不能替代真实 e2e。
- 3D 平板复用手机缩放装配，空 Group 会导致聚焦/投影 NaN；已改为真实网格并用结构单测锁定。
- 正交模式原来只替换渲染相机，raycast 仍用透视相机；现在统一 activeCamera。平板正交取景改为按真实包围盒计算。

### 收尾结论

- 可交付：七角色工作台、登录、减动、3D 可靠性、单测与构建、视觉证据。
- 提交：`1b498bb` 角色/减动 · `6f63410` 登录 · `6325e2c` 3D · `d0a65d9` 测试基线 · 本文件与三件套随收尾提交。
- 未做：视频、真实 GLB、真实七角色 e2e、Lighthouse、真人读屏。原因与下一步见 `docs/design/ui-revamp/FINAL-REPORT.md` 与 `HANDOFF.md`。

