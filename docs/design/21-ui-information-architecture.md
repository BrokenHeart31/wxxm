# P3 售后业务信息架构与前端 API 映射

> 状态：**首个垂直切片已落地**（运营总览 + 工单列表 + 工单详情 + 配件/客户/设备只读页）。
> 目标清单中尚未具备后端能力的功能，全部显式标记"未开放"，不以假数据补位。
> 设计系统规范见 `docs/design/20-ui-design-system.md`；验收证据见 `docs/test/2026-10-29-p3-frontend.md`。

---

## 1. 目标信息架构（用户视角）

```
维修工作台
├─ 运营
│  └─ 运营总览：维修量 / 待处理 / 维修中 / 待交付 / 交付时效 / 库存风险
├─ 业务
│  ├─ 维修工单：搜索筛选 → 工单详情（概览 / 时间线 / 报价版本 / 质检与报告）
│  ├─ 客户档案：姓名/手机号检索（只读）
│  ├─ 设备档案：SN/客户/品牌检索（只读）
│  └─ 配件库存：主数据 + 当前网点余额（只读）
├─ 知识（P4 规划）
│  └─ 知识助手：维修手册 / 历史案例 / 售后政策 / SOP
└─ 系统
   └─ 系统管理：用户、角色、权限配置
```

---

## 2. 路由注册表（与 `frontend/src/router/routes.ts` 逐项一致）

| 路径 | name | 组件 | 标题 | 权限（任一） | 导航分组 | 状态 |
|---|---|---|---|---|---|---|
| `/login` | `login` | `LoginView.vue` | 登录 | 公共 | — | 已实现 |
| `/` | `dashboard` | `DashboardView.vue` | 运营总览 | `order:read` | 运营 | 已实现 |
| `/orders` | `orders` | `OrdersView.vue` | 维修工单 | `order:read` | 业务 | 已实现 |
| `/orders/:id` | `order-detail` | `OrderDetailView.vue` | 工单详情 | `order:read` | 隐藏 | 已实现 |
| `/parts` | `parts` | `PartsView.vue` | 配件库存 | `part:read` | 业务 | 已实现（只读） |
| `/customers` | `customers` | `CustomersView.vue` | 客户档案 | `customer:read` | 业务 | 已实现（只读） |
| `/devices` | `devices` | `DevicesView.vue` | 设备档案 | `device:read` | 业务 | 已实现（只读） |
| `/knowledge` | `knowledge` | `PlannedView.vue` | 知识助手 | 登录即可 | 知识 | **未开放** |
| `/system` | `system` | `PlannedView.vue` | 系统管理 | 登录即可 | 系统 | **未开放** |
| `/403` | `forbidden` | `ForbiddenView.vue` | 无权限 | 登录即可 | 隐藏 | 已实现 |
| `/:pathMatch(.*)*` | `not-found` | `NotFoundView.vue` | 页面不存在 | 登录即可 | 隐藏 | 已实现（最后注册） |

- 路由守卫：无令牌 → `/login?redirect=...`；有令牌先 `GET /auth/me`；权限不满足 → `/403`。
- 侧边栏由 `navItems` 从同一路由表派生；隐藏页不出现在菜单。
- 计划中模块即使可进入路由，页面也只显示边界说明，不请求不存在的接口。

---

## 3. 页面 × API × 权限

### 3.1 运营总览 `/`

| 数据 | API | 权限 | 说明 |
|---|---|---|---|
| 八态计数 | `GET /api/orders?status={10..80}&size=1` | `order:read` | 取每页 `total` 逐态求和 |
| 最近工单 | `GET /api/orders?size=6` | `order:read` | 创建时间倒序 |
| 待处理 | `GET /api/orders?status=20&status=30&status=50&size=5` | `order:read` | 服务端多值筛选 |
| 交付时效 | `GET /api/orders?status=70&size=100` | `order:read` | `deliveredAt-createdAt` 自然日均值 |
| 库存风险 | `GET /api/parts?size=100` + `GET /api/parts/{id}/stock` | `part:read` + 网点范围 | 可用量服务端计算 |

**边界**：后端没有 `GET /stat/overview`。当前为客户端并行聚合（**最多 15 个请求** = 8 个状态 COUNT + 最近/待处理/已交付/配件 4 个列表 + 3 个库存），已在页面"指标口径"卡片如实标注；数据量增大后应转后端聚合（见 `T-P208` 转 P3 的后续项）。

### 3.2 维修工单列表 `/orders`

| 交互 | API | 参数 |
|---|---|---|
| 筛选 | `GET /api/orders` | 重复参数 `status=10&status=20`、`orderNo`、`deviceSn`、`createdFrom`、`createdTo`、`current`、`size`（**不是** `status[]`） |
| 翻页 | 同上 | `current/size`（10/20/50） |
| 进入详情 | `GET /api/orders/{id}` | 路径参数 |

- URL query 与筛选同步，刷新/分享可复现。
- 排序固定为 `created_at DESC, id DESC`；前端不提供排序参数（后端会 400）。
- 空态（无筛选/有筛选）、加载骨架、错误重试、无权限（403）四态齐全。

### 3.3 工单详情 `/orders/:id`

| 区块 | API | 权限 | 状态 |
|---|---|---|---|
| 基本信息/诊断/报价摘要/保修/交付 | `GET /api/orders/{id}` | `order:read` | 已接入 |
| 时间线 | `GET /api/orders/{id}/timeline?current=1&size=100` | `order:read` | 已接入 |
| 报价版本 | `GET /api/orders/{id}/quotes` | `order:read` / `order:read:self` | 已接入（只读） |
| 状态动作 | `POST /api/orders/{id}/actions` | 动作对应权限 | 部分开放（见 §4） |
| 报告正文 | `GET /api/reports/{id}/content` | `report:read`（后端） | 已接入（sandbox iframe） |
| 报告签发 | `POST /api/orders/{id}/reports/{vid}/issue` | `report:issue` | 已接入 |

#### 动作 payload 与前置（页面实现的子集）

| 动作 | 页面字段 | 来源 | 备注 |
|---|---|---|---|
| `START_DIAGNOSIS` | 无 | — | 后端校验设备 SN 等前置 |
| `SUBMIT_DIAGNOSIS` | `diagnosisRevisionId` | `currentDiagnosis.revisionId` | 预填，可改 |
| `CONFIRM_QUOTE` | `quoteVersionId`、`snapshotHash` | `currentQuoteSummary` | 哈希只读；确认前弹窗 |
| `COMPLETE_REPAIR` | `repairNote`（可选） | 手填 | 后端校验未结预留为空 |
| `ROLLBACK_STEP` | `reason`、`secondConfirm` | 手填 | 危险操作确认 |
| `REQUEST_MORE_DIAGNOSIS` | `reason` | 手填 | 报价已确认时后端拒绝 |
| `REFUSE_REPAIR` | `reason`、`cancelReasonCode` | 手填 | 终态 |
| `CANCEL_EARLY` | `reason`、`cancelReasonCode`、`secondConfirm` | 手填 | 必须勾选二次确认 |
| `CANCEL_DIAGNOSING` | `reason`、`cancelReasonCode` | 手填 | 终态 |

- `expectedVersion` 取详情 `version`；`requestId` 与 `Idempotency-Key` 每次请求新生成。
- 错误分支：`409/4106` 提示刷新；`400/4101/4102` 显示后端消息并允许刷新；`422/4202` 提示请求构造缺陷；网络错误单独提示。

### 3.4 配件库存 `/parts`

| 数据 | API | 说明 |
|---|---|---|
| 主数据分页 | `GET /api/parts?current&size&keyword&status` | 关键字匹配 code/name |
| 余额 | `GET /api/parts/{id}/stock` | 默认本人网点；服务端算 available |

**未开放**：库存流水查询（后端无端点）、预留/消耗/退回/释放写入口（API 已实现，页面写操作归 `T-P302`）。

### 3.5 客户 / 设备 `/customers`、`/devices`

| 页面 | API | 限制 |
|---|---|---|
| 客户 | `GET /api/customers?keyword&phone&current&size` | 手机号出网脱敏；`CUSTOMER` 主体 403 |
| 设备 | `GET /api/devices?sn&customerId&brand&current&size` | SN 精确；客户主数据全局可见 |

**未开放**：客户 360° 视图（历史维修/质保聚合）、设备历史工单列表（可由 `GET /orders?deviceSn=` 查，但页面尚未做联动）。

---

## 4. 动作开放边界（不伪造按钮）

| 动作 | 页面 | 边界原因 | 后续任务 |
|---|---|---|---|
| `PASS_QC` / `QC_RETURN` | 未开放 | `OrderDetailVO.qcRounds` 只有 roundNo/result/inspector/checkedAt，**没有 qcCheckId**；无法构造合法 payload | 后端补只读字段（契约变更）→ `T-P302` |
| `DELIVER` | 未开放 | 需要 `signatureAttachmentId`；当前无附件列表/上传 UI，伪造 id 会被 4103 拒绝 | 附件上传/列表 → `T-P302` |
| `NFF_CLOSE` | 未开放 | 需要 `approvalId`；无审批查询接口，不能让前端猜 | 审批查询 → `T-P302` |
| 新建设价/发送/拒绝 | 未开放 | 详情页只读展示；写报价需 S30 + 行明细编辑，归下一垂直切片 | `T-P302` |
| 售后事件 | 未实现 | `after_sales_case` 无 Service/端点（`T-P211`） | `T-P211` |
| 知识助手 | 未实现 | 无 `knowledge_*` 接口 | P4 |

> 这些限制在页面上以"当前不可执行的动作"卡片逐条说明；**不渲染可点击的假按钮**。

---

## 5. 与后端契约的差异/缺口（必须修文档或补后端）

| # | 现象 | 影响 | 处置 |
|---|---|---|---|
| 1 | `endpoints-quote-part §5 ⑩` 要求 `partUsageVersion`，但 `part_usage` 无 version 列 | 响应无法给出真实版本 | 后端返回 `partUsage` 累计汇总，差异记入 `docs/design/12-p2-contract-deltas.md`；不伪造 0 |
| 2 | 详情 `qcRounds` 缺 `checkId` | 质检动作无法从 UI 提交 | 后端补字段（需契约变更评估）；页面标记未开放 |
| 3 | 无 `GET /parts/{id}/txns` | 库存流水无法展示 | 新端点需先改契约/ADR；页面标记未开放 |
| 4 | 无 `/stat/overview` | 总览需 15 个请求 | 首版接受；数据量增大后转后端聚合 |
| 7 | 并发同键 `1062` 返回 409 而非 200 回放 | 客户端需退避重试 | 已登记 `12 §11.4 B` |
| 8 | 退回 `partUsage` 为数组 | 与 §7 ⑩ 单对象字面不一致 | 已登记 `12 §11.4 C` |
| 9 | 条件更新 0 行后重读用 `FOR UPDATE` | 与 §5 ⑤ 字面不一致 | 已登记 `12 §11.4 D` |
| 5 | 报告正文是 HTML 而非 JSON | 不能直接 `v-html` 注入主文档 | 已用 `sandbox=""` iframe；后端渲染器已转义 |
| 6 | 客户/设备无"按客户查设备"联动 | 客户 360° 视图受限 | 后续页面任务 |

---

## 6. 空/错/权限状态矩阵

| 页面 | 加载 | 空 | 错误 | 无权限 | 网络异常 |
|---|---|---|---|---|---|
| 总览 | 卡片骨架 | 指标 0 + 空态列表 | `ErrorState` + 重试 | 路由守卫 `/403` | `NetworkError` 文案 + 重试 |
| 工单列表 | 表格骨架 | 无筛选/有筛选两套文案 | `DataTable` 错误 + 重试 | 路由守卫/页面 403 卡片 | 重试 |
| 工单详情 | 详情骨架 | 诊断/报价/质检各自空态 | `ErrorState` | 403 卡片（不泄露存在性） | 重试 |
| 配件 | 表格骨架 | 主数据/筛选空态 | 错误 + 重试 | 403 卡片 | 重试 |
| 客户/设备 | 表格骨架 | 筛选空态 | 错误 + 重试 | 403 卡片 | 重试 |

---

## 7. 后续任务映射

| 任务 | 内容 | 依赖/前置 |
|---|---|---|
| `T-P302` | 关键页面重构与写操作（报价编辑、质检提交、交付、库存写入口） | 后端补 `qcCheckId`/附件/库存流水读能力或单独契约变更 |
| `T-P303` | 可访问性与性能门禁（键盘全链路、Lighthouse 预算、axe 扫描） | `T-P302` |
| `T-P211` | 售后事件（返修/退款/投诉） | P2 售后域 |
| `T-P208` | 运营看板后端聚合（可选） | 数据量增长或需要跨页一致口径 |
| P4 | 知识助手页面 | `knowledge_*` 接口 |
| 未排期 | 系统管理（用户/角色） | RBAC 管理端点 |
