# 三类设备高质量资产升级 · T-P729

2026-12-04 · `codex/stage2-integration` · 基线 `b709fa8`

## 开工与范围

- 【已核实】工作目录、origin、分支、初始干净工作区、`_reference/lims` 干净，`STATUS` 无其他文件占用。完成记忆 brief/match，核对现行设备类型/结构 ID/配件适配分离规范与 ADR-0088。
- 【已核实】原生 Blender 4.5.17 LTS、Node 22、Windows npm 10.9.9、Maven 3.8.8、Java 21、MySQL 8.0.44；项目预检仓库与文件预算通过。Bash 的 npm/Maven 包装器有解释器路径问题，改用 Windows `.cmd`，两者实际可执行。现有服务不动，QA 使用隔离实例。
- 【已核实】查询 `.agents/skills/device-asset-pipeline`、`.agents/skills/product-visual-qa`、`resource/models/` 与 2026-12-03 三维日记；复用既有 CAD、Blender、glTF Transform、Khronos 校验、Three.js 与两个业务入口，不新增运行时依赖，不改数据库、状态机、诊断与配件契约。
- 【已核实】读取参考图三张并独立确认旧版 Web 缺陷。工作拆为手机、平板、笔记本、共享封装、视觉 QA、Web QA；主理人负责兼容发布和证据汇编。候选先独立评审，再进入网页验收，不按面数授予质量通过。

## 路线裁决

- 不再把 Librem 5 作为阻塞条件。原模型仅研究参考，仍保留现有许可边界；所有新候选一律实际下载/导入或原创制作后再评估。
- 【已核实】`frontend/src/three` 的现有目录和 `deviceAssets.ts` 缺少本执行账户写权限，文件创建/源码补丁均失败；`frontend/public/assets/repair-models/` 和 `tools/models/` 可写。保持既有 v2 URL、根名、11/8/15 个稳定部件 ID，新增 `tools/models/stage-v3.mjs` 检查并生成带 `asset.extras.productionRevision` 的相容 GLB。原 v2 字节备份后才激活候选。此限制不以修改 ACL、提升权限或规避沙箱解决。
- 【已核实】KiCad 官方库使用 CC-BY-SA 4.0，电子设计及该设计的生成文件附有许可豁免。组件库自身保留原作者及许可，逐项记录来源与哈希；若作为独立组件资产再分发按保守授权处理。参考照片仅用于研究，不进入资产。

## 实产与选择

| 形态 | Blender 实际加工与来源 | 最终已装载 GLB | 稳定 ID / 三角面 |
|---|---|---:|---:|
| 手机 | Tevy 外壳切开封闭板，完整原创维修内部；136 处、10 类真实 KiCad 组件；独立镜筒、跨接柔排、主尾板、电池、铜圈及支撑件。 | 7,917,016 B | 11 / 230,680 |
| 平板 | CutiePi CAD + 固定版本 V2.3 制造数据，296 个 SMT/CAM 位置；202 KiCad、45 原创封装、10 原 CAD、39 测试点，双面 Gerber 材质（不使用照片）。 | 7,107,788 B | 8 / 604,284 |
| 笔记本 | 保留 Framework 13/Expansion Bay CAD，原创功能簇板卡、键帽、线束、热管、风扇、电池与 I/O；257 个 KiCad 封装。 | 7,010,800 B | 15 / 615,389 |

【已核实】共享封装从 KiCad 9.0.0 下载 13 STEP+13 WRL，并锁 SHA-256。13/13 STEP 实际 OCP 导入、三角化，WRL 对照最大毫米尺度误差 0.00124 mm；去重退化三角 39 个，不改变包围盒。PCB 解析测试板为原创位置夹具、25 个真实封装，不冒充实际电路；实际 CutiePi SMT 数据由平板组另行转换。完整复现及限制见 [组件手册](../../tools/models/v3-components/README.md)。PinePhone 实际下载/拆出 PCBA、中框、后盖导入 Blender，但授权不明，研究目录隔离；Framework16 ZIP 已实际下载和文本解析但未完成完整导入、规格与 13 不同；Sketchfab iPhone 12 实际下载接口 401；商业候选不付费、不交付。详细来源见 [资产登记](../../resource/models/ASSET-LICENSES.md)。

## 真实反馈与返修

- 【已核实】三张参考图实际物化；旧版同视口 baseline 21 张 Web 截图。独立视觉组先否决过曝、裁切、错误特写和裸板问题；笔记本三版补器件簇和接口，手机切开封闭壳/重建内部，平板修曝光、机械叠加、线束、CM4 板材及 8MB 超限。每类最终有组装、裸内部、爆炸、主板特写 Blender 实拍。
- 【已核实】平板首次 Web 候选即使 PCB 资产升级，视角仍显示反面并被屏幕挡住，独立 QA 不放行。`DeviceScene.ts` ACL 只读，但 `Device3DPanel.vue`、`DeviceModelLab.vue` 可写；复用 `setPartVisible` 和单次 `resetView('back')` 临时显示板卡元件侧，切换/复位恢复，保留手动隐藏状态；资产许可在同一面板显示。最终实验台、工单、档案主板特写独立复审通过。
- 【已核实】故障写入初测超时，夹具错误读取 `status` 而契约为 `statusCode`，并非产品阻断。修正为实际 S20 后，标记/回读/取消全部成功，随后修正重复"重置视角"按钮定位，再完整复跑通过。
- 【已核实】用户追加要求现场看到建模；通过 live Blender API 将三套编辑场景加载到独立 scene，实际移动 11 组手机部件，并现场构建板基材、按原始 KiCad 真实网格逐步贴装 21 个封装组，保存 `_logs/model-v3/live-demo.blend`（原未保存的默认 scene 仍在，不覆盖生产源工程）。

## 实测门禁与交付证据

| 项目 | 结果 |
|---|---|
| GLB | ✅ 三套候选及兼容发布文件均 8 MB 以下、原部件 ID 精确一致、每组有实际几何；Khronos 0 error/0 warning；Meshopt 扩展信息提示由真实浏览器解码补证。 |
| Web 实验台 | ✅ `tools/models/browser-review.mjs` 当前构建改前/后各三类，Edge 157 / 1440×900 / AMD Radeon 780M 真 WebGL，组装、正背侧、45%/100%、选中/复位、降级。最终 0 页面错误。 |
| 真实工单/档案 | ✅ `tools/models/repair-entry-review.mjs` 指向已隔离 13377 后端，三类 × 两入口，6 例加载/拆解/键盘/隔离/复位；6 次模拟 GLB 失载仍可选件；6 处结构范围 axe 0 违规。 |
| 故障落库 | ✅ `tools/models/v3-fault-review.mjs` 三类 S20 专用 `ASSET-QA-*` 工单标记/重进回读/取消，实际 6 次写请求、0 页面错误；平板复位无临时隐藏残留。 |
| 前端 | ✅ `npm --prefix frontend run build:release`，public 与 dist 的三套字节一致；类型检查通过，Vitest 86/86，ESLint 0 error、40 既有 warnings。 |
| 后端/DB | ⏸ 未改后端、迁移、状态机、权限、金额及库存契约；只使用 13377 隔离测试数据库及现有 API，未复跑后端全量测试。 |

证据目录 `_logs/model-v3/`：`lab-before/`、`lab-final/`、`repair-final/checks.json`、`fault-review-pass/fault-review.json`，原 v2 同视口与最终 Blender 对照 `comparison-v3.html`；独立 QA `qa/{baseline-review,blender-review,web-review}.md`。候选与源工程按形态分目录，发布目录兼容根名内嵌真实 revision/来源 SHA-256，最终发布和原 baseline 字节均可核验。

## 终裁与后续

【已核实】相对 v2 的质量实质提升，三类真实本地集成已完成；**不等于达到参考商业/真机照片级**。重点仍是手机/笔记本板卡微件密度与接口精度、平板高亮底板灰白、整体爆炸在小视口过小、笔记本聚焦角度。正式任务 T-P729 保留待后续提升，不因相对改进降低最终验收标准。现有 URL 兼容策略须在可写环境升级版本号并处理缓存。未购买商业模型、未改变系统业务规则、未提交/push 到远端。真人读屏、低配/真手机 GPU、全量物理碰撞和后端全量未测。
