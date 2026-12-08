# RC1 候选：权限、环境兼容、资产和交付证据

日期：2026-12-08；任务 T-P729 / T-P734；独立功能分支 feat/rc1-release。

## 目标与决策

- 【已核实】按项目 START/END 纪律与 device-asset-pipeline、product-visual-qa 方案，先保留历史工作区 v3 字节及源码，再在可写的独立 checkout 进行候选整合。原始仓库的 .git 为只读；不改 ACL，不覆盖用户未提交内容。基础 b709fa8；v3 检查点 86854c5；v4/资产管线 91cbbfa。
- 【已核实】用户要求最多三个并行子 Agent。本轮分别执行建模、权限与独立 QA；主理人负责整合，不使用付费或未获许可资产。
- 【已核实】v4 同源复用 Tevy CC0 外壳、CutiePi 许可 CAD/PCB CAM、Framework 许可 CAD、KiCad 9.0.0 源锁及自有加工；非 OEM 工程件，不能作为特定型号装配/料号适配凭证。保留商业参考图绝对门禁。

## 资产、实际加工与证据

| 候选 | 最终 Web 字节 | 业务部件 ID 数 | 三角面数 |
|---|---:|---:|---:|
| 手机 | 7415168 | 11 | 259808 |
| 平板 | 7741376 | 8 | 652196 |
| 笔记本 | 7205868 | 15 | 908186 |

- 【已核实】三类最终 GLB Khronos 检查零错误零警告，实际 Blender 4.5.17 重导入，原业务部件 ID 不改。手机旧 UV 遮盖新板图，改 active render UV、显式 UV 节点及阻焊层对比；平板铺片 n-gon 导致法线贴图缺切线，三角化后严格通过；笔记本新增同库 545 个封装实例。原始候选保留在本机 _logs/rc1/{phone,tablet,laptop}；正确手机为 phone/uv-fixed、平板为 tablet/tangent-fixed。
- 【已核实】手机最终 assembled/internals 实际渲染通过，其他两张修正后渲染因 OpenImageDenoise 内存不足未完成；修正后平板复渲染亦因本机资源压力失败。三类修正前 v4 四视图均存在；修正后的三类 GLB 独立重导入均成功。
- 【已核实】独立目视结果相对提高，商业参考图绝对质量未达到：真实布局/制造级结构、微材质与细部仍不相当。实时 Blender 新建手机场景并导入 v4，原未保存 v3 场景完整保留。
- 【已核实】v4 包 pack、verify、install、verify-installed 全通过；见 _logs/rc1/release/v4-pack.log。包 SHA-256 = 0db8cd2f0d520b8bb2790d8942dff3f49378ab3134d1a45c1cfce47332820c6c。v3 包另存。只提交生产脚本、许可及锁文件，不提交原始资产、截图、二进制或本地数据。

## 前端与环境

- 【已核实】前端按 active lock 的真实文件名、内容 SHA 查询、GLB revision 与部件 ID 加载。文件损坏、缺失、版本错误时仍保留二维业务入口；所有三类支持已有 Three Meshopt 解码器。
- 【已核实】全新 pnpm frozen-lockfile offline install 失败：全局 store operation lock 拒绝访问。仅为独立代码验收恢复现有锁定依赖 19,879 文件 / 336,963,183 B，910 个链接重新指向独立目录；并不宣称全新安装成功。
- 【已核实】独立 frontend typecheck/build:release（源/构建后的三项 SHA 验证）、90/90 Vitest、ESLint 0 error/40 warning。证据 _logs/rc1/frontend-{typecheck,build,test,lint}.log。
- 【已核实】隔离 MySQL 13377 的新空库 900 和 V20 存量快照 901 均迁移到 V25；26 成功历史、0 失败，八张关键表行数及校验和不变，migrator 锁定。数据库 902 用于安全测试。未使用默认 3306。证据 _logs/rc1/qa/upgrade-v25.log 与 *v25-{before,after,diff}。
- 【已核实】V24 基线真实浏览器：新环境 11/12；旧环境 5/12（4 项因缺后续 DEMO 配件种子，其他含请求超时/登录重定向）。旧隔离库仅补充 12 条可复现演示配件到测试夹具，原非演示配件不变。V25 最终回归新旧两套均通过；见下节。

## 收尾（持续更新）

- 【已核实】Git Bash preflight --repo 通过：文档预算、未跟踪的生成产物、差异格式均通过。
- 【已核实】使用开启证书验证的 OpenSSL Git 连接 origin，已到认证步骤但缺可用凭据（fatal: unable to get password from user）。不关闭 TLS 校验、不尝试强推、不直接 push main/develop。
- 【待确认】绝对商业视觉、全量 IT/真实 ClamAV，远端交付；不签正式 RC1 标签。

## V25 最终技术验收

- 【已核实】后端 unit-rerun.log 367 项（366 通过，1 项 Windows symlink 权限跳过，0 失败/错误）；targeted-it-rerun.log 46/46 通过；package.log 成功。安全组将 JAR 内 15 个变更类与 target/classes SHA 逐一比较一致。后端修复提交 cd81fdd。JAR SHA-256 3b419734616ba8df5bb601389dd7aa536c7f1cf2af0ea907eab5701593422e73。
- 【已核实】V25 新库与旧库各 3/3 资产、9/9 登录/授权及退出重放、9/9 原 device-kind/part-fit、1/1 原完整七角色交接业务测试，通过；新库验证损坏 GLB 的二维降级。实际 Radeon 780M WebGL 绘制、装配/拆解/隔离、标记/重载/取消。证据 _logs/rc1/qa/{fresh-final-roles,legacy-final-web}/report.json 与 *-v25-targeted.json、*-v25-business.json；未执行全量浏览器。
- 【已核实】新库演示工单 8200022/8200023/8200024 分别对应手机/平板/电脑；完整链 8200025，库存 10→9，预占 0→1→0，售后审批通过。旧库对应 8232789/8232790/8232791 与 8232801。保留 15407/18207 供用户验收，停止仅本轮旧库临时服务。
- 【已核实】三份可编辑 .blend 实际打开并 pack_all 另存，零外链库，手机/平板 2/8 个内嵌图像；可编辑 ZIP 33,204,397 B，所有成员长度/ SHA256 流式复核通过（manifest 为 tools/release/asset-editable-v4.lock.json），包 SHA256 dc5f717880f7d84bfa96dd982d57781a0f980f9935f8bd45cea0e81327c116a9。
- 【已核实】独立实拍 Web 确认相对提升；商业参考图绝对视觉仍开口，仅通用结构示意。当前演示假扫描/假助手/Hashing 嵌入，并非真外部模型服务证明。
- 【已核实】远端已连接，私有 BrokenHeart31/wxxm（origin），main=60601ce 为基线 b709fa8 的祖先（26 个阶段二提交）；功能分支按完全相同 Git 树同步。源码/许可证/锁进 Git，二进制候选需独立发布资产；不把凭据/测试 DB/大型本地产物入库。
