# 已落地决策归档：ADR-0003 / ADR-0004

> 归档原因：两条机制的**结论已落地为代码事实**——四张边表 + 动作码唯一入口在 `domain/order/OrderStateMachine`
> （`T-P214`，13 码 / 17 边，`OrderStateMachineTest` 固化）；闭集矩阵 + `BigDecimal` 在 `service/rule/WarrantyEngine`
> （`T-P106`，七组 `W-01`~`W-07` + `WarrantyEngineTest` 10 条）。正文移出 `DECISIONS.md` 以控制 300 行预算。
> 状态仍为 **Accepted**；本文件是原文，不改变约束。

## ADR-0003 · 状态机：继承机制，重设值域（禁止照搬 S10~S90）
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游 `SampleStatusTransition` 用三张 `EnumMap` 白名单 + 三个独立断言，被 14 项单测固化；但食品检验的 9 个阶段与售后维修不对应。
- **Decision**: 保留"枚举 + `@EnumValue` 落 TINYINT + 正向/退回/回退三张独立白名单 + 终态无出边 + 统一 `append()` 流水 + 乐观条件 UPDATE"整套机制；**状态名、数量、边集全部重设**（草案见 `docs/design/02-domain-model.md`）。
- **Consequences**: 非法迁移可被后端拒绝且可测；`event_type` 必须与 `from/to` 并存（`from/to` 无法区分"退回"与"回退"）。
- **排除**: 单张流转表（会让 S60→S50 全局合法且单测无法区分意图）、状态存字符串（无法枚举校验）。

## ADR-0004 · 规则判定：闭集白名单矩阵 + BigDecimal，禁止规则引擎
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游 `JudgeEngine` 零依赖、纯函数、`compareTo` 比较、闭集外一律 `pending + WARN`，34 项单测覆盖边界。
- **Decision**: 保修资格/报价/质检一律用"代码里的有限矩阵 + 精确数值比较"实现；**禁止** Drools / Aviator / 表达式求值；判定逻辑必须是可脱离 Spring 单测的纯函数；严格区分"未录入 / 待判定 / 不合格"三态。
- **Consequences**: 结论可回归、可解释、可审计；**代价**是新增规则要改代码发版（接受，因为规则变更属重大业务变更）。
- **排除**: 规则配置化热更新（结论不可回归、责任不可追溯）、大模型裁决（违反 `AGENTS.md §7.3`）。
