# ADR-0089 正文归档（索引见 DECISIONS.md）

## ADR-0089 · 密钥加密落库 + Provider 可热更新 + 操作能力模型
- **Status**: Accepted · **Date**: 2026-11-10 · 实施：`V19`/`V20`、`SecretVault`、`AiProviderService`、`Reloadable*ChatProvider`、`OrderCapabilityPlanner`。
- **Context**: 用户要求"助手窗口真实切换本地/DeepSeek，并在页面配置 Key"。原架构云端凭据只来自环境变量、启动时装配，"在线配置"只能二选一：要么假（改了不生效），要么把 Key 交给前端（不可接受）。前端同时一直用"状态码 + 本地权限表"猜按钮，与服务端判定迟早分叉。
- **Decision**: ① `sys_secret`（AES-256-GCM、AAD 绑定密钥名、**只写不读**、接口只回掩码）+ `ai_provider`（不含密文），主密钥来自环境变量或本机密钥文件、永不入库；② Provider 改**可热更新外壳**，配置写完即重建底层实现，协议实现仍复用既有 `OpenAiCompatible`/`Ollama`，**不建第二套调用系统**；③ 云端配置**在线优先、部署兜底**，都没有即未配置（绝不静默改本地）；④ 服务端下发操作能力计划（纯函数：当前阶段 + 唯一主操作 + 每条阻断原因），前端只渲染不判断；⑤ 3D 部件与工单关联落库（`order_fault_part`），标记属诊断权限。
- **Consequences**: 页面配 Key 即生效、无需重启；任何响应都读不回密钥；切模型不影响 RAG embedding 与既有索引；不会出现"能点但一点就报错"。代价：多一张密钥表与 DB/ENV 两条装配路径，必须保持 `probe` 与 `cloudRuntime` 口径一致（已由 IT 钉死）。
- **排除**: Key 存 `sys_config`（其服务层对密钥键有硬拒绝，塞进去等于拆掉既有边界）；Key 下发前端直连（泄露且无法做服务端脱敏/预算闸门）；仅环境变量（无法"页面配置即生效"）；前端继续自行判断按钮可用性。
