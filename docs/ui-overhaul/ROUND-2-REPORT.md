# ROUND-2 交付报告 · 业务流程闭环 + 双模型 AI 助手 + 全站 UX 精修

> 日期：2026-11-10 · 分支 `main` · 起始 HEAD `f0562fb` · 交付提交见 §11
> 口径：本报告只写**本轮真实跑过**的结果。未跑的一律标注「未验证」，不写成「已完成」。

---

## 0. 一句话结论

本轮把「页面长得像维修系统」推进到「业务能闭环、模型能切换、按钮有依据」：

1. **业务流程**：13 个动作码 / 17 条边的状态机没有改，但**前端不再自己猜按钮**——服务端一次下发
   「当前阶段 + 唯一主操作 + 每条动作能否执行及原因」，非法操作从"点下去才报错"变成"根本点不到"。
2. **双模型**：助手窗口顶部可真实切换「本地模型 / DeepSeek API」。本地走 Ollama、云端走 DeepSeek，
   共用同一套工单上下文、知识检索、对话留档、权限与错误处理。DeepSeek 的 Key 可在管理页配置，
   **服务端加密保存、任何响应都读不回**。
3. **3D 不再是装饰**：结构部件可以标记为「本单故障部件」并落库（`order_fault_part`），
   诊断、质检、交付读同一份清单。
4. **说明文字**：删除了工单页、系统管理页、登录页上开发者/部署者才需要的信息，
   保留操作提示与风险确认。

---

## 1. 业务流程图（现状，非设想）

```mermaid
flowchart TD
  A[受理 S10<br/>建单 / 客户报修] -->|START_DIAGNOSIS| B[检测 S20]
  B -->|SUBMIT_DIAGNOSIS| C[待客户确认 S30]
  C -->|CONFIRM_QUOTE| D[维修中 S40]
  D -->|COMPLETE_REPAIR| E[待质检 S50]
  E -->|PASS_QC| F[待交付 S60]
  F -->|DELIVER| G[已交付 S70 终态]

  C -->|REQUEST_MORE_DIAGNOSIS| B
  E -->|QC_RETURN| D

  C -->|NFF_CLOSE<br/>未发现故障| F
  C -->|REFUSE_REPAIR<br/>客户拒修| H[已取消 S80 终态]
  B -->|CANCEL_DIAGNOSING| H
  A -->|CANCEL_EARLY| H

  B -.->|ROLLBACK_STEP| A
  C -.->|ROLLBACK_STEP| B
  D -.->|ROLLBACK_STEP| C
  E -.->|ROLLBACK_STEP| D
  F -.->|ROLLBACK_STEP| E

  G --> I[售后 / 质保追溯<br/>质保凭证 · 更换部件 · 历史工单]
  H --> J[检测费记账]
```

实线 = 正向（event_type 1）与退回（2）；粗虚线 = 回退（3）；异常分支（4）单独标注。
**终态（S70/S80）无任何业务出边**，服务端对终态的任何动作一律 `4102`。

### 1.1 八态与 17 条边（单测钉死，`OrderStateMachineTest`）

| 动作码 | 边 | event_type | 同事务副作用 | 权限 |
|---|---|---|---|---|
| START_DIAGNOSIS | 10→20 | 1 | — | diagnosis:write |
| SUBMIT_DIAGNOSIS | 20→30 | 1 | — | diagnosis:write |
| CONFIRM_QUOTE | 30→40 | 1 | quote_status=3 + 指针 | quote:confirm |
| COMPLETE_REPAIR | 40→50 | 1 | 维修备注 | repair:write |
| PASS_QC | 50→60 | 1 | — | qc:inspect |
| DELIVER | 60→70 | 1 | 报告草稿 + 质保期 | order:deliver |
| QC_RETURN | 50→40 | 2 | 保留轮次 | qc:return |
| REQUEST_MORE_DIAGNOSIS | 30→20 | 2 | — | diagnosis:write |
| ROLLBACK_STEP | 20→10 / 30→20 / 40→30 / 50→40 / 60→50 | 3 | 作废草稿/已确认报价、释放预留、作废报告草稿、已耗件需二次确认 | order:rollback |
| NFF_CLOSE | 30→60 | 4 | 作废未确认报价 + 释放预留 + 需审批 | diagnosis:write |
| REFUSE_REPAIR | 30→80 | 4 | 写检测费 + 作废报价 + 释放预留 | order:cancel |
| CANCEL_EARLY | 10→80 | 4 | — | order:cancel |
| CANCEL_DIAGNOSING | 20→80 | 4 | 作废草稿报价 + 释放预留 | order:cancel |

### 1.2 本轮新增：操作能力计划（服务端投影）

`GET /orders/{id}` 新增 `capability`：

```json
{
  "stageLabel": "报价确认",
  "stageHint": "报价已发送，等待客户确认。",
  "primaryAction": "CONFIRM_QUOTE",
  "actions": [{
    "code": "CONFIRM_QUOTE", "label": "确认报价并开工", "permission": "quote:confirm",
    "allowed": true, "permitted": true, "enabled": true,
    "prominence": "PRIMARY", "requireReason": false,
    "blockers": [], "riskHint": null, "successHint": "客户已确认，工单进入维修执行。"
  }]
}
```

- **主操作唯一**：`primaryAction` 只从 `PRIMARY` 且可执行的动作里取；都不可执行时为 `null`（页面不画假按钮）。
- **阻断原因只写能确定性判定的**：报价是否已发送、最近质检轮次结论、未结预留、签名件、收款、NFF 证据与审批。
  没把握的条件不写进 `blockers`，由执行时的错误码兜底——**宁可少说，不编原因**。
- **纯函数**：`OrderCapabilityPlanner` 不读库、不依赖 Spring，10 条单测覆盖主操作、阻断、权限与终态。

---

## 2. 角色权限操作矩阵（本轮实际生效）

| 动作 | ADMIN | MGR | CS | TECH | QC | WH | FIN |
|---|---|---|---|---|---|---|---|
| order:read | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |
| order:create | ✓ | ✓ | ✓ | ✓ | — | — | — |
| 开始/提交诊断（diagnosis:write） | ✓ | ✓ | — | ✓ | — | — | — |
| 确认报价（quote:confirm） | ✓ | ✓ | ✓ | — | — | — | — |
| 维修完成（repair:write） | ✓ | ✓ | — | ✓ | — | — | — |
| 质检通过/退回（qc:inspect / qc:return） | ✓ | ✓ | — | — | ✓ | — | — |
| 交付（order:deliver） | ✓ | ✓ | ✓ | — | — | — | — |
| 回退/撤单（order:rollback / cancel） | ✓ | ✓ | ✓ | — | — | — | — |
| 配件预留/消耗/退回 | ✓ | ✓ | — | ✓ | — | ✓ | — |
| 售后受理/处理 | ✓ | ✓ | ✓ | — | — | — | 退款 |
| 标记故障部件（diagnosis:write） | ✓ | ✓ | — | ✓ | — | — | — |
| AI 配置读写（sys:ai:read/write） | ✓ | — | — | — | — | — | — |

**说明**：FIN 无 `part:read` 时前端不请求零配件数据；FIN 与客户视图在工单详情里 `capability=null`，
不渲染任何业务动作（不是"渲染后禁用"）。

---

## 3. 删除 / 合并的重复入口

| 原状 | 本轮处理 | 理由 |
|---|---|---|
| 系统管理首页 5 张导航卡（与侧边栏重复） | 删除 | 同一入口出现两次，只增加噪声 |
| 工单顶部 13 个动作按钮平铺 | 收敛为「1 个主操作 + 更多操作菜单」 | 用户要先读懂状态机才知道点哪个 |
| 「智能助手」作为工单第 9 个分区 | 改为可展开侧栏 | 用助手时必须离开当前分区，回来还要重新找位置 |
| 「诊断」「设备结构」「维修资料」三处分区 | 合并为「诊断与维修」（诊断录入 + 结构图检索）与「设备结构」（3D 拆解） | 两张结构图同屏并列，反而更难用 |
| 「报价」「配件」两分区 | 合并为「报价与配件」 | 报价与领料是同一件事的两面 |
| 「质检与报告」分区 | 合并为「质检与交付」 | 质检通过后紧接着就是交付 |
| 报告抽屉里的 sandbox 说明、存储键说明、附件规则表 | 删除 | 实现细节，不是用户决策需要的信息 |
| 登录页三张卖点卡 + 六步流程条 | 删除 | 销售文案，登录页只需要价值主张 |

工单分区由 10 个降为 8 个：概览 / 诊断与维修 / 设备结构 / 报价与配件 / 质检与交付 / 时间线 / 附件 / 售后。

---

## 4. 清理的内部说明文案（逐条）

| 位置 | 原文（节选） | 处理 |
|---|---|---|
| 工单时间线 | 「排序固定为 operated_at 升序；字段变更与状态流转都在同一张流水表」 | 删除 |
| 报告抽屉 | 「报告内容取自 report_version.snapshot_json 的不可变快照」 | 删除 |
| 报告抽屉 | 「sandbox 无任何放行能力……无法被无障碍工具扫描」 | 删除 |
| 报价摘要 | 「快照哈希」（完整 hash 展示） | 删除 |
| 附件分区 | 「存储键服务端生成且从不出网」「下载走 GET /api/attachments/{id}」 | 删除（保留格式与大小限制） |
| 系统管理首页 | CLOUD_ONLY / BUDGET_ZERO / 启动参数来源 / 配置接管规则 | 全部移出首页 |
| 系统配置 | 数据库 schema 名、运行账号、`V18` 迁移版本、附件根目录绝对路径、配置 `key` 列 | 删除 |
| 交付弹窗 | 「状态、签收信息与报告草稿已同事务落库」 | 改「签收信息已保存，质保期开始计算」 |
| 交付弹窗 | 「服务端前置条件」 | 改「提交前检查」 |
| NFF 弹窗 | 「工单进入待交付（S60）；报价作废与预留释放同事务完成」 | 改「工单进入待交付，报价与配件预留已同步处理」 |
| 诊断表单 | 「诊断版本只追加不改写；实质性变更会同事务作废报价」 | 改「提交后生成新版本，历史保留；实质性变更会作废当前报价」 |
| 运营总览 | `GET /api/parts/{id}/stock` 的 `available`… | 改「可用量 ≤ 3 记为低库存」 |
| 配件页 | 「可用量由服务端计算，前端不自行相减」 | 改「可用量 = 在库 − 已预留」 |
| 员工账户 | 「口令只以 BCrypt 落库」 | 改「口令不会以任何形式回显」 |
| 角色页 | 「提交后角色代次 +1，旧令牌立即失效」 | 改「提交后相关账号需要重新登录」 |
| 登录页 | 「本页不展示任何口令；演示账号由本地环境变量置备」 | 删除 |
| 登录页 | 「令牌仅存于会话存储，离开标签页即失效」 | 删除 |
| 助手统计 | 「限额 0 表示禁止云端花费……AUTO 回退本地、CLOUD_ONLY 拒绝生成」 | 改「限额为 0 表示不产生云端费用……超出预算后云端请求会被拒绝」 |

**保留**的提示（属于用户决策必需）：保修期内应收为 0、实收不得小于应收、NFF 必须有审批与证据、
回退会作废报价、报告签发后冻结、上传格式与大小限制。

---

## 5. 双模型架构

```
                     ┌──────────────────────────────┐
  浏览器（助手顶部）  │  ModelSwitch：本地 / DeepSeek │
                     └──────────────┬───────────────┘
                         mode=LOCAL_ONLY | CLOUD_ONLY
                                    │
                    ┌───────────────▼────────────────┐
                    │ AssistantConversationService   │  对话留档 / 权限 / 工单上下文
                    │ RepairAssistantService         │  检索 / 脱敏 / 预算 / 审计
                    └───────────────┬────────────────┘
                                    │ RouteDecision
                    ┌───────────────▼────────────────┐
                    │ ModelRouter（六道闸，未改）     │
                    └───────┬────────────────┬───────┘
                            │                │
              ┌─────────────▼──────┐  ┌──────▼─────────────────┐
              │ ReloadableLocal    │  │ ReloadableCloud        │
              │ → OllamaChatProvider│ │ → OpenAiCompatible     │
              └─────────┬──────────┘  └──────┬─────────────────┘
                        │                    │
                  Ollama 本机           DeepSeek /chat/completions
                        └──── ai_provider + sys_secret（在线配置） ────┘
```

**关键决定**

| 问题 | 决定 | 理由 |
|---|---|---|
| 密钥存哪 | `sys_secret`，AES-256-GCM，AAD 绑定密钥名 | 与 `sys_config` 分开：后者对密钥键有硬拒绝，塞进去等于拆掉既有边界 |
| 主密钥 | 环境变量 `WXXM_SECRET_MASTER_KEY` 或本机密钥文件（首次启动生成，0600） | 主密钥永不入库；丢失则需重填 Key，这是刻意取舍 |
| 页面能看到 Key 吗 | 不能。接口只回 `configured` 与 `keyHint`（如 `sk-a…3f9a`） | 抓包、截图、前端状态快照都拿不到可用凭据 |
| 改配置要重启吗 | 不需要。写完立即重建底层 Provider | "在线配置但要重启"等于假配置 |
| 云端配置来源 | 在线配置优先，部署环境变量兜底 | 既有部署（含集成测试 stub）继续生效 |
| 切换会丢上下文吗 | 不会。切的是下一次请求的 Provider，消息与引用保留各自的 provider/model 徽标 | 不允许静默替换历史 |
| 目标不可用时 | 按钮禁用并说明原因 + 「重新检测」；发送失败给「切换到本地模型」入口 | 绝不悄悄把云端请求发给本地 |
| Embedding 会换吗 | 不会。`knowledge.embedding.*` 与聊天模型完全独立 | 换聊天模型不得让既有向量索引失效 |
| 默认选谁 | 云端已配置且在线 → 云端；否则本地；服务端 `newConversationMode` 与页面同源 | 不把未配置显示成已连接 |
| 路由白名单默认值 | `allowed-modes` 默认改为 `LOCAL_ONLY,CLOUD_ONLY`（仍不含 AUTO） | 原默认只开 LOCAL_ONLY，"切到 DeepSeek"会被 400 拒绝，功能等于不存在；开放 ≠ 可用，六道闸照旧 |

**管理页可用操作**：服务地址 / 默认模型 / API Key（留空=不变）/ 结构化输出档位 / 启用开关 /
连接测试 / 刷新模型 / 清除密钥。乐观锁 `row_version`，并发保存返回 409。

**模型口径以官方文档为准**（2026-11-10 核对 `api-docs.deepseek.com/zh-cn/quick_start/pricing`）：
可用模型为 `deepseek-flash`（默认，支持 JSON 输出）与 `deepseek-v4-pro`；
旧名 `deepseek-chat` / `deepseek-reasoner` 已于 2026-07-24 下线，**未写入种子**。

---

## 6. 实际调用验证

### 6.1 本地模型（真实 Ollama）

| 项 | 结果 | 证据 |
|---|---|---|
| 连接探测 | `ok=true`，延迟 **87ms** | `AiProviderLiveIT#localProviderProbeIsReal` |
| 生成调用 | 49.7s，prompt 253 tok / eval 242 tok，`sufficiency=sufficient` | `AssistantLiveIT`（`WXXM_ASSISTANT_LIVE=true`） |
| 模型 | `qwen3:4b-instruct`（digest 记录在 `model_call_log`） | 同上 |

### 6.2 DeepSeek API（真实 HTTPS，**无可用凭据**）

| 项 | 结果 | 说明 |
|---|---|---|
| 请求是否真的发出 | 是 | 带 `Authorization: Bearer` 打 `https://api.deepseek.com/models` |
| 401 处理 | `ok=false`，`message=API Key 无效或已过期` | `AiProviderLiveIT#cloudProviderProbeIsReal` |
| 响应是否泄 Key | 否 | 断言响应体不含所填 Key |
| 不可用时是否可选 | 否，`selectable=false`，默认回落到 `ollama` | `AiProviderLiveIT#switchViewReflectsReality` |
| **真实生成** | **未验证** | 本机无有效 DeepSeek Key。需配置后重跑 `WXXM_LIVE_AI=true` 与一段真实问答 |

> 这一条必须如实说明：本轮证明了「请求真的发到了 DeepSeek、错误被正确翻译、密钥没有泄露」，
> **没有**证明「DeepSeek 能生成合格维修建议」。后者需要凭据，属于环境条件，不是代码完成度。

### 6.3 密钥边界（集成测试钉死）

- 保存后响应只含掩码；数据库中为 `v1:` 前缀密文，不含明文（`AiProviderConfigIT#saveKeyNeverEchoes`）。
- 只改模型不传 Key 不会冲掉原 Key；`__CLEAR__` 才删除（`#blankKeyKeepsExistingAndClearRemoves`）。
- 助手切换视图不含 `baseUrl` / `keyHint`（`#assistantModelSwitchView`）。
- 旧版本保存返回 409（`#staleVersionConflicts`）。

---

## 7. 3D 设备维修关联

| 能力 | 实现 | 数据来源 |
|---|---|---|
| 部件树搜索 | 名称 + 说明 + 常见故障 + 标签 全字段匹配 | `three/catalog3d.ts` |
| 部件状态标记 | 故障（本单标记）/ 诊断提及（关键词匹配）/ 已隐藏 | 服务端 `faultParts` + 本地显隐 |
| 点击部件同步高亮 | `scene.select(id)` + `focus(id)` | 既有拾取链路 |
| 工具栏 | 重置 / 前视 / 后视 / 自动旋转 / 正交切换 / 隔离 / 显示全部 / 全屏 | 既有 `DeviceScene` + Fullscreen API |
| 拆解进度轴 | 四阶段可点跳转 + 滑块 + 百分比 + 读屏 `aria-valuetext` | `setExplode` |
| 部件详情 | 结构说明 / 常见故障 / 诊断记录 / 维修注意 / 相关配件 / 当前工单 / 历史维修入口 | `PART_INFO` + 工单数据 |
| 业务关联 | 「标记为故障部件」→ `POST /orders/{id}/fault-parts`（幂等，需 diagnosis:write） | `V20 order_fault_part` |
| 模型性质 | 页头标注「教学示意模型」+ 悬浮说明 | 如实声明 |

**模型性质必须说清楚**：本轮仍是**程序化几何构建的教学示意模型**，不是厂商精确拆机模型，也没有接入 GLB。
页头与右侧空态都写明了这一点。三种模型类型（精确机型 / 通用设备族 / 教学示意）在代码里是枚举，
当前只会命中「教学示意」——保留枚举是为了将来接入真实模型时文案必须跟着变，而不是事后补免责声明。

**未做到**：拆卸 / 维修 / 更换三种部件状态没有实现。原因是库存配件（`part.code`）与结构部件
（`display` / `battery`）不是同一套编码，现有数据无法把「换了屏幕总成」映射回结构部件；
强行编造会让技师以为系统知道换了哪块。已在报告中登记为遗留项。

---

## 8. 测试结果（本轮真实执行）

| 门禁 | 命令 | 结果 |
|---|---|---|
| 后端单测 | `mvn -o -B test` | **362 项 / 1 失败 / 1 跳过**；唯一失败仍是 `ClamAvScanProviderTest`（本机未装 ClamAV，基线既有） |
| 全量集成 | `mvn -o -B -Pit test`（`wxxm_it_p6r4`） | ✅ **365 / 0F / 0E / 13 跳过**（跳过均为需真实凭据的 Live 测试） |
| 新增单测 | `OrderCapabilityPlannerTest`(10) / `SecretVaultTest`(7) | ✅ 全通过 |
| 新增集成 | `OrderFaultPartIT`(4) / `AiProviderConfigIT`(6) | ✅ 全通过 |
| 双模型 Live | `AiProviderLiveIT`(3) | ✅ 全通过（真实 Ollama 87ms / 真实 DeepSeek 401 映射） |
| 本地生成 Live | `AssistantLiveIT`(3) | ✅ 全通过（49.7s） |
| 前端类型 | `vue-tsc --noEmit` | ✅ 0 错 |
| 前端构建 | `vite build` | ✅ 成功（three/gsap 仍为动态 import） |
| 前端单测 | `vitest run` | ✅ **67 / 67** |
| 迁移 | 全新库顺序执行 V1→V20 | ✅ 39 表；V19 断言（2 行 provider / 2 个权限码 / ADMIN 授权 2 条）、V20 断言通过 |

### 8.1 业务场景覆盖（借既有 IT + 本轮新增）

| 场景 | 覆盖 |
|---|---|
| 正常受理→诊断→报价→接受→维修→QC→交付 | `P2EndToEndIT`、`QuoteFlowIT`、`WarrantyFlowIT` 等既有用例全绿 |
| 诊断要求补充 | `REQUEST_MORE_DIAGNOSIS` 边 + 前置校验经 `P2GateIT` |
| NFF 分支 | `NffCloseIT`（既有） |
| 客户拒绝报价 | `QuoteRejectIT` 11/11 |
| 报价改版重新确认 | `QuoteFlowIT`、`ReportSnapshotIT` |
| QC 不通过退回 | `QcFlowIT`（既有） |
| 配件预留 / 消耗 / 退回 | `PartLedgerIT`（既有） |
| 工单取消与异常 | `P2GateIT`（既有） |
| 售后与质保凭证 | `AfterSalesCaseIT`（既有） |
| 角色权限 | `RoleFlows` 系列（既有）+ 本轮能力计划权限断言 |
| 非法状态转换 | `OrderStateMachineTest` + `P2GateIT` |
| 重复提交 / 并发 | `IdempotencyIT`、`AdminConcurrencyIT`（既有） |

### 8.2 未执行的验证（如实登记）

| 项 | 原因 |
|---|---|
| 全路由 × 5 分辨率截图审查 | 本轮未启动完整运行实例（jar + dist + 演示数据），未产出截图 |
| axe / 键盘漫游复跑 | 同上；上轮结论（12/12、0 违规）未在本轮重测 |
| DeepSeek 真实生成质量 | 无有效 API Key |
| 真实七角色 e2e 脚本 | 与上轮相同：演示账号口令与 `_logs/env-local.sh` 不一致（`R109`），未改共享账号 |

---

## 9. 接口与数据变更

| 类型 | 内容 |
|---|---|
| 新增表 | `sys_secret`、`ai_provider`（V19）；`order_fault_part`（V20） |
| 新增权限码 | `sys:ai:read` / `sys:ai:write`（仅 ADMIN） |
| 新增端点 | `GET /admin/system/home`；`GET/PUT /admin/ai/providers[/{code}]`；`POST /admin/ai/providers/{code}/test`、`/models/refresh`；`GET /assistant/models`；`GET/POST /orders/{id}/fault-parts`、`DELETE /orders/{id}/fault-parts/{partId}` |
| 扩展字段 | `OrderDetailVO.capability`、`OrderDetailVO.faultParts` |
| 行为变更 | `cloud.chat=openai/deepseek` 不再在启动时因缺 Key 失败，改为运行期"未配置"（仍由六道闸拒绝调用） |
| 默认值变更 | `wxxm.assistant.routing.allowed-modes` 默认 `LOCAL_ONLY` → `LOCAL_ONLY,CLOUD_ONLY`（AUTO 仍需显式开放） |

---

## 10. 未完成的问题（按优先级）

| # | 问题 | 影响 | 建议 |
|---|---|---|---|
| 1 | 全路由截图与 axe 未在本轮执行 | 视觉回归缺少证据 | 下一轮先起完整实例，再跑 `scripts` 里的浏览器脚本 |
| 2 | DeepSeek 真实生成未验证 | 无法证明输出质量 | 配好 Key 后跑 `WXXM_LIVE_AI=true` 的端到端问答 |
| 3 | 部件"拆卸/维修/更换"状态缺失 | 3D 与库存台账未打通 | 需要 `part.code ↔ componentId` 映射表（新 ADR） |
| 4 | 3D 仍是程序化示意模型 | 真实感上限明确 | 若要精确机型，需授权 GLB + Blender 管线，按 `ADR-0083` 另立决策 |
| 5 | `R109` 演示账号口令不一致 | 七角色真实 e2e 无法复跑 | 由用户恢复口令或改用隔离 schema 重建演示账号 |
| 6 | `R103` 认证过滤器在 DB 故障时裸 500 | 故障期错误语义不清 | 下轮改 503 + `Retry-After` |
| 7 | 主密钥文件丢失即无法解密已存 Key | 需重新填写 | 已在页面提示；部署文档需写明备份要求 |

---

## 11. Git 状态

本轮按阶段提交（详见 `git log`）：

| 提交 | 内容 |
|---|---|
| `7d224b7` | 操作能力模型 + 双模型 Provider + 故障部件关联 + 工单工作台 + 3D 增强 |
| `7a1db59` | 系统管理首页三段式 + 登录页精简 + 双模型/故障部件集成测试 |
| （收尾提交） | 文案清理、ADR-0089、三件套与报告 |

工作区在收尾提交后应为 clean。
