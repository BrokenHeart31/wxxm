# ADR-0092 · 工单网点时间索引

- **Status** Accepted
- **Date** 2026-11-26
- **Task** `T-P724`

## 背景与决策

【已核实】`RepairOrderMapper.findPage/countPage` 支持网点过滤，列表固定 `created_at DESC, id DESC`。`AdminQueryMapper.countOrdersTodayOfBranch` 也先按网点筛选。V20 的状态索引以 `status` 为首列，全局创建时间索引以 `created_at` 为首列。对网点与日期共同筛选时，MySQL 需要逐行筛除其他网点的记录。 [工单 Mapper](../../backend/src/main/java/com/wxxm/mapper/RepairOrderMapper.java) · [管理 Mapper](../../backend/src/main/java/com/wxxm/mapper/AdminQueryMapper.java) · [V3 原始键](../../db/migrations/V3__order_core.sql)

【已核实】[V21](../../db/migrations/V21__order_branch_created_index.sql) 在 `repair_order` 上添加可见的非唯一二级索引 `idx_ro_branch_created(branch_id, created_at)`。InnoDB 的二级索引扩展包含主键 `id`，可覆盖时间并列时的主键排序。指定 `ALGORITHM=INPLACE, LOCK=NONE`，MySQL 拒绝不满足选项的执行方式，仍会获取元数据锁。引入的是二级索引，应用继续使用原字段、Mapper、响应与页面。 [MySQL 二级索引扩展](https://dev.mysql.com/doc/refman/8.0/en/index-extensions.html) · [InnoDB 在线 DDL](https://dev.mysql.com/doc/refman/8.0/en/innodb-online-ddl-operations.html)

【推断】改写 `WHERE`、强制使用全局日期索引或调整状态首列都会扩大查询变更面，无法同时服务全局、按状态及按网点三个入口。只添 `branch_id` 能过滤网点，仍需扫描该网点历史范围并处理日期排序。采用两列索引并保留既有索引，成本是该二级索引所需空间和写入维护。样本为目标使用场景的验证，真实容量与 DDL 窗口需按目标环境衡量。

## 升级、数据和恢复证据

【已核实】在单独 datadir、TCP 13377、隔离 schema 下运行 [标准迁移脚本](../../db/scripts/migrate.sh)，迁移账号经置备和身份校验，使用后锁回。测试前将阶段一已有迁移链单独拷贝至工作区临时目录执行 V20，以工作区临时副本保留标准脚本日志，V21 通过同一脚本执行。

| 验证 | 实测结果 |
|---|---|
| 空库迁到 V21 | 21 个版本迁移和 1 个可重复种子，共 22 条成功。重跑报告 up to date |
| 有数据 V20 迁到 V21 | 只应用 V21，历史达到 22 成功 / 0 失败。40 张项目表另加 1 张 Flyway 表，11 个触发器。DDL 自检确认索引列顺序、可见及非唯一 |
| 数据保持 | 官方演示种子 29 项核对结果与预期一致。另加载 20,000 条终态查询计划夹具。V20 与 V21 逐表行数一致，含工单、报价、质检、附件元数据、审计、库存。按主键排序的 40 张项目表纯数据 dump SHA-256 一致 |
| V20 回退演练 | V21 前使用 MySQL dump 生成逻辑备份和 SHA-256，在新空的恢复专用 schema 导入。41 张表行数、40 张项目表纯数据 dump、11 个触发器元数据及 DEFINER、21 条 Flyway 历史及校验和一致。全量导出复比，仅 6 行触发器注释被客户端移除，其余非空内容逐行一致 |
| 查询行为 | 同样的过滤、排序及相同时间并列样本，返回同序 20 条工单 ID 与相同的日计数 416 |

【已核实】[执行计划核对 SQL](../../db/verify/order-branch-created-index.sql) 对相同 20,010 工单执行 `EXPLAIN ANALYZE`。V20 列表使用 `idx_ro_created` 扫描 452 行，再筛选出 20 行。V21 使用新增索引倒序扫描 20 行。同条件的日计数从全表读取 20,010 行变为覆盖索引读取 416 行。两类查询使用原 SQL 语义，行数是单次隔离样本的迭代器读数。日志在本机 `_logs/product-stage2-db` 中。

## 最短复跑与发布

1. 在独立实例的新空 schema 分别迁到基线 V20 和最新 V21。V20 备份恢复仅导入另一空 schema，以 `@@port`、`@@datadir`、`DATABASE()` 确认目标。复用 [数据库和附件备份](../../tools/backup-app.sh) 与 [隔离恢复工具](../../tools/restore-app.sh) 的校验规则。此次实证是 V21 结构变更的数据库恢复，附件二进制和部署主密钥单独恢复。
2. 在升级路径导入 [官方演示种子](../../db/seed/demo/demo-data.sql)，对照 [验收 SQL](../../db/seed/demo/verify-demo.sql) 和 [预期结果](../../db/seed/demo/verify-expected.tsv)。需要查询计划容量复验时，在独立环境生成 20,000 条明确标记的终态工单。从 1 至 20,000 编号，时间以 2026-11-01 00:00 起每 100 条加一小时。序号除以 50 的余数为 0 或 49 进入网点 900002，其余为 900001。过滤网点 900002，日期下界为 2026-11-05 00:00。查询计划脚本支持设定 `@branch_id` 与 `@created_from`。
3. 在停止写入或取得一致快照后备份并校验。升级前后分别执行查询计划、同序 ID、计数、全表行数、触发器和业务数据哈希对比。纯数据 dump 使用 `--single-transaction --no-create-info --skip-triggers --order-by-primary --skip-comments --skip-dump-date`，升级比较排除迁移历史，恢复校验另比较历史行和校验和。
4. 旧应用在 V21 可继续使用既有列。若仅需撤回应用版本，保留已生效索引与 Flyway 历史。若索引本身需要下线，使用新的 Flyway 迁移将其设为不可见并复验。需要回到完整 V20 时，在独立实例验证快照，再按部署流程切换连接。禁止修改已落库的 V21 或手工回退迁移历史。
