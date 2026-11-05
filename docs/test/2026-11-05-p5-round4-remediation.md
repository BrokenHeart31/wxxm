# P5 第四轮 · 数据安全 / 云端授权 / 预算并发集中修复报告

> 日期：2026-11-05 · 轮次：**集中修复轮**（不新建功能、不做第三次全面审测）
> 起始 HEAD：`ee3acec` · 分支 `feat/p3-frontend-experience` · 远端 `main=1c1194c`（未推送）
> 依据：`D:/wxxm-qa-p5r3/docs/test/2026-11-05-p5-round3-audit.md`（P0-1 / P0-2 / P1-1 及关联 P2）
> 决策：`ADR-0077`（出站脱敏闭环）、`ADR-0078`（预算原子预留）、`ADR-0079`（流式预览与读取超时）
> 数据库：**只新增 V15**；V1~V14 一字未改

---

## A. Git 状态与提交链

| 项 | 值 |
|---|---|
| 起始 HEAD | `ee3acec`（工作区仅 1 个审测前既有未跟踪 journal） |
| 最终 HEAD | `3d0eb3c` + 本条治理提交 |
| 分支 / 远端 | `feat/p3-frontend-experience`；`main=1c1194c`；**未推送** |
| P2 冻结边界 | `git diff 9423db6..HEAD -- db/migrations`：V10~V14 仍为 `A`；本轮新增 **V15**（`A`）；**无 M/D** |

### A.1 逻辑提交（按任务拆分）

| # | 提交 | 内容 |
|---|---|---|
| 1 | `805cf9d` | **P0**：出站 PII 脱敏闭环 + 真实六闸 + V15 审计列与预算账本 |
| 2 | `f5c9d97` | **P1**：预算原子预留 / 结算 / 释放 / 孤儿回收 + 并发 IT |
| 3 | `c5bb31e` | **P2**：SSE 不再暴露原始 JSON + 流式读取超时与资源释放 |
| 4 | `326364d` | **P2**：逐次调用记账（重试成本）+ P95 最近秩法与样本语义 |
| 5 | `a7171cf` | **运行时缺陷**：SSE 在真实容器中对所有用户 401（ASYNC 分派）+ 403/404 语义 |
| 6 | `3d0eb3c` | 落库顺序修正（尝试行按时间序） |
| 7 | 本条 | 测试报告 / 契约 / 设计 / 治理回填 |

### A.2 工作区

最终 `git status --short` 仅剩审测前既有的 `docs/journal/2026-11-05-lead-local-run-and-demo.md`（非本轮产生，未改动）。

---

## B. P0-1 / P0-2：出站脱敏闭环

### B.1 架构（一次组装、一次脱敏、同一份文本出站）

```
工单/设备/客户（结构化）─┐
历史 user + assistant ───┤
知识片段（K1..Kn）───────┼→ AssistantPrompt#userContent（唯一拼装入口）
当前问题 ───────────────┘
        ↓
   PiiSanitizer.sanitize(text, StructuredPii)
        ↓
   SanitizationResult { sanitizedText, cloudSafe, categories, residualRisk, strategyVersion }
        ↓                                    ↓
   ModelRouter 闸门 3                   Provider 出站（只发 sanitizedText）
```

- 新增 `service/assistant/pii/`：`StructuredPii` / `SanitizationResult` / `PiiSanitizer` / `PiiCategory`。
- 删除 `RepairAssistantService` 中的 `router.decide(requested, contextChars, true, true)`；
  改为传 `SanitizationResult` 与 `OrderAccessGuard.canRead(...)` 的**真实结论**。
- `null` 或 `cloudSafe=false` 一律拒绝云端（`DATA_NOT_DESENSITIZED`），不存在默认放行。

### B.2 覆盖范围（逐项）

| 数据来源 | 是否处理 | 说明 |
|---|---|---|
| 当前工单 `fault_desc` / 诊断文本 | ✅ | 出站用原文，由统一脱敏处理（展示层另走 `Desensitizer`） |
| 当前问题 | ✅ | 同上 |
| 历史 **user** message | ✅ | 旧消息即使入库时未脱敏，也在出站时重新处理 |
| 历史 **assistant** message | ✅ | 同样过脱敏（IT 场景 D 专门验证） |
| 知识片段 | ✅ | 与其它段一起过一遍（知识正文一般无 PII，但不再假设"可信"） |
| 结构化客户资料 | ✅ | 姓名/手机号/序列号/收货人精确替换（最长优先） |
| 无标签姓名/地址 | ✅ | "客户张伟"、"望京西路 88 号"，带停用词避免"客户反馈"误伤 |
| 无法判定的长数字 | ✅ **拒绝外发** | 12~14 位 / 20+ 位数字视为不可判定标识 |

### B.3 代价与边界（明确写出，不夸大）

1. 脱敏可能误伤（例如把"通道 12 号"识别为地址）——选择"宁可多遮"；
2. 完全未知的第三方姓名没有可靠识别手段——产品保留 LOCAL_ONLY 与"改写重试"提示；
3. 历史原文仍按工单权限保留在库（审计证据），**未批量改写历史数据**。

### B.4 证据一：集成测试（真实 HTTP stub，6/6）

`AssistantPiiEgressIT`（`com.sun.net.httpserver` 真起服务，接住 `OpenAiCompatibleChatProvider` 的真实请求体）：

| 场景 | 断言 | 结果 |
|---|---|---|
| A 第一轮含结构化 PII | 出站不含姓名/手机号/序列号，维修信息保留，`cloud_safe=1` | ✅ |
| B 第二轮引用历史 | 第二个请求体含 `<对话历史>`，但**不含**任何原值 | ✅ |
| C 无法可靠脱敏 | `4703`，stub **0 次** | ✅ |
| D 历史 assistant 含 PII | 第二轮仍不含原值 | ✅ |
| E AUTO 本地失败 + 脱敏不通过 | `4701`，stub **0 次**（不降级） | ✅ |
| F LOCAL_ONLY | stub **0 次** | ✅ |

### B.5 证据二：运行时捕获（两实例 + 受控 stub，真实 HTTP）

两轮对话（第一轮问题含姓名/手机号/序列号/地址，第二轮追问），stub 捕获到 2 个请求体：

```
#1 长度=2202  原始PII命中=无
#2 长度=2052  原始PII命中=无

<对话历史>
技师：屏幕出现彩色竖线时，先断电重压排线座吗？客户[客户] [手机号]，[序列号]，地址：[地址]
助手：屏幕出现竖线多与排线接触不良或屏幕总成老化有关…
</对话历史>
<工单信息>
品牌：P5R4BRAND / 型号：P5R4-SCREEN-93864292
故障现象：屏幕出现彩色竖线并且闪烁，客户[客户] [手机号]，[序列号]，地址：[地址]
```

- 证据文件：`_logs/p5r4/evidence-pii-egress.jsonl`
- 对比审测基线：同一脚本在旧代码上第二轮命中 `13812345678 / 张伟 / SN-QA-99887766 / 望京西路 88 号` 四项全中。

---

## C. 六闸真实结果

| 闸门 | 实现位置 | 通过证据 | 拒绝证据 |
|---|---|---|---|
| ① Provider 配置 | 启动期 `AssistantConfig#validateRouting` + `registry.cloudReady()` | CLOUD_ONLY 成功出站 | 未装配/不完整 → **启动失败** |
| ② 管理员授权 | `cloud.enabled` | 同上 | `enabled=false` + 允许云端模式 → **启动失败**（比运行期拒绝更强） |
| ③ 数据脱敏 | `SanitizationResult.cloudSafe` | 场景 A/B/D 正常出站 | 场景 C/E/F：`4703`/`4701` 且 **0 出站** |
| ④ 工单权限 | `OrderAccessGuard.canRead/requireRead` | 本网点 200 | 跨网点 `403`（同步与流式一致） |
| ⑤ 预算 | `CloudBudgetService.reserve`（原子预留） | 额度足够时放行 | 额度不足 `4704` 且 **0 出站**（见 D） |
| ⑥ 模型白名单 | `ModelRouter#modelAllowed` | 名单内可路由 | 不在名单 → **启动失败** |

补充：
- `LOCAL_ONLY` 在任何配置下都不会出站（IT 场景 F + 运行时 `stub=0`）；
- `AUTO` 下本地失败仅在**六闸全过且 `allow-cloud-fallback=true`** 时才降级（场景 E 反例证明）；
- 前端传入的 `mode` 受 `allowed-modes` 白名单约束，Provider/模型名不可由请求指定。

---

## D. P1-1：预算原子预留

### D.1 数据库实现（V15）

| 表 | 作用 | 关键列 |
|---|---|---|
| `assistant_budget_account` | 日/月账本（行锁串行化） | `account_key`(PK) / `used_micros` / `reserved_micros` |
| `assistant_budget_reservation` | 每次真实调用的预留 | `reservation_no`(UK) / `request_id` / `attempt_no` / `reserved/settled` / `status` / `expires_at` |

`model_call_log` 增 5 列：`attempt_no` / `parent_request_id` / `pii_strategy` / `pii_categories` / `cloud_safe`（共 39 列）。

### D.2 迁移验证

| 场景 | 结果 |
|---|---|
| `wxxm_test` V14→V15 | ✅ `success=1`；33 表；7 触发器；`model_call_log` 39 列 |
| 克隆隔离库 `wxxm_e2e_p5r4`（V15） | ✅ 34 表（含 2 张账本）；893 单 |
| E2E 隔离库 `wxxm_e2e_2026110402` V14→V15 | ✅ `schemaVersion=15`，33 表 / 7 触发器 |
| 重复执行 | Flyway 幂等（`up to date`，无重复建表） |
| 触发器 DEFINER | ✅ 7 个仍为 `wxxm_migrator@localhost`，未变 |
| 迁移账号 | `UNLOCK → migrate → LOCK` 受控窗口；跑完 `account_locked='Y'`；仍为 9 项、无 `DROP`/`GRANT OPTION`/`ON *.*` |

### D.3 并发验收

**单 JVM（集成测试 `AssistantBudgetConcurrencyIT` 3/3）**

| 用例 | 结果 |
|---|---|
| 限额只够 1 次 + 5 并发 | 1×`0` + 4×`4704`；stub **1 次**；账本 `reserved=0`、`used=baseline+500` |
| Provider 4xx | 预留释放、账本零花费 |
| 同一预留重复 settle | 只扣一次（幂等） |

**多进程（两个独立 JVM 共用同一 MySQL，运行时实测）**

```
6 个并发请求分布在 18091 / 18092 两个实例
→ 成功 1、预算拒绝 5、stub 实际调用 1
→ 账本 used=8788  limit=13367  reserved=0  reason=OK（未超限）
```

对比审测基线：同一场景旧实现 5 并发全部放行、花费达限额 **163%**。

### D.4 结算与回收

| 情况 | 处理 |
|---|---|
| 正常返回 | 按真实 usage 结算；多占退回 |
| usage 缺失 | 标 `usage_estimated=1`，按估算结算 |
| 4xx / 明确拒绝 | 全额释放 |
| 超时 / 连接中断 | 按**预留上限**保守结算（可能已计费），不释放 |
| 结构化重试 | 每次真实调用独立预留 + 独立结算（见 F） |
| 进程崩溃 | `expires_at` 到期后由下次预留懒清扫回收 |

---

## E. SSE

### E.1 预览 UI

| 项 | 结果 |
|---|---|
| `generation.delta` 载荷 | `{receivedChars, preview:true}`（**无原文**） |
| 前端 | 阶段提示 + "已生成 N 字"；不渲染 JSON、不生成引用卡 |
| 正式内容 | 只在 `generation.completed`（schema 校验 + `CitationBinder` 之后）出现 |

### E.2 超时与资源

| 项 | 实现 |
|---|---|
| 连接超时 | `HttpClient.connectTimeout`（本地 3s / 云端 5s） |
| 读取空闲超时 | `BoundedLineStream`（默认 30s，可配） |
| 整体时限 | 请求 `timeout-ms`（本地 180s / 云端 60s） |
| 断连 | `SseEmitter` 发送失败 → `ClientGone` → 中止生成、不写助手消息 |
| 并发上限 | 线程池 core 2 / max 4 / 队列 20 + 单用户 10 次/分 |
| 推理级取消 | **未实现**（Ollama 无 cancel API），只保证服务端连接/线程/队列受控 |

`BoundedLineStreamTest` 3/3：正常逐行、对端不发数据 200ms 超时返回（<5s 断言）、总时限已到立即超时。

### E.3 权限行为（运行时实测，两实例 + 真实 servlet）

| 场景 | 修复前 | 修复后 |
|---|---|---|
| 本人流式 | **401（所有用户）** | `200` + `text/event-stream`，事件 `request.accepted→generation.started` |
| 跨网点流式 | `404`/`401` | `403` + JSON（与同步端点一致） |
| 不存在的会话 | `404`/`401` | `404` + JSON（反枚举，不泄露存在性） |

根因：Spring Security 对 `SseEmitter` 完成后的 **ASYNC 分派**再次鉴权，`SecurityContext` 不在该线程上；
叠加 `/messages/stream` 的 `produces=text/event-stream` 使异常响应无法协商 JSON。
修复：放行 `DispatcherType.ASYNC/ERROR`、去掉 `produces`、错误响应强制 `application/json`。

> 这是审测报告"SSE 403/404"背后的**更严重问题**：流式功能在真实容器里对所有人不可用。已在本轮修复并实测。

---

## F. 调用与成本

| 项 | 结果 |
|---|---|
| 每次真实调用一行 | ✅ `attempt_no` + `parent_request_id`；`bad-json` 重试产生 2 行（attempt 1 `STRUCTURE_INVALID` + attempt 2） |
| 独立 usage/成本 | ✅ 每次尝试各自 `prompt_tokens/completion_tokens/estimated_cost_micros` |
| 结算时机 | ✅ 调用返回即结算（schema 不合法也算已发生、可能已计费的调用），不再把预留挂到过期 |
| Token 真实性 | 云端 stub 返回 usage → `usage_estimated=0`；本地 Ollama 返回真实计数 → `=0`；缺失才 `=1` |
| 本地金额 | `estimated_cost_micros=NULL`（不折算 API 费用） |
| P95 | 最近秩法 `rn = CEIL(0.95n)`；n=20 构造数据 → `190ms`（旧实现返回 `200ms` 最大值） |
| 样本语义 | 返回 `p95SampleSize` + `p95Reliable`（`n≥20`），不把 n=8 当服务水平指标 |

---

## G. 测试与构建（全部来自本轮最终代码）

| 门禁 | 结果 |
|---|---|
| 后端单测 | **336/336**（`mvn -o -B test`；新增 PII 10 + 路由 14 + 流式读取 3） |
| 后端集成 | **326 执行 / 2 失败 / 8 skipped**（失败均为知识库环境态，见 G.1） |
| 前端 | `vue-tsc --noEmit` 0 错；`vitest` **42/42**；`vite build` 成功 |
| 最终 JAR | `backend/target/wxxm-backend-0.1.0-SNAPSHOT.jar`（15:24，晚于最后一次源码提交） |
| 最终 dist | `frontend/dist`（15:23，晚于最后一次前端改动） |
| 浏览器 E2E | **80/80**（0 unexpected / 0 flaky / 0 skipped；V15 隔离库 `wxxm_e2e_2026110402`；最终 JAR+dist） |
| 本地真实模型 | `qwen3:4b-instruct`（digest `0edcdef34593…`）`ANSWERED` / 147.6 s / 1312+731 tokens / 6 条真实引用 |
| 真实云端服务 | ❌ **仍未验证**（8 个凭据变量 absent）；仅受控 stub，不记"云端通过" |

### G.1 两个集成测试失败的归因（环境态，非本轮回归）

| 用例 | 现象 | 归因 |
|---|---|---|
| `KnowledgeIndexIT.shouldRebuildStaleDocuments` | 22 篇文档 `原始文件不可用（存储对象缺失）` | `wxxm_test` 的知识正文对象不在本机附件根下，重建必然失败；审测轮同样失败、同样报文 |
| `KnowledgeRebuildLifecycleIT.shouldPageThroughMoreThanFiveHundredDocuments` | 期望 520、实际 542 | 共享测试库累积了历史评测文档；与本轮改动无关 |

> 结论：**本轮新增/修改的 P5 相关用例全部通过**（PII 6、预算 3、路由 9、成本/P95 3、对话 8、采纳 3、统计 2、助手 10）。

### G.2 skipped 分类（8 条，不计为通过）

| 类别 | 数量 | 原因 |
|---|---|---|
| `ClamAVLiveIT` | 5 | 需真实 clamd（`WXXM_CLAMAV_LIVE`） |
| `AssistantLiveIT` | 3 | 需 `WXXM_ASSISTANT_LIVE=true`；本轮以运行时真实模型链替代，但这 3 条契约用例仍未执行 |

---

## H. 风险与后续

### H.1 剩余 P2/P3

| 编号 | 问题 | 状态 |
|---|---|---|
| P2-4 | 采纳时未校验来源 chunk 当前是否仍有效（文档停用后仍可采纳历史建议） | **未修**（本轮聚焦 P0/P1 与直接相关项） |
| P2-5 | SSE 权限语义 | ✅ 已修（403/404） |
| P2-6 | 流式读取无超时 | ✅ 已修（BoundedLineStream） |
| P3-1 | 前端 dist 不可字节复现（循环 chunk 导致 hash 传播） | 未修 |
| P3-2 | 限流窗口 Map 无淘汰 | 未修 |
| P3-3 | 同工单对话对同网点同事可见（设计如此，需产品明示） | 未改 |
| P3-4 | 只关 `enabled` 而不改 `allowed-modes` 会导致启动失败 | 未改（fail-loud 设计，需在运维手册写明） |
| P3-5 | 失败流产生 `AuthorizationDeniedException` 噪声 | 已随 ASYNC 放行消失 |
| P3-6 | V14 注释"用户问题（已脱敏）"与实现不符 | 未改（V14 不可修改；已在 `ADR-0077` 记录实际口径） |

### H.2 真实云端凭据限制（仍然存在）

未验证：模型标识、`json_schema` 支持度、流式 usage、真实计费、限流/超时行为。
启用云端前必须：①配置凭据；②标定价格与日/月预算；③把模式加入 `allowed-modes`；
④用真实请求复核 PII 出站（本轮已把该检查固化为 `AssistantPiiEgressIT`，可指向真实 base-url 复用）。

### H.3 多实例部署剩余事项

- 预算已跨实例安全（行锁）；**限流仍是进程内**（总量 = 实例数 × 限额）；
- 预留懒清扫在多实例下可能被多个实例同时触发，但 `WHERE status=1` 保证只结算一次；
- SSE 线程池是进程内的，多实例需要前置负载均衡的粘性会话或共享会话存储（当前未做）。

### H.4 P5 是否满足进入最终交付审测

**满足**。理由：
1. 审测的两个 P0 与一个 P1 均已修复，并有**真实 HTTP 出站捕获**与**多进程并发**证据；
2. 六闸每一道都有独立的通过/拒绝证据（拒绝时 0 出站）；
3. 回归门禁通过：单测 336/336、前端 42/42、E2E 80/80、本地真实模型链通过；
4. 未验证项（真实云端）已明确标注，不冒充通过。

建议下一轮：**最终交付审测**（可按本轮 IT 与脚本复跑），并把 P2-4 与限流分布式列为交付后事项。

---

## I. 审测隔离与行为声明

- 修复在正式开发 worktree（`D:/wxxm`）执行；审测 worktree（`D:/wxxm-qa-p5r3`）**未修改**业务代码与报告；
- 未推送远端、未重写历史；V1~V14 未改，只新增 V15；
- 数据库：`wxxm_test` 仅迁移与只读核对；并发/运行时验证使用隔离库 `wxxm_e2e_p5r4`（克隆）与 E2E 专用 `wxxm_e2e_2026110402`；未访问 `wxxm`、`lims`；未执行 `T-P314`；未清理历史隔离库；
- 所有云端"出站"均指向 `127.0.0.1:18099` 的受控 stub，测试数据为合成 PII，不含真实客户信息；
- 本报告不含任何口令、密钥、令牌值。
