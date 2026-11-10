package com.wxxm.vo;

import java.util.List;

/**
 * 工单当前阶段的操作能力计划（`ROUND-2` / 七）。
 *
 * <p>服务端返回这份计划，前端据此渲染：**一个主操作 + 若干次操作 + 异常分支**，
 * 而不是把 13 个动作码全部铺在页面顶部。
 *
 * @param stageLabel  当前阶段业务名（受理 / 检测 / 报价确认 / 维修 / 质检 / 交付）
 * @param stageHint   一句话说明"现在该干什么"（不是内部实现说明）
 * @param primaryAction 建议主操作的动作码；无可用主操作时为 null
 * @param actions     全部动作（含不可执行的，供"为什么不能点"的解释）
 */
public record OrderCapabilityVO(
        String stageLabel,
        String stageHint,
        String primaryAction,
        List<ActionCapabilityVO> actions) {
}
