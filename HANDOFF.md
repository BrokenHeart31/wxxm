# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。本轮：**P5 四轮 · P0/P1 集中修复（2026-11-05）**。
> 正式报告：`docs/test/2026-11-05-p5-round4-remediation.md`（A~I）· 决策：`ADR-0077/0078/0079`

---

## 0. 三十秒版

三审发现的三个阻断项已修复并各有硬证据：**历史 PII 不再出站**、**脱敏闸门真的会拦**、
**预算并发只放行 1 个**。另外在真实容器里发现并修掉一个更严重的问题：
**SSE 端点对所有人 401**（Spring Security 对异步分派二次鉴权），修完后跨网点 403 / 不存在 404。

**最需要知道的三件事**：
1. **出站只有一份文本**：`AssistantPrompt#userContent` 拼装 → `PiiSanitizer` 脱敏 →
   Provider 只发 `sanitizedText`。不要再回到"per-field 脱敏 + 另拼 prompt"。
2. **预算靠数据库行锁**：`assistant_budget_account` + `assistant_budget_reservation`（V15）。
   不要用 JVM 锁；不要写 `INSERT IGNORE` + `SELECT FOR UPDATE`（实测会死锁成 409）。
3. **真实云端仍未验证**：8 个凭据变量全 absent；只有受控 stub。不得对外说"云端已接通"。

| 项 | 值 |
|---|---|
| P2 冻结点 | `9423db6` —— V1~V14 无 M/D；V15 只新增 |
| 分支 / 远端 | `feat/p3-frontend-experience`；`main=1c1194c`（未推送） |
| 本轮提交 | `805cf9d` → `f5c9d97` → `c5bb31e` → `326364d` → `a7171cf` → `3d0eb3c` |
| 门禁 | 单测 **336/336**；集成 **326 执行 / 2 失败（知识库环境态）/ 8 skipped**；E2E **80/80**；前端 42/42 |
| 数据库 | `wxxm_test`、`wxxm_e2e_2026110402`、`wxxm_e2e_p5r4` 均已 **V15**（33 表 / 7 触发器） |
| 契约 | **v3.0**：`generation.delta` 改 `receivedChars`；统计增 P95 样本与预算预留字段 |

**下一轮入口**：最终交付审测。可直接复跑 `AssistantPiiEgressIT`、`AssistantBudgetConcurrencyIT`、
`tools/e2e/run-e2e.sh`。

## 1. 本轮改了什么（按问题）

| # | 问题 | 修法 | 关键文件 |
|---|---|---|---|
| 1 | 历史 PII 原样出站（P0-1） | 出站文本一次组装、一次脱敏；历史 user/assistant 全部重新处理；无法判定就不发 | `pii/PiiSanitizer`、`AssistantPrompt`、`RepairAssistantService` |
| 2 | 脱敏闸门硬编码 true（P0-2） | 路由消费 `SanitizationResult` + `canRead` 真实值；`null`/`false` 一律拒绝 | `ModelRouter`、`OrderAccessGuard` |
| 3 | 预算并发超限（P1-1） | V15 账本 + 预留 + 结算/释放 + 孤儿回收；`SELECT ... FOR UPDATE` | `CloudBudgetService`、`AssistantBudget*Mapper`、`V15` |
| 4 | 每次调用只记最后一笔 | `attempt_no`/`parent_request_id`，被替换的尝试单独落行 | `RepairAssistantService#logSuperseded` |
| 5 | SSE 预览吐原始 JSON | `delta` 只发 `receivedChars`；前端显示阶段与字数 | `AssistantStreamService`、`AssistantConversationTab.vue` |
| 6 | 流式读取无超时 | `BoundedLineStream`（空闲 + 总时限），超时释放线程/连接 | `common/stream`、两个 Provider |
| 7 | 流式端点全量 401 | 放行 ASYNC/ERROR 分派；去掉 `produces`；错误响应强制 JSON | `SecurityConfig`、`AssistantConversationController`、`GlobalExceptionHandler` |
| 8 | P95 恒等于最大值 | 最近秩法 + 样本量 + 可信标记 | `ModelCallLogMapper`、`AssistantStatsService/VO` |

## 2. Git 状态

| 项 | 值 |
|---|---|
| 起点 | `ee3acec`（清洁，仅 1 个审测前既有 journal） |
| 提交 | 6 组，见 §0；每条都可独立编译并通过针对性测试 |
| 冻结面 | `git diff 9423db6..HEAD -- db/migrations`：V10~V15 全部 `A`，无 `M`/`D` |
| 未推送 | 是（`git ls-remote` 只有 `main`） |

## 3. 数字（都是本轮实测）

| 门禁 | 结果 |
|---|---|
| 后端单测 | **336/336**（PII 10 / 路由 14 / 流式读取 3 为本轮新增） |
| 后端集成 | **326 执行 / 2 失败 / 8 skipped**；失败为 `Knowledge*` 存储态（`wxxm_test` 正文对象缺失），审测轮同样失败 |
| 出站 PII（真实 HTTP stub） | 2 个请求体，原值命中 **0**；历史块显示 `[客户]/[手机号]/[序列号]/[地址]` |
| 预算并发（单 JVM） | 5 并发 → 1 成功 / 4×4704；stub 1 次 |
| 预算并发（**双实例**） | 6 并发 → 1 成功 / 5×4704；stub 1 次；`used=8788 ≤ limit=13367` |
| SSE | 本人 200 + `text/event-stream`；跨网点 403；不存在 404 |
| 前端 | `vue-tsc` 0 错；`vitest` 42/42；`vite build` 成功 |
| E2E | **80/80**（V15 隔离库，最终 JAR+dist） |
| 本地真实模型 | `ANSWERED` / 147.6 s / 1312+731 tokens / 6 条引用 |
| 真实云端 | ❌ 未执行（无凭据） |

## 4. 环境（换机必读）

1. **MySQL 可能被资源耗尽拖垮**：本轮两实例 + Ollama 同时跑时 mysqld 掉线过一次。
   恢复：`mysqld.exe --console --basedir=D:/lims-tools/mysql-8.0.44-winx64 --datadir=D:/lims-tools/mysql-data --port=3306`。
2. 构建 JAR 前先确认没有遗留进程占用 `backend/target/*.jar`（Windows 会锁文件，
   `repackage` 报 "Unable to rename"）。本轮已停掉一个 8081 的自动重启脚本。
3. 隔离库：`wxxm_e2e_p5r4`（V15，运行时验证用）、`wxxm_e2e_2026110402`（E2E 用，V15）。
4. 运行时脚本在 `_logs/p5r4/`（不入库）：`run.sh phase1|phase2|sse|local|pii` + `stub_openai.py`。
5. `wxxm_test` 的知识库文档正文对象不在本机 → 重建索引会把这 22 篇标成失败（`status=3`），
   属于测试环境态；E2E 用独立库，不受影响。

## 5. 已知边界（不要越界承诺）

| 边界 | 事实 |
|---|---|
| 云端 | 真实服务调用未验证；只有 stub 协议证据 |
| 脱敏 | 启发式；未知第三方姓名无法保证识别；无法判定时**拒绝云端**（`cloudSafe=false`） |
| 预算 | 跨实例安全；**限流仍是进程内**（总量 = 实例数 × 限额） |
| 流式 | 不提供逐字预览；Ollama 无 cancel API，不断言推理级中断 |
| 对话 | 无删除/TTL；同工单对话对同网点有单权限者可见 |
| 采纳 | 只生成草稿；来源 chunk 未校验时效（`T-P505`） |
| 拒答 | `R76` 检索层 12.5%，本轮未动阈值 |

## 6. 下一轮建议顺序

1. **最终交付审测**：复跑三个专项 IT + E2E；重点看脱敏拒绝路径与预算多实例。
2. **云端验收**（需凭据）：把 `AssistantPiiEgressIT` 的 base-url 指向真实厂商，
   复核模型标识 / `json_schema` / 流式 usage / 真实计费。
3. `T-P505`：采纳来源时效校验。
4. 分布式限流（若上多实例）与对话保留策略（需先立 ADR）。

## 7. 交接检查清单

- [x] `mvn -o -B test` 336/336
- [x] `mvn -o -B -Pit test` 326 执行 / 2 失败（环境态）/ 8 skipped
- [x] `vue-tsc` 0 错；`vitest` 42/42；JAR 与 dist 来自最终代码
- [x] 浏览器 E2E **80/80**（V15 隔离库，最终 JAR+dist）
- [x] 契约 v3.0、设计 36 §12、三条 ADR、测试报告 A~I
- [x] `STATUS/TODO/HANDOFF/journal` 已更新
- [ ] 真实云端 API 调用（**无凭据，未执行**）
- [ ] 真实 ClamAV（`R69`）
