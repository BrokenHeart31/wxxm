# HANDOFF.md · 手机三维发布与维修业务审查

2026-12-04 · `codex/stage2-integration` · `T-P729` / `T-P731`

- 【已核实】资产 `04d8aa6` 增加发布检查并验收三类 × 两入口。Librem 5 原件已完成本地导入和分件，证据、替代品筛查及对权利方的邮件草稿见 [手机发布核验](resource/models/phone-release-review.md)。
- 【已核实】业务 `5854040` 修复活动单冲突详情范围、重复建单、幂等回放授权和取消并发预留。详见 [业务审查](docs/journal/2026-12-04-codex-workflow-audit.md) 和 [测试台账](STATUS.md)。
- 两项均已本地提交。原有 V24 保修凭证、退款交接和概览滚动吸附仍在未提交工作区，见 [上一轮验收](docs/journal/2026-12-03-codex-warranty-refund-release.md)。本轮验证库独立于常用与生产入口。包含 V24 工作区改动的部署须先核对增量迁移。
- 下一项 `T-P729`。从手机发布核验的许可草稿确认固定源版本和公开可取得 GLB 的授权。取得授权前沿用现行手机和稳定部件 ID。真实 clamd、全量浏览器、旧附件数据和移动 GPU 未在本轮验证。
