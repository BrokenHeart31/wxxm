# 已落地决策归档：ADR-0011 / ADR-0017

> 归档原因：两条决策已分别由 `DataScope`/`DataScopeResolver`（T-P107）与本地库基线落地，正文移出 `DECISIONS.md` 以控制 300 行预算。
> 状态仍为 **Accepted**；本文件是原文，不改变约束。

## ADR-0011 · 数据权限自建，不假设上游有通用框架

- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游唯一行级范围是"检验员维度"，写在 Service 层；`dept_id` 只用于展示，**没有任何按部门/创建人的通用过滤**。
- **Decision**: 新项目自建"网点/服务商/技师"三级数据范围，采用 Service 层 scope 对象（不可被前端伪造）+ 越权即 403 的回归测试；不引入复杂 SQL 改写拦截器作为首选。
- **Consequences**: 每个查询需显式传 scope（易漏，靠测试兜）；无框架黑盒。
- **排除**: 照搬上游"只有 R100 与非 R100"两级（售后场景必然多网点）。

## ADR-0017 · 本地数据库：库名 `wxxm`，utf8mb4 / utf8mb4_0900_ai_ci

- **Status**: Accepted（用户 2026-10-27 指定库名）· **Date**: 2026-10-27
- **Context**: 本机 MySQL 8.0.44 已在跑（`0.0.0.0:3306`，PID 3060），已有 `lims` 库（utf8mb4_unicode_ci）。新项目需独立库，不得复用 `lims`。
- **Decision**: 新建 `wxxm` 库，`DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci`（MySQL 8 默认排序规则）；不建物理外键；表用 InnoDB。
- **Consequences**: 与 `lims` 完全隔离，可随时 `DROP DATABASE wxxm` 重建而不影响参考项目；`0900_ai_ci` 与 `unicode_ci` 在极少数重音排序上有差异，跨库比对时需注意。
- **排除**: 复用 `lims` 库（污染参考基线、迁移脚本混跑）、`utf8mb4_general_ci`（排序不精确）、`utf8mb3`（emoji/生僻字丢失）。
- **凭据**：root 口令只存在于本机初始化脚本与 gitignored 的本地配置，**不写入任何治理文档**。
- **后续建议**：P1 建库后创建专用账号（最小权限，仅 `wxxm.*`），不长期用 root；该动作需用户授权。
