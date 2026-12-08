# 数据库表生命周期清册

2026-11-26 · `T-P724`

【已核实】独立 MySQL 8.0.44 的 V20 有 40 张项目表、1 张 Flyway 元数据表、11 个触发器、0 个物理外键。41 张实体表均为 InnoDB。V20 与 V21 均有 615 列、102 个 CHECK 约束、11 个触发器，视图、事件、过程与物理外键均为 0。索引（按表名和索引名去重，含主键）143 → 144。保留 41，合并 0，移除 0，用途待确认 0。已确认用途的旧列与索引另见兼容边界。空表仍可能是低频功能或运维入口的依赖。列、索引、触发器及变更历史以 [Flyway 迁移链](../../db/migrations/) 为准，初始 24 表的详细设计见 [数据库数据字典](09-db-schema.md)。

## 全部对象及运行依赖

【已核实·静态】依赖入口按 [Mapper 目录](../../backend/src/main/java/com/wxxm/mapper/)、领域服务、种子和运维脚本核对。现存表均有业务用途并保留。历史行数以 V21 升级库为准，V25 新会话表单独标注实际隔离库，行数包含演示种子和明确隔离的 20,000 条性能夹具。留存期未定的历史记录保持原样。第一次创建与后续变更均以迁移链为准。

| 表 | 首次迁移 | 类型与用途 | 关键依赖或保留依据 | 生命周期 / 处置 | 隔离库行数 |
|---|---|---|---|---|---:|
| `repair_order` | V3 | 核心 · 工单根 | `RepairOrderMapper`，客户、设备、网点、人工裁决、诊断/报价/报告指针及签收 | 受理建单，状态机更新，终态留存；V21 网点索引 | 20010 |
| `diagnosis_revision` | V4 | 核心 · 诊断版本 | `DiagnosisRevisionMapper`，工单、证据、更正与报告 | 按版本追加，随工单留存 | 9 |
| `quote_version` | V4 | 核心 · 报价版本 | `QuoteVersionMapper`，工单、诊断、报价行、报告、确认态保护 | 新报价建版本，已确认快照留存 | 7 |
| `quote_item` | V4 | 核心 · 报价行快照 | `QuoteItemMapper`，报价版本及配件 SKU，历史孤儿单独核查 | 随报价版本创建，历史报价行留存 | 14 |
| `qc_check` | V6 | 核心 · 质检轮次 | `QcCheckMapper`，工单、质检项、报告及完成态保护 | 每轮追加，发布后随工单留存 | 2 |
| `qc_item` | V6 | 核心 · 质检项目 | `QcCheckMapper`，轮次、原始检查项与不合格依据 | 随轮次记录，保留检查明细 | 8 |
| `report_version` | V6 | 核心 · 报告快照 | `ReportVersionMapper`，工单、诊断、报价、质检、签发和作废 | 签发、作废、归档仍保留版本 | 1 |
| `after_sales_case` | V7 | 核心 · 售后事件 | `AfterSalesCaseMapper`，原工单、返修新单、审批及活动事件唯一性 | 登记、处理及关闭，保留与历史工单关系 | 0 |
| `order_fault_part` | V20 | 核心 · 故障部件 | `OrderFaultPartMapper`、工单、3D 结构部件目录。`part_id` 的结构语义与库存标识独立 | 诊断期可标记或取消，后续按工单追溯 | 0 |
| `customer` | V2 | 主数据 · 客户 | `CustomerMapper`，工单、设备、活动手机号唯一性 | 登记、修改、逻辑删除，历史关系留存 | 8 |
| `device` | V2、V22 | 主数据 · 设备 | `DeviceMapper`，工单、序列号、客户。设备行锁承担当前活动工单并发约束。可空 `device_kind` 是设备已确认类型 | 登记与档案更正，逻辑删除，历史序列关联留存 | 8 |
| `part` | V2、V23 | 主数据 · 配件 | `PartMapper`，报价、用料、库存、助手及 SKU 唯一性。类型与子类供筛选，成对品牌和型号记录适配范围 | 配件主数据维护、停用或逻辑删除，保持历史 SKU | 3 |
| `branch` | V1 | 主数据 · 网点 | `BranchMapper`，数据范围、工单、库存、种子。旧发号列是回退兼容项 | 创建、停用或逻辑删除，旧发号列保留兼容 | 3 |
| `part_stock` | V2 | 库存 · 当前量 | `PartStockMapper`，网点、配件、库存版本锁 | 网点种子或业务初始化，事务更新现存量 | 3 |
| `part_stock_txn` | V5 | 库存 · 台账 | `PartLedgerMapper`，工单、动作来源、预留/消耗/归还事实 | 库存变动追加，历史库存事实留存 | 7 |
| `part_usage` | V5 | 库存 · 用料投影 | `PartUsageMapper`，工单、配件、台账、退还余额 | 发料建立，归还或撤销更新台账关联 | 4 |
| `attachment` | V7、V24 | 证据 · 元数据 | `AttachmentMapper`，多态业务对象和文件或对象存储。保修证据类型 6 直接归于工单，由裁决流水引用 | 上传、证据关联、受控删除，恢复需核对外部物件 | 2 |
| `approval_record` | V7 | 证据 · 审批 | `ApprovalRecordMapper`，豁免/NFF 工单、折扣报价、退款售后 | 审批决定追加，随原业务留存 | 1 |
| `order_status_log` | V3 | 审计 · 状态和字段 | `OrderStatusLogMapper`，工单、操作者，与状态变更同事务 | 状态或裁决写入时追加，随工单留存 | 42 |
| `sys_audit_log` | V16 | 审计 · 系统事实 | `SysAuditLogMapper`、`DbAuditRecorder`、`AdminQueryMapper`。目标是 `target_type` 与 `target_id` | 系统行为追加，保持历史和查询投影 | 0 |
| `sys_config_history` | V17 | 审计 · 配置版本 | `SysConfigHistoryMapper`，配置键、历次值与回退事件 | 配置变更时追加，支持已记录版本回读 | 0 |
| `model_call_log` | V13 | 审计 · 模型调用 | `ModelCallLogMapper`，对话、预算、路由与助手统计 | 调用后追加，预算、统计及溯源使用 | 0 |
| `sys_user` | V1 | RBAC · 账号 | `SysUserMapper`、`RbacMapper`、`AdminQueryMapper`，授权代次与行版本各自独立 | 入职或置备，变更、停用及逻辑删除 | 5 |
| `sys_auth_session` | V25 | 安全基础设施 · 员工会话 | `AuthSessionMapper` × `sys_user` 逻辑关联；原账号级代次不能单独撤销一个会话或阻断刷新重放 | 登录创建，刷新原子轮换，登出或强制下线撤销；到期索引供运维受控清理，本轮不自动清除 | 0（902 V25） |
| `sys_role` | V1 | RBAC · 角色 | `RbacMapper`、`AdminQueryMapper`，运行时权限、角色成员、种子 | 种子和管理维护，变更时更新授权 | 7 |
| `sys_menu` | V1 | RBAC · 权限注册 | `RbacMapper`、`AdminQueryMapper`，前端路由注册表存在时仍由此加载后端权限 | 迁移种子维护，语义变更核对权限消费者 | 54 |
| `sys_user_role` | V1 | RBAC · 人员角色 | `RbacMapper`、`AdminQueryMapper`，角色调整和鉴权均读写 | 授予与撤销时维护关系 | 5 |
| `sys_role_menu` | V1 | RBAC · 角色权限 | `RbacMapper`、`AdminQueryMapper`，迁移种子与管理授权共同维护 | 权限分配或回收时维护关系 | 135 |
| `idempotency_record` | V8 | 基础设施 · 幂等 | `IdempotencyMapper`，写入作用域、请求摘要、响应回放、TTL | 写请求取得并结算，按既有 TTL 回收 | 0 |
| `order_seq` | V18 | 基础设施 · 发号 | `OrderSeqMapper`，工单/报告/售后全局发号 | 按编号周期生成并更新计数，保留发号一致性 | 1 |
| `sys_config` | V17 | 运行配置 · 非密钥 | `SysConfigMapper`，热更新、配置版本和历史 | 迁移建立默认，运行配置按版本更新 | 5 |
| `sys_secret` | V19 | 敏感配置 · 密文 | `SysSecretMapper`、`SecretVault`，主密钥需按独立部署流程恢复 | 管理员更新加密值，按部署流程恢复 | 0 |
| `ai_provider` | V19 | 运行配置 · 模型提供方 | `AiProviderMapper`，热加载、管理 API、权限和 `sys_secret`，旧命名需保持兼容 | 初始化与热配置更新，保留外部契约 | 2 |
| `kb_document` | V10 | 知识 · 文档 | `KbDocumentMapper`，详情、索引任务及活动范围唯一性 | 上传、发布、撤回或逻辑删除 | 0 |
| `kb_chunk` | V10 | 知识 · 片段 | `KbChunkMapper`，文档、索引版本、向量和词法检索 | 索引批次重建，按文档及版本使用 | 0 |
| `kb_index_run` | V11 | 知识 · 索引任务 | `KbIndexRunMapper`，重建租约、进度、错误与运行单例 | 每次重建创建，运行结束保留状态 | 0 |
| `assistant_conversation` | V14 | 辅助诊断 · 对话 | `AssistantConversationMapper`，工单、消息、调用日志和可见范围 | 创建、继续、关闭，依工单授权追溯 | 0 |
| `assistant_message` | V14 | 辅助诊断 · 消息 | `AssistantMessageMapper`，对话、顺序、原文、来源与采纳 | 对话中追加，保留原文与引文 | 0 |
| `assistant_adoption` | V14 | 辅助诊断 · 采纳 | `AssistantAdoptionMapper`，工单、诊断、来源对话和人工草稿 | 人工采纳记录供诊断关联，留存来源 | 0 |
| `assistant_budget_account` | V15 | 助手预算 · 账户 | `AssistantBudgetAccountMapper`，用户预算、预留和锁 | 周期账户初始化，随额度变动更新 | 0 |
| `assistant_budget_reservation` | V15 | 助手预算 · 预留 | `AssistantBudgetReservationMapper`，预算台账、结算、释放与去重 | 先预留，结算或释放，保留流水关联 | 0 |
| `flyway_schema_history` | Flyway | 元数据 · 迁移历史 | Flyway、启动、种子与结构检查。备份保留，计数单列 | 框架维护，备份以原校验和值恢复 | 22 |

## 治理与兼容边界

- 【已核实】V20 没有物理外键。对应关系依据服务、Mapper、触发器和验收脚本维持。阶段一隔离演示库实查两组同设备活动工单，先用 [活动工单核对](../../db/verify/duplicate-active-orders.sql) 保留证据。R115 的设备锁仍是写入约束。数据归属和处置需逐单核对后才有条件实施 [ADR-0090 的生成列与唯一索引](../decisions/ADR-0090-active-order-uniqueness.md)。
- 【文档记载-未复验】历史环境报告曾发现报价行孤儿和附件缺文件。阶段一隔离演示库实查报价行孤儿为 0，历史和正式库状态待各自核对。附件存在多态挂载、临时上传和证据绑定，先用 [附件核对工具](../../tools/verify-attachments.sh) 检查文件关系。
- 【已核实】`branch.seq_date`、`branch.seq_value` 的发号用途被 [V18](../../db/migrations/V18__order_seq_and_user_row_version.sql) 取代，[参考种子](../../db/seed/R__seed_reference.sql) 仍在插入列清单中引用。保留旧基线与回退兼容。
- 【已核实】`ai_provider` 是旧命名偏差。[V19](../../db/migrations/V19__ai_provider_and_secret_vault.sql) 及 [Provider Mapper](../../backend/src/main/java/com/wxxm/mapper/AiProviderMapper.java) 直接使用，连到已发布 API、权限和配置。将来调整需兼顾外部契约及数据迁移。
- 【已核实】`sys.schema_redundant_indexes` 报出 `idx_kb_chunk_doc`、`idx_ofp_order`、`idx_qci_check`、`idx_qi_version` 四个前缀重叠候选。列前缀重叠只提供候选，排序、额外回表和锁范围需实测。[故障部件 Mapper](../../backend/src/main/java/com/wxxm/mapper/OrderFaultPartMapper.java) 即按 `order_id` 过滤并按主键排序，`(order_id, part_id)` 的中间列会打断该排序。当前保留，未来变更需逐条验证真实访问路径。
- 【已核实】运行期依赖分布在注解 SQL、实体、配置、动态授权读取和运维。权限由 [RbacMapper](../../backend/src/main/java/com/wxxm/mapper/RbacMapper.java) 联表加载，启动时由 [SchemaReadinessChecker](../../backend/src/main/java/com/wxxm/config/SchemaReadinessChecker.java) 检查历史，权限种子散在 V9 及后续迁移，还有演示、备份与恢复读取。单独搜索实体或小样本看到空表均不足以裁决退役。

【已核实】阶段二的结构变更为 [工单网点时间索引](../../db/migrations/V21__order_branch_created_index.sql)。普通网点岗位列表与计数，以及管理的按网点日汇总缺少以 `branch_id` 为首列的索引。V21 沿用现有数据字段、DTO 和 API 行为，方案与实测见 [ADR-0092](../decisions/ADR-0092-order-branch-created-index.md)。

【已核实】隔离库物理清册含 `information_schema` 列、索引、约束、触发器与视图记录，见本地运行证据 `_logs/product-stage2-db/v20.objects.tsv` 与 `_logs/product-stage2-db/v21.objects.tsv`。V20 数据来自已实际恢复的备份实例，V21 来自同一数据升级实例。
