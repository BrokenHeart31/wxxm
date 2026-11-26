# 数据库表生命周期清册

2026-11-26 · `T-P724`

【已核实】独立 MySQL 8.0.44 的 V20 有 40 张项目表、1 张 Flyway 元数据表、11 个触发器、0 个物理外键。41 张实体表均为 InnoDB。空表仍可能是低频功能或运维入口的依赖。列、索引、触发器及变更历史以 [Flyway 迁移链](../../db/migrations/) 为准，初始 24 表的详细设计见 [数据库数据字典](09-db-schema.md)。

## 全部对象及运行依赖

【已核实·静态】依赖入口按 [Mapper 目录](../../backend/src/main/java/com/wxxm/mapper/)、领域服务、种子和运维脚本核对。各表均保留，兼容边界见末节。首次迁移用于追溯创建来源，后续版本可修改列和索引。

| 表 | 首次迁移 | 类型与用途 | 关键依赖或保留依据 |
|---|---|---|---|
| `repair_order` | V3 | 核心 · 工单根 | `RepairOrderMapper`，客户、设备、网点、人工裁决、诊断/报价/报告指针及签收 |
| `diagnosis_revision` | V4 | 核心 · 诊断版本 | `DiagnosisRevisionMapper`，工单、证据、更正与报告 |
| `quote_version` | V4 | 核心 · 报价版本 | `QuoteVersionMapper`，工单、诊断、报价行、报告、确认态保护 |
| `quote_item` | V4 | 核心 · 报价行快照 | `QuoteItemMapper`，报价版本及配件 SKU，历史孤儿单独核查 |
| `qc_check` | V6 | 核心 · 质检轮次 | `QcCheckMapper`，工单、质检项、报告及完成态保护 |
| `qc_item` | V6 | 核心 · 质检项目 | `QcCheckMapper`，轮次、原始检查项与不合格依据 |
| `report_version` | V6 | 核心 · 报告快照 | `ReportVersionMapper`，工单、诊断、报价、质检、签发和作废 |
| `after_sales_case` | V7 | 核心 · 售后事件 | `AfterSalesCaseMapper`，原工单、返修新单、审批及活动事件唯一性 |
| `order_fault_part` | V20 | 核心 · 故障部件 | `OrderFaultPartMapper`、工单、3D 结构部件目录。`part_id` 的结构语义与库存标识独立 |
| `customer` | V2 | 主数据 · 客户 | `CustomerMapper`，工单、设备、活动手机号唯一性 |
| `device` | V2 | 主数据 · 设备 | `DeviceMapper`，工单、序列号、客户。设备行锁承担当前活动工单并发约束 |
| `part` | V2 | 主数据 · 配件 | `PartMapper`，报价、用料、库存、助手及 SKU 唯一性 |
| `branch` | V1 | 主数据 · 网点 | `BranchMapper`，数据范围、工单、库存、种子。旧发号列是回退兼容项 |
| `part_stock` | V2 | 库存 · 当前量 | `PartStockMapper`，网点、配件、库存版本锁 |
| `part_stock_txn` | V5 | 库存 · 台账 | `PartLedgerMapper`，工单、动作来源、预留/消耗/归还事实 |
| `part_usage` | V5 | 库存 · 用料投影 | `PartUsageMapper`，工单、配件、台账、退还余额 |
| `attachment` | V7 | 证据 · 元数据 | `AttachmentMapper`，多态业务对象和文件或对象存储，恢复时核对存储键 |
| `approval_record` | V7 | 证据 · 审批 | `ApprovalRecordMapper`，豁免/NFF 工单、折扣报价、退款售后 |
| `order_status_log` | V3 | 审计 · 状态和字段 | `OrderStatusLogMapper`，工单、操作者，与状态变更同事务 |
| `sys_audit_log` | V16 | 审计 · 系统事实 | `SysAuditLogMapper`、`DbAuditRecorder`、`AdminQueryMapper`。目标是 `target_type` 与 `target_id` |
| `sys_config_history` | V17 | 审计 · 配置版本 | `SysConfigHistoryMapper`，配置键、历次值与回退事件 |
| `model_call_log` | V13 | 审计 · 模型调用 | `ModelCallLogMapper`，对话、预算、路由与助手统计 |
| `sys_user` | V1 | RBAC · 账号 | `SysUserMapper`、`RbacMapper`、`AdminQueryMapper`，授权代次与行版本各自独立 |
| `sys_role` | V1 | RBAC · 角色 | `RbacMapper`、`AdminQueryMapper`，运行时权限、角色成员、种子 |
| `sys_menu` | V1 | RBAC · 权限注册 | `RbacMapper`、`AdminQueryMapper`，前端路由注册表存在时仍由此加载后端权限 |
| `sys_user_role` | V1 | RBAC · 人员角色 | `RbacMapper`、`AdminQueryMapper`，角色调整和鉴权均读写 |
| `sys_role_menu` | V1 | RBAC · 角色权限 | `RbacMapper`、`AdminQueryMapper`，迁移种子与管理授权共同维护 |
| `idempotency_record` | V8 | 基础设施 · 幂等 | `IdempotencyMapper`，写入作用域、请求摘要、响应回放、TTL |
| `order_seq` | V18 | 基础设施 · 发号 | `OrderSeqMapper`，工单/报告/售后全局发号 |
| `sys_config` | V17 | 运行配置 · 非密钥 | `SysConfigMapper`，热更新、配置版本和历史 |
| `sys_secret` | V19 | 敏感配置 · 密文 | `SysSecretMapper`、`SecretVault`，主密钥需按独立部署流程恢复 |
| `ai_provider` | V19 | 运行配置 · 模型提供方 | `AiProviderMapper`，热加载、管理 API、权限和 `sys_secret`，旧命名需保持兼容 |
| `kb_document` | V10 | 知识 · 文档 | `KbDocumentMapper`，详情、索引任务及活动范围唯一性 |
| `kb_chunk` | V10 | 知识 · 片段 | `KbChunkMapper`，文档、索引版本、向量和词法检索 |
| `kb_index_run` | V11 | 知识 · 索引任务 | `KbIndexRunMapper`，重建租约、进度、错误与运行单例 |
| `assistant_conversation` | V14 | 辅助诊断 · 对话 | `AssistantConversationMapper`，工单、消息、调用日志和可见范围 |
| `assistant_message` | V14 | 辅助诊断 · 消息 | `AssistantMessageMapper`，对话、顺序、原文、来源与采纳 |
| `assistant_adoption` | V14 | 辅助诊断 · 采纳 | `AssistantAdoptionMapper`，工单、诊断、来源对话和人工草稿 |
| `assistant_budget_account` | V15 | 助手预算 · 账户 | `AssistantBudgetAccountMapper`，用户预算、预留和锁 |
| `assistant_budget_reservation` | V15 | 助手预算 · 预留 | `AssistantBudgetReservationMapper`，预算台账、结算、释放与去重 |
| `flyway_schema_history` | Flyway | 元数据 · 迁移历史 | Flyway、启动、种子与结构检查。备份保留，计数单列 |

## 治理与兼容边界

- 【已核实】V20 没有物理外键。对应关系依据服务、Mapper、触发器和验收脚本维持。阶段一隔离演示库实查两组同设备活动工单，先用 [活动工单核对](../../db/verify/duplicate-active-orders.sql) 保留证据。R115 的设备锁仍是写入约束。数据归属和处置需逐单核对后才有条件实施 [ADR-0090 的生成列与唯一索引](../decisions/ADR-0090-active-order-uniqueness.md)。
- 【文档记载-未复验】历史环境报告曾发现报价行孤儿和附件缺文件。阶段一隔离演示库实查报价行孤儿为 0，历史和正式库状态待各自核对。附件存在多态挂载、临时上传和证据绑定，先用 [附件核对工具](../../tools/verify-attachments.sh) 检查文件关系。
- 【已核实】`branch.seq_date`、`branch.seq_value` 的发号用途被 [V18](../../db/migrations/V18__order_seq_and_user_row_version.sql) 取代，[参考种子](../../db/seed/R__seed_reference.sql) 仍在插入列清单中引用。保留旧基线与回退兼容。
- 【已核实】`ai_provider` 是旧命名偏差。[V19](../../db/migrations/V19__ai_provider_and_secret_vault.sql) 及 [Provider Mapper](../../backend/src/main/java/com/wxxm/mapper/AiProviderMapper.java) 直接使用，连到已发布 API、权限和配置。将来调整需兼顾外部契约及数据迁移。
- 【已核实】`sys.schema_redundant_indexes` 报出 `idx_kb_chunk_doc`、`idx_ofp_order`、`idx_qci_check`、`idx_qi_version` 四个前缀重叠候选。列前缀重叠只提供候选，排序、额外回表和锁范围需实测。[故障部件 Mapper](../../backend/src/main/java/com/wxxm/mapper/OrderFaultPartMapper.java) 即按 `order_id` 过滤并按主键排序，`(order_id, part_id)` 的中间列会打断该排序。当前保留，未来变更需逐条验证真实访问路径。
- 【已核实】运行期依赖分布在注解 SQL、实体、配置、动态授权读取和运维。权限由 [RbacMapper](../../backend/src/main/java/com/wxxm/mapper/RbacMapper.java) 联表加载，启动时由 [SchemaReadinessChecker](../../backend/src/main/java/com/wxxm/config/SchemaReadinessChecker.java) 检查历史，权限种子散在 V9 及后续迁移，还有演示、备份与恢复读取。单独搜索实体或小样本看到空表均不足以裁决退役。

【已核实】阶段二的结构变更为 [工单网点时间索引](../../db/migrations/V21__order_branch_created_index.sql)。普通网点岗位列表与计数，以及管理的按网点日汇总缺少以 `branch_id` 为首列的索引。V21 沿用现有数据字段、DTO 和 API 行为，方案与实测见 [ADR-0092](../decisions/ADR-0092-order-branch-created-index.md)。
