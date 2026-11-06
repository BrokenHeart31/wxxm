# P6 二轮报告 · 七角色业务闭环 / 在线授权 / 配置中心 / 设备可视化维修

> 轮次：P6 二轮（2026-11-06）
> 起点：`1459042`（P6 一轮收尾）
> 结论：**七个岗位都能完成各自的核心业务动作；管理员能安全地在线改授权与网点；技师能在浏览器里用设备结构图定位部件、查资料、生成草稿并正式提交诊断。**
> 设计：`docs/design/38-p6-round2-auth-config-device.md` · 决策：`ADR-0081/0082/0083` · 契约：`docs/api/endpoints-admin-p6r2.md`（v3.1）

---

## A. Git 基线、提交、冻结边界

### A.1 开工前核实（不沿用上一轮报告的 HEAD）

| 检查 | 结果 |
|---|---|
| `git status --short` | 仅 1 个上轮未提交 journal（`docs/journal/2026-11-05-lead-local-run-and-demo.md`，**本轮未删、未提交**） |
| `git branch --show-current` | `feat/p3-frontend-experience` |
| `git rev-parse HEAD` | `14590425c8f40501aba8a064156353d8e7d5bfab` |
| `git ls-remote origin refs/heads/main refs/heads/feat/p3-frontend-experience` | 只有 `main=1c1194c`；本分支**未推送** |
| `git diff --name-status 9423db6..HEAD -- db/migrations scripts` | V10~V16 全为 `A`，`scripts` 无变更 |

### A.2 本轮提交（按功能切分，5 组）

| # | 主题 | 提交 |
|---|---|---|
| 1 | V17 迁移 + 种子断言修复 | `96b56fc` |
| 2 | 后端：权限版本/在线授权/网点/配置中心 + IT | `99f6488` |
| 3 | 前端：设备图/诊断入口/系统管理三页/强制重登 | `0ceda9a` |
| 4 | 测试脚本：七角色闭环 + 浏览器实测 | `a12e3d8`（+ `f3d1dcc` 证据目录路径修正） |
| 5 | 治理与报告（STATUS/TODO/HANDOFF/DECISIONS/design 38/api/journal/本报告） | `35bd537` |

### A.3 冻结边界

- `9423db6` 之后：`db/migrations` 只有 **V10~V17 八个新增文件**，**无 M / 无 D**。
- 本轮**只新增 V17**；V1~V16 一个字节未改。
- `db/seed/R__seed_reference.sql` 有修改：**它不是版本化迁移**，且修改内容是修正一个会让"全新库首次迁移必失败"的计数断言（见 §I.2）。
- `_reference/lims`、`wxxm`、`lims` 未接触；`wxxm_test` 未做写迁移（仍 V15）。

---

## B. 七角色各自完成的真实业务流程

证据：`tools/tests/role-flows.py` **62/62**（`_logs/p6r2-role-flows.log`、`_logs/p6r2/role-flows-result.json`）。
全部走真实 HTTP；**没有**用 SQL 直接改业务表。测试工单 `WX20261106000021`。

| 角色 | 本轮真实动作（链式） | 断言数 |
|---|---|---|
| **ADMIN** | 建测试员工（TECH）→ 验证可登录 → 改角色为 QC → **旧令牌 401 + `X-Auth-Reason`** → 停用 → 不能重新登录 → 反例：不能停用自己（400）、不能编辑自己持有的角色（403）→ 检查审计（`sys.user.create/roles/status`） | 11 |
| **MGR** | 审批保修特批（bizType=4）→ 保修裁决 `WAIVED`（消费审批）→ 发送报价 → 反例：无审批不能特批（400）、无系统管理权限（403） | 6 |
| **CS** | 建客户/设备/工单（S10）→ 确认报价（S30→S40）→ 生成报告 → 上传签名 → 交付（S60→S70）→ 反例：不能提交诊断（403） | 9 |
| **TECH** | 接单（S10→S20）→ 创建诊断 V1 → 反例：诊断不接受 `aiConclusion` 字段（400）→ 检索命中真实手册章节 → 助手可用 → 提交诊断（S20→S30）→ 创建报价 → 消耗配件 → 完修（S40→S50）→ 反例：不能做质检（403） | 12 |
| **QC** | 提交 4 项必检（结果由服务端派生 PASSED）→ 通过（S50→S60）→ 签发报告 → 反例：不能改诊断（403） | 5 |
| **FIN** | 受理退款事件 → **审批退款**（bizType=3）→ 验证工单可见但手机号脱敏 → 反例：不能读员工账户/动库存/写诊断（全 403） | 8 |
| **WH** | 查配件目录/库存 → 预留 qty=2 → 退回 1（入库 +1）→ 释放 1（不留未结预留）→ 库存净变化可核对 → 反例：不能写诊断/做质检/审批退款（全 403） | 9 |
| **ALL** | 时间线含 7 个关键动作（`ORDER_CREATE/START_DIAGNOSIS/SUBMIT_DIAGNOSIS/CONFIRM_QUOTE/COMPLETE_REPAIR/PASS_QC/DELIVER`）；登录审计覆盖 6 个岗位账号 | 2 |

### B.1 两个必须知道的岗位边界（不是缺陷，是权限设计结果）

1. **TECH 不能单独完成"提交诊断"**：`SUBMIT_DIAGNOSIS` 要求 `warranty_status ≠ 0`，而保修裁决需要 `order:waiver`（MGR/ADMIN）。真实链路是"技师诊断 → 主管裁决 → 技师提交"。
2. **FIN 只能审批退款、不能发起**：创建退款事件同时要求 `after_sales:create` + `finance:refund`，当前只有 ADMIN 同时持有。若要让 CS 发起，需另立 ADR 改变岗位边界（登记为 `T-P619` 待决策）。

### B.2 FIN 的可见字段（不用"只读"掩盖过度暴露）

| 项 | 实测 |
|---|---|
| 工单详情 | ✅ 200；`customer.phoneMasked=139****6118`（**永不返回完整手机号**） |
| 员工账户 | ❌ 403 |
| 库存预留 | ❌ 403 |
| 诊断写入 | ❌ 403 |
| 售后事件列表 | ✅ 200（按原单网点收敛） |

FIN 的"全网点只读"只覆盖工单/售后/报告与客户脱敏视图，不包含员工账户、库存写、诊断写。

---

## C. T-P615 权限版本、失效与重新认证

### C.1 机制

```
sys_user.auth_version  ┐
                       ├─→ 令牌 ver = "u{userVer}r{max(roleVer)}"
sys_role.auth_version  ┘
```

- 签发：登录/续期时 `freshVersion()` 绕过缓存读最新值。
- 校验：每请求一次（3s 缓存；本进程写操作主动失效）。
- 不符：**401 + `X-Auth-Reason: AUTH_VERSION_CHANGED`**，前端**不续期**、清会话、回登录页说明原因。
- 换代次的写操作：改角色授权、改员工角色、改网点、重置口令、启停、强制下线。

### C.2 守卫（`AdminPermissionVersionIT` 7/7）

| 守卫 | 结果 |
|---|---|
| 改角色授权 → 持有者旧令牌 401 + 原因；重新登录拿到新权限 | ✅ |
| 不能编辑自己持有的角色（自我提权） | ✅ 403 |
| 换岗位只影响目标用户，其他同事不受影响 | ✅ |
| 调网点 → 旧令牌失效（数据范围维度） | ✅ |
| `sys:*` 不能授予非 ADMIN 角色 | ✅ 400 |
| `expectedVersion` 不符 | ✅ 409 + `currentVersion` |
| 强制下线：不停用、旧令牌失效、可重新登录 | ✅ |

审计：`sys.role.permissions` 含 `added/removed/affectedUsers/reason`（IT 断言）。

### C.3 边界（如实登记）

- 生效 **≤3s**，不是瞬时；多实例靠同表收敛（无广播、无 Redis）。
- 上线前签发、无 `ver` 的旧令牌跳过校验，最长一个 access TTL（30 分钟）。
- **ADMIN 角色不可在线编辑**（管理员必持有 ADMIN）——权限集只能靠迁移变更。这是"防自我提权优先于便利"的刻意取舍。

---

## D. T-P616 网点与配置管理

### D.1 网点生命周期（`AdminBranchLifecycleIT` 3/3）

| 能力 | 规则 | 证据 |
|---|---|---|
| 创建 | 编码 `^[A-Z][A-Z0-9_]{1,15}$`、唯一（**含已停用网点**）、发号器从 0 开始 | 创建成功；重复/非法编码 400；`seq_value=0` |
| 改名 | 只改名称；工单只存 `branch_id`，**历史归属不变** | 改名后 `repair_order.branch_id` 不变 |
| 停用 | 未结束工单 = 0、在用员工 = 0、不能停最后一个启用网点；原因必填 | 三类阻断均 400；空网点成功；编码仍不可复用；可重新启用 |
| 删除 | **不提供** | 网点被历史单据引用，删除会制造孤儿数据 |

### D.2 配置中心（`AdminConfigCenterIT` 6/6）

| 项 | 结果 |
|---|---|
| 纳管键 | 5 个（路由模式、云端开关、日/月预算、单用户频率） |
| 修改 | 版本 +1、立即应用、历史行、审计 |
| 校验 | ENUM 闭集 / INT 范围 / 布尔；密钥类键名 400；`restartRequired` 项 400 |
| 并发 | `expectedVersion` 不符 409 |
| 回滚 | 可回到历史值（含初始值）；版本继续递增；历史 `action=ROLLBACK` |
| 只追加 | `UPDATE/DELETE sys_config_history` 被触发器拒绝 |
| 优先级 | DB 覆盖 ENV（仅这 5 键），页面标 `source=DB` |
| 多实例 | 5s 调度把变化应用到本实例；测试验证本实例即时生效 |

**没有进表的**：数据库口令、JWT 密钥、模型 API Key、对象存储 Secret、端口/数据源/multipart 上限。
`sys_config` **没有 `sensitive` 列**，从结构上不存在"往里写密钥"的入口。

---

## E. P6 首批设备资源与 SVG 图谱

| 族 | 覆盖（按型号/品牌片段） | 视图 | 资源版本 |
|---|---|---|---|
| `PHONE-GENERIC` | iPhone 13/15 Pro、Mate 60 Pro、Xiaomi 14、Find X7 Ultra、OPPO/vivo/HONOR 等 | 正面、内部结构 | `phone-front@v1`、`phone-inner@v1` |
| `LAPTOP-GENERIC` | MacBook Pro 14、XPS 13 Plus、ThinkPad X1、MateBook/Legion 等 | 展开正面、内部结构 | `laptop-top@v1`、`laptop-inner@v1` |

部件（稳定 ID）：

- 手机：`display`、`front-camera`、`buttons`、`speaker`、`mainboard`、`rear-camera`、`battery`、`charging-port`、`speaker-module`、`haptic`
- 笔记本：`laptop-display`、`webcam`、`keyboard`、`trackpad`、`power-button`、`io-ports`、`laptop-mainboard`、`heatsink`、`fan-left`、`fan-right`、`ssd`、`memory`、`laptop-battery`、`laptop-speakers`

每张 SVG 均为手绘矢量（无厂商素材、无版权风险），含真实轮廓、部件分区、螺丝/排线/标签等细节。
图谱配置在 `frontend/src/device-graph/catalog.ts`（`modelFamily/deviceType/viewId/componentId/name/description/knowledgeTags/faultCategories/modelPatterns`）。

**未建表**：第一版没有"后台维护部件"的真实需求；坐标与图形必须一起版本化，拆表会产生两个真相源（`ADR-0083`）。

---

## F. 热点交互与部件关联

| 要求 | 实现 | 证据 |
|---|---|---|
| 点击热点 | `<polygon role=button>` 点击切换 | 浏览器：选中 3 个部件 |
| 部件高亮 | 选中填充/描边加强，`vector-effect=non-scaling-stroke` | 截图 `browser-device-knowledge.png` |
| 多部件选择 | 选择集由父组件持有，跨视图保留 | 已选 3 个（屏幕 + 充电接口 + 电池） |
| 取消选择 | 单个 × 与"清空选择（n）" | 组件内 | 
| 当前选择列表 | 右侧详情卡逐项列出 | 截图 |
| 鼠标悬停提示 | SVG 内 `<g>` 提示框，随缩放一起变换 | 截图（笔记本散热模组） |
| 键盘可操作 | 首个热点 `tabindex=0` + Enter/Space；另有部件按钮组 | 代码 + axe 结构 |
| 响应式缩放 | `viewBox` + `<g transform>`，热点与底图同一坐标系 | 100%→240% 无错位 |
| 部件详情面板 | 名称/描述/知识标签/故障方向 | 截图 |

**缩放不错位的实现要点**：底图 `<image>` 与热点 `<polygon>` 在同一个 `<svg viewBox>` 的同一个 `<g transform>` 里；**没有**用 CSS 绝对定位把圆点叠在 `<img>` 上。

---

## G. 知识库与智能助手联动

| 项 | 结果 |
|---|---|
| 检索复用 | `POST /knowledge/orders/{id}/suggest`（P4 同一检索服务/同一引用/同一免责声明） |
| 真实命中 | 导入《iPhone 充电异常维修手册》后，检索返回 `documentId=1`、`sectionPath=第一章 充电接口检查`、片段正文 |
| 无资料时 | 显示"没有找到与该部件相关的资料"，**不伪造**维修依据（页面有明确文案） |
| 智能助手 | 部件 + 设备拼成问题，**预填**到 P5 对话输入框；不自动发送（避免"系统主动下结论"的错觉） |
| 未做 | 真实生成式回答未在本轮联调（本机未启动 Ollama）；采纳草稿→诊断的链路已有 P5 的 API 与 UI，本轮只做"可选关联"入口 |

---

## H. 诊断草稿与正式提交边界

### H.1 本轮补的前端缺口

浏览器实测发现：**前端原本没有创建诊断的入口**，技师只能通过接口工具 `POST /orders/{id}/diagnoses` 提交——七角色闭环在这里是断的。本轮新增 `DiagnosisComposer.vue`，不改任何后端规则。

### H.2 草稿是什么

- 浏览器本地（`localStorage`，按工单隔离），可保存/载入/清空；
- 不落业务表、不改工单状态、不构成诊断记录；
- 可关联一条未使用的 AI 采纳草稿（`adoptionId`，提交时同事务回填，防重复使用）；
- 只有点"正式提交"才写 `diagnosis_revision`。

### H.3 边界（硬约束）

| 不做 | 证据 |
|---|---|
| 部件选择不判定故障 | 草稿文案明确"疑似部位，未确认"；诊断结论由技师填写 |
| 不判保修 | 保修仍走 `warranty-evaluations`（只算）与 `warranty-decisions`（人工裁决） |
| 不改报价 | 诊断提交只可能**作废**已发送/已确认报价（实质性变更），不会创建/修改金额 |
| 不扣库存/不改质检/不关单 | 诊断端点不触碰这些表；提交后由后续动作驱动 |
| 模型产出不落判定字段 | `/diagnoses` 拒绝 `aiConclusion` 等未声明字段（400，脚本已断言） |

---

## I. 浏览器实测、回归与隔离证明

### I.1 门禁

| 门禁 | 命令/脚本 | 结果 | 证据 |
|---|---|---|---|
| 后端单测 | `mvn -o -B test` | **336/336** | `_logs/p6r2-unit.log` |
| 管理 IT | `-Pit -Dtest='AdminPermissionVersionIT,AdminBranchLifecycleIT,AdminConfigCenterIT'` | **16/16** | `_logs/p6r2-it-admin3.log` |
| 七角色 | `python tools/tests/role-flows.py` | **62/62** | `_logs/p6r2-role-flows.log`、`role-flows-result.json` |
| 浏览器 | `node frontend/scripts/p6r2-browser.mjs` | **17/17** | `_logs/p6r2-browser.log`、`browser-*.png` |
| 前端类型 | `vue-tsc --noEmit` | 0 错 | 命令输出 |
| 前端构建 | `vite build` | 成功（OrderDetail 159.6 kB / gzip 53.6 kB） | `_logs/p6r2-fe-build.log` |

浏览器 17 项：7 角色入口、设备图点击+多选、检索真实资料、诊断草稿预填（174 字）、无 JS 运行错误、
员工页、角色授权编辑器（45 个权限项 + 服务端差异预览）、新建网点、配置历史（5 项）、
管理员改角色成功、旧会话被强制重登并显示原因。

### I.2 一个必须记录的真实缺陷（全新库迁移）

**现象**：在空 schema 上执行 V1~V17，迁移在 `R__seed_reference.sql` 失败（`ck_assert_r_seed_row_counts` 3819）。
**根因**：V16 新增 7 行菜单 + 6 条授权，但种子里的断言仍写 `sys_menu=42 / sys_role_menu=124`。此前的库都是克隆库，R__ 校验和未变而被 Flyway 跳过，所以没暴露。
**修复**：断言改为 `52/133`，注释写清每次版本累加来源。
**验证**：`wxxm_it_p6r2`、`wxxm_e2e_p6r2` 两个全新库均一次成功（`success=1`）。

### I.3 隔离证明

1. IT 开跑打印 `DATABASE()=wxxm_it_p6r2 / CURRENT_USER()=wxxm_it@localhost`；守卫拒绝共享库。
2. 七角色与浏览器验证只写 `wxxm_e2e_p6r2`；账号、工单、附件、知识文档都在该库/`_data/attachments-p6r2`。
3. `wxxm_test` 本轮**未做任何写迁移**（仍 V15）；`wxxm`/`lims` 未连接。
4. 迁移账号：迁移前 `UNLOCK`、迁移后 `LOCK`；11 个触发器 DEFINER 全为 `wxxm_migrator@localhost`。
5. 历史隔离库未清理、未复用。

### I.4 未验证（不得计入通过）

- 全量 IT（326+）本轮未整体复跑，只跑本轮相关 16 条。
- 真实云端 API、真实计费（无凭据）。
- 真实 ClamAV（未安装）。
- 真实生成式助手（Ollama 未启动）；本轮只验证"入口/预填/边界"，未验证生成质量。
- 多实例并发改授权/改配置（单实例 + 同表机制已实现，未做双进程实测）。

---

## J. 未支持设备、遗留任务与下一轮审测准备

### J.1 未支持的设备

| 设备 | 现状 | 原因 |
|---|---|---|
| iPad Air 11 | 无结构图（显示"该机型暂无结构图"） | 第一版只做手机/笔记本两族；平板需要独立的屏幕/电池/主板布局与坐标 |
| 可穿戴、台式机、打印机 | 无结构图 | 同上；新增族必须同时提供 SVG 与坐标，不能只加机型名 |
| 品牌专属拆机差异 | 不体现 | 通用族结构图，页面已标注"不代表具体型号精确拆机顺序" |

### J.2 遗留任务

| ID | 内容 | 状态 |
|---|---|---|
| `T-P505` | 采纳来源时效校验（P5 遗留；文档停用/块失效后不得再采纳） | ⬜ |
| `T-P619` | 退款发起岗位边界（当前 FIN 只能审批、不能发起） | ❓待决策 |
| `T-P620` | 平板/可穿戴结构族 | ⬜（需新 SVG） |
| `T-P621` | 多实例权限/配置收敛实测（双进程） | ⬜（下一轮审测） |
| `R92/R93` | 3s 生效窗口、无 `ver` 旧令牌兼容窗口 | 已登记，非目标 |

### J.3 下一轮审测准备

1. **全量 IT 复跑**（隔离库 `wxxm_it_p6r2` 已就绪）。
2. **双实例**：两个进程同库，A 改角色授权/配置，B 在 3s/5s 内验证失效与生效。
3. **并发改授权**：两个管理员同时提交同一角色，验证 409 与后提交者必须重新预览。
4. **配置回滚边界**：回滚到初始值、回滚到已回滚版本、非法 targetVersion。
5. **浏览器**：把 `p6r2-browser.mjs` 的关键路径并入 Playwright 套件（当前是独立脚本）。
6. **真实模型**：启动 Ollama 后验证"对话 → 采纳 → 诊断草稿 → 提交"的完整 AI 链路。

### J.4 结论

本轮交付标准达成：七个岗位各有真实业务动作且反例由后端拒绝；在线授权有版本、有失效、有审计、有守卫；
网点与配置有生命周期、有前置、有回滚；设备结构图可交互、能落到真实检索与诊断草稿，且**没有**越过任何判定边界。
未做的四件事（全量 IT、真实云端、真实 ClamAV、真实生成）都有明确原因与任务号，不以"页面完整"充当完成。
