# HANDOFF · RC1 候选交接

2026-12-08 · T-P729、T-P734。原 D:\wxxm 工作区及旧 .git 未覆盖；本轮候选在 D:\wxxm\_logs\rc1\release-checkout（feat/rc1-release）。

- 【已核实】当前 v4 三类可编辑与运行时资产完成、包与锁已校验。参考图绝对视觉仍未达标，不宣称商业级照片模型；源码/许可/锁为 Git 交付，二进制单独发布。
- 【已核实】前端类型/发布构建/90 单测/0 lint 错误；后端 367 单测（1 skip）及 46 定向 IT；新旧 V25 隔离环境各 3/3 资产、9/9 角色、9/9 配件/设备回归、1/1 全业务链。参见 [本轮日记](docs/journal/2026-12-08-codex-rc1-candidate.md)。
- 演示环境 127.0.0.1:15407，API 18207 / MySQL 13377 新库 wxxm_e2e_20261207_900，使用本机忽略文件 _logs/product-stage2/preview-login.env 演示凭据。模型样例工单 8200022/23/24，全业务 8200025；假扫描/假助手/Hashing 仅隔离演示。
- [资产恢复](tools/release/README.md)；包保存在 _logs/rc1/release。待确认远端实际合并与资产上传，完成后以远端 commit/PR 与包 SHA 为证据；不强推。全量 IT/真实 ClamAV/全路由浏览器未执行。
