# HANDOFF.md · 产品阶段二

2026-11-27 · 阶段二与界面文案整理，开发分支 `feat/round3-assets-3d`。

【已核实】A 工单保修、网点动作和管理首页修复于 `f623743`，C 结构迁移与台账于 `d8fdac9`，D 文件治理于 `d51558d`。B 三类资产、复建脚本及工单回读于 `3103039`，移动焦点复验于 `6d6142f`。阶段结果与已知跳过统一见 [STATUS](STATUS.md)，细项证据见[阶段二日记](docs/journal/2026-11-27-codex-product-stage-2.md)。

- 业务从 [工单权限决策](docs/decisions/ADR-0091-order-action-scope.md) 和 [工单契约](docs/api/endpoints-order.md) 进入。保修裁决沿用状态及权限前置，最新版工作区向有权员工回读内容。
- 建模从 [资产手册](resource/models/README.md) 进入。GLB 已在本机公共资源目录，复制工作区或部署时按该文档生成。使用三类通用结构示意，不将其作为准确机型维修依据。
- 数据库以 [生命周期清册](docs/design/db-table-lifecycle.md) 与 V21 为准。备份与恢复证据留在隔离日志目录，禁止在正式库验证破坏性变更。
- 继续 `T-P723` 时优先检查 `frontend/e2e/write-aftersales.spec.ts` 对应的 S80 售后入口。修复后校正已确认失效的旧定位，逐条恢复浏览器回归，再做工单证据预览和对比度检查。
- 仓库门禁使用 `bash scripts/preflight.sh --repo`。同一主题在现有权威文件更新，截图、日志和可重建文件放 `_logs/`。当前分支的实测结果见 [STATUS](STATUS.md)。

【待确认】真实 ClamAV、外部模型以及正式部署的附件备份仍需各自环境。配件具体料号兼容需数据来源。原 80 项 Playwright 套件 42 通过、38 失败、0 跳过。现有 S80 售后入口与后端契约不一致，旧浏览器测试还存在多个过期名称及前置假设。
