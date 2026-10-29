# 12 · P2 契约增量（非法状态迁移 = HTTP 400 / 错误信封 / `allowedActions`）

- **编制**：架构师 高见远 · 2026-10-28
- **性质**：**契约增量说明 + 可直接应用的替换文本**。本轮**未直接修改** `docs/api/api-spec.md`（理由见 `11-p2-core-loop-arch.md §3`：契约冻结哈希 `docs/api/README.md:17`-`:20`，且 `ADR-0052` 须先生效）。
- **上位决策**：`DECISIONS.md` `ADR-0052`（收窄 `ADR-0044 ①`）、`ADR-0053`（`sys_menu.status` / `sys_role.status`）
- **不改的东西**：`ADR-0044` 的 ②③（幂等 `4202` 双 HTTP、`422` 语义、权限码唯一权威）**一字不动**。

---

## 1. 范围界定：为什么只动 `/actions`

`ADR-0031` 已把"状态迁移"收敛为**唯一入口**：`POST /api/orders/{id}/actions`（13 动作码 / 17 边）。因此：

> **"所有非法状态迁移必须返回真实 HTTP 400" ≡ "`/actions` 上的 `4101`/`4102` 返回 400"。**
> 不存在第二个迁移入口，所以**不需要**把全局业务异常都改成 4xx。

由此得到一条可机械检查的边界：

| 请求是否试图改变 `repair_order.status`？ | 判定归属 | HTTP |
|---|---|---|
| **是**（只可能是 `/actions`） | 状态机判定：`(action, 当前 status)` 无匹配边 / 终态 | **400** + `4101`/`4102` |
| 否（`/diagnoses`、`/quotes`、`/qc`、`/parts/*`、`/reports/*`、`PATCH`、售后…） | 业务前置判定：需读其它表/字段 | **200** + `code≠0`（语义不变） |

**后果（必须接受并写进文档）**：`4101`/`4102` 会**同时对应两种 HTTP**——`/actions` 上 400，非迁移入口上 200。这与 `ADR-0044` 对 `4202` 的既有做法（409 / 422 双 HTTP + `data.reason`）**同构**，不是新发明：**HTTP 回答"能不能重试 / 是不是请求构造问题"，`code` 回答"哪一类问题"。**

---

## 2. 最终规则文本（可直接粘贴进 `api-spec §3`）

> ### 3. 错误语义（`ADR-0044`，`ADR-0052` 收窄，`C14`）
>
> **规则一句话**：4xx 表达「协议 / 身份 / **迁移入口上的非法状态迁移** / 并发」；其余业务规则拒绝一律 HTTP 200 + `code≠0`。
>
> 判定"非法状态迁移"的唯一判据 —— **不需要读任何业务数据，只需 `(action, 当前 status)` 就能判定"这条迁移不合法"**：
>
> | 归入**非法状态迁移 → HTTP 400** | 归入**业务前置不满足 → HTTP 200 + `code`** |
> |---|---|
> | 当前状态与 `action` 不构成任何合法边（跳阶段、越级、重复动作、用错 `action` 走同一起终点）→ `4101` | 状态合法但前置数据不满足：报价不是 `SENT` 就确认（`4105`）、保修仍 `PENDING`（`4103`）、NFF 证据不足（`4104`）、折扣未审批（`4107`）、需二次确认（`4108`）、库存不足（`4201`）、退款超限（`4401`）、售后状态不允许（`4402`） |
> | 终态 `S70`/`S80` 收到任何 `action` → `4102` | —— |
> | 请求缺 `action`、`action` 不在 13 码闭集、携带 `targetStatus`/`fromStatus`/`toStatus`/`status` → 参数类 **`400`** | —— |
>
> **保持不变的三个既有结论**（`ADR-0044 ②③`，本轮不动）：
> ① `expectedVersion` 不匹配 → **409** + `4106`；幂等 `PROCESSING` → **409** + `4202` + `data.reason="IDEMPOTENCY_IN_PROGRESS"`；
> ② 幂等键复用于不同请求体 → **422** + `4202` + `data.reason="IDEMPOTENCY_KEY_REUSED"`；
> ③ 权限码唯一权威仍是 §4 注册表，权限不足仍返回**真实 403**（不是 400、也不是 200）。
>
> **校验顺序不变**（`endpoints-order.md §10 ⑤`，测试按此断言）：幂等 → 资源存在（404）→ **终态（400）** → 权限（403）→ **边合法（400）** → `expectedVersion`（409）→ 业务前置（200）。
> 由此推出两条**必须写进测试**的推论：① 终态判定**先于权限**（无权限的人打终态单也得 400 而不是 403）；② **边非法先于版本冲突**（`S10` 上 `PASS_QC` + 过期版本 → 400，不是 409）。

---

## 3. 错误信封（HTTP 400 时 `body` 结构不变）

`HTTP 400` 的响应体仍是 `{code, msg, data}`（`api-spec §1`），`code` 用**既有稳定值**（`4101`/`4102`，**不新增码**），`data` **必须**含 `currentStatus` 与 `allowedActions[]`。

### 3.1 示例 A：`HTTP 400`（非法边：`S10` 上执行 `PASS_QC`）

```http
POST /api/orders/1001/actions HTTP/1.1
Authorization: Bearer <access>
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

- `allowedActions[]` **只允许动作码**（13 码闭集），不得混入 `PATCH` 等非 action 操作。
- 终态（`4102`）时 `allowedActions` 为 `[]`、`terminal=true`。
- 缺 `action`/带 `targetStatus` 的参数类 400：`{"code":400,"msg":"请求格式或参数不合法","data":{...}}`，`data` 也可带 `allowedActions`（**建议带**，前端可直接禁用按钮），但 `code` 保持 `400`。

### 3.2 示例 B：`HTTP 409`（并发冲突：`expectedVersion` 过期）—— 对照用

```http
HTTP/1.1 409 Conflict
Content-Type: application/json;charset=UTF-8

{ "code": 4106, "msg": "订单已被其他操作修改，请刷新后重试", "data": { "currentVersion": 5 } }
```

### 3.3 三码对照（前端拦截器按此分支，**禁止**解析 `msg`）

| HTTP | `code` | `data` 关键字段 | 前端动作 |
|---:|---:|---|---|
| 400 | `4101` / `4102` | `currentStatus`、`allowedActions[]`、`terminal` | 提示 + **按 `allowedActions` 重渲染按钮**；不重试 |
| 400 | `400` | `fields` / 无 | 表单校验提示；不重试 |
| 409 | `4106` | `currentVersion` | 刷新详情后**人工**再操作 |
| 409 | `4202` | `reason="IDEMPOTENCY_IN_PROGRESS"` + `Retry-After: 1` | 退避 1s **自动重试 1 次** |
| 422 | `4202` | `reason="IDEMPOTENCY_KEY_REUSED"` | 报缺陷；**不重试** |

---

## 4. 实现落点（唯一出口，禁止各自为政）

```java
// backend/src/main/java/com/wxxm/common/exception/IllegalTransitionException.java（新）
public class IllegalTransitionException extends ApiException {   // code = 4101，data 含 currentStatus/allowedActions
    ...
}
// backend/src/main/java/com/wxxm/common/exception/TerminalStateException.java（新）
public class TerminalStateException extends ApiException {       // code = 4102，data.terminal = true
    ...
}
// GlobalExceptionHandler 新增两个 handler，均返回 ResponseEntity.badRequest().body(R.error(code,msg,data))
```

| 禁令 | 检查方式（`T-P214` 完成定义） |
|---|---|
| `controller/**` 不得自行 `return 400` | `grep -rn "badRequest()\|BAD_REQUEST" backend/src/main/java/com/wxxm/controller` → **0 命中** |
| 不得把业务异常整体改成 400 | `GlobalExceptionHandler` 中 `handleBusiness` 仍为 `ResponseEntity.ok(...)`；单测 `shouldKeepPreconditionAsHttp200` 断言 `4103` 场景 HTTP=200 |
| 不得保留 200 版非法迁移后门 | `grep -rn "illegalTransition" backend/src/main/java` → **0 命中**（`BusinessException.java:32` 的静态工厂须删除） |
| 不得只在一个端点修 | `IllegalTransitionException` 只允许在 `OrderActionService` 抛出（`grep` 只 1 处） |

`ApiCode.java:24`-`:27` 的注释须同步（`4101`/`4102` 不再是"（HTTP 200）"）。

---

## 5. 逐处修改清单（文件 : 行 → 改成什么）

> 行号基于本轮实测（`Read` 工具输出），改前请复核（文件可能已动）。

### 5.1 `docs/api/api-spec.md`

| # | 行 | 现状 | 改成 |
|---:|---|---|---|
| 1 | `:25` | `…；**code≠0 但 HTTP 200 是常态，前端必须判 code**` | `…；**`code≠0` 时 HTTP 可能为 200（业务前置不满足）或 400（`/actions` 上的非法状态迁移，`ADR-0052`）；前端必须判 `code`，并在 400/`4101`/`4102` 时按 `data.allowedActions[]` 重渲染**` |
| 2 | `:8`-`:15`（变更记录表） | 末行是 `v2.1` | 追加一行：`| **v2.2（本轮）** | 仅 §1/§3 收窄：非法状态迁移（`/actions` 的 `4101`/`4102`）改为 **HTTP 400** + `data.allowedActions[]`（`ADR-0052`）；幂等 `4202`、`422`、403、权限注册表**零改动** |` |
| 3 | `:171` | `> **规则一句话：4xx 只表达「协议 / 身份 / 并发」，业务规则拒绝一律 HTTP 200 + code≠0。**` | 换成 §2 的"规则一句话"+"两个判据"表 |
| 4 | `:179` | 200 行含 `终态、非法边、前置不满足…` 与 `4101/4102/4103/…` | 200 行**去掉 `终态`、`非法边`、`4101`、`4102`**，只留 `4103/4104/4105/4107/4108/4201/4401/4402` |
| 5 | `:180` | `| 400 | 协议/参数错误（含 §1 禁止字段、JSR-303 失败、size>100） | 400 |` | 改为合并行：`| 400 | ① 协议/参数错误（`§1` 禁止字段、JSR-303、`size>100`、缺 `action`、`action` 不在 13 码闭集）；② **非法状态迁移**（`/actions`：终态 `4102`、边不匹配 `4101`） | 400 / 4101 / 4102 |` |
| 6 | `:206` | `| 4101 | 非法状态迁移… | 10 上执行 PASS_QC | 200 |` | HTTP 列 → `**400**（`/actions`）· 200（非迁移入口，如 `/diagnoses`）` |
| 7 | `:207` | `| 4102 | 终态/不可变对象被写 | 70/80 上任何动作；已签发报告改内容 | 200 |` | HTTP 列 → `**400**（`/actions` 终态）· 200（报告不可变、`PATCH` 终态等非迁移路径）` |
| 8 | `:220` 之后（`4202` 四个 `data.reason` 注之后） | 无 | 追加一段注（§1 的"双 HTTP 同构"论证 + "迁移入口唯一"）。建议逐字用本文 §1 的两个自然段 |
| 9 | 新增 | 无 | 在 `§3.2` 表下加两个**响应示例**（本文 §3.1 / §3.2），标注"400 / 409 对照" |

### 5.2 `AGENTS.md`（长期规则，**要加一行**）

| # | 位置 | 现状 | 改成 |
|---:|---|---|---|
| 10 | `:185` 之后（`§6.2` 第二条） | `- **安全层必须返回真实 HTTP 401/403**…；业务异常可 HTTP 200 + body.code。` | 追加一行：`- **例外（`ADR-0052`）**：状态迁移入口 `POST /orders/{id}/actions` 上的非法状态迁移（`4101`/`4102`）必须返回**真实 HTTP 400** + `data.allowedActions[]`；业务前置不满足仍为 HTTP 200 + `code`。**禁止**把该例外扩大为"业务异常一律 4xx"。` |

> **为什么 `AGENTS.md` 要加**：现行 `§6.2` 的字面含义是"业务异常可 200"，若不写例外，后来者读 `AGENTS` 会认为 400 违反长期规则。这是唯一一处需要动长期规则文件的地方，**只加一行，不改既有句子**。

### 5.3 `docs/api/endpoints-order.md`

| # | 行 | 现状 | 改成 |
|---:|---|---|---|
| 11 | `:225`（§10 ⑤ 校验顺序） | 7 步，只写业务码 | 每步标 HTTP：`3) 终态（`70`/`80` → **HTTP 400**+`4102`）`、`5) 边合法（无匹配 → **HTTP 400**+`4101` + `allowedActions[]`）`；并在末尾加一句"**边非法先于 `expectedVersion`**：`S10` + `PASS_QC` + 过期版本 → 400，不是 409" |
| 12 | `:230`（§10 ⑩ 返回结构） | `失败 4101 时 data={currentStatus,action,allowedActions[]}` | 补 `terminal` 字段：`data={currentStatus,currentStatusLabel,action,allowedActions[],terminal}`；并注明 `4102` 时 `allowedActions=[]` |
| 13 | `:231`（§10 ⑪ HTTP + 业务码） | `…；`200`+`4101/4102/4103/…` | 拆开：`400`+`4101/4102`（非法迁移）；`200`+`4103/4104/4105/4107/4108/4201`（前置） |
| 14 | `:118`（§5 `PATCH` ⑪） | `…；`200`+`4102`（终态）/`4103`（状态不允许）` | **保持不变**，追加半句"（`PATCH` 不是迁移入口，`ADR-0052` 不改变本行）" |
| 15 | `:308`（§12 尾注 `event_type` 口径） | `4 异常（#10、#11）` | `4 异常（#10~#13）` —— 现文本**漏了 #12 `CANCEL_EARLY` 与 #13 `CANCEL_DIAGNOSING`**（`V3:111` 的 `4` 语义为"异常结案"，E1~E4 四条全属之） |
| 16 | `:308` 同段 | 未提 `event_type` 与边的映射 | 追加一句并指向 `docs/design/11-p2-core-loop-arch.md §2.2`（17 行映射表为唯一权威，避免两处各写一份） |

### 5.4 `docs/api/api-acceptance-matrix.md`

| # | 行 | 现状 | 改成 |
|---:|---|---|---|
| 17 | `:176`（`M-ACT-08`） | `200 / 4101` | **`400 / 4101`** + 补断言"`data.allowedActions` = `[START_DIAGNOSIS, CANCEL_EARLY]`" |
| 18 | `:178`（`M-ACT-10`） | `200 / 4102` | **`400 / 4102`** + 补断言 `allowedActions=[]`、`terminal=true` |
| 19 | `:179`（`M-ACT-11`） | `400 / 400` | 保留，补断言"`data.allowedActions` 可缺省，但**主工单状态未变**" |
| 20 | 新增 | — | `M-ACT-22`~`M-ACT-28`，见 §6 |

### 5.5 `docs/design/07-domain-arch.md`（可选，低优先）

| # | 行 | 建议 |
|---:|---|---|
| 21 | `:218`-`:237`（§3.6 非法边测试清单的"预期"列） | 在表下加一行脚注："/actions 上的 `4101`/`4102` 自 `ADR-0052` 起为 **HTTP 400**，本表只写业务码" |

---

## 6. 验收矩阵要加的 7 行（`M-ACT-22`~`M-ACT-28`）

> 每行都断言四件事：**HTTP 400 + `code` + `data.allowedActions` + 主工单状态未变 + `order_status_log` 0 行 + 无副作用**（后两项是"无成功流水"的可验证形式）。

| ID | 场景 | 前置状态 | 请求 | 期望 HTTP / code | `data.allowedActions` | 必须额外断言 |
|---|---|---|---|---|---|---|
| `M-ACT-22` | **跳阶段**：`START_DIAGNOSIS` 之前直接 `PASS_QC` | S10 | `action=PASS_QC` | **400 / 4101** | `[START_DIAGNOSIS, CANCEL_EARLY]` | `status=10`、`version` 不变；流水 0 行 |
| `M-ACT-23` | **越级**：直接交付 | S10 | `action=DELIVER` | **400 / 4101** | 同上 | `receiver_*`/`paid_amount`/`warranty_end_at` 全 NULL |
| `M-ACT-24` | **重复动作**：`START_DIAGNOSIS` 再来一次 | S20 | `action=START_DIAGNOSIS` | **400 / 4101** | `[SUBMIT_DIAGNOSIS, ROLLBACK_STEP, CANCEL_DIAGNOSING]`（按 §4 实现取值） | `status=20`；无第二条 `event_type=1` 流水 |
| `M-ACT-25` | **终态写入**：已交付单再动作 | S70 | `action=QC_RETURN` | **400 / 4102** | `[]` + `terminal=true` | `status=70`；报告/质检/报价全不变 |
| `M-ACT-26` | **取消后回退**：`S80` 上 `ROLLBACK_STEP` | S80 | `action=ROLLBACK_STEP, reason=…` | **400 / 4102** | `[]` | `status=80`；`quote_version` 无新增 `5`；无 `RELEASE` 流水 |
| `M-ACT-27` | **错 action 同起终点**：`S50` 上用正向动作做退回 | S50 | `action=COMPLETE_REPAIR` | **400 / 4101** | `[PASS_QC, QC_RETURN, ROLLBACK_STEP]` | `qc_check` 轮次不变；流水 0 行 |
| `M-ACT-28` | **缺 `action` / 带 `targetStatus`**（两个请求各一条断言） | S30 | `{}` 或 `{targetStatus:40,…}` | **400 / 400** | 建议带 | 状态不变；无流水；**不得**返回 `4101`（这是参数类，不是迁移类） |

**同时需要回归的既有行**（改完 `400` 语义后必须重跑，确认没被误伤）：`M-ACT-04`（`4105` 仍 200）、`M-ACT-05`（`4103` 仍 200）、`M-ACT-09`（`403` 仍 403）、`M-ACT-11`、`M-ACT-17`（`400/400`）、`M-IDP-12`（`422`）、`M-IDP-13`（`409`）、`M-CC-01`（`409/4106`）。

---

## 7. `ADR-0053` 的契约留痕（`api-spec §4` 要改什么）

结论：**要留痕，只加一行注，不改注册表与矩阵**（注册表 35 码 / 矩阵 32 行零改动）。

| # | 位置 | 追加文本 |
|---:|---|---|
| 22 | `api-spec.md:290`（§4.2 的注之后） | `> **状态位语义（`ADR-0053`）**：`sys_menu.status` **只管前端菜单渲染，不参与鉴权**（权限码来自 `sys_role_menu` + `sys_menu.perm_code`，与 `status` 无关）；`sys_role.status=0` 则**该角色的授权整体失效**（`RbacMapper` 两条 SQL 均 `JOIN sys_role … AND status=1`）。`V9` 写入的 7 个角色 `status` 一律 1。`perms` 变更对 API 授权 ≤30 分钟生效（`ADR-0048`），对 `GET /auth/me` 立即生效。` |

### 7.1 代码与测试的连带改动（供 `T-P107` / `T-P214` 执行，本轮不改代码）

| 对象 | 现状 | 改成 |
|---|---|---|
| `RbacMapper.findPermCodesByUsername` | `JOIN sys_user_role … JOIN sys_role_menu … JOIN sys_menu`，**不过滤任何 `status`** | 加 `JOIN sys_role r ON r.id = ur.role_id AND r.status = 1`；**仍不过滤 `m.status`** |
| `RbacMapper.findRolesByUsername` | `JOIN sys_role r`，无 `status` 条件 | 加 `AND r.status = 1` |
| `AuthFlowIT.shouldLoadPermsOfDisabledMenu`（`AuthFlowIT.java:219`） | 名字与 `@DisplayName` 把"停用菜单仍有权限"当**反例（防误杀）** | **断言保持不变**（行为不变），**改名** `shouldLoadPermsOfDisabledMenuBecauseStatusIsUiOnly`，`@DisplayName` 改为"`ADR-0053` 正例：菜单停用只影响渲染，权限码仍加载"。改名而非删除，避免丢失"曾经踩过"的证据 |
| 新增 | — | `shouldDenyAllPermsWhenRoleDisabled`：`UPDATE sys_role SET status=0` → `GET /auth/me` 的 `perms` 为空且 `roles` 不含该角色；`/probe/diagnosis-write` → **403**（成对正例，补上"不留后门"） |
| 新增 | — | `shouldNotAffectAuthzWhenMenuDisabled`：`sys_menu.status=0` 时探针接口**仍 200**（把"菜单 ≠ 鉴权"钉成契约） |

### 7.2 `T-P107` 的验收判据怎么变（原判据只写了"越权 403"）

| # | 原判据 | 改后判据（`ADR-0053`） |
|---:|---|---|
| 1 | 越权访问返回 403 而非空列表 | **不变** |
| 2 | `sys_menu.status=0` 的语义未定义，须在 `T-P107` 明确 | **已明确**：菜单停用**只影响渲染**，`perms` 仍含该权限码；`shouldLoadPermsOfDisabledMenuBecauseStatusIsUiOnly` 为**正例**且必须绿 |
| 3 | （新增） | `sys_role.status=0` → `GET /auth/me` 的 `perms` 为空、`roles` 不含该角色、探针接口 **403**（`shouldDenyAllPermsWhenRoleDisabled`） |
| 4 | （新增） | `RbacMapper` 的**两条** SQL 均含 `sys_role.status = 1`；`grep "sys_menu.status" mapper/` → **0 命中**（防有人"顺手"加上菜单过滤） |
| 5 | （新增） | `V9` 的 7 个角色 `status` 恒为 `1`（`V9:67`/`:73` 口径），任何把种子角色改成 `0` 的改动必须走迁移并说明理由 |

---

## 8. 保修七组测试矩阵（主理人 2026-10-28 裁决 · `T-P106`/`T-P203`/`T-P215` 共用）

> **规则与预期输出的唯一权威在 `11-p2-core-loop-arch.md §4.2`（`T-P215` 表）**，本节只落"测试怎么写"：输入构造、断言点、方法名、夹具来源。两处不重复描述规则语义。
> **载体**：`backend/src/test/java/com/wxxm/unit/WarrantyEngineMatrixTest.java`（纯函数，**不连库**，7 组全覆盖）+ `.../it/P2EndToEndIT.java` 中的 `W-07` 一组（需真实 `approval_record` 数据）。

### 8.1 七组用例

| # | 组 | 输入构造（`device` 三列 + 审批） | 预期 `warranty_status` | 规则码 | 测试方法名 | 关键断言（除枚举值外） |
|---:|---|---|---|---|---|---|
| 1 | 在保 | `purchase_date=today.minusMonths(6)`、`warranty_months=12`、`purchase_channel="JD"` | `1 IN_WARRANTY` | `W-01` | `shouldReturnInWarrantyWhenPurchaseInfoComplete` | `ruleCode="W-01"`、`basis` 非空且含 `endDate`；`endDate == purchase_date.plusMonths(12)` |
| 2 | 到期当日 | 同上，但 `purchase_date = today.minusMonths(12)`（使 `end_date == today`） | `1 IN_WARRANTY` | `W-02` | `shouldReturnInWarrantyOnExpiryDay` | 必须 `isEqual` 命中在保；**这条是边界专测，改 `isAfter` 会红** |
| 3 | 超保 | 同上，但 `purchase_date = today.minusMonths(12).minusDays(1)`（`end_date == today-1d`） | `2 OUT_OF_WARRANTY` | `W-03` | `shouldReturnOutOfWarrantyOneDayAfterExpiry` | 结果**不得**是 `PENDING`：`assertNotEquals(0, status)` |
| 4 | 缺购买日期 | `purchase_date=NULL`、`warranty_months=12`、`channel` 非空 | `0 PENDING` | `W-04` | `shouldReturnPendingWhenPurchaseDateMissing` | `missingInputs` 含 `"purchaseDate"`（供人工裁决页展示） |
| 5 | 缺政策月数 | `purchase_date` 非空、`warranty_months=NULL`、`channel` 非空 | `0 PENDING` | `W-05` | `shouldReturnPendingWhenWarrantyMonthsMissing` | `missingInputs` 含 `"warrantyMonths"` |
| 6 | 缺渠道 | `purchase_date`/`warranty_months` 非空、`purchase_channel=NULL` | `0 PENDING` | `W-06` | `shouldReturnPendingWhenPurchaseChannelMissing` | `missingInputs` 含 `"purchaseChannel"` |
| 7 | 授权例外 | 满足 #3 的超保条件 + `approval_record(biz_type=4, biz_id=<本单>, decision=1)` + 操作者持 `order:waiver` | `3 WAIVED` | `W-07` | `shouldReturnWaivedWithApproval` | ① 无审批 → 回 `2`（**成对反例**）；② 有 `decision=2`（驳回）→ 仍 `2`；③ 有审批但操作者无 `order:waiver` → **不进入** `WAIVED` |

### 8.2 实现与测试的硬约束（违反即缺陷）

| # | 约束 | 反例（必须红的测试） |
|---:|---|---|
| 1 | `end_date = purchase_date.plusMonths(warranty_months)`（**日历月**，`LocalDate.plusMonths`） | 用 `ChronoUnit.DAYS.between(...) / 30` 近似 → 月末/闰年漂移；#2 会随机红 |
| 2 | 比较用 `isAfter` / `isEqual`，`end_date >= today` 即在保 | 用 `isBefore` 取反 → #2 到期当日判成超保 |
| 3 | 三态严格区分：「未录入（阻断进 S40）」≠「待判定（不阻断、需裁决）」≠「不合格」 | 把 #4/#5/#6 判成 `2 OUT_OF_WARRANTY`（等于静默判超保） |
| 4 | `WAIVED` **只能**由 `warranty-decisions` + `approval_record(biz_type=4, decision=1)` + `order:waiver` 产生 | 让 `WarrantyEngine` 自己"看到审批就 WAIVED"却没校验 `decision`/权限 |
| 5 | `warranty-evaluations` 端点**零写入**（只算不落库） | 端点里顺手 `UPDATE warranty_status` → `shouldNotPersistAnyWarrantyField` 红 |
| 6 | 人工裁决写 `warranty_original_value`（不覆盖原值）+ `warranty_decided_by/at` | 直接覆盖 `warranty_status` 且不留原值 → `shouldKeepOriginalWarrantyValue` 红 |
| 7 | 规则码与 `basis` 必须可解释（`AGENTS §7.2`） | `basis` 为空或只回 "OUT" → `T-P215` 的"判定结果可解释"不通过 |

### 8.3 与 `T-P203` 的串行关系

`W-01`~`W-06` 是**纯函数单测**（`mvn -o test` 离线可跑）；`W-07` 需要 `approval_record` 真实数据，落 `-Pit`（`ADR-0025`）。因此 `T-P203` 的"保修判定可解释"验收**不依赖真库**，只有 `WAIVED` 分支需要 DB —— 这也是把 `T-P106` 排在 `T-P203` 之前能快速闭环的原因。

---

## 9. 冻结哈希与后续动作（收口人执行，一次做完，**当前暂缓**）

> **暂缓理由（主理人 2026-10-28）**：`T-P115` 独立 QA 正在核对 `docs/api/**` 的冻结清单（6 文件 `sha256=828302fa…`）。此刻改正文会让"审计对象身份"与"审计时仓库状态"不一致，属治理瑕疵。**QA 结束后由主理人放行，再一次做完本节 4 步。**

```bash
# 1) 应用 §5.1 的 9 处修改后，重算冻结身份（口径见 docs/api/README.md:17-20）
tr -d '\r' < docs/api/api-spec.md | sha1sum
# 2) 同步 docs/api/README.md 的冻结哈希 + 行数（TODO.md T-P103 行亦记录行数）
# 3) 同步 STATUS.md §1「契约版本」行（v2.1 → v2.2，行数与 sha1）
# 4) 之后再把冻结版本交 T-P115（独立 QA）
```

**顺序不可颠倒**：`ADR-0052`（已立）→ 契约改 + `AGENTS §6.2` 加例外 → 重冻结 → 代码实现（`T-P214`）→ 矩阵执行（`T-P215`）。若先写代码后改契约，`T-P215` 会出现"契约写 200、测试断言 400"的自相矛盾。

---

## 10. 本轮**不**改的东西（防过度扩散清单）

- `ADR-0044 ②`：幂等 `4202` 的 409/422 双语义、`data.reason` 四值、`Retry-After: 1` —— **不动**。
- `ADR-0044 ③`：权限码唯一权威 = `api-spec §4` 注册表（35 码 / 32 行矩阵）—— **不动**（`ADR-0053` 只补状态位语义注，不改注册表）。
- 权限不足：仍 **403**（不得因为"非法"就改成 400）。
- `expectedVersion` 不匹配：仍 **409 + 4106**（不得改成 400；它属并发，不属迁移）。
- 非迁移端点的 `4101/4102`（`/diagnoses` 的 `4101`、`PATCH` 的 `4102`、报告的 `4102`）：**保持 200**。
- 错误码分段（`41xx/42xx/43xx/44xx`）、`data.reason` 枚举、端点总数（37）、`scope` 数量（16）：**零新增**。
---

## 11. 配件台账四条端点的实现口径（2026-10-29 `T-P204`/`T-P210`）

> 本节只记录"契约没有写死、实现必须选一个"的口径，以及**一处真实的契约差异**；不新增端点、不新增业务码、不新增 `scope`。

### 11.1 端点与权限

| 端点 | 权限 | 状态前置 | 幂等 scope |
|---|---|---|---|
| `POST /orders/{id}/parts/reservations` | `part:issue` | 30 / 40 | `part:reserve` |
| `POST /orders/{id}/parts/consumptions` | `part:consume` | 40 | `part:consume` |
| `POST /orders/{id}/parts/returns` | `part:return` | 40 / 50 / 60 | `part:return` |
| `POST /orders/{id}/parts/releases` | `part:issue` | 30 / 40 / 50 / **80** | `part:release` |

- `70` 对四条端点一律 `4102`（HTTP 200）；`80` 仅释放允许（契约 §12 明示）。
- 其余非法状态 → `4101`（HTTP 200），不沿用 `/actions` 的真实 400（`ADR-0052` 只覆盖迁移入口）。
- `reservations` 的 `expectedVersion` 可选；提供且不匹配 → `409/4106`。其余三条不要求、不递增订单版本。

### 11.2 库存写入的唯一实现

- `PartStockService` 负责 `RESERVE(2)` / `CONSUME(4)` / `RETURN(5)` 的条件更新与流水；`RELEASE(3)` 复用 `ReservationReleaser#releaseOne`。
- 四条路径的库存变化一律是**单条条件 UPDATE**：
  - 预留：`qty_reserved += qty WHERE version=? AND qty_on_hand - qty_reserved >= qty`；
  - 消耗：`qty_on_hand -= qty, qty_reserved -= qty WHERE version=? AND qty_on_hand>=qty AND qty_reserved>=qty`；
  - 退回：`qty_on_hand += qty WHERE version=?`（不碰 `qty_reserved`）；
  - 释放：`qty_reserved -= qty WHERE qty_reserved>=qty`（不碰 `qty_on_hand`）。
- 0 行时先重读区分"数量不足"（`4201`）与"版本竞态"（重试，最多 3 次）；不把 0 行统一当 500。
- `part_usage` 只承载累计：预留 upsert、消耗/退回条件累加；**释放不写**（`V9-3`）。

### 11.3 幂等与冲突

- 外层 `Idempotency-Key`（四个 scope 已在 `api-spec §5.2` 登记）；内层 `biz_key = {orderId}:{partId}:{txnType}:{requestId}`。
- 同键同参 → `200` 回放（响应行 `replayed=true`，库存不二次变化）；同键异参 → `422/4202/BIZ_KEY_CONFLICT`；并发撞键 → `409/4202/CONCURRENT_INSERT_CONFLICT`（本事务已改库存，整体回滚）。
- 释放的"未超过本单未结预留"判据：**先对 `part_stock` 行做当前读（`FOR UPDATE`）**，再按台账聚合 `2-3-4` 判 `qty <= outstanding`。只用余额的条件 UPDATE 不够——`qty_reserved` 是网点级，别的工单也占用同一行。

### 11.4 契约差异与实现口径（4 项，已登记）

**A. `partUsageVersion` 无列可落**
- 契约 §5 ⑩ 要求返回 `partUsageVersion`；`part_usage` 表**没有 version 列**（`V5__inventory.sql`）。
- 实现返回 `partUsage: [{partId, reservedQty, consumedQty, returnedQty}]`（2 位小数字符串），**不返回** `partUsageVersion`，不伪造 `0`。
- 若要恢复契约字段，必须先给 `part_usage` 加乐观锁列（新迁移 + 契约变更 + 前端字段），不在本任务内做。

**B. 并发同键 `1062` 返回 409，而不是 200 回放**
- 契约各 ⑨ 写"同键同参 → 200 回放"；该语义在**首次已提交**后成立（预读命中即回放）。
- 真正并发撞唯一键时，本事务已改库存/累计，不能"吃掉" 1062 返回成功；实现返回 `409/4202/CONCURRENT_INSERT_CONFLICT`，客户端重读后重试，第二次命中预读即 200 回放。
- 测试 `PartBizKeyConflictIT` 明确断言 409；这是可重试语义，不是 500。

**C. 退回响应的 `partUsage` 是数组**
- 契约 §7 ⑩ 写单对象 `{reservedQty,consumedQty,returnedQty}`；多行退回无法用单对象表达，实现返回**与 items 同序的数组**。
- 单行场景数组长度为 1；前端/QA 按数组读取。

**D. 条件 UPDATE 0 行后的重读用 `FOR UPDATE`**
- 契约 §5 ⑤ 写"不 SELECT FOR UPDATE"；该禁令的本意是**不得先 SELECT 再写绝对值**（会超卖），不是禁止竞态后的当前读。
- 实现仍以条件 UPDATE 为唯一写入判定；仅在其返回 0 行后用 `FOR UPDATE` 重读以区分"不足"与"版本竞态"，否则 REPEATABLE READ 快照会让重试永远失败（本轮真并发测试实测）。

### 11.5 未做（明确边界）

- 采购入库（`IN`）、报废（`SCRAP`）、盘点（`ADJUST`）端点：需要 `approval_id` 与库存盘点流程，P2 不做。
- 库存流水查询端点：契约未定义，页面不展示。
- 应用运行账号（`WXXM_DB_USER` 默认 root）仍未最小权限化：独立任务，见 `STATUS.md` 风险表与 `docs/design/13-db-migrator-least-privilege.md`。
