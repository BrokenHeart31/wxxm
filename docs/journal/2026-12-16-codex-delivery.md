# 独立交付验收 · 2026-12-16

## T-P736 至 T-P738

【已核实】在独立检出目录 feat/workspace-polish 继续，起点为 5582574 的文件树。启动核对 1–5 ✅，origin、分支、改动归属、参考库与 preflight 已检查。原工作区另有改动，保持原样。查阅 .agents/skills 中的视觉与设备验收规则、docs/knowledge 中的迁移约束和 RC1、工作区日记。复用既有 Flyway、幂等记录、审批及库存流水，不创建另一套台账。

【已核实】交付从无业务数据启用。测试实例 13377 承担所有模拟业务写入。独立交付实例 13386 使用 prod、仅迁移目录、专用业务账号、Windows AMSI 和本地 Ollama。未在交付库创建测试订单、客户、货品或员工样本。

## 问题与处理

- 【已核实】早期隔离试建库因 MySQL 函数权限报 1419，保留原库。新交付库迁移成功，完成后重新锁定迁移账号。
- 【已核实】空库没有登记到货的入口。V26 允许到货流水免挂工单，仓管按单号和配件登记，操作人与网点取自会话。首次实测因令牌用户名为空而回滚，改用 AuditActor 后逐笔核对到货量 2.25、3、3 和余额 8.25。重复单号拒绝，原请求回放不增加余额。
- 【已核实】登录页也有主标题，测试改为先等登录后导航出现。未发现故障结案按实际审批人、提交人与权限显示操作。保留用户需要的状态、证据和重试提示。
- 【已核实】Windows 上 MySQL 监听进程与启动进程不同，二次启动查数据目录中的 PID。保留独立发布包，运行不依赖开发服务器。

## 复验记录

| 检查 | 结果 |
|---|---|
| 后端 mvn -o -B -f backend/pom.xml package | ✅ 367 项，366 通过，1 项 LocalStorageProvider 跳过，无失败 |
| 前端 npm run typecheck、build:release、lint、test | ✅ 类型和构建通过，0 条 lint 警告，18 个文件 90 项测试通过 |
| 隔离 Playwright，单 worker、零重试 | ✅ 49/49。用例组见下方，含 7 角色 9 账号、诊断、保修、报价、入库、领退料、质检、交付、退款和知识检索 |
| 独立环境 | ✅ V25 升 V26 再跑无变更。另在隔离实例从零迁移 26 版，导出并恢复空库，两库均无演示种子 |
| 视觉 | ✅ Edge 1440×900 与 390×844，减动模式。登录、首页、配件、知识和系统共 10 次 axe 扫描无违规，自动工具无法判断项保留人工复核 |
| 结构 | ✅ 手机、平板和笔记本 v4 装配、拆解、选中、标记、重载、撤销和复位，损坏模型转二维。通用示意不代表特定机型的实际装配 |
| 助手 | ✅ 本地生成、8/8 索引、三组检索。隔离工单助手使用测试提供方。⏸ 云端未启用，未实测付费调用。双实例全量并发和真人读屏未复验 |

隔离复跑前确认测试库及账号环境，禁止指向交付库。在 frontend 下执行

```sh
npx playwright test e2e/part-receipt.spec.ts e2e/role-sessions.spec.ts e2e/device-kind.spec.ts e2e/part-fit.spec.ts e2e/write-nff-close.spec.ts e2e/write-qc.spec.ts e2e/write-quote.spec.ts e2e/warranty-workspace.spec.ts e2e/write-deliver.spec.ts e2e/write-parts.spec.ts e2e/write-aftersales.spec.ts e2e/knowledge.spec.ts e2e/knowledge-order.spec.ts e2e/assistant.spec.ts --workers 1 --retries 0
```

【已核实】本机验证记录位于检出目录的 _logs/delivery，含 backend4.log、rc4-*、release49.json、assets/report.json、rc4prodqa.log 与两档截图。凭据、数据库、附件、测试跟踪与模型包留在版本库外。

收尾 1–3 ✅ 范围、参考库及凭据检查。4–7 ✅ 见复验记录。8–13 ✅ 状态、台账、交接、ADR-0099/0100、日记和索引同步。14–15 核对文档路径与结果，以发布检查输出为准。
