# 38 · P6 二轮设计：在线授权 / 配置中心 / 设备可视化维修

> 决策：`ADR-0081`（权限版本）、`ADR-0082`（配置中心边界）、`ADR-0083`（设备图谱）。
> 实施：`V17`、`AccountStatusChecker`、`AdminRoleService`、`ConfigCenterService`、`frontend/src/device-graph/*`、`DeviceDiagram`、`DeviceRepairPanel`、`DiagnosisComposer`。
> 范围：`T-P613` 二轮、`T-P615`、`T-P616`、P6 设备图（原 `T-P602`）。

---

## 1. 在线授权为什么必须动认证架构

JWT 是无状态的：`perms` 在签发时写死，最长 30 分钟（`ADR-0048`）。P6 一轮因此**只做只读矩阵**（`ADR-0080 ③`）。要开放编辑，必须先让"旧令牌持有旧权限"这件事不成立。

### 1.1 代次模型（不是全局单值）

```
写入：sys_user.auth_version  + sys_role.auth_version
令牌：ver = "u" + userVer + "r" + max(持有角色的 roleVer)
校验：每请求读一次（3s 缓存）→ 与令牌 ver 比对
```

选择的理由：

| 方案 | 改一个角色 | 改一个人 | 结论 |
|---|---|---|---|
| 全局单一代次 | 踢全公司 | 踢全公司 | ❌ 影响面过大 |
| 只用户代次 | **改角色无法失效** | 精准 | ❌ 不满足核心场景 |
| 用户 + 角色组合 | 只影响持有者 | 只影响该人 | ✅ 采用 |

`max(roleVer)` 而不是拼接全部角色：角色集合变化时 `max` 必然变化（新角色代次不会更小），拼接会让令牌长度随角色数增长且无额外安全收益。

### 1.2 失效与"强制重新登录"

后端返回 **401 + `X-Auth-Reason: AUTH_VERSION_CHANGED`**，而不是普通 401。原因：前端对普通 401 的既定行为是**自动续期**；续期会用新权限静默恢复会话，用户会误以为权限没变。

前端处理：`client.ts` 读到该头 → **不续期** → 清令牌 → 派发 `wxxm:auth-version-changed` → 回登录页并显示"权限已被管理员调整"。用响应头而不是响应体：`send()` 只需读头就能决定是否续期，不消费 body。

### 1.3 守卫（都可测）

1. 不能编辑**自己持有**的角色（否则给自己的角色加权限 = 自我提权）。
2. `sys:*` 权限只能授 ADMIN（高危权限不得下发普通岗位）。
3. ADMIN 必须保留 4 个系统写权限（`sys:user:write` / `sys:role:write` / `sys:branch:write` / `sys:config:write`）——删掉就没人能再改权限。
4. 未知权限码 → 400；`expectedVersion` 不符 → 409。
5. 改授权与 `sys_role.auth_version + 1` **同一事务**；提交后清空本进程账号状态缓存。

### 1.4 已知边界（如实登记）

- 生效延迟 **≤3s**（不是瞬时）；多实例靠同表收敛，无广播。
- 上线前签发、**不含 `ver`** 的旧令牌会被跳过校验，最长一个 access TTL（30 分钟）。这是兼容窗口，不是设计目标。
- 权限**新增**也要求重新登录（比"新增静默生效"更保守，减少"界面突然多出按钮"的困惑）。

---

## 2. 配置中心：先划不能做的，再谈能做的

### 2.1 不进表的三类

| 类别 | 例子 | 原因 |
|---|---|---|
| 凭据 | 数据库口令、JWT 密钥、模型 API Key、对象存储 Secret | 一旦可在线读写，管理员账号失陷 = 全部凭据失陷；轮换与业务变更混在一条审计里 |
| 需重启 | 端口、数据源、multipart 上限 | 做"能改但要重启"的入口 = 制造"改了没反应"的困惑 |
| 部署拓扑 | 存储 provider、扫描 provider、embedding provider | 换实现要重启且影响面大，不属于"运行期微调" |

`sys_config` **没有** `sensitive` 列——不是"暂时没填"，而是"结构上不允许存密钥"。服务层另有键名黑名单（password/secret/apikey/token/credential/private-key）兜底。

### 2.2 本轮纳管的 5 个键

| 键 | 类型 | 语义 |
|---|---|---|
| `assistant.routing.mode` | ENUM | LOCAL_ONLY / CLOUD_ONLY / AUTO |
| `assistant.cloud.enabled` | BOOL | 云端总开关（管理员授权） |
| `assistant.limits.daily-cloud-budget-micros` | INT | 日预算（0 = 拒绝云端） |
| `assistant.limits.monthly-cloud-budget-micros` | INT | 月预算 |
| `assistant.limits.per-user-per-minute` | INT | 单用户频率上限 |

选择标准：**调用时读取**（不是启动时固化）、**改错可回滚**、**不涉及金额判定**。预算虽然是金额，但它只控制"是否允许外发"，不参与报价/赔付。

### 2.3 优先级与生效

- **DB 覆盖 ENV**（仅限上表键）；页面标 `source=DB`，不让用户猜。
- 写入后本实例立即 `apply`；`@Scheduled(fixedDelay=5s)` 让其它实例收敛。
- `value_version` 单调递增；回滚 = 用历史值再写一次，版本继续 +1（审计链不"时间倒流"）。
- 历史表只追加（2 个触发器拒绝 UPDATE/DELETE）。

---

## 3. 设备可视化维修

### 3.1 为什么是"型号族"而不是"具体型号"

项目没有厂商授权的拆机图。伪造"iPhone 15 Pro 专属结构"既不真实，也有版权风险（`ADR-0060` 明确禁止抓取厂商素材）。第一版按结构相似性分族：

| 族 | 覆盖示例 | 视图 |
|---|---|---|
| `PHONE-GENERIC` | iPhone 13/15 Pro、Mate 60 Pro、Xiaomi 14、Find X7 Ultra | 正面 / 内部 |
| `LAPTOP-GENERIC` | MacBook Pro 14、XPS 13 Plus、ThinkPad X1 | 展开正面 / 内部 |

匹配顺序：型号片段（更具体）→ 品牌兜底。命中片段会显示在页面上（"为什么给你看这张图"）。iPad 等未覆盖机型显示"暂无结构图"，**不影响**正常诊断流程。

### 3.2 坐标与缩放

```
<svg viewBox="0 0 640 480">
  <g transform="translate(320 240) scale(z) translate(-320 -240)">
    <image href="phone-inner-v1.svg" width=640 height=480 />
    <polygon points="..." />   ← 热点与底图同坐标系
  </g>
</svg>
```

热点是多边形，和底图一起被 `transform`。**没有**用 CSS 绝对定位把圆点叠在 `<img>` 上——那种做法一改容器尺寸就漂，是"缩放后热点错位"的根因。

### 3.3 数据模型（代码内，版本化）

```
DeviceModelFamily { modelFamily, deviceType, modelPatterns, brandPatterns, views[] }
DeviceView        { viewId, resourceId, resourceVersion, viewBox, components[] }
DeviceComponent   { id, name, description, knowledgeTags[], faultCategories[], hotspots[] }
Hotspot           { id, points, labelAt }
```

`componentId` 是稳定契约：一经发布不改名（历史草稿/检索标签会引用）。资源改动必须 `resourceVersion + 1`。

### 3.4 工单联动链路

```
工单详情 → 设备结构 tab
  → 匹配型号族 → 点热点/部件（可多选）
  → 检索：POST /knowledge/orders/{id}/suggest（复用 P4，同一套引用/免责声明）
  → 智能助手：把部件与设备拼成问题，预填到 P5 对话页（不自动发送）
  → 生成诊断草稿：设备 + 部位 + 候选方向 + 前 3 条资料 → 诊断表单（可编辑）
  → 技师修改 → 正式提交 POST /orders/{id}/diagnoses
```

边界：部件选择**不**判定故障、**不**判保修、**不**改报价/库存/质检/状态。草稿保存在浏览器本地（按工单隔离），不落业务表；正式提交才产生 `diagnosis_revision`。

### 3.5 为什么补了 `DiagnosisComposer`

浏览器实测前发现：前端**没有**创建诊断的入口，技师只能通过接口工具提交——七角色闭环在这里是断的。本轮补的是 UI 入口，不改后端规则：字段白名单、NFF 证据约束、实质性变更作废报价都由既有服务端逻辑保证。

---

## 4. 七角色闭环的编排顺序（依赖真实权限）

```
CS 建单(S10)
  → TECH 接单(S20) + 诊断版本
  → MGR 特批审批(bizType=4) → 保修裁决 WAIVED
  → TECH 提交诊断(S30) + 报价草稿
  → MGR 发送报价
  → CS 确认报价(S40)
  → WH 预留 → TECH 消耗 → WH 退回/释放 → TECH 完修(S50)
  → QC 质检 + 通过(S60)
  → CS 生成报告 → QC 签发 → CS 上传签名 + 交付(S70)
  → ADMIN 发起退款事件 → FIN 审批 → ADMIN 关闭
```

两个**权限设计事实**（不是缺陷，但必须知道）：

1. `START_DIAGNOSIS` 的保修前置要求 `warranty_status ≠ 0`，而保修裁决需要 `order:waiver`（MGR/ADMIN）。**TECH 单独无法完成"诊断提交"**，必须由主管先裁决。
2. 退款事件创建同时要求 `after_sales:create` + `finance:refund`，当前只有 ADMIN 同时持有；**FIN 只能审批、不能发起**。这是职责分离的结果，若要让 CS 发起需另立 ADR（会改变岗位边界）。

---

## 5. 验证口径

| 层次 | 证据 |
|---|---|
| 单元 | `mvn -o test` 336/336（既有基线不回归） |
| 集成 | `AdminPermissionVersionIT` 7、`AdminBranchLifecycleIT` 3、`AdminConfigCenterIT` 6（隔离库 `wxxm_it_p6r2`） |
| 七角色 | `tools/tests/role-flows.py` 62/62（真实 HTTP，链式闭环 + 反例） |
| 浏览器 | `frontend/scripts/p6r2-browser.mjs` 17/17（系统 Chrome；7 角色入口、设备图、授权编辑器、配置历史、强制重登） |
| 构建 | `vue-tsc` 0 错；`vite build` 成功 |
| 迁移 | V17 在 `wxxm_it_p6r2` / `wxxm_e2e_p6r2` 各执行一次；11 触发器 DEFINER 均为 `wxxm_migrator` |
