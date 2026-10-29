# 已落地决策归档：ADR-0007 / ADR-0008

> 归档原因：两条都已落地为**结构性事实**——逻辑删除用 `deleted_at DATETIME(3)` + STORED 生成列 `active_flag`
> 的写法已进 `V1~V9` 全部业务表（`ADR-0038` 细化并取代其中"唯一键含删除位"的原写法）；证据分级与
> "每个关注点一个权威文件"已写进 `AGENTS.md §3.1/§3.2` 并被每轮收尾清单强制。
> 状态仍为 **Accepted**；本文件是原文，不改变约束。

## ADR-0007 · 逻辑删除用 `deleted_at DATETIME NULL`，唯一键不含删除位
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游为避免"二次失效撞唯一键"，把 `deleted` 扩成 `BIGINT=行自身id`，代价是实体 `Integer` 与 DDL `BIGINT` 类型不一致、且**禁止使用 `baseMapper.delete()`** 这条隐性约束无法强制。
- **Decision**: 统一 `deleted_at DATETIME(3) NULL`；查询条件显式 `deleted_at IS NULL`。**唯一键不直接含 `deleted_at`**（`NULL` 互不相等，联合唯一键不生效），改用 STORED 生成列 `active_flag = IF(deleted_at IS NULL,1,NULL)` 与业务键组联合唯一键（2026-10-27 `T-P102` 修订，详见 `ADR-0038`）。
- **Consequences**: 类型一致、可用 MP 原生能力；"删除时刻"本身成为审计信息。
- **排除**: `deleted TINYINT`（两态不够用）、物理删除（审计不允许）。

## ADR-0008 · 记忆职责唯一 + 四类证据分级
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游 376KB 治理文件、24 份交接堆叠、233 条无状态决策（`docs/audit/05-memory-system-audit.md` D1~D3）。
- **Decision**: 每个关注点只有一个权威文件（见 `AGENTS.md §3.1`）；所有结论强制前缀 `【已核实】/【文档记载-未复验】/【推断】/【待确认】`；启动与收尾清单化并可命令验证；每文件有行数预算。
- **Consequences**: 新 Agent 5 分钟可定位"上一轮停在哪"；写文档时更慢一点（必须标证据）。
- **排除**: 单一巨型 STATUS（已被证明会自相矛盾）、纯向量检索做记忆（概率性，不可审计）。
