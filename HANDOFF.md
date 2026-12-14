# 交接 · 维修台界面与源码导出

2026-12-14 · T-P735 · feat/workspace-polish

- 【已核实】基于 main 72a4b9c，修改集中在页面、测试与交付规则。[验证及范围](docs/journal/2026-12-14-codex-workspace-polish.md)。未修改数据库、后端、模型文件或权限契约。
- 【已核实】本地 RC1 与远端基准目录树一致。旧主工作区另有未提交模型，不能整目录覆盖。历史资产恢复见 [发布说明](tools/release/README.md)。
- 【已核实】前端发布构建、类型、lint 和 90 项单测通过，仍有 37 条警告。未运行全量写入 E2E，保留对比度人工复核项。
- 下一项 T-P736 从 `frontend/src/views/PartsView.vue` 的 `load()` 开始。先确认现有库存契约能否批量查询，逐网点核对未建账、零库存和查询失败三种情况。
