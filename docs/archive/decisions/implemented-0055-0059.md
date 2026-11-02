# 已落地 ADR 正文归档：ADR-0055、ADR-0059

> 归档日期：2026-11-02（`DECISIONS.md` 触及 300 行预算，按 `AGENTS.md §3.4` 归档**已完全落地**的决策正文）
> 现行约束摘要仍保留在 `DECISIONS.md`，本文件只保存原文以便追溯。

---

## ADR-0055 · 交付质保期取"维修质保政策常量"，不取设备出厂质保

- **Status**: Accepted · **Date**: 2026-10-28
- **Context**: `repair_order.warranty_months` 注释是"本单质保月数（`DELIVER` 时落定）"，但全库**没有质保政策表**。两处候选来源给出完全不同的结果：① `device.warranty_months`（出厂/渠道质保，是 `T-P106` 保修**资格**判定的输入）；② 服务端常量。
- **Decision**: 取 **②**，`WarrantyPeriodCalculator.REPAIR_WARRANTY_MONTHS = 3`，`warranty_end_at = deliveredAt.toLocalDate().plusMonths(3)`（日历月，月末安全：`01-31 → 04-30`）。**禁止**用 `device.warranty_months` 充当交付质保期——那是**厂商**质保，用它会把"换个屏幕保 3 个月"变成"跟着整机再保 24 个月"，语义错位。`payload` 不接受客户端传质保月数（传即 `400`）。
- **Consequences**: `DeliverIT`/`P2EndToEndIT` 断言"交付日 + 3 月"；将来接入质保政策表时**只改这一个类**。代价：首版是写死的业务假设，答辩时须明示"无政策表，故用常量"。
- **排除**: 用 `device.warranty_months`（语义错位，且"缺失退 0"会产生 `warranty_end_at = 交付日` 的荒谬结果）；让客户端传（等于让客服自行定价质保期）。

---

## ADR-0059 · 工单详情补 `qcRounds[].qcCheckId`（只读，不加端点）

- **Status**: Accepted · **Date**: 2026-10-29
- **Context**: `PASS_QC` / `QC_RETURN` 的 `payload` 必须带 `qcCheckId`，但 `GET /orders/{id}` 的 `qcRounds[]` 只给 `roundNo`。前端只能在"刚提交质检"的一次性返回值里拿到 id，**刷新即丢** —— 这是 `R37`「质检通过不可达」的真实根因（不是权限、不是缺状态机）。
- **Decision**: **只增两个只读字段**，不加端点、不改状态机、不改权限码、不改错误码：① 详情 `qcRounds[]` 增 `qcCheckId`（`PASS_QC`/`QC_RETURN` 的载荷来源），契约 `endpoints-order.md §3 ⑩` 同步，哈希 `c7bcd4a3…` → `f045e0a8…`（357 行不变）；② 报价列表项增 `snapshotHash`（`CONFIRM_QUOTE` 的载荷来源，同理"刷新即丢"），契约 `endpoints-quote-part.md §2 ⑩` 同步，哈希 `d72d085e…` → `55c68124…`（323 行不变）。
- **Consequences**: 前端的"质检判定""客户确认报价"两个动作从"只能靠刚提交的返回值"变为"刷新后仍可执行"，`R37` 的质检侧与报价确认侧关闭；"交付"仍受 `R43`（附件上传未实现）阻塞。代价：两册契约哈希各变更一次，已在 `docs/api/README.md` 留痕。
- **排除**: 新增 `GET /orders/{id}/qc` 端点（多一套分页/权限/契约行，收益仅"更 RESTful"）；前端缓存提交返回值（刷新即丢，不可靠）；把 `qcCheckId` 塞进 `allowedActions`（把 id 混进动作码，语义污染）。
