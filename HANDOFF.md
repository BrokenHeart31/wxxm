# HANDOFF.md · 产品迭代阶段一

2026-11-25 · T-P720 · 应用基线 60601ce

## 0. 交付入口

- [阶段一报告](docs/maintenance/product-stage-1.md) 汇总风险、工具、实拍证据、手机样板和阶段门槛。
- [第三方素材登记](resource/models/ASSET-LICENSES.md) 记录三类候选的授权、范围及二进制获取状态。
- [视觉 QA 技能](.agents/skills/product-visual-qa/SKILL.md) 与 [设备资产技能](.agents/skills/device-asset-pipeline/SKILL.md) 维护后续操作规范。
- 工作提交范围为治理、报告与技能。产品代码、依赖锁、迁移和测试未改动。当前提交以本分支 git log 为准。

## 1. 验证与未覆盖

【已核实】阶段一有独立产品审阅、资产审阅与 QA。JDK 21 离线打包成功，前端构建、类型、lint 退出 0，Vitest 82/82。Maven 单测 366 项中 1 个现有 ClamAV 测试失败，1 项因 Windows 符号链接权限跳过。独立 axe 有 2 项 serious。临时 MySQL 在 13376 上从空库迁移到 V20，40 张表及 11 个触发器，演示种子 29 项通过。详见阶段一报告和本轮日记。

【待确认】全量业务写入 E2E、集成测试、真实生成、真实病毒扫描、正式环境 GPU 性能及外部 GLB 导入需分别验收。

## 2. 唯一下一项

**T-P721** 先核对工单统一状态动作的订单数据范围。入口见 OrderActionService、OrderAccessGuard 和工单端点契约。保留当前非法迁移的 400 及业务前置的响应语义。为授权角色补保修评估与裁决，完整复跑真实浏览器跨角色路径，另请独立 QA 复核。

## 3. 接手注意

- 既有 wxxm_e2e_p6r4 已存在 V19/V20 的表，历史只到 V18。另起空库可实证当前迁移。MySQL 端口和 datadir 校验见日志，原有应用和数据不作为写入测试目标。
- 审计端点使用开发 Provider，只证明真实页面和业务数据读取路径。`_logs/product-stage1` 有 Playwright 截图、axe JSON、迁移和运行日志。凭据沿用被忽略的本地文件。
- 3D 保持通用示意口径。手机样板先完成模型、诊断、权限、性能与降级验收，再复制管线。
- 用工作区可写目录承接 Maven 临时文件、Bash TMPDIR 和 npm 缓存。原样执行现有 Playwright 全局前置会重置库存，纯审计不加载它。
