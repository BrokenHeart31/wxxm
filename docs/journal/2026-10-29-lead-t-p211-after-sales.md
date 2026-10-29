# 日记 · T-P211 售后事件（2026-10-29）

**执行者**：主理人 Agent（单写入者）· **分支** `feat/p1-exit-p2-core` · **基线** `c229cd5` → 本轮首次提交 `ae3ec9e`

## 1. 目标

补上 P2 最后一个功能缺口：`after_sales_case`（返修/退款/投诉/质保争议）。要求**原单零写入**（`A-I1`）、
独立小状态机、退款双人确认、不写原单流水。

## 2. 做法

1. 先读三处正式定义：`11-p2-core-loop-arch.md §4.2 T-P211`（任务）、`endpoints-qc-report.md §6~§8`（契约 14 项要素）、`09-db-schema.md §4.9`（状态机），再读 `V7` 的 DDL 与触发器 —— 表、`uk_asc_active`、终态冻结触发器都已就绪，**零 DDL**。
2. 按既有范式（`QcService`/`OrderActionService`）落地：`rawBody + JsonBody` 白名单解析（不建 DTO 类，与仓库 6 个既有 Service 一致）、`OrderActionGuard` 幂等、`OrderAccessGuard` 数据范围、`AuditActor` 取操作者。
3. 状态机做成 `Map<CaseAction, Map<CaseStatus, CaseStatus>>`：`CLOSE`/`REJECT` 一码两边，只存 `(from,to)` 集合会丢失"是哪个动作"（`ADR-0031` 对工单的同一裁决）。
4. `REWORK` 的 `CLOSE` **先 INSERT 新单再条件更新事件**：终态后触发器禁止再改本行，`new_order_id` 只能一次写全；失败方整事务回滚，新单一并消失。

## 3. 踩坑（现象 → 根因 → 处理）

### 3.1 6 个用例失败里有 5 个是"判定顺序"被自己的测试误判

- **现象**：`shouldRejectCloseWithoutNote` 期望 400，实际 200/4402；另外 4 个"关闭成功"用例同样拿不到 0。
- **根因**：测试在 `OPEN` 态直接 `CLOSE`，而 `CLOSE` 只允许 `PROCESSING|WAIT_CUSTOMER`。服务层顺序是"终态 → 边合法 → 动作必填字段"，所以先命中 `4402`。
- **判断**：**代码顺序是对的**（先判"能不能做"，再判"参数全不全"），错的是测试构造。修测试：先 `START` 到 `PROCESSING` 再验缺参。
- **教训**：写反例测试时要先问"这条请求会先撞哪一关"，否则断言的是错误的关卡。

### 3.2 附件绑定 403：审计主体不是 username

- **现象**：夹具 `uploaded_by='it_asc_cs_29'`，绑定 0 行 → 403。安全日志打出 `uploader=STAFF:9700029`。
- **根因**：`JwtService.parse` 构造 `AuthPrincipal` 时 `username=null`（令牌 claims 不含 username，`ADR-0048` 只放 `perms`），`AuditActor.current()` 回退为 `STAFF:{id}`。
- **处理**：**不改令牌**（那是全局审计口径变更，会影响既有 156 条测试与历史数据），夹具改用 `STAFF:{id}`，并在报告中登记该口径（§4.3）。
- **可复用**：任何"按 uploader/operator 匹配"的夹具，都必须用 `AuditActor.current()` 的形状，不能用 username。

### 3.3 `uk_asc_active` 冲突落 500（真并发暴露）

- **现象**：两个线程同时创建同类型事件，第二个返回 500 而不是 4402。
- **根因**：`1062` 之后用 `countActive` 回查，在 `REPEATABLE READ` 下**看不到对方刚提交的行**（事务快照在请求进入时已建立），回查得 0 → 抛原始异常 → 500。
- **处理**：改为按驱动异常的 `mostSpecificCause().getMessage()` 是否含 `uk_asc_active` 判别。
- **可复用**：**这与 `T-P204` 的"快照读重试"是同一个坑**。凡"唯一键冲突后要区分原因"的场景，都不要在 1062 之后回查业务表；用约束名（或先 `FOR UPDATE` 当前读）。

### 3.4 `Outcome` 读 `$.data.caseId` 在失败响应上抛异常

- **现象**：并发用例 Error `PathNotFound`。
- **根因**：失败响应 `data=null`，`JsonPath.read` 抛 `PathNotFoundException`；我的 `catch (RuntimeException)` 在**另一处**，这处漏了；更主要的是并发测试的 latch 参数错配导致先超时。
- **处理**：`race(tasks, ready, go)` 显式传同一组 latch；`outcome()` 里两处 JsonPath 都包 try/catch。

## 4. 判断（含被排除的备选）

| # | 判断 | 依据 | 排除 |
|---|---|---|---|
| 1 | 售后非法边 / 终态 / 0 行 → `4402`（HTTP 200），不用 `4101`、不用 400 | `api-spec §3` 第 274 行；`ADR-0052` 只收窄工单迁移入口 | 复用 4101（语义错位）；返回 400（把例外扩大成常态） |
| 2 | 列表数据范围按原单网点，`CS` 本网点 | `OrderAccessGuard` 的"单一口径"要求 + 已被 QA 验收的工单端点口径 | 照抄契约 §8 ⑤"CS/FIN 全网点只读"（与 §6 ③ CS 可写自相矛盾） |
| 3 | 非退款事件传 `approvalId` → 400 | 审批 `biz_type=3` 只对退款有意义，接受会让"有审批"变成假象 | 静默忽略（前端会以为审批生效） |
| 4 | 退款闭环用 ADMIN 建 + FIN 批 | `V9` 矩阵：只有 ADMIN 同时有 `after_sales:create`+`finance:refund`；FIN 有 `finance:refund` 且非创建者，满足"禁止自审" | 改 `V9` 给 CS 授 `finance:refund`（越权改契约矩阵，需新 ADR） |

## 5. 验证（真实命令）

| 命令 | 结果 |
|---|---|
| `mvn -o -B clean test` | 130/130，exit 0 |
| `mvn -o -B -Pit test` | 193/193，exit 0 |
| `-Dtest=AfterSalesCaseIT` | 34/34 |
| `-Dtest=AfterSalesCaseConcurrencyIT` | 3/3 |
| `-Dtest=CaseStateMachineTest` | 24/24 |

> 跑 `-Pit` 前按 `R36` 执行 `reset-demo.sh --clean`；脚本在数据清理**完成后**删临时文件时被本机 safe-delete 包装拦截，数据结果已验证（各表为 0），未绕过。

## 6. 可复用结论

1. **一码两边的状态机**：用 `Map<Action, Map<From, To>>`，不要用 `Set<(from,to)>`。
2. **唯一键冲突的判别**：用约束名，不要在 1062 之后回查业务表（快照读会骗你）。
3. **"原单零写入"要能被测试证明**：断言 `status`/`version`/`updated_at`/流水条数四项，比断言"没报错"有力得多。
4. **契约与既有实现冲突时**：先找项目里已被 QA 验收的统一入口（本例 `OrderAccessGuard`），按它实现并登记契约缺陷，不要为一句表述新造第二套口径。
