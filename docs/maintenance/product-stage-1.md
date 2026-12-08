# 产品迭代阶段一 · 现状、工具与验收基线

2026-11-25 · `T-P720` · 代码基线 `60601ce`

## 1. 结论与工作边界

【已核实】平台具备从报修到交付的工单状态机、确定性保修规则、报价与库存台账、质检与报告、售后、知识库与系统管理。服务端下发工单操作能力，前端已具备角色工作台、分阶段详情、设计令牌及三种可拆装示意模型。阶段一以现有体验为视觉基线，交付可执行的修复顺序与之后每阶段的验收条件。

【已核实】本轮由主理人运行独立实例与执行浏览器走查，另由三个独立 Agent 分别核对业务与 UX、资产与授权、工程门禁与无障碍。交叉核对了领域模型、架构、数据库设计、端点契约、单测、脚本、Git 历史和 Round-4 证据。参考仓库 `f557e0c` 保持只读。当前生产代码、依赖清单、迁移脚本与测试标准保持原样。

| 核查链 | 来源 | 可延续的机制 |
|---|---|---|
| 产品、状态与规则 | [领域模型](../design/02-domain-model.md)、[架构](../design/07-domain-arch.md)、[工单契约](../api/endpoints-order.md) | 统一状态动作、版本检查、事务和追加式日志，保修裁决权限与诊断分离 |
| 数据、报价和交付 | [数据库设计](../design/09-db-schema.md)、[报价与配件](../api/endpoints-quote-part.md)、[质检与报告](../api/endpoints-qc-report.md) | Flyway 唯一迁移链、库存台账及金额规则、证据版本关联 |
| 知识与权限 | [知识契约](../api/endpoints-knowledge.md)、[助手契约](../api/endpoints-assistant.md)、[管理契约](../api/endpoints-admin-p6r2.md) | 规则与助手分离，来源引用、角色和数据范围分开判定 |
| UI 与历史 | [设计系统](../design/20-ui-design-system.md)、[信息架构](../design/21-ui-information-architecture.md)、[OEM 研究](../design/22-oem-repair-ux-research.md)、[Round-4 报告](ROUND-4-REPORT.md) | 青绿与墨色主基调、品牌登录、路由与导航同源、阶段条、单主动作和 2D 降级 |

## 2. 当前问题与优先级

P0 影响权限边界或阻断主流程。P1 影响数据可追溯、关键界面可用或安全姿态。P2 影响效率、视觉或维护性。

| 优先级 | 发现与本轮证据 | 后续验收方向 |
|---|---|---|
| P0 · 工单写入范围 | 【已核实·静态】`backend/src/main/java/com/wxxm/service/order/OrderActionService.java:186–207,253–258` 在统一状态入口检查状态、权限码与版本，未接入 `OrderAccessGuard` 的订单写入范围。实际越范围写入未复验。Round-4 的 MGR 结论与 `OrderAccessGuard.java:65–79,104–150` 及 `DataScopeResolver.java:34` 所示豁免口径冲突。 | `T-P721` 先对齐契约、角色、网点与资源维度，再接共享守卫。保留终态及 HTTP 语义，拒绝路径的工单版本、台账与流水无增量。 |
| P0 · R121 保修裁决 | 【已核实·静态】`frontend/src/views/OrderDetailView.vue:619–627` 仅展示结论，`backend/src/main/java/com/wxxm/controller/WarrantyController.java:38–53` 提供评估与裁决接口，`OrderActionService.java:327–335` 要求裁决后才提交诊断。Round-4 使用接口辅助通过该节点。 | `T-P721` 在诊断、网点待办与工单详情共用待裁决入口，显示规则建议、版本、来源与裁决理由。角色切换后完全通过浏览器完成。 |
| P1 · 3D 数据完整性 | 【已核实·静态】`backend/src/main/java/com/wxxm/service/order/OrderFaultPartService.java:73–116,134–141` 检查权限和长度，缺少阶段与型号目录成员校验，未知类型默认手机。`frontend/src/components/domain/Device3DPanel.vue:672–697` 有写操作入口，终态 70 仍展示设备区。 | `T-P722` 结合共用权限、阶段和目录校验保护历史部件。3D 标记刷新后回读，未知型号或 SKU 显式降级。 |
| P1 · R123 退出会话 | 【已核实·静态】`backend/src/main/java/com/wxxm/service/AuthService.java:180–185` 退出记录审计，`backend/src/main/resources/application.yml:58` 配置访问令牌寿命 1800 秒。【文档记载-未复验】Round-4 退出后旧令牌仍可读。 | 独立认证变更中明确当前会话、其他会话与续期边界，验证服务端撤销与审计。 |
| P1 · R131 管理首页在干净库出错 | 【已核实·浏览器】新 MySQL V20 演示库打开系统管理首页，`GET /api/admin/system/home` 查询失败。`backend/src/main/java/com/wxxm/mapper/AdminQueryMapper.java:356–362` 使用 `target`，`db/migrations/V16__system_admin_audit_and_permissions.sql:41–42` 的列是 `target_type` 与 `target_id`。 | 使用现行审计字段构造页面摘要，保留响应契约。在新迁移库验证空审计及含用户变更两种情况。 |
| P1 · 交付附件演示链不完整 | 【已核实·浏览器】官方种子包含签收和 NFF 照片元数据，空附件根两条内容请求均为 HTTP 404。 | 补正式种子文件生产与一致性检查，验收实际预览和下载。演示 fixture 缺文件不能证明线上存储损坏。 |
| P1 · 无障碍 | 【已核实·浏览器】知识库索引进度条无可访问名称。390×844 工单阶段条溢出区不可用键盘获取焦点。移动导航打开后 Escape 未关闭。 | `T-P723` 补语义和焦点行为，恢复严格 axe 与键盘基线。合并后的标签页应按现有可访问名称测试。 |
| P1 · 展示模型与真实结构 | 【已核实】Git 无 GLB、glTF、Blend 或 STEP，三类均由 `frontend/src/three/builders.ts` 生成。已有相机、选取、滚动拆解与业务标记。 | 手机先达到可辨识的独立装配和部件证据联动。没有足够结构证据时保留“通用结构示意”。 |
| P2 · 看板与列表 | 【已核实】新库看板重载到待处理调度出现共 18 条 API 请求，其中工单 13、配件 4。`frontend/src/views/DashboardView.vue:273–314` 等库存查询完成才清骨架。`frontend/src/views/OrdersView.vue:243,316` 有模糊匹配提示和日期输出缺陷，`RepairOrderMapper.java:195` 使用精确匹配。`OrdersView.vue:132` 日期止点漏毫秒尾数。 | 按角色先呈现今日待办，加载期间给出明确状态。单号与 SN 查询给出真实匹配语义，使用半开日期区间，交付时间统一格式。 |
| P2 · 工作区交互 | 【已核实·静态】`frontend/src/views/OrderDetailView.vue:489–514` 更多操作声明菜单语义，缺组合键盘行为。`frontend/src/views/KnowledgeView.vue:250–285` 将检索实现术语放在用户操作区。 | 收敛首屏重复动作与开发术语，保留操作反馈和证据入口。更多操作按标准菜单键盘行为实现，或改为原生展开列表。 |
| P2 · 3D 取景与生命周期 | 【已核实·浏览器】手机 100% 拆解的模型有裁切，暗部层级难分。`frontend/src/three/DeviceScene.ts:241–262,548–579` 在可见时持续绘制并周期投影部件，镜头与拆解多处超过 450 ms。 | 分别按组装、完全拆解及聚焦目标计算取景，保持结构辨识。交互和资源就绪时恢复绘制。减动、资源释放、异步加载和 WebGL 丢失单独测试。 |

【推断】优先交付权限与保修闭环，再优化诊断与质保追溯首屏。先统一证据和下一操作的呈现，再按角色压缩筛选与说明。视觉升级应保留当前品牌、表格节奏与信息密度，允许登录场景和设备区使用更完整的材质、镜头及过渡。同时保留非 WebGL 路径。

## 3. 能力核查

【已核实】Windows、Git 2.56.0、JDK 21.0.12.1、Maven 3.8.8、Node 22.23.5、MySQL 8.0.44、内置 Python 3.12.14 可用。业务编译目标是 Java 17。Shell 的 `bash` 命中 WSL 并被拒，显式 Git Bash 能启动但其 `/usr` 解释器布局及 PATH 导致 npm、Maven 和 Python 探针失真。PowerShell 明确可执行路径可完成构建。Maven 离线使用现有 `settings.xml` 与缓存，缓存镜像 ID 必须匹配。浏览器 QA 不走会重置库存的现有 E2E 全局前置。

| 能力 | 来源、许可与兼容性 | 最小验证 / 采用决策 |
|---|---|---|
| OpenAI frontend-skill | 官方文章可读，文章指向的 curated 技能目录本轮访问返回 404，独立分发授权待可取得的发布件确认。 [官方文章](https://developers.openai.com/blog/designing-delightful-frontends-with-gpt-5-4) | 评估了设计与截图闭环，采用项目设计令牌和现有交互基线，外部技能未安装。 |
| Playwright Interactive | OpenAI `skills` 仓库的 curated 技能，使用可持久化 Node REPL 和 Playwright。 [技能](https://github.com/openai/skills/tree/main/skills/.curated/playwright-interactive) · [许可证](https://github.com/openai/skills/blob/main/LICENSE) | 项目已有 Playwright 1.64.1，真实 Edge 能启动、登录、点击、截图、跑 axe。当前采用可复跑测试驱动，技能包未安装。 |
| Ego Browser / Playwright + axe | 已有 Ego CLI，项目 `playwright-core` 与 `@axe-core/playwright` 已锁定。 [Playwright 许可证](https://github.com/microsoft/playwright/blob/main/LICENSE) · [axe 许可证](https://github.com/dequelabs/axe-core/blob/develop/LICENSE) | 默认沙箱无法连接 Ego bootstrap，单次授权后实测登录页快照。Playwright + Edge 157.0.4341.60 正常执行截图和无障碍扫描，无新浏览器安装。 |
| UI/UX Pro Max | 仓库根许可证 MIT。CLI 与子技能的发布范围需按选择的版本再核对。 [发布仓库](https://github.com/nextlevelbuilder/ui-ux-pro-max-skill) · [许可证](https://github.com/nextlevelbuilder/ui-ux-pro-max-skill/blob/main/LICENSE) | 检视其通用设计检索能力，项目已有令牌与产品验收流程。未安装，未调用。 |
| Three.js Skills | 社区 Skills 与 Three.js 均列 MIT。采用与已锁定的 Three.js r181 一致的接口。 [社区 Skills](https://github.com/CloudAI-X/threejs-skills) · [Three.js 许可证](https://github.com/mrdoob/three.js/blob/dev/LICENSE) · [GSAP 许可](https://gsap.com/standard-license/) | Three `GLTFLoader` 解析了自建测试 GLB 的部件节点与 `extras`，GSAP 3.13.0 暂停时间轴定位到 50% 正确。社区技能未安装。 |
| Blender / Blender MCP | Blender GPL，可用于制作和导出项目资产。第三方 MCP 源码许可 MIT，提供本地 socket、Python 执行与可选外部服务，接入前核对权限与遥测条款。 [Blender 许可](https://www.blender.org/about/license/) · [MCP 许可证](https://github.com/ahujasid/mcp-for-blender/blob/main/LICENSE) · [服务条款](https://github.com/ahujasid/mcp-for-blender/blob/main/TERMS_AND_CONDITIONS.md) | PATH 与常见安装目录未找到 Blender/FreeCAD，未握手。优先在 Windows 便携环境验证 Blender CLI 导出，之后再评估 MCP。 |
| Chrome DevTools MCP | 发布版 1.14.0，Apache-2.0，Node 22.12+ 可用。浏览器连接可访问页面与网络数据。 [官方仓库](https://github.com/ChromeDevTools/chrome-devtools-mcp) | npm 元数据可查，MCP 未安装或握手。用既有 Playwright/CDP 做独立浏览器性能取样，后续需要专用追踪时再接。 |
| Context7 | `@upstash/context7-mcp` 4.8.0，MIT，Node ≥20.18.1，外部服务可选密钥提高限额。 [官方说明](https://github.com/upstash/context7/blob/master/packages/mcp/README.md) | npm 元数据可查，未配置或调用。当前逐项使用官方文档。 |
| glTF Transform | CLI 4.5.1，MIT，Node ≥20。 [CLI 手册](https://gltf-transform.dev/cli) | 在 `_logs/product-stage1/gltf-tools` 锁定安装，`--version` 与 `inspect` 通过。npm audit 报 4 个 moderate 依赖条目，仅对受控测试夹具使用。候选外部资产验证前复查依赖。 |
| Khronos glTF Validator | npm 2.0.0-dev.3.10，Apache-2.0。 [官方验证器](https://github.com/KhronosGroup/glTF-Validator) | 同一隔离前缀安装，自建三角面 GLB 返回 0 error / 0 warning；该夹具仅用于验证工具调用。 |
| 工程与安全 | Maven、Vitest、ESLint、vue-tsc、npm audit、项目文档门禁；E2E 浏览器使用隔离测试账号。 | 见 §6。ClamAV 测试有已知失败，真实扫描与云端生成另验。 |

## 4. 三维资产与手机样板

候选来源、授权与范围见 [第三方素材登记](../../resource/models/ASSET-LICENSES.md)。手机和平板资产以通用外壳为起点。笔记本优先检查 Framework Laptop 13 官方 CAD 的机械结构与覆盖代际。厂商维修资料用于交叉核对零件位置、层级和拆装方向，随产品分发的模型与纹理逐项另核授权。

1. 固定样板为一款无品牌通用手机。以 Fairphone 5 官方维修资料核实模块化空间关系，用候选外壳验证边框曲率、厚度与镜头层次，独立制作内部屏幕、主板、镜头、连接排线、电池、尾板、扬声器及机架。结构信息不足的局部保留通用标识。
2. Blender 使用米制、应用比例和旋转，规范组装姿态、枢轴、拆卸轴与 PBR 材质。导出 glTF 2.0 GLB 时固定 +Y 向上，加载适配层承担当前场景单位转换。版本清单记录 `assetId`、哈希、精确度声明、节点到稳定 `componentId` 的映射、拆解阶段、偏移、组装状态可见性和来源。优化后校验名称和节点层级，防止合批或去重吞并可选部件。
3. 把 `GLTFLoader` 接到 `DeviceScene` 模型获得边界，继续使用现有 GSAP 时间轴、镜头、拾取与工单 `Device3DPanel`。模型加载中保留 2D 操作，取消过期加载与卸载回写，分别释放几何、纹理、共享材质和监听器。资源就绪后再绘制，默认不预取资产。
4. 保留历史 `order_fault_part.part_id`。通过明确的型号/部件目录关联诊断版本，范围内标记可刷新回读。库存 `part.id` 与视觉 `componentId` 分离，以已验证的型号兼容映射供配件查询。切换观察、高亮与预填不影响库存，实际扣减走原有配件台账与权限。
5. 低性能、WebGL 不可用和减动模式下保留部件树、搜索、定位与诊断预填。产品文案与可访问名称显示当前模型精确度和缺失映射。

## 5. 迭代顺序与通过条件

| 阶段 | 内容 | 必须提供的证据 |
|---|---|---|
| 1 · `T-P720` | 建立环境、基线、优先级和方案 | 独立可启动环境、真实路由截图、自动化与缺口说明、授权候选、独立 QA、独立 Git 提交 |
| 2 · `T-P721` | 权限与保修业务闭环 | 用种子数据验证客服、技师、裁决岗位浏览器跨角色交接，直至报价、维修、质检、交付、售后。权限、版本冲突、缺证据和未满足前置均可解释。对比前后订单、版本和追加流水，保留审批依据和规则结果。零权限绕过及重复写入。 |
| 3 · `T-P722` | 手机垂直样板 | GLB ≤2 MB 目标、Khronos 0 error、warning 逐项判定、所有关键节点唯一映射。截图覆盖组装正/侧/背、拆解、单件聚焦和 2D。0/25/50/75/100% 正反向一致、复位可重现，鼠标、触控、键盘均可操作。技师标记刷新回读，预填需确认才写入，证据与配件可追溯。 |
| 3 · 性能验收 | 同时验证资源与浏览器行为 | 首屏主包 gzip ≤500 KB，GLB 按需加载，读入、首帧、三角面、纹理、draw calls 和连续 5 轮卸载的资源曲线均记录。初始建议：桌面 P95 帧时 ≤22 ms，低档设备 ≤33 ms 或可确认的 2D 降级。写明 GPU、视口、DPR、节流与采样窗口，软件渲染结果单列。 |
| 4 · `T-P723` | 全局工作区、诊断与追溯 UX | 同角色、种子、视口、减动与主题对照截图。1920/1600/1440/1366/1024/390 核心页面零页面级横溢；查单、定位下一步、查看裁决证据的点击与回退不高于基线。0 serious/critical axe，验证键盘焦点、关闭、恢复与高对比。异常、空、加载、权限态均有证据。 |
| 5 · 设备扩展与发布 | 复用手机通过后的管线制作平板、笔记本 | 每设备独立验收授权、结构精确度、版本目录、正常与降级路径。反向验证当前应用、旧数据与禁用 GLB 时仍能完成业务，独立提交可回滚。 |

工作页沿用紧凑表格、优先动作和明确状态，让筛选结果与低频条件各有位置。诊断区首屏呈现“待谁处理、为何阻断、去处理”，追溯以设备序列号串联保修、诊断修订、质检、报告与售后。知识检索默认呈现问题、来源与命中摘要，索引维护进入系统管理。登录保留品牌舞台与减动静态状态。借鉴参考产品的任务组织和表格反馈，保留本项目的布局、视觉与源代码。 [Carbon 表格规范](https://www.carbondesignsystem.com/building-blocks/core/components/data-table/guidelines) · [GOV.UK 任务清单](https://design-system.service.gov.uk/components/task-list/) · [WCAG 2.2](https://www.w3.org/TR/WCAG22/)

## 6. 本轮运行证据

【已核实】快照是在 Windows Edge 的真实 Chromium 内核生成，数据库查询走本机 MySQL。初始后端 18181 与前端 15174 连接 `wxxm_e2e_p6r4`，随后用全新的 MySQL datadir 和 13376 端口执行官方迁移及演示种子，后端启动于 18182，前端 15176。评审包 15175 启用 `/lab/models`。健康接口数据库 UP，真实表单登录成功。

| 检查 | 结果 | 证据 |
|---|---|---|
| 后端打包 | ✅ JDK 21、离线 Maven 打包通过 | `BUILD SUCCESS`，Boot 4.1.2 Jar |
| 后端单测 | ❌ 366 项，1 失败、0 错误、1 跳过 | `ClamAvScanProviderTest.shouldReportNotReadyWhenStreamLimitTooSmall:288`，既有 R124。工作区临时目录重试后排除了 28 个默认 temp 权限错误。 |
| 前端 | ✅ build / typecheck / lint 退出 0，Vitest 82/82 | lint 36 warning / 0 error，未修改用例或降低验收标准。 |
| 数据库 | ✅ 独立空库迁到 V20，21 条成功记录，40 张表、11 个触发器，演示数据 29 项自检通过 | 初始隔离库 Flyway 历史停在 V18 但有 `sys_secret`、`order_fault_part`。保持原数据和历史，补建独立实例。 |
| 浏览器与视觉 | ✅ 86 张新库实拍，覆盖登录、产品导航、建单抽屉、全部八态详情及可见业务分区、三类模型 | `_logs/product-stage1/browser-fresh.json` 与 `screens-fresh/`。看板和列表六档视口无页面级溢出。成功进入管理员、经理、客服、技师、质检工作台。系统管理首页及附件为失败证据，知识详情缺文档种子。财务和仓管账号在初始隔离库未成功登录。 |
| 无障碍 | ❌ 初轮 32 个状态，2 类 serious、0 critical。新库补扫 17 个状态，8 个移动状态重复命中步骤条焦点问题，9 个桌面状态无违规 | `qa-a11y.json`、`qa-a11y-followup.json`、`qa-a11y-fresh.json`。报告抽屉键盘通过，报告 iframe 未纳入 axe。S60 缺签收凭证时交付入口禁用并显示原因。移动导航 Escape 与对比度仍待处理。 |
| 助手、扫描真环境 | ⏸ 本次使用开发隔离 Provider | hashing 与开发 fake 仅支撑安全环境和页面状态验证，真实模型答案、附件查毒和完整 E2E 门禁另行核实。 |

【已核实】实验台手机 11 个部件 / 86 网格 / 5,960 三角面，平板 8 / 105 / 8,464，笔记本 15 / 238 / 25,656。三类均可用键盘 Home/End 拆装、通过部件树选取并复位。手机满拆的单机采样为 Edge 157、Radeon 780M、1440×900、DPR 1，120 个 `requestAnimationFrame` 帧间隔 P95 16.8 ms。此项只为当前程序化模型的静态采样，交互、低端设备和未来 GLB 的性能需另测。证据 `webgl-timing.json`。

【已核实】本地应用启动日志中框架生成了开发用默认安全口令。保留脱敏启动证据，临时进程结束后该值失效。后续认证与部署审查核对默认安全用户的必要性。

## 7. 环境阻塞与人工事项

- 【已核实】主机直接下载候选资产出现 TLS `SEC_E_NO_CREDENTIALS` 或 Node `EACCES`。候选发布页与许可证可通过网络检索核对，二进制完整度、几何与贴图质量等下载后实检。
- 【待确认】第二阶段若仍遭下载策略限制，由用户提供已批准的官方 Blender 便携包与候选资产，或授权受管下载途径。任一转换产物入产品前记录版本、SHA-256、授权、结构范围和再分发要求。
- 【待确认】Blender MCP 如需接入，由用户确认安装附加组件与 MCP 进程的权限范围。默认选用可脚本复现的 Blender CLI，付费生成、Sketchfab 私有下载凭据和远程服务本阶段均无需开通。
- 【待确认】DeepSeek 端到端仍需专用于测试的有效凭据；真实查毒需要兼容的 ClamAV 服务与更新后的病毒库。二者均可在独立环境验收。
- 【待确认】用户若要求真实型号的维修判定，需要能合法利用的型号、版本、结构与配件兼容资料。现阶段安排通用示意样板。
