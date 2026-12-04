# API 契约（T-P101 定稿 · T-P102 修订 · T-P103 契约细化）

- **版本**：`v2` · 2026-10-27（`T-P103` 增量修订；`v1` = 同日 `T-P101` 定稿 / `T-P102` 修订，原文保留于 git 历史）
- **性质**：**契约，未实现**。本轮（`T-P103`）只写文档：不写 Controller/Service/Mapper、不改 DDL/迁移/种子、不连库。
- **列级唯一权威**：`docs/design/09-db-schema.md`（下称 `09`）。**凡本文件与 `09`/迁移 SQL 冲突，以迁移 SQL 为准**；本轮已逐列复核 `db/migrations/V1~V8`。
- **状态机唯一权威**：`docs/design/07-domain-arch.md`（下称 `07`）§3/§4。

## 变更记录

| 版本 | 变更 |
|---|---|
| `v1`（`T-P101`） | 初版：通用约定、HTTP/业务码、27 个端点、`/actions` 统一入口、幂等与并发、验收矩阵。**保留**：业务码分段（`41xx` 工单 / `42xx` 库存 / `43xx` 模型 / `44xx` 售后）、`/actions` 单入口、`allowedActions` 提示语义、"不接受 `targetStatus`/`role`/`amount*`/`operator`" |
| `v1`（`T-P102` 修订） | 幂等载体改为 `idempotency_record`；`B6` 删除；两级金额精度；报告三列可追溯；`CANCEL_*` 补 `reason`。**均保留** |
| **`v2`（`T-P103`，本次）** | ① 新增 §2 认证与主体（无状态 JWT，`CUSTOMER` 定性为主体类型）；② §3 重写为 **HTTP 分层 + 业务码**双表（`ADR-0044`），幂等重复请求**不新增码**：单码 `4202` + `data.reason` + HTTP `409`/`422` 区分；③ 新增 §4 **权限码注册表（35 个）+ 角色矩阵 + 种子旧码映射**；④ 新增 §5 幂等协议（`scope` 固定表、key 字符集、`request_hash` 口径）；⑤ 新增 §6 并发协议（`expectedVersion` 适用范围 + 动作→四元组期望值表 + 巡检 SQL）；⑥ 动作码从"清单"改为**逐动作规格表**（13 个 action / 17 条边）；⑦ 新增 §8 端点总览（37 个）与 §9 首批实施顺序 B1~B8；⑧ 端点册拆为 3 个分册（`endpoints-*.md`），每端点 14 项固定结构；⑨ 新增 `POST /api/attachments`、`POST /api/approvals`、`GET /api/customers`、`GET /api/devices` 四个缺失端点；⑩ 修正请求字段与 DDL 不一致（`remark`/`name`/`unit`/`reasonCode`/`refundAmount`） |
| **`v2.1`（`T-P111`）** | 唯一改动：§11.3 `N-2` 的算术错误（写"34 个 RBAC 码 / 第 35 个 `quote:reject:self` 不进 `sys_menu`"）订正为 **32 = 35 − 3 个 `*:self`**，与 §4.1 注、§4.2 注一致；同步把 `V9` 责任方从 `T-P104` 更正为 `T-P111`。**权限语义、注册表、角色矩阵、端点契约零改动**（`C-31` 的残留同类项，`T-P103` 只修了 §4.2 注未修 §11.3） |
| **`v2.2`（`ADR-0052`，2026-10-28）** | **仅收窄「非法状态迁移」的 HTTP 语义**：`POST /api/orders/{id}/actions` 上的 `4101`/`4102` 由 `HTTP 200` 改为**真实 `HTTP 400`**，`400` 响应 `data` 必须含 `currentStatus` 与 `allowedActions[]`（终态另有 `terminal=true`）。**其余语义一字未动**：业务前置不满足（`4103/4104/4105/4107/4108/4201/4401/4402`）仍 `HTTP 200 + code`；`409`（`4106`、`4202`+`IDEMPOTENCY_IN_PROGRESS`）与 `422`（`4202`+`IDEMPOTENCY_KEY_REUSED`/`BIZ_KEY_CONFLICT`）不变；`401/403/404/500` 不变；权限码注册表（35 个）与角色矩阵零改动。改动范围仅 §1 一行、§3.1、§3.2 |

| **`v2.3`（`ADR-0061`，2026-11-02）** | **只增不改**：① 新增 `GET /api/attachments/{id}`（附件下载/预览，`attachment:upload` 持有者可读，按附件归属反查工单复用 `OrderAccessGuard` 读权限；暂存件仅上传人可见）；端点总数 **37 → 38**（附件 1 → 2，仍属 `B6`）；② `GET /api/orders/{id}` 增两个**只读**字段 `attachments[]` 与 `nffApproval`（`delivery`/`NFF_CLOSE` 的载荷来源，与 `ADR-0059` 同型）。**未改**：权限码（35 个）、业务码、状态机、13 动作/17 边、幂等 scope、DDL。 |
| **`v2.4`（`ADR-0069`，2026-11-04）** | **只增不改的错误语义**：新增 `4501`（附件检出恶意内容，**HTTP 422**）与 `4502/4503/4504`（扫描服务不可用 / 超时 / 结论不可信，**HTTP 503**；`4503` 带 `Retry-After: 1`），用于 `POST /api/attachments` 的**同步扫描、非 CLEAN 即拒收**。扫描失败**不产生 `attachment` 行、不写正式存储**。**未改**：端点数量（38）、请求/响应字段、权限码（35 个）、状态机、13 动作/17 边、幂等 scope、DDL。 |
| **`v2.5`（`ADR-0070`，2026-11-04）** | **只增不改的 P4 首轮**：① 新增 6 个知识库端点（导入/列表/详情/重建/启停/检索），端点总数 **38 → 44**；② 权限码 **35 → 37**（`kb:read`/`kb:manage`），角色矩阵 32 → 34 行；③ 业务码新增 `4601~4604`（重复 409 / 状态冲突 409 / 检索依赖不可用 503）。**未改**：既有端点、字段、状态机、13 动作/17 边、幂等 scope、既有业务码语义。 |
| **`v2.6`（`ADR-0071`，2026-11-04）** | **只增不改的 P4 二轮**：① 新增 4 个知识库端点（索引状态 / 批量重建 / 重建进度 / 工单上下文检索），端点总数 **44 → 48**；② 检索响应增 `embeddingRevision` 与 `index`（模型/维度/覆盖度/告警），命中增 `lexicalCoverage`，文档增 `needsReindex`；③ `min-lexical` 配置项被 `min-coverage` 取代（**配置层**变化，契约字段不变）。**未改**：权限码（仍 37）、业务码、既有端点与字段语义、状态机、幂等 scope、DDL。 |
| **`v2.8`（`ADR-0073`，2026-11-04）** | **只增不改的 P5 一轮**：① 新增 1 个端点 `POST /api/assistant/orders/{orderId}/analyze`（生成式维修助手：结构化分析 + 引用卡 + 两层拒答），端点总数 **48 → 49**；② 权限码 **37 → 38**（`assistant:use`），角色矩阵 34 → 35 行；③ 业务码新增 `4701`（生成模型不可用，HTTP 503）与 `4702`（生成超时，503 + `Retry-After: 1`）；④ 新表 `model_call_log`（V13，只追加，**不含 prompt 与 PII**）。**未改**：既有 48 个端点、请求/响应字段、状态机、13 动作/17 边、幂等 scope、既有业务码语义、`kb:read`/`kb:manage` 授权。 |
---
| **`v2.9`（`ADR-0074`/`ADR-0075`，2026-11-05）** | **只增不改的 P5 二轮**：① 新增 11 个端点（`GET /api/assistant/options`；对话创建/列表/详情/追问/流式追问/关闭 6 个；采纳创建/列表/编辑 3 个；`GET /api/assistant/admin/stats`），端点总数 **49 → 60**；② 权限码 **38 → 39**（`assistant:admin`，仅 ADMIN），角色矩阵 35 → 36 行；③ 业务码新增 `4703`（云端不可用/未授权，503）、`4704`（预算超限，200）、`4705`（频率超限，429+`Retry-After`）、`4706`（流中断，503）；④ `POST /orders/{id}/diagnoses` 增加**可选** `adoptionId`（仅追溯回填，不改业务规则）；⑤ 新表 `assistant_conversation`/`assistant_message`/`assistant_adoption`，`model_call_log` +13 列（V14）。**未改**：既有 49 个端点的请求/响应语义、状态机、13 动作/17 边、幂等 scope、`assistant:use` 授权。 |
| **`v3.0`（`ADR-0077`/`ADR-0078`/`ADR-0079`，2026-11-05）** | **P5 四轮修复带来的契约变更（不新增端点，仍 60）**：① SSE 事件 `generation.delta` 载荷由 `{text,preview}` 改为 **`{receivedChars,preview}`**（只给进度，不给模型原文；客户端若仍读 `text` 需同步升级——**这是本轮唯一的不兼容变更**）；② `GET /api/assistant/admin/stats` 增加 `p95SampleSize`、`p95Reliable` 与 `budget.dailyReserved/monthlyReserved`；③ 流式端点的错误语义与同步端点对齐：跨网点 **403**、不存在 **404**（响应体为 JSON，即使请求头是 `Accept: text/event-stream`）；④ 脱敏未通过时云端拒绝：`CLOUD_ONLY` → `503+4703`，`AUTO` → 回落本地；⑤ 预算不足时 `CLOUD_ONLY` → `200+4704`、`AUTO` → 回落本地，均在**出站前**拒绝。**未改**：端点数量与路径、既有响应字段语义、状态机、幂等 scope、权限码。 |
## 1. 通用约定

| 项 | 约定 |
|---|---|
| 基础路径 | `/api`（`server.servlet.context-path=/api`，`ADR-0018`） |
| 协议 | 生产 HTTPS；本地 `http://127.0.0.1:8081` |
| 认证 | `Authorization: Bearer <accessToken>`；刷新 `POST /api/auth/refresh`（`§2`） |
| 响应体 | `{ "code": 0, "msg": "success", "data": {...} }`；`code=0` 成功。**`code≠0` 时 HTTP 可能为 `200`（业务前置不满足）或 `400`（`/actions` 上的非法状态迁移，`ADR-0052`），前端必须判 `code`；`400`+`4101`/`4102` 时还必须按 `data.allowedActions[]` 重渲染动作按钮** |
| 分页请求 | `current`（1 起）/`size`（默认 20，**上限 100**，超限 → `400`）；无其他分页参数名 |
| 分页响应 | `{records,total,current,size,pages}`（`pages = ceil(total/size)`，`total=0` 时 `pages=0`） |
| 列表排序 | **一律 `created_at DESC, id DESC`**（`id` 作次级键保证稳定分页；无 `created_at` 的视图用其主表时间） |
| 时间 | 出网 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`（`09 §1.7` 规则 3，**含毫秒**；`v1` 无毫秒，本次修正）；服务端时区 `Asia/Shanghai`；入库 `DATETIME(3)` |
| 金额 | 出网**字符串 + 固定 2 位小数**（`"1280.00"`）；入参接受 `"1280.00"`/`1280.00`，服务端一律 `BigDecimal`（禁 `float/double`） |
| 枚举 | 出网一律**字符串码**（如 `"REPAIRING"`），DB 存 `TINYINT`；映射表见各端点 §⑭ 与 `09 §4` |
| 脱敏 | 客户手机号出网 `138****0000`；`CUSTOMER` 主体不见成本/内部备注/审批信息/技师手机号 |
| 审计 | 每个写端点必须落 `created_by/at`、`updated_by/at`（`MetaObjectHandler`）；状态类动作另写 `order_status_log` |
| `requestId` | **所有"必幂等"的写端点必填**，长度 **8~32**，字符集 `[A-Za-z0-9_-]`。用途两处：`part_stock_txn.biz_key` 第 4 段、`order_status_log.request_id`。**与 `Idempotency-Key`（8~64）是两个东西，不得互替**：前者标识"这一次业务请求"（进 DB、可审计），后者只做 HTTP 层去重（见 §5） |
| `data.reason` | 业务失败时 `data` 内**机器可判别**字段（大写下划线枚举，如 `IDEMPOTENCY_IN_PROGRESS` / `IDEMPOTENCY_KEY_REUSED`）。前端与测试**按它分支，禁止解析 `msg` 中文文案**（文案可改，枚举不可改） |

**不接受的入参**（防绕过，命中即 `400`）

| 禁止字段 | 原因 |
|---|---|
| `targetStatus` / `fromStatus` / `toStatus` / `status`（写动作体） | 绕过状态机（`07 §3.3 A1`） |
| `role` / `permissions` / `operator` / `createdBy` / `updatedBy` | 伪造权限或操作人（一律以 token 为准） |
| `amount*` / `paidAmount`（仅 `CONFIRM_QUOTE`、报价确认链路）/ `inspectionFee` | 篡改金额（`DELIVER` 的 `paidAmount` 是**合法**入参；检测费由服务端常量 `INSPECTION_FEE` 计算，见 §7 #11） |
| `branchId`（`CUSTOMER` 主体） | 越权跨网点 → `403` |
| `version`（放在 body 冒充乐观锁） | 只认 `expectedVersion`（`§6`） |

### 1.1 附件暂存与绑定（`biz_type=1` 三态生命周期，`C-01`）

> 依据：`attachment.biz_id BIGINT NOT NULL`（`V7`，无 NULL）+ `biz_type` 只有 5 个值（`ck_att_type`）。**不新增 `biz_type`、不改 DDL**，用"同一个 `biz_type=1` 的 `biz_id` 三态迁移"承载"建单前上传 → 建单认领 → 提交诊断改绑"。

| 阶段 | `biz_id` | 谁能用 | 迁移触发 |
|---|---:|---|---|
| 暂存 | **`0`** | 仅 `uploaded_by` 本人 | `POST /api/attachments`（未传 `bizId`） |
| 订单证据池 | `repair_order.id` | 本单可见 | `POST /orders`（`attachmentIds`）或 `PATCH /orders/{id}`（`appendAttachmentIds`）认领 |
| 诊断证据 | **`diagnosis_revision.id`** | 本单可见 | `POST /diagnoses` 提交时**同事务改绑** |

- 绑定一律用**条件更新**：`UPDATE attachment SET biz_id=? WHERE id IN (...) AND biz_id=?expectedFrom AND uploaded_by=?me AND biz_type=1`；`0` 行 → `403`（非本人 / 已被他处认领）。
- **`biz_type=1` 的 `biz_id` 在任何时刻都只有一个 owner**（这正是 `C-01` 修的缺陷：`0`/`order.id`/`revision.id` 三者互斥，不做"同时属于订单和诊断"）。
- **NFF 的 N3 证据计数只在"改绑到 `revision.id` 之后"才成立**（`biz_type=1 AND biz_id=diagnosis_revision.id`）；仍在 `order.id` 池里的图**不计入** N3。
- `GET /orders/{id}` 的证据列表按 **`biz_id IN (order.id, 本单全部 revision.id)`** 聚合（`attachment.order_id` 列不存在，靠 `biz_id` 集合 + 本单 revision 集合求并）。
- 其余 `biz_type`（2 质检/3 交付签名/4 售后/5 客户证件）**没有暂存态**：必须带 `bizId`（目标对象已存在），否则 `400`。

---
## 2. 认证与主体（本轮新增，`C8`）

| 项 | 口径 |
|---|---|
| 令牌形态 | **无状态 JWT（HS256）**，`Authorization: Bearer <token>`。**服务端无令牌表**（DDL 无 `refresh_token` 表，`sys_user` 仅 `password_hash`） |
| access token | 30 分钟；claims：`sub`(userId 或 customerId)、`ptype`(主体类型)、`roles[]`、`perms[]`、`branchId`、`jti`、`exp` |
| refresh token | 7 天；**轮换**（每次刷新签发新 refresh，旧的逻辑失效）。**无服务端黑名单** |
| **已知限制（必须写进文档，不得暗示已解决）** | ① 服务端**无法即时吊销单个 access token**（只能等 `exp`）—— 停用账号/改权限的最坏生效延迟 = 30 分钟；② refresh 轮换失效依赖客户端不重放旧 refresh，**服务端不存旧 refresh 摘要**，被窃取的 refresh 在 7 天内可继续换新（首版接受，`V9` 可加 `sys_token` 表）；③ 登出（`POST /api/auth/logout`）只是客户端删令牌，**不是服务端注销** |
| 主体类型 `ptype` | `STAFF`（`sys_user`，走 `sys_role`/`sys_menu` 权限）/ `CUSTOMER`（小程序客户，**不是 RBAC 角色**，见 `C19`） |
| `CUSTOMER` 的权限表达 | 不落 `sys_role`（`sys_role` 仅 7 码 `ADMIN/MGR/CS/TECH/QC/WH/FIN`，无 `CUSTOMER`）。权限由令牌 scope 表达：`order:read:self`、`order:create:self`。**服务端以令牌主体过滤数据，不信任前端 `customerId`** |
| 口令 | 种子 `password_hash='CHANGE_ME'` **不是合法 BCrypt** → 登录必然失败（刻意）。开发期口令置备是 `T-P104` 任务（环境变量 / 一次性脚本），**禁止把 BCrypt 密文写进仓库**（`AGENTS §12`） |

**端点（本轮只定契约，未实现）**

| 方法 | 路径 | 说明 | 认证 |
|---|---|---|---|
| POST | `/api/auth/login` | `{username,password}` → `{accessToken,refreshToken,expiresIn,user:{id,username,realName,branchId,roles[],perms[]}}`；失败 `401`（不区分用户不存在/口令错） | 无 |
| POST | `/api/auth/refresh` | `{refreshToken}` → 新对（轮换）；失效 `401` | 无（凭 refresh） |
| GET | `/api/auth/me` | 当前主体 + `roles[]` + `perms[]`（前端路由/按钮渲染的唯一来源） | access |
| POST | `/api/auth/logout` | 客户端删令牌；服务端只记审计日志（**不吊销**，见上表） | access |
| POST | `/api/mini/auth/login` | 小程序 `code` → 独立作用域 token（`ptype=CUSTOMER`）；手机号手填，不依赖手机号组件（`ADR-0030`） | 无 |

**失败码**：口令错/账号停用/令牌过期 → `401`；`CUSTOMER` 访问后台端点 → `403`；`perms` 不含所需码 → `403`。

### 2.1 认证端点按 14 项固定结构补齐（`T-P103`）

**`POST /api/auth/login`**

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/auth/login`（无 `Idempotency-Key`） |
| ② | 职责 | 校验 `password_hash`（BCrypt `matches`）→ 签发 access+refresh，返回 `perms[]` 供路由渲染 |
| ③ | 认证与权限 | 匿名（`permitAll`） |
| ④ | 请求字段 | `username 必填 1~64`、`password 必填 8~72`。**禁止**：`role`/`perms`/`branchId`/`rememberMe` |
| ⑤ | 服务端校验 | `sys_user.active_flag=1`（未软删）且 `status=1`；`password_hash='CHANGE_ME'` → 直接 `401`（**不是** 500：该值不是合法 BCrypt 串，`matches` 会抛异常，必须先拦） |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与变更 | 只读 `sys_user`、`sys_user_role`、`sys_role`、`sys_role_menu`、`sys_menu`。**零写入**（无登录日志表，日志只进应用日志） |
| ⑧ | 事务边界 | 无事务（只读） |
| ⑨ | 幂等/并发/重试 | 无幂等键；连续失败不做计数锁定（首版无 `login_attempt` 表，**已知缺口**，`V9` 可加） |
| ⑩ | 返回结构 | `{accessToken,refreshToken,expiresIn:1800,user:{id,username,realName,branchId,roles:["CS"],perms:[...]}}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`400`（字段缺失）；`401`（用户不存在/口令错/停用，**同一文案**，不泄露存在性） |
| ⑫ | 审计与日志 | 应用日志：`username`、`result`、`ip`（**不记口令、不记 token**）；无业务表写入 |
| ⑬ | 自动化测试名 | `shouldLoginAndReturnPerms`、`shouldRejectPlaceholderPassword`、`shouldRejectDisabledUser`、`shouldNotLeakUserExistence` |
| ⑭ | 字段映射 | `username→sys_user.username`、`password→sys_user.password_hash`（只比对不写）、`perms[]→sys_menu.perm_code`（经 `sys_role_menu`） |

**`POST /api/auth/refresh`**

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/auth/refresh`（无幂等键） |
| ② | 职责 | 用 refresh 换新 access+refresh（**轮换**） |
| ③ | 认证与权限 | 匿名（凭 refresh 自身） |
| ④ | 请求字段 | `refreshToken 必填`。**禁止**：`username`（身份只从 token 取） |
| ⑤ | 服务端校验 | 验签 + `exp` + `typ=refresh`；主体仍 `status=1` 且未软删（否则 `401`） |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与变更 | 只读 `sys_user`/`sys_user_role`（权限可能已被改）。**零写入**（**无令牌表**，旧 refresh 不落库，见 §2 已知限制②） |
| ⑧ | 事务边界 | 无事务 |
| ⑨ | 幂等/并发/重试 | 无幂等键；同一 refresh 可被重复使用（**已知限制**） |
| ⑩ | 返回结构 | `{accessToken,refreshToken,expiresIn:1800}`（`perms[]` **不返回**，由 `GET /me` 取） |
| ⑪ | HTTP + 业务码 | `200`/`0`；`401`（验签失败/过期/主体停用） |
| ⑫ | 审计与日志 | 应用日志：`userId`、`jti`（旧/新）、`ip` |
| ⑬ | 自动化测试名 | `shouldRotateRefreshToken`、`shouldRejectExpiredRefresh`、`shouldRejectRefreshOfDisabledUser` |
| ⑭ | 字段映射 | 无（纯 token 操作，不落库） |

**`GET /api/auth/me`**

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `GET /api/auth/me` |
| ② | 职责 | 当前主体 + `roles[]` + `perms[]`（前端路由/按钮渲染唯一来源） |
| ③ | 认证与权限 | 已认证（任一主体类型） |
| ④ | 请求字段 | 无。**禁止**：`userId`（只认 token） |
| ⑤ | 服务端校验 | `perms` **每次实时查库**（不信任 token 内 `perms`，否则改权限要等 30 分钟） |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与变更 | 只读 `sys_user`、`sys_user_role`、`sys_role`、`sys_role_menu`、`sys_menu`（`CUSTOMER` 主体只读 `customer`） |
| ⑧ | 事务边界 | 无事务 |
| ⑨ | 幂等/并发/重试 | 可随意重试 |
| ⑩ | 返回结构 | `{ptype:"STAFF",id,username,realName,branchId,roles:[{code,name}],perms:[...]}`；`CUSTOMER` 为 `{ptype:"CUSTOMER",customerId,name,phoneMasked,perms:["order:read:self","order:create:self"]}` |
| ⑪ | HTTP + 业务码 | `200`/`0`；`401` |
| ⑫ | 审计与日志 | 不写业务表 |
| ⑬ | 自动化测试名 | `shouldReturnRealtimePerms`、`shouldReturnSelfScopeForCustomerSubject` |
| ⑭ | 字段映射 | `perms[]→sys_menu.perm_code`、`branchId→sys_user.branch_id`、`roles[]→sys_role.code` |

**`POST /api/auth/logout`**

| # | 项 | 内容 |
|---|---|---|
| ① | 方法与路径 | `POST /api/auth/logout`（无幂等键） |
| ② | 职责 | **仅客户端删令牌**；服务端记审计日志（**不吊销**，`§2` 已知限制①） |
| ③ | 认证与权限 | 已认证 |
| ④ | 请求字段 | 无。**禁止**：`allDevices`（无服务端会话可清） |
| ⑤ | 服务端校验 | 无 |
| ⑥ | 状态与动作前置 | 无 |
| ⑦ | 涉及表与变更 | **零写入、零读取** |
| ⑧ | 事务边界 | 无事务 |
| ⑨ | 幂等/并发/重试 | 天然幂等 |
| ⑩ | 返回结构 | `{}`（`code=0`） |
| ⑪ | HTTP + 业务码 | `200`/`0`；`401` |
| ⑫ | 审计与日志 | 应用日志：`userId`、`jti`、`ip`（用于"何时登出"追溯） |
| ⑬ | 自动化测试名 | `shouldLogoutWithoutServerSideRevocation` |
| ⑭ | 字段映射 | 无 |

> `POST /api/mini/auth/login` 属 `T-P701`，**本文件不展开**（`ptype=CUSTOMER`，`code→openid` 换取独立 scope token）。

---
## 3. 错误语义（`ADR-0044`；`v2.2` 由 `ADR-0052` 收窄「非法状态迁移」，`C14`）

> **规则一句话：4xx 表达「协议 / 身份 / 迁移入口上的非法状态迁移 / 并发」，其余业务规则拒绝一律 HTTP 200 + `code≠0`。**
> `ADR-0044`（**Accepted**，2026-10-27）已登记于 `DECISIONS.md`，其 Decision **除 ① 中「非法边 / 终态属 HTTP 200」一项已由 `ADR-0052` 收窄外**与本节逐条一致；其「排除」项明确写死 **不新增幂等专用码**（与 `ADR-0040`/`08 §3` 一致）。
>
> **`v2.2` 的收窄（`ADR-0052`，Accepted 2026-10-28）**：`ADR-0044 ①` 原把"非法边、终态"也放进"业务规则拒绝 = HTTP 200"，现将其**单独划出为真实 HTTP 400**；`ADR-0044` 的 ②（幂等 `4202` 双 HTTP）与 ③（权限码唯一权威、403 真实状态码）**一字未改**。
>
> **判定"非法状态迁移"的唯一判据（不需要读任何业务数据，只需 `(action, 当前 status)` 就能判定"这条迁移不合法"）**：
>
> | 归入**非法状态迁移 → HTTP 400** | 归入**业务前置不满足 → HTTP 200 + `code`** |
> |---|---|
> | 当前状态与 `action` 不构成任何合法边（跳阶段、越级、重复动作、用错 `action` 走同一起终点）→ `4101` | 状态合法但前置数据不满足：报价不是 `SENT` 就确认（`4105`）、保修仍 `PENDING`（`4103`）、NFF 证据不足（`4104`）、折扣未审批（`4107`）、需二次确认（`4108`）、库存不足（`4201`）、退款超限（`4401`）、售后状态不允许（`4402`） |
> | 终态 `S70`/`S80` 收到任何 `action` → `4102` | —— |
> | 缺 `action` / `action` 不在 13 码闭集 / 携带 `targetStatus`·`fromStatus`·`toStatus`·`status` → **`400` + `body.code=400`**（参数错误，**不是** `4101`） | —— |
>
> **为什么范围只到 `/actions`**：`ADR-0031` 已规定状态迁移的**唯一入口**是 `POST /api/orders/{id}/actions`，故"所有非法状态迁移 → 400" ≡ "`/actions` 的 `4101`/`4102` → 400"。非迁移端点（`POST /orders/{id}/diagnoses`、`PATCH /orders/{id}`、报告签发/渲染）不改 `status`，其 `4101`/`4102` **保持 HTTP 200**；`4101`/`4102` 因此与 `4202` 同构地出现双 HTTP（见 §3.2 表下注）。

### 3.1 HTTP 层

| HTTP | 用途 | `body.code` |
|---:|---|---|
| 200 | 成功 | `0` |
| 200 | **业务前置不满足**：报价失效、保修待判定、NFF 证据不足、折扣未审批、需二次确认、库存不足、退款超限、售后状态不允许 | `4103/4104/4105/4107/4108/4201/4401/4402` |
| **400** | **非法状态迁移**（仅 `/actions`，`ADR-0052`）：当前状态无此动作、终态收到动作 | **`4101` / `4102`** |
| 400 | 协议/参数错误（含 `§1` 禁止字段、JSR-303 失败、`size>100`、缺 `action`、`action` 不在 13 码闭集） | `400` |
| 401 | 未认证 / 令牌失效 / 口令错 | `401` |
| 403 | 已认证但无权限、数据范围越权、`CUSTOMER` 访问后台端点 | `403` |
| 404 | 资源不存在（**返回 JSON，不返回 HTML**） | `404` |
| 409 | 并发冲突：`expectedVersion` 不匹配 → `4106`；`4202` + `data.reason` ∈ {`IDEMPOTENCY_IN_PROGRESS`（同键首次未完成）, `CONCURRENT_INSERT_CONFLICT`（并发插入撞业务唯一键）} | `4106` / `4202` |
| 422 | 客户端缺陷，**不应重试**：`4202` + `data.reason` ∈ {`IDEMPOTENCY_KEY_REUSED`（同键不同请求体）, `BIZ_KEY_CONFLICT`（业务键参数不一致）} | `4202` |
| 500 | 未捕获异常（**不返回堆栈**，只返回 `traceId`） | `500` |

- **单一业务码 `4202`，四种情形靠 HTTP 状态 + `data.reason` 区分**（业务码不新增，`C-03`/`C-04`）：

| `data.reason` | HTTP | 可否重试 | 场景 |
|---|---:|---|---|
| `IDEMPOTENCY_IN_PROGRESS` | 409 | **可**（退避 ≥1s，配 `Retry-After: 1`） | 同键同 `request_hash`，首次仍在 `PROCESSING` |
| `IDEMPOTENCY_KEY_REUSED` | 422 | **不可**（请求构造缺陷） | 同键**不同** `request_hash` |
| `BIZ_KEY_CONFLICT` | 422 | **不可** | 业务唯一键冲突但参数不同（如 `uk_pst_biz_key` 同 `requestId` 不同数量） |
| `CONCURRENT_INSERT_CONFLICT` | 409 | **可**（先重读再决定） | 并发插入撞业务唯一键（如 `uk_qv_order_ver`、`uk_qc_order_round`） |

- 业务唯一键 `1062` 的**统一处置**：`uk_pst_biz_key` 冲突先**读已有流水**——参数一致 → `200` 回放（幂等成功），不一致 → `422`+`BIZ_KEY_CONFLICT`；`uk_qv_active`/`uk_qv_order_ver`/`uk_qc_order_round` 冲突 → 服务端按各自规则重试 1 次（见端点册），仍冲突 → `409`+`CONCURRENT_INSERT_CONFLICT`。
- **`data.reason` 是机器可判别字段**（大写下划线枚举）。前端与测试**按 `data.reason` 分支，禁止解析 `msg` 中文文案**（文案可改，枚举不可改）。
- **前端拦截器硬要求**：`code≠0` 一律走错误分支；**禁止**"HTTP 200 即成功"；仅 `data.reason="IDEMPOTENCY_IN_PROGRESS"` 允许自动重试 1 次（退避 1s）。
- **`400` + `4101`/`4102` 的响应信封**（`ADR-0052`）：body 仍是 `{code,msg,data}`，`data` **必须**含 `currentStatus` 与 `allowedActions[]`（**只允许动作码**，13 码闭集，不得混入 `PATCH` 等非 action 操作）；终态时 `allowedActions=[]` 且 `terminal=true`。前端据此**重渲染按钮**，**不得**重试。

**示例 A（`HTTP 400` · 非法边）**：`S10` 上执行 `PASS_QC`

```http
POST /api/orders/1001/actions HTTP/1.1
Authorization: Bearer <accessToken>
Idempotency-Key: 7f3c1a92-8a41-4f77-9d2e-1b6c5a0e4d11
Content-Type: application/json

{ "action": "PASS_QC", "expectedVersion": 2, "payload": { "qcCheckId": 55 }, "requestId": "req-20261028-0001" }
```

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json;charset=UTF-8

{
  "code": 4101,
  "msg": "当前状态 10 不允许动作 PASS_QC",
  "data": {
    "currentStatus": 10,
    "currentStatusLabel": "RECEIVED",
    "action": "PASS_QC",
    "allowedActions": ["START_DIAGNOSIS", "CANCEL_EARLY"],
    "terminal": false
  }
}
```

**示例 B（`HTTP 409` · 并发冲突，对照用）**：`expectedVersion` 过期

```http
HTTP/1.1 409 Conflict
Content-Type: application/json;charset=UTF-8

{ "code": 4106, "msg": "订单已被其他操作修改，请刷新后重试", "data": { "currentVersion": 5 } }
```

> **对照要点**：`400` 表示"这个动作在当前状态**永远**不合法"（改请求也没用，只能改流程）；`409` 表示"当前状态合法，但**你手上的版本过期了**"（刷新后可重试）。两者都不重试的只有 `422`（请求构造缺陷）。
>
> **校验顺序（`endpoints-order §10 ⑤`，测试按此断言）**：幂等 → 资源存在（`404`）→ **终态（`400`+`4102`）** → 权限（`403`）→ **边合法（`400`+`4101`）** → `expectedVersion`（`409`+`4106`）→ 业务前置（`200`+`code`）。两条推论：① **终态先于权限**（无权限者打终态单也返回 `400`/`4102`，不是 `403`）；② **边非法先于版本冲突**（`S10` 上 `PASS_QC` + 过期 `expectedVersion` → `400`/`4101`，不是 `409`/`4106`）。

### 3.2 业务码表

| code | 语义 | 典型触发 | HTTP |
|---:|---|---|---:|
| 0 | 成功 | — | 200 |
| 4101 | 非法状态迁移（当前状态无此动作） | `10` 上执行 `PASS_QC`；`S50` 上用 `COMPLETE_REPAIR` | **400**（`/actions`）· 200（非迁移入口，如 `POST /diagnoses` 在 `S50`） |
| 4102 | 终态/不可变对象被写 | `70`/`80` 上的**任何动作**（→ 400）；已签发报告改内容、`PATCH` 打终态单（→ 200） | **400**（`/actions` 终态）· 200（报告/`PATCH` 等非迁移路径） |
| 4103 | 业务前置不满足 | 未确认报价开工；质检项缺失；`paidAmount` 未结清 | 200 |
| 4104 | NFF 专用前置不满足 | 证据 <1 张 / 已耗件 / `qc_required=true` / `result≠NFF` | 200 |
| 4105 | 报价失效或不可确认 | 版本非 `SENT`、`snapshot_hash` 不一致、已 `VOID` | 200 |
| 4106 | 并发版本冲突 | `expectedVersion` 过期 | **409** |
| 4107 | 需要审批而审批缺失/未通过 | 折扣超阈值、NFF 无审批、退款无审批 | 200 |
| 4108 | 需要二次确认 | **仅一处**：已消耗配件的 `B3` 回退 | 200 |
| 4201 | 库存不足 | 条件 UPDATE 影响 0 行 | 200 |
| 4202 | **重复操作**（幂等键重复 / `biz_key` 冲突）；具体情形看 `data.reason` | `IDEMPOTENCY_IN_PROGRESS` / `IDEMPOTENCY_KEY_REUSED` | **409 / 422** |
| 4301/4302 | 模型服务不可用 / 超时 | 助手接口（**本轮未实现**，不影响主流程） | 200 |
| 4401 | 退款金额超限 | `refundAmount > paid_amount` | 200 |
| 4402 | 售后事件状态不允许 | 已关闭事件再动作 | 200 |
| 4501 | 附件检出恶意内容 | 上传附件被扫描判定为威胁（`data.reason=ATTACHMENT_INFECTED`） | **422** |
| 4502 | 扫描服务不可用 | clamd 未启动 / 连接失败 / 病毒库未就绪 | **503** |
| 4503 | 扫描超时 | 超过扫描整体时限（响应带 `Retry-After: 1`） | **503** |
| 4504 | 扫描结论不可信 | 空响应 / 无终止符 / 无法解析 / 检出却无签名名 | **503** |
| 4601 | 知识文档重复 | 同 `file_hash + doc_version` 已存在（`data.existingDocumentId`） | **409** |
| 4602 | 知识解析失败 | 已接收但无可提取文本（**实际用 200 + 文档 status=3**，保留码位供将来使用） | 200 |
| 4603 | 检索依赖不可用 | embedding 服务连不上/超时，检索**未执行** | **503** |
| 4604 | 知识文档状态冲突 | 对已停用文档重建索引 / 启用无片段的文档 | **409** |
| 4701 | 生成模型不可用 | 连不上 Ollama / 5xx / 模型未安装（`ADR-0073`） | **503** |
| 4702 | 生成模型超时 | 单次生成超时（本地 CPU 30~90s 常态，默认 180s 上限） | **503** + `Retry-After: 1` |
| 4703 | 云端助手不可用 | 云端未配置/未授权/数据未脱敏/工单权限不成立/模型不在白名单（`ADR-0074`） | **503** |
| 4704 | 云端预算超限 | 日/月预算用尽或预算策略为 0；`CLOUD_ONLY` 拒绝生成，`AUTO` 回落本地（`data.budgetReason`） | 200 |
| 4705 | 助手请求频率超限 | 单用户每分钟上限（进程内滑动窗口，`ADR-0074`） | **429** + `Retry-After` |
| 4706 | 流式生成中断 | 客户端断开/写流失败；**不写助手消息**（`ADR-0075`） | **503** |

> **`4202` 的 4 个 `data.reason`**（`C-03`/`C-04`）见 §3.1 表；其中 `CONCURRENT_INSERT_CONFLICT` 与 `IDEMPOTENCY_IN_PROGRESS` 都是 `409`（都可退避重试），`BIZ_KEY_CONFLICT` 与 `IDEMPOTENCY_KEY_REUSED` 都是 `422`（都不可重试）—— **状态码只回答"能不能重试"，`code` 只回答"哪一类问题"，`data.reason` 回答"具体哪一条"**。
>
> **`4101`/`4102` 的双 HTTP（`ADR-0052`）**：迁移入口唯一（`/actions`，`ADR-0031`），因此 `4101`/`4102` 在 `/actions` 上是 **`400`**，在**不改 `repair_order.status`** 的端点上（`/diagnoses` 的 `4101`、`PATCH` 与报告签发/渲染的 `4102`）仍是 **`200`**。这与 `4202` 的 `409`/`422` 双 HTTP **同构**：**HTTP 回答"能不能重试 / 是不是流程写错"，`code` 回答"哪一类问题"**。客户端按 `code` 分支即可，无需按端点区分。
>
> **为什么不新增「请求处理中」专用码**（`ADR-0040` 与 `08 §3` 的 Accepted 结论：**复用现有 `4202`，不新增只为凑数的码**）：① **错误码稳定优先于语义细分** —— 客户端已按 `4202` 处理"重复操作"整整一轮，新增第三个码会让旧前端把它落进"未知错误"分支；② **"可否重试"已由 HTTP 状态承担** —— `409` 语义上就是"当前状态冲突，可稍后重试"，`422` 是"请求本身不可处理，重试无用"，这两个状态本就是标准答案，无需再编码一次；③ 需要细分时用 `data.reason`（可扩展、可增枚举、不改码表）。**业务码是契约，`data.reason` 是实现细节层**。

---
## 4. 权限码注册表与角色矩阵（`C1`）

### 4.1 注册表（**契约权威，39 个**）

| # | 权限码 | 语义 | # | 权限码 | 语义 |
|---:|---|---|---:|---|---|
| 1 | `order:create` | 员工建单 | 18 | `part:read` | 查配件/库存 |
| 2 | `order:read` | 读工单（含诊断/报价/报告只读） | 19 | `part:issue` | 预留（发放） |
| 3 | `order:read:self` | 客户读自己工单 | 20 | `part:consume` | 消耗 |
| 4 | `order:create:self` | 客户自建单 | 21 | `part:return` | 退回未用件 |
| 5 | `order:update` | 改基础信息（`PATCH`） | 22 | `qc:inspect` | 提交质检 / `PASS_QC` |
| 6 | `order:deliver` | 交付 | 23 | `qc:return` | 质检退回 `QC_RETURN` |
| 7 | `order:cancel` | 取消/拒修 | 24 | `report:generate` | 生成报告草稿 |
| 8 | `order:rollback` | 逐级回退 `ROLLBACK_STEP` | 25 | `report:issue` | 签发报告 |
| 9 | `order:waiver` | 保修特批/人工裁决 | 26 | `report:read` | 读报告与下载 |
| 10 | `order:exception_close` | `NFF_CLOSE` 异常结案 | 27 | `after_sales:create` | 建售后事件 |
| 11 | `diagnosis:write` | 诊断版本 / `START·SUBMIT·REQUEST_MORE` | 28 | `after_sales:read` | 读售后事件 |
| 12 | `repair:write` | 维修记录 / `COMPLETE_REPAIR` | 29 | `after_sales:handle` | 售后流转动作 |
| 13 | `quote:create` | 建/改报价草稿 | 30 | `finance:refund` | 退款（含审批 `biz_type=3`） |
| 14 | `quote:send` | 发送报价 | 31 | `customer:read` | 读客户 |
| 15 | `quote:confirm` | 确认/拒绝报价 | 32 | `device:read` | 读设备 |
| 16 | `quote:discount` | 在报价里填折扣字段 | 33 | `device:write` | 改设备信息 |
| 17 | `quote:approve` | 审批折扣（`biz_type=2`） | 34 | `attachment:upload` | 上传附件 |
| — | — | — | **35** | `quote:reject:self` | 客户**本人**拒绝报价（仅 `CUSTOMER` 令牌 scope，**不进 `sys_menu`**） |
| 36 | `kb:read` | 知识检索/列表/详情 | 37 | `kb:manage` | 知识导入/重建/启停 |
| 38 | `assistant:use` | 智能维修助手（分析/对话/采纳，`ADR-0073`/`ADR-0075`） | **39** | `assistant:admin` | 助手调用统计与预算查看（仅 ADMIN，`ADR-0074`） |

> 客户侧**三个** `*:self` 码（`order:read:self`、`order:create:self`、`quote:reject:self`）**不由 `sys_menu` 承载**（客户不是 RBAC 主体），由令牌 scope 直接授予，故注册表 **39 个**、角色矩阵 **36 行**（39 − 3）。

### 4.2 角色矩阵（`✔` 授予 / `✖` 不授予）

| 权限码 | ADMIN | MGR | CS | TECH | QC | WH | FIN |
|---|:--:|:--:|:--:|:--:|:--:|:--:|:--:|
| `order:create` | ✔ | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ |
| `order:read` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| `order:update` | ✔ | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ |
| `order:deliver` | ✔ | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ |
| `order:cancel` | ✔ | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ |
| `order:rollback` | ✔ | ✔ | ✖ | ✔ | ✖ | ✖ | ✖ |
| `order:waiver` | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ | ✖ |
| `order:exception_close` | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ | ✖ |
| `diagnosis:write` | ✔ | ✔ | ✖ | ✔ | ✖ | ✖ | ✖ |
| `repair:write` | ✔ | ✔ | ✖ | ✔ | ✖ | ✖ | ✖ |
| `quote:create` | ✔ | ✔ | ✔ | ✔ | ✖ | ✖ | ✖ |
| `quote:send` | ✔ | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ |
| `quote:confirm` | ✔ | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ |
| `quote:discount` | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ | ✖ |
| `quote:approve` | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ | ✖ |
| `part:read` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✖ |
| `part:issue` | ✔ | ✔ | ✖ | ✖ | ✖ | ✔ | ✖ |
| `part:consume` | ✔ | ✔ | ✖ | ✔ | ✖ | ✖ | ✖ |
| `part:return` | ✔ | ✔ | ✖ | ✖ | ✖ | ✔ | ✖ |
| `qc:inspect` | ✔ | ✔ | ✖ | ✖ | ✔ | ✖ | ✖ |
| `qc:return` | ✔ | ✔ | ✖ | ✖ | ✔ | ✖ | ✖ |
| `report:generate` | ✔ | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ |
| `report:issue` | ✔ | ✔ | ✖ | ✖ | ✔ | ✖ | ✖ |
| `report:read` | ✔ | ✔ | ✔ | ✔ | ✔ | ✖ | ✔ |
| `after_sales:create` | ✔ | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ |
| `after_sales:read` | ✔ | ✔ | ✔ | ✖ | ✖ | ✖ | ✔ |
| `after_sales:handle` | ✔ | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ |
| `kb:read` | ✔ | ✔ | ✔ | ✔ | ✔ | ✖ | ✖ |
| `kb:manage` | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ | ✖ |
| `assistant:use` | ✔ | ✔ | ✔ | ✔ | ✔ | ✖ | ✖ |
| `assistant:admin` | ✔ | ✖ | ✖ | ✖ | ✖ | ✖ | ✖ |
| `finance:refund` | ✔ | ✖ | ✖ | ✖ | ✖ | ✖ | ✔ |
| `customer:read` | ✔ | ✔ | ✔ | ✔ | ✖ | ✖ | ✔ |
| `device:read` | ✔ | ✔ | ✔ | ✔ | ✔ | ✖ | ✖ |
| `device:write` | ✔ | ✔ | ✔ | ✖ | ✖ | ✖ | ✖ |
| `attachment:upload` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |

> **多角色取并集**；`ADMIN` 全量便于运维，**不绕过状态机**（权限通过 ≠ 前置满足）。
> **矩阵 32 行 = 注册表 35 − 3 个 `*:self`**（`order:read:self`、`order:create:self`、`quote:reject:self` 仅授予 `CUSTOMER` 主体，不属 RBAC）。逐行数出。

### 4.3 种子旧码 → 契约新码（**`db/seed/R__seed_reference.sql` 是演示骨架，与契约不一致**）

| 种子 `sys_menu`（13 行） | 契约权限码 | 处置 |
|---|---|---|
| `order:list`(1) | `order:read` | **改名** |
| `order:create`(2) | `order:create` | 一致 |
| `order:deliver`(3) | `order:deliver` | 一致 |
| `order:rollback`(4) | `order:rollback` | 一致 |
| `order:cancel`(5) | `order:cancel` | 一致 |
| `order:waiver`(6) | `order:waiver` | 一致 |
| `quote:view`(7) | （无独立码）→ 由 `order:read` 承担 | **废弃** |
| `quote:create`(8) | `quote:create` | 一致 |
| `quote:confirm`(9) | `quote:confirm` | 一致 |
| `qc:pass`(10) | `qc:inspect` | **改名** |
| `report:issue`(11) | `report:issue` | 一致 |
| `part:manage`(12) | `part:read` + `part:issue` + `part:consume` + `part:return` | **拆分 1→4** |
| `after_sales:manage`(13) | `after_sales:create` + `after_sales:read` + `after_sales:handle` | **拆分 1→3** |

- 种子 13 行 → 覆盖 **17** 个契约码；**另有 18 个契约码无种子行**（含 `C-10` 新增的 `quote:reject:self`）：`order:read:self`、`order:create:self`、`order:update`、`order:exception_close`、`diagnosis:write`、`repair:write`、`quote:send`、`quote:discount`、`quote:approve`、`qc:return`、`report:generate`、`report:read`、`finance:refund`、`customer:read`、`device:read`、`device:write`、`attachment:upload`。
- **种子 RBAC 与契约不一致曾是 `T-P104` 的阻塞项**：`T-P111` 已用 `V9__rbac_reconcile.sql` 补齐 `sys_menu`（**32 行权限点 + 5 个目录** = 37 行）与 `sys_role_menu`（**111 个授权对**，按 §4.2 逐格映射），并纠正下述两处错配。**本表保留为历史映射证据**（旧码 → 新码），不再是待办。`V9` 落地前"除 `admin` 外一律 `403`"的状态已解除；`T-P104` 可直接按 §4 注册表实现鉴权。
- 种子的两处角色映射与 §4.2 冲突，**已由 `V9` 纠正**：① `TECH` 原只有 `order:list`（**无法执行诊断**）→ 现持 `diagnosis:write`（DB 断言 = 1）；② `FIN` 原被授予 `quote:confirm`（契约归属 `CS`）→ 现已移除（DB 断言 = 0）。

---
## 5. 幂等协议（`C18` / `C16`）

### 5.1 要求

| 端点类别 | 是否要求 `Idempotency-Key` |
|---|---|
| 所有"改变状态或落新行"的 `POST` | **必须**（缺失 → `400`） |
| `PATCH /orders/{id}` | 不要求（靠 `expectedVersion`，见 §6） |
| `GET` / `DELETE` | 不要求 |
| `POST /api/attachments` | **不要求**（按 `sha256` 去重，见 `endpoints-qc-report.md`） |
| `POST /api/auth/*`、`POST /api/approvals`（同一审批人同一业务对象只应有一条决策 → 用条件插入 + `4107` 语义表达，不用幂等键） | 不要求 |

### 5.2 `scope`（**服务端按端点固定，客户端不得传**）

| 端点 | `scope` | 端点 | `scope` |
|---|---|---|---|
| `POST /orders` | `order:create` | `POST /orders/{id}/reports` | `report:generate` |
| `POST /orders/{id}/actions` | `order:action` | `POST /orders/{id}/reports/{vid}/issue` | `report:issue` |
| `POST /orders/{id}/diagnoses` | `order:diagnosis` | `POST /after-sales-cases` | `case:create` |
| `POST /orders/{id}/quotes` | `quote:create` | `POST /after-sales-cases/{id}/actions` | `case:action` |
| `POST .../quotes/{vid}/send` | `quote:send` | `POST /orders/{id}/parts/reservations` | `part:reserve` |
| `POST .../quotes/{vid}/reject` | `quote:reject` | `POST /orders/{id}/parts/consumptions` | `part:consume` |
| `POST /orders/{id}/qc` | `qc:submit` | `POST /orders/{id}/parts/returns` | `part:return` |
| `POST /orders/{id}/warranty-decisions` | `warranty:decision` | `POST /orders/{id}/parts/releases` | **`part:release`**（`T-P103` 新增登记：`C-11` 补的释放端点需要独立幂等域） |

共 **16** 个 scope（`08 §3` 的 15 个 + `T-P103` 因 `C-11` 新增的 `part:release`；**此后不得再新增未登记 scope**）。

### 5.3 键与摘要口径

- `Idempotency-Key` 头：长度 **8~64**，字符集 `[A-Za-z0-9_-]`（违规 → `400`）。**客户端必须用 UUID，且严禁跨 24h 窗口重试同一 key**（窗口过期后重放会被当作新请求 → 重复单据）；业务失败后重试必须换新 `requestId`。落 `idempotency_record.idem_key VARCHAR(64)`。
- `request_hash = lower(hex(SHA-256( method + "\n" + path + "\n" + canonical_json(body) )))`；`canonical_json` **逐条对齐 `09 §1.7` 的 7 条、不多不少**：① object key 按 UTF-8 字节序升序 + 无缩进 + `:`/`,` 后无空格；② 金额为**字符串 + 固定 2 位小数**；③ 时间为 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`（含毫秒与偏移）；④ **空值省略 key**（不写 `"x":null`）；⑤ **数组保持业务顺序、不排序**；⑥ 布尔为小写 `true`/`false`（禁 `1`/`0`）；⑦ 字符串做 **Unicode NFC 归一化**（不做大小写折叠）。
- `path` 用**去掉 query 的路径**，含 `context-path`（如 `/api/orders/1001/quotes`）。
- `expires_at = locked_at + 24h` 是**去重窗口**（不是记录寿命，`C-09`）：命中记录且 **`expires_at < NOW(3)`** → 同事务 `DELETE` 该行后**重新 `INSERT`**（视为全新请求，同键 24h 后可复用）；清理任务只删 `expires_at < NOW(3) - INTERVAL 7 DAY`（应用 `@Scheduled`，**不建 MySQL EVENT**）。

### 5.4 重复请求的处理（**服务端按 `idempotency_record` 判定**；先判窗口，再判 hash）

| 情形 | 判定 | 返回 |
|---|---|---|
| 同 `scope`+`idem_key`，同 `request_hash`，`status=2 SUCCEEDED` | 重放 | HTTP **200** + 首次 `response_code`/`response_body`（**不执行业务**） |
| 同 `scope`+`idem_key`，同 `request_hash`，`status=1 PROCESSING` | 并发中 | HTTP **409** + `code=4202` + `data.reason="IDEMPOTENCY_IN_PROGRESS"` + `Retry-After: 1`（**可退避重试**） |
| 同 `scope`+`idem_key`，**不同** `request_hash` | 客户端缺陷 | HTTP **422** + `code=4202` + `data.reason="IDEMPOTENCY_KEY_REUSED"`（**不执行业务，禁止重试**） |
| 任一情形且 `expires_at < NOW(3)` | 窗口已过 | 同事务 `DELETE` 旧行 → 重新 `INSERT`（`PROCESSING`）→ 当新请求处理（`C-09`） |
| `status=3 FAILED` | 业务失败 | **本设计从不写入**（只落 `SUCCEEDED`）；读到按 `IDEMPOTENCY_IN_PROGRESS` 处理（历史脏数据兜底） |

历史成功响应仍受当前主体和数据范围约束。同键同体命中回放时，服务端按当前授权核对目标业务对象及端点所需的额外权限，再返回首次响应。建单回放使用幂等记录的资源指针。已经结束的合法业务可在去重窗口内回放。

### 5.5 与 `part_stock_txn.biz_key` 的双层关系（`C16`）

- **外层**（整请求）：`idempotency_record(scope, idem_key)` —— 挡住"客户端重发同一请求"。
- **内层**（单行）：`part_stock_txn.biz_key = "{orderId}:{partId}:{txnType}:{requestId}"`（`VARCHAR(128)`，`uk_pst_biz_key` 唯一），**服务端生成，客户端只提供 `requestId`**。
- 两层都要有，理由：外层在事务开头插入，能挡住"整个请求重放"；内层是 DB 级唯一键，能挡住"同一 `requestId` 在**不同**请求体里被复用"（外层 `request_hash` 变了 → 会走 `4202`，但如果客户端换了 `Idempotency-Key` 仍复用 `requestId`，只有内层能挡）。
- 内层冲突（MySQL `1062`）→ **先读已有流水再判**（`C-04`）：参数（`part_id`/`txn_type`/`qty`）与原行一致 → **`200` 回放**（幂等成功）；不一致 → **HTTP 422** + `code=4202` + `data.reason="BIZ_KEY_CONFLICT"`。

---
## 6. 并发协议（`C13` / `C9`）

### 6.1 `expectedVersion` 适用范围（`C-08`，原则写死）

> **原则**：**凡会 `UPDATE repair_order` 的端点必须要求 `expectedVersion` 并 `version=version+1`；不改 `repair_order` 的端点不得要求、也不得 `version+1`。** 后者若要并发保护，用各自的**条件更新**（`WHERE status=?`）表达。

| 端点 | 是否 UPDATE `repair_order` | `expectedVersion` | 冲突 / 0 行表现 |
|---|---|---|---|
| `POST /orders` | INSERT（新聚合根） | **不要求** | — |
| `POST /orders/{id}/actions` | 是（`status` + 各指针/标记） | **必须**，成功 `version+1` | 0 行 → `4106`（409）+ `data.currentVersion` |
| `PATCH /orders/{id}` | 是 | **必须**，`version+1` | 0 行 → `4106` |
| `POST /orders/{id}/diagnoses` | 是（`current_diagnosis_revision_id`；实质变更时 `quote_status`/指针） | **必须**，`version+1` | 0 行 → `4106`；另 `uk_dr_order_rev` 冲突重试 1 次 |
| `POST /orders/{id}/quotes` | 是（`quote_status`/`current_quote_version_id`） | **必须**，`version+1` | 0 行 → `4106`；`quote_version` 条件更新 0 行 → `4105` |
| `POST .../quotes/{vid}/send`、`/reject` | 是（`quote_status`） | **必须**，`version+1` | 0 行 → `4106`；版本条件更新 0 行 → `4105` |
| `POST /orders/{id}/warranty-decisions` | 是（`warranty_*`） | **必须**，`version+1` | 0 行 → `4106` |
| `POST /orders/{id}/reports` | 是（`current_report_version_id`） | **必须**，`version+1` | 0 行 → `4106`（按上表原则推导，非枚举遗漏） |
| `POST .../reports/{vid}/issue` | 否（只改 `report_version`） | **不要求** | 条件更新 `WHERE status=1` 0 行 → `4102` |
| `POST /orders/{id}/qc` | 否（只写 `qc_check`/`qc_item`） | **不要求**，**不递增** | `round_no` 冲突重试 1 次 → 仍冲突 `409`+`CONCURRENT_INSERT_CONFLICT` |
| `POST /orders/{id}/parts/{reservations,consumptions,returns,releases}` | 否（只写 `part_stock`/`part_stock_txn`/`part_usage`） | **不要求**，**不递增** | 条件更新 0 行 → `4201` |
| `POST /after-sales-cases`、`/{id}/actions` | 否（`A-I1`：原单只读） | **不要求** | 条件更新 0 行 → `4402` |
| `POST /api/attachments`、`/api/approvals`、`/api/auth/*` | 否 | **不要求** | — |

**每条条件更新的判据必须写进代码注释**：`受影响行数 = 0` 不是"没数据"，而是"状态已变"，必须映射到上表指定错误码，**不得**统一返回 `500`。

**`409` 有两个来源，前端必须按 `code` 再分**：`4106` = 版本过期（可刷新 `version` 后重试）；`4202` + `data.reason="IDEMPOTENCY_IN_PROGRESS"` = 同键首次仍在处理（退避重试，**不要**刷新版本）。`422` 只有一个来源：`4202` + `data.reason="IDEMPOTENCY_KEY_REUSED"`（**不重试**，属请求构造缺陷）。

### 6.2 同事务约束

- 状态迁移 + `order_status_log` + 指针列（`current_*_version_id`）+ `quote_status` + 库存双向（`part_stock` 与 `part_stock_txn`）**必须同一本地事务**（`P-I1`、`AGENTS §7.1.5`）。
- 幂等记录与业务写入**同一本地事务**（§5.4 的 `PROCESSING` 插入在事务开头）。

### 6.3 **动作 → 四元组期望值表**（`C9`，集成测试断言依据）

> 四元组 = `repair_order.status` / `repair_order.quote_status` / `quote_version.status` / `repair_order.current_quote_version_id`。
> `quote_status` 语义：`0` 未生成或无需（**两种语义共用 0**，区分靠"是否存在 `quote_version` 行" + `nff` 标记）/ `1` 草稿或须重报 / `2` 已发送 / `3` 已确认 / `4` 已拒绝 / `5` 已作废。

| 动作（边） | `order.status` | `quote_status` | 相关 `quote_version.status` | `current_quote_version_id` |
|---|---:|---:|---|---|
| `START_DIAGNOSIS`(10→20) | 20 | 0 | 无行 | NULL |
| `SUBMIT_DIAGNOSIS`(20→30) | 30 | 0（若已有草稿 → 1） | 若有 → 1 | 若有草稿 → 其 id |
| `CONFIRM_QUOTE`(30→40) | 40 | **3** | **3**（同事务；**`status=3` + `confirmed_by` + `confirmed_at` 必须同一条 UPDATE 写完**，`C-28`） | **=被确认版本 id** |
| `COMPLETE_REPAIR`(40→50) | 50 | 3（`NOT_REQUIRED` 单为 0） | 3 | 不变 |
| `PASS_QC`(50→60) | 60 | 3 | 3 | 不变 |
| `DELIVER`(60→70) | 70 | 3 | 3 | 不变 |
| `QC_RETURN`(50→40) | 40 | 3 | 3 | 不变 |
| `REQUEST_MORE_DIAGNOSIS`(30→20) | 20 | 1（草稿保留） | 1 | 不变（草稿仍生效） |
| `ROLLBACK_STEP` B1(20→10) | 10 | 0 | 无行 | NULL |
| `ROLLBACK_STEP` B2(30→20) | 20 | **0** | **5** `void_reason=1` | **NULL** |
| `ROLLBACK_STEP` B3(40→30) | 30 | **1** | **5** `void_reason=4` | **NULL** |
| `ROLLBACK_STEP` B4(50→40) | 40 | 3 | 3 | 不变 |
| `ROLLBACK_STEP` B5(60→50) | 50 | 3 | 3 | 不变（报告草稿 → 3 作废） |
| `NFF_CLOSE`(30→60) | 60；`nff=1` | **0** | 若有未确认版本 → **5** `void_reason=4` | NULL |
| `REFUSE_REPAIR`(30→80) | 80；`cancel_reason_code` | **0** | 若有未确认版本 → **5** `void_reason=3` | NULL |
| `CANCEL_EARLY`(10→80) | 80；`cancel_reason_code` | 0 | 无行 | NULL |
| `CANCEL_DIAGNOSING`(20→80) | 80；`cancel_reason_code` | 0 | 若有草稿 → **5** `void_reason=3` | NULL |
| 诊断实质变更（`D-I4`，非 action） | **不改** | **1** | 原 `SENT/CONFIRMED` → **5** `void_reason=2` | **NULL** |
| 建报价（`POST /quotes`，非 action） | 不改（30） | 1 | 1（新增或覆盖草稿） | =新版本 id |
| 发送报价（`send`） | 不改（30） | **2** | **2** | 不变 |
| 客户拒绝（`reject`） | 不改（30） | **4** | **4** | 不变 |

**`CONFIRM_QUOTE` 的写侧硬约束（`C-28`）**：必须用**一条** `UPDATE` 同时写三列，缺一列必触发 `ck_qv_confirmed`（`3819`→`500`）：

```sql
UPDATE quote_version SET status=3, confirmed_by=:operator, confirmed_at=NOW(3)
 WHERE id=:vid AND status=2;   -- 0 行 → 4105
```

**巡检 SQL（上线后每日跑，`should_be_0`）**

```sql
-- ① order.quote_status 与当前版本 status 错配（除 0/1 两种多义态）
SELECT COUNT(*) AS should_be_0 FROM repair_order ro JOIN quote_version qv
  ON qv.id = ro.current_quote_version_id
 WHERE ro.quote_status IN (2,3,4,5) AND qv.status <> ro.quote_status;
-- ② 指针指向 NULL 但 quote_status 声称有版本
SELECT COUNT(*) AS should_be_0 FROM repair_order
 WHERE quote_status IN (2,3,4) AND current_quote_version_id IS NULL;
-- ③ 指针跨单（逻辑外键无 DB 约束，只能巡检）
SELECT COUNT(*) AS should_be_0 FROM repair_order ro JOIN quote_version qv
  ON qv.id = ro.current_quote_version_id WHERE qv.order_id <> ro.id;
```

---
## 7. 动作码总表（**已迁出**：`docs/api/endpoints-order.md §12**）

> 状态动作的唯一入口是 `POST /api/orders/{id}/actions`，其 **13 个 action / 17 条边**的逐条规格（边、最小权限、payload、服务端前置、失败码、审计、`ROLLBACK_STEP` 五条边、`QC_RETURN` 与 `B4` 的区分、NFF 六条前置）**全部在 `endpoints-order.md §12`**，本文件不再重复（`AGENTS §3.1` 职责唯一）。
> 客户端的硬约束只有两条：**只传 `action` + `payload`**（禁 `fromStatus`/`toStatus`/`targetStatus`），**服务端按当前状态唯一确定起点**。
## 8. 端点总览（**48 个**，逐行数出；含批次标记）

| 批 | # | 方法 | 路径 | 最小权限 | 幂等 scope | 端点册 |
|---:|---:|---|---|---|---|---|
| **B1** | 1 | POST | `/api/auth/login` | — | 无 | 本节 §2 |
| **B1** | 2 | POST | `/api/auth/refresh` | — | 无 | 本节 §2 |
| **B1** | 3 | GET | `/api/auth/me` | 已认证 | 无 | 本节 §2 |
| **B1** | 4 | POST | `/api/auth/logout` | 已认证 | 无 | 本节 §2 |
| **B2** | 5 | GET | `/api/customers` | `customer:read` | 无 | `quote-part §10` |
| **B2** | 6 | GET | `/api/devices` | `device:read` | 无 | `quote-part §11` |
| **B2** | 7 | GET | `/api/parts` | `part:read` | 无 | `quote-part §8` |
| **B2** | 8 | GET | `/api/parts/{id}/stock` | `part:read` | 无 | `quote-part §9` |
| **B3** | 9 | POST | `/api/orders` | `order:create` / `order:create:self` | `order:create` | `order §1` |
| **B3** | 10 | GET | `/api/orders` | `order:read` / `order:read:self` | 无 | `order §2` |
| **B3** | 11 | GET | `/api/orders/{id}` | `order:read` / `order:read:self` | 无 | `order §3` |
| **B3** | 12 | GET | `/api/orders/{id}/timeline` | `order:read` / `order:read:self` | 无 | `order §4` |
| **B3** | 13 | PATCH | `/api/orders/{id}` | `order:update`（改 `device.*` 另需 `device:write`） | 无 | `order §5` |
| **B4** | 14 | POST | `/api/orders/{id}/diagnoses` | `diagnosis:write` | `order:diagnosis` | `order §6` |
| **B4** | 15 | GET | `/api/orders/{id}/diagnoses` | `order:read` | 无 | `order §7` |
| **B4** | 16 | POST | `/api/orders/{id}/warranty-evaluations` | `order:read` | 无（不写库） | `order §8` |
| **B4** | 17 | POST | `/api/orders/{id}/warranty-decisions` | `order:waiver` | `warranty:decision` | `order §9` |
| **B4** | 18 | POST | `/api/approvals` | 按 `bizType` 映射（§4.2） | 无 | `order §11` |
| **B3~B8** | 19 | POST | `/api/orders/{id}/actions` | 见 §7 | `order:action` | `order §10` |
| **B5** | 20 | POST | `/api/orders/{id}/quotes` | `quote:create`（折扣需 `quote:discount`） | `quote:create` | `quote-part §1` |
| **B5** | 21 | GET | `/api/orders/{id}/quotes` | `order:read` | 无 | `quote-part §2` |
| **B5** | 22 | POST | `/api/orders/{id}/quotes/{vid}/send` | `quote:send` | `quote:send` | `quote-part §3` |
| **B5** | 23 | POST | `/api/orders/{id}/quotes/{vid}/reject` | `quote:confirm` | `quote:reject` | `quote-part §4` |
| **B6** | 24 | POST | `/api/orders/{id}/parts/reservations` | `part:issue` | `part:reserve` | `quote-part §5` |
| **B6** | 25 | POST | `/api/orders/{id}/parts/consumptions` | `part:consume` | `part:consume` | `quote-part §6` |
| **B6** | 26 | POST | `/api/orders/{id}/parts/returns` | `part:return` | `part:return` | `quote-part §7` |
| **B6** | 27 | POST | `/api/orders/{id}/qc` | `qc:inspect` | `qc:submit` | `qc-report §1` |
| **B7** | 28 | POST | `/api/orders/{id}/reports` | `report:generate` | `report:generate` | `qc-report §2` |
| **B7** | 29 | POST | `/api/orders/{id}/reports/{vid}/issue` | `report:issue` | `report:issue` | `qc-report §3` |
| **B7** | 30 | GET | `/api/reports/{id}` | `report:read` | 无 | `qc-report §4` |
| **B7** | 31 | GET | `/api/reports/{id}/content` | `report:read` | 无 | `qc-report §5` |
| **B8** | 32 | POST | `/api/after-sales-cases` | `after_sales:create`（+`finance:refund` 若 `type=2`） | `case:create` | `qc-report §6` |
| **B8** | 33 | POST | `/api/after-sales-cases/{id}/actions` | `after_sales:handle` | `case:action` | `qc-report §7` |
| **B8** | 34 | GET | `/api/after-sales-cases` | `after_sales:read` | 无 | `qc-report §8` |
| **B6** | 35 | POST | `/api/attachments` | `attachment:upload` | 无（`sha256` 去重） | `qc-report §9` |
| **B6** | 36 | POST | `/api/orders/{id}/parts/releases` | `part:issue` | `part:release` | `quote-part §12` |
| 后置 | 37 | POST | `/api/mini/auth/login` | — | 无 | 本节 §2（`T-P701`） |
| **B6** | 38 | GET | `/api/attachments/{id}` | 登录即可（按归属复用工单读权限） | 无 | `qc-report §9.1` |
| **B9** | 39 | POST | `/api/knowledge/documents` | `kb:manage` | 无（`file_hash+version` 去重） | `knowledge §1` |
| **B9** | 40 | GET | `/api/knowledge/documents` | `kb:read` | 无 | `knowledge §2` |
| **B9** | 41 | GET | `/api/knowledge/documents/{id}` | `kb:read` | 无 | `knowledge §3` |
| **B9** | 42 | POST | `/api/knowledge/documents/{id}/reindex` | `kb:manage` | 无 | `knowledge §4` |
| **B9** | 43 | PATCH | `/api/knowledge/documents/{id}` | `kb:manage` | 无 | `knowledge §5` |
| **B9** | 44 | POST | `/api/knowledge/search` | `kb:read` | 无（只读） | `knowledge §6` |
| **B9** | 45 | GET | `/api/knowledge/index-status` | `kb:read` | 无 | `knowledge §7` |
| **B9** | 46 | POST | `/api/knowledge/reindex` | `kb:manage` | 无（可重复执行，`scope=STALE` 幂等） | `knowledge §8` |
| **B9** | 47 | GET | `/api/knowledge/reindex/{runId}` | `kb:manage` | 无 | `knowledge §9` |
| **B9** | 48 | GET | `/api/knowledge/orders/{orderId}/suggest` | `kb:read` **+ 工单读权限** | 无（只读） | `knowledge §10` |
| **B10** | 49 | POST | `/api/assistant/orders/{orderId}/analyze` | `assistant:use` **+ 工单读权限** | 无（生成非幂等；昂贵操作，不做幂等键） | `assistant §1` |
| **B11** | 50 | GET | `/api/assistant/options` | `assistant:use` | 无（只读部署策略，无凭据） | `assistant §2` |
| **B11** | 51 | POST | `/api/assistant/orders/{orderId}/conversations` | `assistant:use` **+ 工单写权限** | 无（新建对话不重复：每次点击一个新对话） | `assistant §3` |
| **B11** | 52 | GET | `/api/assistant/orders/{orderId}/conversations` | `assistant:use` **+ 工单读权限** | 无 | `assistant §4` |
| **B11** | 53 | GET | `/api/assistant/conversations/{conversationId}` | `assistant:use` **+ 工单读权限** | 无 | `assistant §5` |
| **B11** | 54 | POST | `/api/assistant/conversations/{conversationId}/messages` | `assistant:use` **+ 工单写权限** | 无（生成非幂等；重复点击由频率限制与前端禁用共同约束） | `assistant §6` |
| **B11** | 55 | POST | `/api/assistant/conversations/{conversationId}/messages/stream` | 同上 | 无（SSE） | `assistant §7` |
| **B11** | 56 | POST | `/api/assistant/conversations/{conversationId}/close` | `assistant:use` **+ 工单写权限** | 幂等（关闭已关闭对话返回当前状态） | `assistant §8` |
| **B11** | 57 | POST | `/api/assistant/messages/{messageId}/adoptions` | `assistant:use` **+ 工单写权限** | 幂等（`uk_aa_source`：同一建议重复点击返回同一草稿） | `assistant §9` |
| **B11** | 58 | GET | `/api/assistant/orders/{orderId}/adoptions` | `assistant:use` **+ 工单读权限** | 无 | `assistant §10` |
| **B11** | 59 | PATCH | `/api/assistant/adoptions/{adoptionId}` | `assistant:use` **+ 采纳人/跨网点** | 无（草稿态才可改） | `assistant §11` |
| **B11** | 60 | GET | `/api/assistant/admin/stats` | `assistant:admin` | 无（只读聚合） | `assistant §12` |

> **计数口径（按上表逐行数出）**：合计 **60** 行 = 既有 38 + 知识库 **10**（`B9`）+ 智能助手 **12**（`B10` 1 + `B11` 11）。
> **首批（`B1`~`B9`）= 47 个**；`POST /api/mini/auth/login` 属 `T-P701` **后置**。分册对应：本文件 5（4 认证 + 1 后置）/ `endpoints-order.md` 11 / `endpoints-quote-part.md` **12** / `endpoints-qc-report.md` **10** / `endpoints-knowledge.md` 10 / **`endpoints-assistant.md` 12**。

---
## 9. 首批实施顺序与完成条件

| 批 | 内容 | 端点 | **完成条件（可验证）** |
|---|---|---|---|
| **B1** | 认证与上下文 | `login`/`refresh`/`me`/`logout` | ① `POST /api/auth/login` 用 `admin` + 开发期置备口令返回双 token；② `GET /api/auth/me` 返回 `perms[]` 含 §4.1 全部 ADMIN 码；③ 过期 access → `401`；④ 无 `perms` 调 `POST /orders` → `403`（不是 `200+code`） |
| **B2** | 主数据查询 | `GET /customers`、`GET /devices`、`GET /parts`、`GET /parts/{id}/stock` | ① 四个列表返回 `{records,total,current,size,pages}`；② `size=101` → `400`；③ 排序稳定（同 `created_at` 时按 `id DESC`）；④ `/parts/{id}/stock` 对 seed 的 3 个配件返回 `qty_on_hand=10.00, qty_reserved=0.00` |
| **B3** | 建单与查询 | `POST /orders`、`GET /orders`、`GET /orders/{id}`、`GET /orders/{id}/timeline`、`PATCH /orders/{id}` | ① 建单落 `status=10`、`order_no` 形如 `WX{yyyyMMdd}{6位}`、`version=0`，并写 1 行 `order_status_log(event_type=1,from_status=NULL,to_status=10)`；② 同 `Idempotency-Key` 两次 → 只建 1 单（第二次回放，`code=0`）；③ 同键异体 → HTTP 422 + `4202`；④ 同 `sn` 复用 `device`；⑤ `PATCH` 改 3 个字段 → 3 行 `event_type=6` 且不报 `1062`；⑥ `expectedVersion` 过期 → 409 + `4106` |
| **B4** | 诊断与保修 | `POST/GET diagnoses`、`warranty-evaluations`、`warranty-decisions`、`POST /approvals`、`actions:SUBMIT_DIAGNOSIS` | ① 首版 `revision_no=1`、`material_change=0`；② 实质变更（改 `result`）→ `material_change=1` 且已有 `SENT` 报价被置 `5 void_reason=2`、`quote_status=1`、指针 NULL；③ 只改 `symptom` → `material_change=0` 且报价不动；④ `warranty-evaluations` **不写库**（前后 `warranty_status` 不变）；⑤ `NFF` 且 `qcRequired=true` → `400`；⑥ `SUBMIT_DIAGNOSIS` 无诊断版本 → `4103` |
| **B5** | 报价与开工 | `POST/GET quotes`、`send`、`reject`、`actions:CONFIRM_QUOTE` | ① 建报价 `version_no=1`、`status=1`、`snapshot_hash` 为 64 位小写 hex 且可由 §7 快照字段复算；② 已有草稿 → 覆盖同版本（`version_no` 不变）；③ 已有 `SENT` → 新版本 `version_no+1`，旧版先置 `6` 再插新版（顺序反了会撞 `uk_qv_active`）；④ `send` 后 `quote_status=2`；⑤ `CONFIRM_QUOTE` 后四元组 = `40/3/3/=vid`（§6.3）；⑥ `snapshotHash` 不一致 → `4105`；⑦ 折扣 >10% 无审批 → `4107` |
| **B6** | 维修/质检/交付 | `parts/*`、`POST qc`、`actions:COMPLETE_REPAIR/PASS_QC/QC_RETURN/DELIVER`、`POST attachments` | ① 预留超可用 → `4201` 且无任何 `part_stock_txn` 行（事务回滚）；② 同 `requestId` 重发 → 只 1 条流水（参数一致 `200` 回放，不一致 `422`+`BIZ_KEY_CONFLICT`）；②′ `parts/releases` 释放后 `qty_reserved` 减、`part_stock_txn(txn_type=3)` 落 `reason_code`，同 `requestId` 重发幂等；③ 消耗后 `qty_on_hand`/`qty_reserved` 同减；④ 质检 `conclusion=3` → `qc_check.result=0` 且 `PASS_QC` → `4103`；⑤ `DELIVER` 后**一条 UPDATE** 同时满足 `status=70` + `delivered_at` + `warranty_end_at` + `paid_amount`（`ck_ro_delivered`/`ck_ro_warranty_end` 不报 3819）；⑥ `DELIVER` 生成 1 个报告草稿 |
| **B7** | 报告 | `POST reports`、`issue`、`GET /reports/{id}`、`GET /content` | ① `report_no` 版本级唯一（新版本新号）；② 签发后改订单数据 → 重取 `contentHash` 与正文不变；③ 签发后再 `issue` → `4102`；④ `content` 返回 `text/html; charset=utf-8` + `Content-Disposition: inline`；⑤ `content_hash` 重算不一致 → `4102` |
| **B8** | 售后 | `POST after-sales-cases`、`{id}/actions`、`GET` 列表 | ① `type=2` 无 `refundAmount` → `400`；② `refundAmount > paid_amount` → `4401`；③ 同单同类型已有活跃事件 → `4402`（`uk_asc_active`）；④ `CLOSE` 缺 `close_note` → `400`；⑤ `REWORK` 的 `CLOSE` 生成新单并回填 `new_order_id`；⑥ 已关闭事件再动作 → `4402` |

### 9.1 跨端点关键场景（摘要，22 条；逐端点可执行矩阵见 `docs/api/api-acceptance-matrix.md`，由 QA 维护）
> 本节只放**跨端点、易回归**的场景；逐端点的角色/状态/参数/幂等/审计断言不在此重复（避免同一内容两处各写一份）。

| # | 场景 | 端点 | 角色 | 预期 |
|---:|---|---|---|---|
| 1 | 建单成功 | `POST /orders` | CS | `200`/`0`，`status=10`，`version=0` |
| 2 | 同 `sn` 复用设备 | `POST /orders` | CS | 不新建 `device`，工单关联原 `device_id` |
| 3 | 用 `DRAFT` 报价开工 | `actions:CONFIRM_QUOTE` | CS | `200`+`4105`，状态仍 `30` |
| 4 | 保修待判定开工 | `actions:CONFIRM_QUOTE` | CS | `200`+`4103` |
| 5 | NFF 无证据 | `actions:NFF_CLOSE` | MGR | `200`+`4104`（`N3`） |
| 6 | NFF 无审批 | `actions:NFF_CLOSE` | MGR | `200`+`4107` |
| 7 | 技师调 `QC_RETURN` | `actions:QC_RETURN` | TECH | `403`（无 `qc:return`） |
| 8 | 质检全合格 → 交付 | `PASS_QC`→`DELIVER` | QC→CS | `200`；`warranty_months`/`warranty_end_at` 已落 |
| 9 | 库存不足预留 | `parts/reservations` | WH | `200`+`4201`，`part_stock_txn` **0 行** |
| 10 | 重复预留同 `requestId` | 同上 | WH | 幂等，仅 1 条流水 |
| 11 | `SENT` 后改价 | `POST /quotes` | CS | 新版本 `version_no+1`；旧版 `6` + `void_reason=5`（`CONFIRMED` 改价必须先 `B3`，见 §11.1 ②） |
| 12 | 签发后改订单数据 | `PATCH`+`GET /reports/{id}` | CS | `contentHash` 与正文均不变 |
| 13 | 已交付执行 `QC_RETURN` | `actions` | QC | **`400`**+`4102`（`ADR-0052`；`allowedActions=[]`、`terminal=true`） |
| 14 | 并发两次回退（同 `expectedVersion`） | `actions:ROLLBACK_STEP` | TECH | 一次成功，一次 `409`+`4106` |
| 15 | 退款超实收 | `after-sales-cases` | FIN | `200`+`4401` |
| 16 | 客户查他人工单 | `GET /orders/{id}` | CUSTOMER | `404`（不泄露存在性） |
| 17 | 客户 VO 字段裁剪 | `GET /orders/{id}` | CUSTOMER | 无 `inspectionFee`/`paidAmount`/`blockedReason`/审批/技师手机号 |
| 18 | 助手不可用不影响建单 | `POST /orders` | CS | `200`/`0`（主流程不依赖 `43xx`） |
| 19 | 同键异体 | 任一必幂等端点 | CS | HTTP **422** + `4202` + `data.reason="IDEMPOTENCY_KEY_REUSED"`，**不执行业务** |
| 20 | 幂等键首次仍在处理中 | 同上 | CS | HTTP **409** + `4202` + `data.reason="IDEMPOTENCY_IN_PROGRESS"` + `Retry-After: 1` |
| 21 | 诊断不可改写 | `PUT /orders/{id}/diagnoses/{rid}` | TECH | **端点不存在**（`404`/`405`），只有追加版本（`C10`） |
| 22 | 绑定他人未绑定附件 | `POST /orders`（带 `attachmentIds`） | CS | `403`（`biz_id≠0` 或 `uploaded_by≠本人`） |

---
## 10. 端点册索引

| 文件 | 内容 | 端点数 |
|---|---|---:|
| `docs/api/api-spec.md`（本文件） | 通用约定 / 认证 / 错误语义 / 权限注册表 / 幂等 / 并发 / 动作码 / 总览 / 首批 | 5 认证端点 |
| `docs/api/endpoints-order.md` | 建单·查询·时间线·`PATCH`·诊断·保修·`/actions`·审批 | 11 |
| `docs/api/endpoints-quote-part.md` | 报价（建/查/发/拒）·配件（预留/消耗/退回/**释放**）·主数据查询（配件/库存/客户/设备） | 12 |
| `docs/api/endpoints-qc-report.md` | 质检·报告（生成/签发/查/下载）·售后事件·附件上传 | 9 |

> 每个端点必须含 14 项：① 方法与路径 ② 职责 ③ 认证与最小权限 ④ 请求字段（含只读/禁止） ⑤ 服务端业务校验 ⑥ 状态与动作前置 ⑦ 涉及表与预期变更 ⑧ 事务边界 ⑨ 幂等/并发/重试 ⑩ 返回结构 ⑪ HTTP + 业务码 ⑫ 审计与日志 ⑬ 测试方法名 ⑭ 与 DDL 的字段映射。

---
## 11. 已裁决事项、V9 候选与阻塞

### 11.1 本轮已裁决（不再待议，实现按此）

| # | 事项 | 裁决 |
|---:|---|---|
| ① | 幂等重复请求是否新增专用业务码 | **不新增**。单码 `4202` + `data.reason`（`IDEMPOTENCY_IN_PROGRESS` / `IDEMPOTENCY_KEY_REUSED`）+ HTTP `409`/`422` 区分，理由见 §3.2 表下注（对齐 `ADR-0040` 与 `08 §3` 的 Accepted 结论） |
| ② | 报价被取代的终态 | `SENT` 被新版取代 → `status=6 SUPERSEDED`、`void_reason=5`；`CONFIRMED` **不可直接取代**，必须先 `ROLLBACK_STEP`(B3, 40→30) 置 `status=5 VOID`、`void_reason=4`，再新建版本 → 新 `CONFIRM_QUOTE`。**这是唯一路径**（`quote-part §1 ⑨`） |
| ③ | 动作码拼写与计数 | 统一 `CANCEL_DIAGNOSING`（`07 §3.2` 为准）；计数 **17 条边 / 13 个动作码**（VALID 6 + RETURN 2 + ROLLBACK 5 + EXCEPTION 4；`ROLLBACK_STEP` 一码 5 边） |
| ④ | `RESERVE` 时机 | `CONFIRM_QUOTE` **不自动预留**，预留只走显式端点。理由：`quote:confirm`（CS）不得隐含 `part:issue`（WH）的库存权限，动作码只做一件可审计的事；库存不足在预留时以 `4201` 暴露，不阻塞报价确认 |
| ⑤ | `part:release` 幂等域登记 | 由主理人在 `08 §3` 增补（原 15 个 → 16 个），故 `api-spec §5.2` 的 16 个 scope 均为"已登记"，契约不再违反自身规则（`C-29`） |

### 11.2 V9 候选（技术债登记，本轮不实现，不阻塞首批）

| ID | 事项 | 影响 | 首版处置 |
|---|---|---|---|
| **V9-1** | `approval_record.biz_id` 对 `biz_type=5/6`（`SCRAP`/`ADJUST`）的归属未定（`order_id` 还是 `part_stock.id`） | 影响 V9 是否给 `SCRAP/ADJUST` 加跨表约束 | **首版继续由服务层校验**，不加约束；两者端点已后置 |
| **V9-2** | 是否建 `qc_template` 表承载 `check_code` 闭集 | 「必检项齐全」目前只能服务层校验，**不是数据库保证** | 首版服务层常量 `CHECK_CODES`（**6 项**，代码内定义） |
| **V9-3** | `part_usage` 缺 `released_qty`，累计口径无法表达"未结预留" | 首版改由 `part_stock_txn` 台账聚合 | V9 评估加列 `released_qty`（同时回填历史） |
| **V9-4** | `attachment.biz_id` 允许 NULL（取消 `biz_id=0` 暂存约定） | 需数据迁移把 `biz_id=0` 置 NULL | 首版保持 `biz_id=0` 显式暂存约定 |
| **V9-5** | `approval_record` 无 `purpose`/`amount` 列，同一 `biz_type` 无法区分"保修特批"与"检测费减免" | `biz_type=4` 若一码两义，一张审批单会同时满足 `warranty-decisions.WAIVED` 与 `REFUSE_REPAIR` 减免两个前置（`C-27`） | **首版不做检测费减免**：`biz_type=4` 唯一语义=保修特批；V9 评估加 `purpose` 枚举 |
| **V9-6** | 会话与登录治理：`sys_token`（即时吊销 access / refresh 复用检测）+ `login_attempt`（失败计数与锁定） | §2 已知限制 ①②、§2.1 `login` 无锁定 | 首版无状态 JWT（最坏 30 分钟生效延迟）、无锁定，仅记日志 |

### 11.3 其他未决与阻塞

| ID | 事项 | 影响 | 首版默认 |
|---|---|---|---|
| **A-1** | `POST /api/approvals` 是**本轮新增契约**，`07`/`09` **未登记**该端点（原文只定义了 `approval_record` 表与"审批必需"的规则） | 后来者读 `07`/`09` 可能以为漏读 | 契约落点为 `endpoints-order.md §11`；**由主理人在 design 侧补一行索引** |
| **N-1** | `repair_order.blocked_reason`/`blocked_since` 无任何端点写入 | 字段长期 NULL | 首版**不写**（保持 NULL），端点后置 |
| **N-2** | 种子 RBAC 与契约不一致（§4.3） | 非 `admin` 账号在首批集成测试中一律 `403` | `T-P111` 建 `V9` 补 `sys_menu`(**32 个 RBAC 码 = 注册表 35 − 3 个 `*:self`**；三个 `*:self` 码仅走令牌 scope 不进 `sys_menu`)+`sys_role_menu`（111 个授权对）；**本项是首批的硬阻塞** |

> 其余历史未决（`07 §9` U1~U6、`08 §13` N1）沿用 `v1 §13` 表，本次不改。`v1` 中的"认证端点细节由 `T-P103` 补齐"已由 §2 关闭；"限流阈值"仍未定（不影响契约字段）。
