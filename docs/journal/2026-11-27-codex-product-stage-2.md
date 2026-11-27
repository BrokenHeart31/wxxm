# 产品阶段二交付记录

2026-11-27 · T-P721 至 T-P725 · 阶段一基线 `c9d3943`

## 工单与权限

【已核实】缺少工作区裁决入口会卡住 S20。统一状态动作缺资源写入范围，干净 V20 的系统首页错误地读取审计字段。实现以现有数据范围守卫、权限码、幂等和状态机为基础。裁决输出保存原值、新值、理由、操作者与历史，在保或非保后可按现有规则提交诊断。系统首页读取实际存在的 `target_id`。 [契约](../api/endpoints-order.md) · [决策](../decisions/ADR-0091-order-action-scope.md)

| 证据 | 结果 |
|---|---|
| `_logs/product-stage2/qa-warranty-baseline.json` | 阶段一版本真实工单待裁决，技师诊断已保存，经理缺裁决入口 |
| `_logs/product-stage2/qa-warranty-acceptance.json` | 独立 Edge 客服建单、技师处理、经理 W-03 判非保、诊断、报价、维修、质检、交付 S70 与售后事件回读 |
| `_logs/product-stage2/qa-warranty-phone-linkage.json` | 管理员 W-01 建议，模拟现场并发写入触发真实 409/4106，草稿保留，重评后在保裁决仅产生一条流水。技师随后诊断流转 S30，管理员重开读取诊断第 2 版。隔离工单 8200018 |
| `_logs/product-stage2/warranty-browser-boundaries.json` | 实际新建 S10 单，待裁决且本阶段无法提交裁决。匿名访问跳转登录，V20 管理首页返回摘要和健康项 |
| `OrderWarrantyAccessIT` 与 `WarrantyFlowIT` | 跨网点同能力主体和无裁决权限拒绝，状态/版本/流水不变，合法幂等重放只写一次，业务前置保持，干净 V20 审计字段可读 |

## 三维与无障碍

【已核实】先用手机 GLB 通过独立视觉门禁，再沿同一流程加工平板和笔记本。Tevy CC0 外壳去掉源纹理和支架，经 Blender 独立拆分并补建内部。笔记本由官方 Framework CC BY 4.0 STEP 经 Open CASCADE 转换，Blender 保留键盘、屏幕、铰链、外壳和电芯几何，独立重建内部通用散热和主板结构。许可和具体工具选择均可复查。 [署名](../../resource/models/ASSET-LICENSES.md) · [复建](../../resource/models/README.md)

| 设备 | GLB 字节 | 部件 | 三角面 | 关联业务证据 |
|---|---:|---:|---:|---|
| 手机 | 1,254,600 | 11 | 47,839 | 8200018，电池，诊断第 2 版 |
| 平板 | 2,347,080 | 8 | 81,788 | 8200019，主板，诊断第 1 版 |
| 笔记本 | 3,366,508 | 15 | 154,006 | 8200020，固态硬盘，诊断第 1 版 |

【已核实】Khronos 对三份资产均为零错误及零警告。Edge 157 + Radeon 780M 实测装配、正背侧、45%/100%、聚焦和断资源后的二维可用性。最终采样各形态切换至绘制为 280/107/573ms（本机缓存状态与负载下的单次观测）。独立检查对照阶段一照片，纠正了平板电芯和笔记本散热件遮挡。实际工单在 390px 下将底部控制移出画布，桌面及移动无整页横溢。最终桌面/移动 axe 为 30/29 条规则通过、零违规，47/28 个对比度节点仍需人工判断。两种系统减动偏好下，Enter→Tab→Escape 的导航焦点均通过。

本机证据目录为 `_logs/product-stage1/screens-fresh`（同场景基线）、`_logs/product-stage2/model-release-review`（三类渲染）、`acceptance-screens`（业务回读）、`visual-production-independent`（独立移动/配件/二维）和 `visual-release-independent/mobile-menu-keyboard-final.json`（键盘与树）。除阶段一目录，其余均位于 `_logs/product-stage2/`。

## 数据库与仓库

【已核实】逐表核对真实数据库和运行依赖。在 20,000 条隔离性能夹具上，V21 让网点列表计划实际读取从 452 降为 20，网点日计数由 20,010 降为 416，结果一致。空库、V20 升级和真实恢复演练完成，40 张应用表的数据指纹一致。结构 41 表保持、143→144 索引。文件治理保留登录视觉基线，移除一份 82,327 字节的相同副本，归档两批 288 文件、21,376,954 字节的 Playwright 产物。 [数据库清册](../design/db-table-lifecycle.md) · [恢复与执行计划](../decisions/ADR-0092-order-branch-created-index.md) · [归档索引](../maintenance/CLEANUP-MANIFEST.md)

## 验证和留待后续

【已核实】前端生产构建、类型检查及 lint 退出 0，Vitest 82/82。Maven 单测 365 通过、1 跳过，MySQL IT 358 通过、13 跳过。ClamAV 单测的失效由固定签名日期漂移引起，修复日期夹具后测试通过。真实 clamd、外部模型和历史附件样本属于独立启用项。原 80 项 Playwright 套件 42 通过、38 失败、0 跳过。独立 QA 在阶段一构建与当前构建复核同一组真实工单，证实若干旧页签、按钮和前置假设在两版均不符合页面现状。S80 售后入口缺失为另一个既有产品问题。原全量运行含一处本轮桌面导航回归，已恢复条件绑定并用原 Playwright 用例和窄屏键盘重验通过。新增[管理员浏览器用例](../../frontend/e2e/warranty-workspace.spec.ts)实测通过。运行证据见 `_logs/product-stage2/legacy-e2e-report.json` 和 `_logs/product-stage2/legacy-selectors-baseline.json`。最后一个旧报价冲突用例还记录了 90 秒浏览器工作进程清理超时。旧输出中七份本轮生成件已复制到 `_logs/archive/product-stage2/legacy-browser-docs/` 后恢复原 Git 基线。软件探针和业务附件分开验证，隔离 E2E 的文件扫描使用开发测试提供者。

【待确认】机型级具体料号兼容、证据附件在人工裁决中的选传挂接、其他视图完整对比度检查留待继续。GLB 本地文件处于忽略目录，部署时按复建说明随 Vite 产物分发。正式库和远端分支未进行本轮变更。

【已核实】开工复用了阶段一视觉证据、资产技能和交接。收尾核对提交范围、`git diff --check`、引用、任务号、规模预算与新增内容的凭据模式。阶段二的决策、工作区状态和历史证据分别从 DECISIONS、STATUS 和本日记进入。

## 本地提交

- `d8fdac9` data(db): 治理工单网点索引并建立资产字典
- `f623743` fix(order): 修复工单保修闭环和数据范围
- `d51558d` chore(repo): 统一文件归档与产物轮转规则
- `3103039` feat(device): 重建三类设备装配与诊断关联
- `8050196` docs(db): 补全实库对象与数据生命周期证据
- `6d6142f` fix(web): 恢复移动导航的键盘焦点
- `169ff33` test(e2e): 支持独立 MySQL 实例端口
- `4a9f58d` fix(web): 保留展开态导航的可见名称
- `ac4f118` test(order): 覆盖浏览器保修裁决与诊断回读
- `e7f2ade` chore(qa): 分流运行证据并保留历史基线

## 界面文案与仓库门禁

【已核实】以现场使用为准清理首页、工单列表、助手统计与系统管理的过程说明。看板的两组状态集合以指标名称、分列状态与短范围标签解释。已有 Playwright 继续从真实接口复算数字、验证排序和去重。角色菜单按实际权限接口返回的 13 个路径与 15 个权限域对齐业务名称。授权预览仍使用原权限标识，审计详情保留原始追溯信息。

【已核实】实际登录 Edge，对照 1440 与 390 像素下六页截图，两种宽度均无整页横向溢出。实测授权差异预览、审计详情展开和两页 axe。证据保存在 `_logs/product-copy/baseline/`、`_logs/product-copy/after/` 和 `_logs/product-copy/playwright-evidence/`。本轮回归及仍待处理的全量回归见 [STATUS](../../STATUS.md)。

【已核实】在现有 `scripts/preflight.sh` 增加 `--repo`，集中核对文档预算、Git 跟踪产物和变更格式。隔离夹具中，151 行 `STATUS.md` 与误跟踪的 `frontend/dist/fixture.js` 均被识别，退出码为 1。交接、任务与日记继续复用原文件。
