# 已完成的 UI 阶段任务

| 任务 | 标题 | 依赖 | 文件 | 验收 | 状态 |
|---|---|---|---|---|---|
| T-P712 | UI 第三轮：按钮轨道光 / 弹性列表 / 助手输入条 | T-P702；T-P704 | 新增 `StarBorder.vue`、`AnimatedList.vue`、`PromptBar.vue`；改造 `AppButton.vue`、`CommandPalette.vue`、`AssistantConversationTab.vue`、`RepairAssistantPanel.vue` | 全站按钮统一带轨道光且静止不跑帧；命令面板/对话列表用弹簧选中框；助手输入条支持模型选择/指令模板/发送-停止形变 | ✅完成(2026-11-12 `vue-tsc`/`eslint`/`vitest 67`/`vite build` + 截图核对) |
| T-P713 | 登录页背景改为熔融金属（`MoltenMetal`） | T-P712 | 新增 `ui/MoltenMetal.vue`；改造 `views/LoginView.vue`；`three/HeroScene.ts` 退出登录路由 | 背景可见但不压标题/卡片；WebGL2 不可用静默降级；站内"减少动效"与 OS 偏好均冻结；移动端不过曝 | ✅完成(2026-11-12 构建通过 + 桌面/移动/减弱动效四态截图，0 console error) |
| T-P714 | UI 第四轮：Bento 卡片表面（MagicBento 移植） | T-P712 | 新增 `motion/bentoEngine.ts`、`directives/bento.ts`、`styles/bento.css`、`tests/unit/bento.spec.ts`；改造 `styles/{tokens,base}.css`、`main.ts`、`StatCard.vue`、`DashboardView.vue`、`admin/AdminOverviewView.vue` | 一屏 N 卡共享单 rAF，指针离开即停帧；减少动效零图层；卸载全还原；e2e 依赖的类名与结构不变 | ✅完成(2026-11-12 `vue-tsc`/`eslint` 0 error/`vitest 71`/`vite build` + axe 0 违规 + 三档截图) |
