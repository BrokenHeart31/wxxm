---
id: "spec-isolated-schema-change"
project: "wxxm"
status: "active"
version: 1
enforcement: "BLOCK"
created: "2026-11-27T08:58:00+08:00"
updated: "2026-11-27T08:58:00+08:00"
scope: ["db/migrations", "db/verify"]
source: "用户的阶段二数据库治理要求与项目 AGENTS.md §9"
check: ""
supersedes: null
mirror_of: null
---
# 数据库结构变更与隔离验收

## 必须
- 已执行的 Flyway 历史迁移保持原样，通过增量版本实施并在独立 MySQL 实例验证空库、存量升级、数据一致性及恢复。

## 禁止
- 未经授权在正式数据库执行清空、重建或删除。
