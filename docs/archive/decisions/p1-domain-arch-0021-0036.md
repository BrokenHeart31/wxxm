# 归档：P1 领域与台账 ADR（2026-11-02，P3 第一轮归档）

> **为什么归档**：这 8 条都是 P1 定稿、P2 已落地为既成事实的**领域结构约束**（状态机四表、报价版本化、
> 配件台账、诊断修订、动作码入口、版本表+指针、金额与并发基线、报告快照不可变）。
> 本轮追加 `ADR-0061`/`ADR-0062` 后 `DECISIONS.md` 达 327 行，超过 `AGENTS.md §3.4` 的 300 行预算，
> 按"超预算先归档再新增"处置：`DECISIONS.md` 保留**一行一条**的现行约束摘要 + 本文件指针。
>
> **状态未变**：全部仍为 `Accepted`（非 Superseded）。需要细节（Context / 排除项 / 回退条件）时读本文件；
> 要改其中任何一条，必须在 `DECISIONS.md` 重新立条目并写明取代关系。
>
> 归档时的冻结内容（逐字复制，未改写）：

---

## ADR-0021 · 状态机四张边表 + 售后事件外置（细化 ADR-0003）
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: v1 把"取消"塞进 `VALID`，且 NFF 快通道 `S30→S60` 在白名单里没有边——方案自相矛盾（评审 §2.2）。
- **Decision**: 边表拆为 **VALID / RETURN / ROLLBACK / EXCEPTION** 四张；`EXCEPTION` 只含"异常结案"（NFF 直交、拒修取消、撤单）；`S70/S80` 无正向出边，`S80` 无回退出边；已交付后的问题走 `after_sales_case`，**不复活工单**。
- **Consequences**: 异常路径有独立权限与审计；代价是多一张表与一组测试。
- **排除**: 取消并入 VALID（任何新代码都能跳步）、为 NFF 增设状态（状态数膨胀）。

## ADR-0022 · 报价版本化 + 快照 + 授权阈值
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 单一 `total` 无法支撑"客户确认后被改价"的追溯（评审 §2.4）。
- **Decision**: `quote_version` + `quote_item`（+ 订单 `current_quote_version_id` 指针），**不建 `quote` 父表**（`ADR-0039` 收窄本条）；`CONFIRMED` 不可改，只能新版本；单价/名称冗余快照；折扣超阈值必须 `approval_by`；金额见 `ADR-0042`（行级 `DECIMAL(12,2)`、汇总级 `DECIMAL(14,2)`）/ `BigDecimal`。
- **Consequences**: 纠纷可追溯；代价是确认后改价需要新版本 + 重新确认。
- **排除**: 直接改行 + 只留 `updated_by`（无法回答"客户当时同意的是哪个价"）。

## ADR-0023 · 配件台账：预留-消耗-退回三态流水
- **Status**: Accepted · **Date**: 2026-10-27
- **Decision**: `part` / `part_stock`（余额）/ `part_stock_txn`（只追加，**七值闭集** `IN/RESERVE/RELEASE/CONSUME/RETURN/SCRAP/ADJUST`，见 `ADR-0041`）/ `part_usage`（工单绑定，`(order_id, part_id)` 唯一，**无批次/序列号列**——`T-P111` 实测 `V5` 无 `batch_no`/`serial_no`，本条原文"含批次或序列号"为笔误，已订正）；预留发生在报价确认，消耗在维修完成，退回在换件失败/错件。
- **Consequences**: 库存可信、可审计；代价是并发控制（乐观锁 + 余额非负约束）。
- **排除**: 只记"消耗数量"（无法对账、无法退料）、由模型决定扣减（红线）。

## ADR-0024 · 诊断修订而非覆盖
- **Status**: Accepted · **Date**: 2026-10-27
- **Decision**: `diagnosis_revision` 保留当前有效版本；**实质性修改**（`material_change=1`）生成修订并**同事务作废当前报价**（`void_reason`），**不自动改订单状态**；非实质性更正在 S20/S30/S40 允许且不改状态（`ADR-0042` 收窄本条，与 `07 §4.1` 同口径）。状态回退仍走 `REASON`/`ROLLBACK` 动作码。
- **Consequences**: 报价依据可追溯；代价是修订会打断流程（业务上合理）。

## ADR-0031 · 状态机以"动作码"为唯一入口
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: `(S50→S40)` 同时是「质检退回」与「回退」、`(S30→S20)` 同时是「补充诊断」与「回退」；只按起终点无法区分意图，按 `targetStatus` 路由会产生歧义。
- **Decision**: 客户端提交 `action`（如 `QC_RETURN`/`ROLLBACK_STEP`），每个 action **唯一映射** `(edgeSet, from, to)`；禁止传 `targetStatus`；终态判定先于权限判定；请求带 `expectedVersion`。
- **Consequences**: 歧义从"数据里"消失，可用枚举唯一性测试固化；新增动作必须同时登记 action、边表、权限、错误码。
- **排除**: 按目标状态路由（歧义不可测）、四表合并（语义丢失）。

## ADR-0032 · 诊断/报价/报告采用"版本表 + 订单当前指针"
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 三者都要求历史可追溯；若再建 `diagnosis`/`quote`/`report` 父表，只是 1:1 冗余。
- **Decision**: 只保留版本表（`diagnosis_revision`/`quote_version`/`report_version`），订单持有 `current_*_id`；历史版本只插入不更新。
- **Consequences**: 少 3 张表、单一"当前"来源；代价是查当前需二次查询或 join。
- **排除**: 父表 + 版本表（冗余）、单行覆盖（丢历史）。

## ADR-0035 · 金额、并发与幂等基线
- **Status**: Accepted · **Date**: 2026-10-27
- **Decision**: 行级金额 `DECIMAL(12,2)` + `BigDecimal`，汇总/收款级 `DECIMAL(14,2)`（`ADR-0042` 修订，防止 100 行汇总溢出），行级 `HALF_UP` 后汇总；订单用 `expectedVersion` 乐观锁；库存用单条条件 UPDATE + CHECK 非负；幂等由 `idempotency_record(scope, idem_key)` 唯一承载（`ADR-0040` 取代本条原"`order_status_log` 唯一"）；**不引入**分布式锁、Redis、消息队列。
- **Consequences**: 单库内强一致、可解释；跨库/多实例扩展需另立 ADR。
- **排除**: float/double（精度）、`SELECT FOR UPDATE` 全表锁（无必要）、Redis 锁（新增组件）。

## ADR-0036 · 报告快照不可变（JSON + SHA-256）
- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 上游没有报告实体（前端打印页），改数据即改历史报告。
- **Decision**: `report_version` 只插入；存 `snapshot_json` + `content_hash`（SHA-256 规范化 JSON）；`ISSUED` 后不可改；更正出新版本；渲染引擎 PDF/HTML 待定（U4）。**不可变的实现层**：`BEFORE UPDATE` / `BEFORE DELETE` 触发器强制，条件必须覆盖 `OLD.status IN (ISSUED, VOID)`——只判 `ISSUED` 会留下"作废后仍可改"的后门（`ADR-0042`，2026-10-27 实测确认该漏洞）。
- **Consequences**: "报告不随数据变"可被测试证明；存储按年归档。
- **排除**: 实时聚合打印（历史漂移）、只存 HTML 不留结构（无法审计）。

# 第四轮：数据库实施前终裁（2026-10-27 `T-P102`，审查见 `docs/design/08-db-consistency-review.md`）
