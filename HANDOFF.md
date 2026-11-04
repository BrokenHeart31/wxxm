# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。本轮：**P5 一轮 · 生成式智能维修助手（2026-11-04）**。

---

## 0. 三十秒版

技师在工单里点「智能助手 → 智能分析」，系统读工单设备与故障、检索知识库、交给本地
`qwen3:4b-instruct` 生成**结构化**分析，并给出**由后端从真实检索结果构造**的引用卡。
模型不能编造引用（标签不在本次候选集即剔除）、不能判在保/改价/改状态（链路只写 `model_call_log`），
拿不准时返回 `INSUFFICIENT_EVIDENCE` 或 `NO_RELEVANT_KNOWLEDGE`，坏 JSON 返回 `GENERATION_FAILED`。

**最需要知道的两件事**：
1. 本地 4B 模型 CPU 推理 **33~63 秒/次**（7.4~7.6 tok/s）——界面已明示，不要当性能 bug。
2. **检索层拒答只有 12.5%**（32 条挑战集）——域外问题余弦也有 0.55+；可靠拒答靠第二层（生成约束 + 引用绑定），
   不要通过调 P4 阈值"解决"，那需要重新标定（`R76` 保持未关闭）。

| 项 | 值 |
|---|---|
| P2 冻结点 | **`9423db6`** —— `db/migrations/V1~V12` 一字未改，V13 只新增 |
| 分支 / 远端 | `feat/p3-frontend-experience`；`main=1c1194c`（未推送） |
| 门禁 | 单测 **288/288**；助手 IT **10/10**；真实模型 **3/3**；E2E **80/80** |
| 数据库 | `wxxm_test` 已 V13（**28 表** / 41 菜单 / 123 授权 / 893 单 383 附件未变） |

**下一轮入口**：`T-P502` 第二轮（云端 OpenAI 兼容 Provider + `auto` 路由/降级 + 成本统计），
接口与错误语义已就位（见 `docs/test/2026-11-04-p5-round1-assistant.md §I`）。

## 1. 本轮改了什么（按问题）

| # | 问题 | 修法 | 关键文件 |
|---|---|---|---|
| 1 | 没有生成能力 | `LlmProvider` 抽象 + `OllamaChatProvider`（`/api/chat` + JSON Schema）+ `FakeChatProvider`（仅测试） | `service/model/**`、`config/AssistantConfig` |
| 2 | 检索结果直接拼 Prompt | `RagContextBuilder`：去重 / 同文档上限 / 单块超限整块丢弃 / 总预算 | `service/assistant/RagContextBuilder` |
| 3 | 自由文本不可校验 | 结构化回答（schema 约束 + 严格解析；坏 JSON 重试 1 次后 `GENERATION_FAILED`） | `AssistantAnswer`、`AssistantPrompt` |
| 4 | 模型可能编造来源 | 标签式引用绑定：`K1..Kn` → 本次候选集 → 真实 chunkId → 后端引用卡；剔除计数 + `unverified` | `CitationBinder` |
| 5 | 无答案没有机制 | 两层拒答：无命中不调模型（`model_called=0`）+ Prompt 硬规则 + `answerType` 确定性判定 | `RepairAssistantService` |
| 6 | 调用不可追溯 | V13 `model_call_log`（21 列，只追加，无 prompt/PII） | `V13__assistant_model_call_log.sql` |
| 7 | 没有界面 | 工单详情「智能助手」：智能分析 + 资料检索（原能力保留）；六种状态 + 引用展开 + 追问历史 | `RepairAssistantPanel.vue` |
| 8 | 拒答样本不足 | 32 条无答案挑战集 + 校验脚本 + 检索拒答评测脚本 | `docs/eval/kb-challenge-queries.json`、`tools/eval/*` |

## 2. Git 状态

| 项 | 值 |
|---|---|
| 起点 | `060e6f6`（清洁） |
| 冻结面 | `git diff 9423db6..HEAD -- db/migrations/V1..V12` **空**；`scripts/` 未动 |
| 提交 | 5 次（Provider / V13+日志 / ContextBuilder+结构化 / 引用+前端 / 测试治理），提交号见 `STATUS.md §1` |

## 3. 数字（都是实测）

| 门禁 | 结果 |
|---|---|
| 后端单测 | **288/288**（+30） |
| 助手集成（隔离 `wxxm_it_p5r1`） | **10/10** |
| 真实模型 Provider | **3/3**（33.9 s / 225 token / digest `0edcdef3…`） |
| E2E（隔离 V13 schema） | **80/80** |
| 挑战集 | 32 条 / 61 词 / 0 失效；检索层拒答 **4/32** |
| 模型速度 | 7.36~7.64 tok/s；单次 33~63 s |

## 4. 环境（换机必读）

1. **生成模型与 embedding 分开配置**：`wxxm.assistant.provider.ollama.model`；换生成模型**不需要**重建索引。
2. 首次使用先 `ollama pull qwen3:4b-instruct`（2.5 GB）；digest 会写进 `model_call_log.model_revision`。
3. **E2E 的助手走 `fake`**（`WXXM_ASSISTANT_PROVIDER=fake`）；真实模型用 `tools/eval/assistant-live-test.sh`。
4. 迁移账号平时锁定；V13 只 `CREATE TABLE` + RBAC 增量，**不需要** `ALTER` 扩权。
5. 克隆 schema 后必须给 `wxxm_migrator` 补该 schema 的 8 项权限（否则触发器报 `TRIGGER command denied`）。
6. E2E schema 累积到一定量后，知识用例的 Top-5 会被旧文档挤占——本轮助手用例已改为**导入后停用**自清理；
   仍建议按 `ADR-0068` 定期 `--recreate`（本轮已显式重建一次）。

## 5. 已知边界（不要越界承诺）

| 边界 | 事实 |
|---|---|
| 生成质量 | 4B 模型，偶尔措辞笼统；结构化重试 1 次；不做"质量承诺" |
| 拒答 | 检索层 12.5%；**不要**把 `matched=true` 当"有答案" |
| 对话 | **不持久化**（无 `assistant_conversation`）；刷新即清空 |
| 采纳建议 | **未实现**；将来做须用户主动点击 + 确定性后端校验 |
| 云端 | 未接入；`LlmProvider` 已留接口与错误语义 |
| 流式 | 未实现（不建空壳）；界面用"生成中"状态 |

## 6. 下一轮建议顺序

1. `T-P502` 第二轮：云端 OpenAI 兼容 Provider（同一接口）→ `auto` 路由/降级（要用户会话级授权）→ 成本聚合。
2. `R76`：用本轮 32 条 + 60 条集做阈值标定（需先扩充标注，且要接受"重新设计检索门控"的范围变更）。
3. `T-P504` 剩余：采纳建议（用户点击 + 权限/规则校验 + 留痕），需新表/新端点，先立 ADR。
4. `R75`：知识可见范围（若需要网点/品牌隔离）。
5. `R69`：真实 ClamAV 仍缺引擎。

## 7. 交接检查清单

- [x] `mvn -o -B test` 288/288
- [x] `-Pit -Dtest=AssistantIT` 10/10（隔离 clone）
- [x] `WXXM_ASSISTANT_LIVE=true -Pit -Dtest=AssistantLiveIT` 3/3
- [x] `bash tools/e2e/run-e2e.sh` 80/80（隔离 V13 + 隔离附件）
- [x] `vue-tsc --noEmit` 0 错；`vite build` 成功（E2E 用该 dist）
- [x] V13 迁移：28 表 / 41 菜单 / 123 授权 / 893 单 383 附件未变
- [x] 挑战集校验 32/0 失效；检索拒答报告归档
- [ ] 真实 ClamAV（`R69`，需外部环境）
