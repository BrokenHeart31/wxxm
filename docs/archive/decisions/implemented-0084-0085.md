# 已落地决策归档：ADR-0084 / ADR-0085（2026-11-09，第二十二轮）

## ADR-0084 · 单号计数器全局化（`V18 order_seq`）
- **Status**: Accepted · **Date**: 2026-11-09 · **Decision**: 修四轮新发现缺陷（第二个网点当天建单 500）——`order_no/report_no/case_no` 全局唯一，计数器就必须全局：新增 `order_seq`（每天一行，`INSERT … ON DUPLICATE KEY UPDATE` 的行锁即互斥），发号器改用该表；`branch.seq_value` 保留但停用（不 DROP，保可回滚）；单号格式 `WX{yyyyMMdd}{6}` 与 16 字符契约不变，`WX/WG/SH` 仍共用一个计数器。
- **Consequences**: 多网点可在同一天各自建单；升级时按当日已用号回填，不会撞历史单；`branch.seq_value` 成为历史列。**排除**: 单号里加网点码（破坏契约与既有单号语义）、按网点初始化 seq（第二天仍会撞）、改用 `MAX(id)+1`（并发与取消单都会错）。

## ADR-0085 · 员工并发保护用独立 `row_version`，不复用 `auth_version`
- **Status**: Accepted · **Date**: 2026-11-09 · **Decision**: 实施 `V18` + `expectedVersion`（资料/角色更新）——`auth_version` 语义是"授权代次"（变更即让令牌失效），`row_version` 语义是"行版本"（乐观并发）。两者分开：资料/角色/状态/口令变更同时 `row_version+1`，但只有"改变有效授权"的变更才 `auth_version+1`。冲突返回 409 + `currentVersion`，最后管理员保护继续独立生效。
- **Consequences**: 并发编辑不再静默覆盖，也不会因为"别人先改了"把人踢下线；代价是每次写多一次版本比对。**排除**: 复用 `auth_version` 做 CAS（会把并发冲突降级成强制重登）、只在前端比对版本（服务端仍可被并发覆盖）。
