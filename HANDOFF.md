# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接见 `docs/archive/handoff/`。
> 本轮：**ROUND-2 · 业务流程闭环 + 双模型 + 全站 UX**，2026-11-10。
> 正式报告：`docs/ui-overhaul/ROUND-2-REPORT.md`；过程：`docs/journal/2026-11-10-lead-round2-business-ai-ux.md`；决策：`ADR-0089`。

---

## 0. 三十秒版

上一轮把界面做成了产品级视觉；这一轮把它变成能闭环的业务系统，并加入真正的双模型切换。

| 项 | 结果 |
|---|---|
| 基线 | `main@f0562fb`（工作区干净） |
| 业务 | 服务端下发操作能力计划；工单页 10 分区 → 8 分区，13 按钮 → 1 主操作 + 更多操作 |
| 双模型 | 助手顶部真实切换本地 / DeepSeek；Provider 可热更新，页面配置即生效 |
| 密钥 | `sys_secret` AES-256-GCM，**只写不读**；接口只回掩码 |
| 3D | 部件可标记为「本单故障部件」并落库；搜索 / 状态 / 8 件工具栏 / 四段拆解轴 |
| 管理页 | 首页三段式（核心状态 / 管理事项 / 系统健康）；配置页 AI 服务可编辑 |
| 登录页 | 只留品牌 + 价值主张 + 一句描述 + 3D 场景 |
| 测试 | 单测 362（1 环境失败）；集成 **365/0/0/13S**；双模型 Live 3/3；本地生成 Live 3/3；前端 67/67 |
| 未跑 | 全路由截图与 axe（`T-P709`）、DeepSeek 真实生成（`T-P710`，无 Key） |

## 1. 接手先做什么

1. `docs/governance/START-CHECKLIST.md` → 逐项过；`scripts/preflight.sh` 可自动跑技术性检查。
2. 读 `STATUS.md` §6（风险）与 `TODO.md` 的 `T-P709`/`T-P710`/`T-P711`。
3. 要复跑集成测试，先确认 `wxxm_it_p6r4` 对 `wxxm_it` 有 DML 授权（本轮手补过，换库需重补）。
4. 要复跑真实模型：`WXXM_LIVE_AI=true`（探测）与 `WXXM_ASSISTANT_LIVE=true`（生成），需本机 Ollama。

## 2. 本轮最容易踩的三个坑

1. **别在跑测试时编译**：`target/classes` 被替换会让整批 IT 报 `NoClassDefFoundError`，
   看起来像代码坏了。停手重跑即可。
2. **`LogSanitizationTest` 是静态检查**：日志行里出现 `secret` / `password` 等字样即失败，
   即使只是变量名。改日志，不要改检查规则。
3. **`cloud.provider-id` 有两个来源**：DB 配置用 `deepseek`，环境变量配置沿用
   `limits.getProviderId()`（默认 `openai-compatible`）。改动这里会让历史
   `model_call_log.provider` 口径断裂。

## 3. 必须保持的三条不变量

1. **`probe()` 与 `cloudRuntime()` 判定口径一致**：一个说"在线"、另一个说"未配置"，
   是最伤人的不一致（已在 `AiProviderConfigIT` 钉死）。
2. **能力计划只写能确定性判定的阻断**：宁可少说，由执行时错误码兜底；不要写"可能不行"。
3. **3D 模型只能宣称"教学示意"**：没有厂商授权数据，说成精确结构会让技师按错误位置排查。

## 4. 下一轮建议顺序

1. `T-P709` 截图与 axe（先起 jar + dist + 演示数据，一次把证据补齐）；
2. `T-P710` DeepSeek 真实生成（拿到 Key 后跑端到端问答，确认 JSON 输出与引用绑定）；
3. `R103` 认证过滤器 503 语义；`R105` 迁移窗口脚本；
4. `T-P711` 部件维护状态需要先定映射口径（新 ADR），不要直接改 `order_fault_part`。
