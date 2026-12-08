# HANDOFF.md · 三类设备 v3 本地集成

2026-12-04 · `codex/stage2-integration` · `T-P729`

- 【已核实】三类 v3 装配已实际 Blender 加工、独立目视复审、GLB 验证、真实 Edge 两入口验收和生产构建；稳定结构 ID 未变。三类 S20 故障标记、重进回读、取消和临时显隐复位通过。见 [本轮日记](docs/journal/2026-12-04-codex-device-assets-v3.md) 与 [制备说明](resource/models/README.md)。
- 可编辑工程 `_logs/model-v3/{phone,tablet,laptop}/`，现场演示 `_logs/model-v3/live-demo.blend`，用户原 Blender 场景保留。原 v2 字节 `_logs/model-v3/baseline-assets/`，可用原路径回退。共享 KiCad 源锁、转换及放置 API 在 `tools/models/v3-components/`。
- 【已核实】`frontend/src/three` 的现有源码 ACL 拒绝改写，因此 public 资源继续走 v2 名称但实际内含 v3 revision；可写的业务组件和实验台已补平板板卡后视检查与授权入口。没有 DB 迁移、业务状态机/金额/库存改动，未提交或推送。
- 【待确认】仍未达参考商业图的绝对视觉水准：进一步提高真实 PCB 功能簇与微件、EMI/接口精度和选中材质、爆炸构图，并在可写环境更新资产 URL。禁止因 v3 相对提升而关闭 T-P729；继续走独立 QA，不重启单一 Librem 文件等待。
