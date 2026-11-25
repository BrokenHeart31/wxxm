---
name: product-visual-qa
description: Use for wxxm UI changes or product acceptance that require before-and-after Chromium evidence, role-specific interaction, WCAG automation, keyboard checks, and a visual review against the existing product.
---

# 产品视觉与交互验收

1. 从 [设计系统](../../../docs/design/20-ui-design-system.md) 和 [信息架构](../../../docs/design/21-ui-information-architecture.md) 了解现有令牌和任务布局。以真实登录、列表及任务完成页建立对照，记录 Git 版本、演示种子、角色、浏览器、视口、主题和减动设置。
2. 将后端、应用账号、数据库与附件目录隔离。确认健康、MySQL 目标及 Flyway 版本。浏览器优先用已锁定的 Playwright 与系统 Edge，Ego 可做交互采样。只读审阅时仅允许登录等会话操作，避免调用会重置库存的 `frontend/e2e/global-setup.ts`。
3. 以同条件对照桌面和小屏。检查焦点、视觉层级、状态反馈与主按钮是否清晰，确保长表格、抽屉、步骤条以及加载、空、错误与无权限状态都可用。绕过接口或使用不同种子时在证据中标明覆盖差异。
4. 对查单、定位下一步、查看裁决依据记录点击、回退和首屏可达性。仅在真实走查显示冗余时删减文字或操作。品牌登录可以保留专属动效，核心工作功能支持键盘和减动设置。
5. 运行 axe 并确认有效扫描规则，记录 `serious`、`critical` 及待判断的 `incomplete`。测试 Escape、焦点回收、Tab、组合控件方向键及 2D 降级。未跑的状态另记，禁止以空样本作为通过。
6. 由与实现独立的验收者核对截图和交互。业务失效、无障碍严重问题和新增视觉回退登记到阶段门禁。保留脱敏报告，原始截图与日志写本机忽略目录，避免将凭据或客户信息加入仓库。
