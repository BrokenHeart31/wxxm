package com.wxxm.vo;

import java.util.List;

/**
 * 单个业务动作的**可执行性投影**（`ROUND-2` / 七）。
 *
 * <p>用途：让前端**不再自己猜**按钮该不该出现。服务端把四件事一次算清：
 * <ol>
 *   <li>状态机是否允许（{@link #allowed}）；</li>
 *   <li>当前用户是否有权限（{@link #permitted}）；</li>
 *   <li>业务前置是否满足（{@link #blockers}，人话）；</li>
 *   <li>该动作在页面上应该有多显眼（{@link #prominence}）。</li>
 * </ol>
 *
 * <p><b>本对象只是投影，不是授权</b>：所有动作执行时仍由 `OrderActionService`
 * 重新做状态校验 + 权限校验 + 事务控制（`AGENTS §7.1`）。前端隐藏按钮不等于安全，
 * 后端放行也不等于前端可以跳过前置检查——两处都必须成立。
 *
 * <p><b>阻断原因只写能确定性判定的那几条</b>：宁可少列（后台仍会拦），
 * 也不编造"看起来像前置条件"的模糊提示。未列出的条件由执行时的错误码兜底。
 */
public class ActionCapabilityVO {

    /** 动作码（{@code OrderAction} 的 13 码闭集内）。 */
    public String code;

    /** 用户可读的动作名（不是动作码）。 */
    public String label;

    /** 执行所需权限码（无权限时前端据此提示"需要 XX 权限"，不是把按钮画出来再点出 403）。 */
    public String permission;

    /** 状态机是否允许该动作（终态恒 false）。 */
    public boolean allowed;

    /** 当前用户是否具备执行权限。 */
    public boolean permitted;

    /** 是否可执行 = {@code allowed && permitted && blockers.isEmpty()}。 */
    public boolean enabled;

    /**
     * 展示位次：
     * {@code PRIMARY} 当前阶段唯一主操作；{@code SECONDARY} 常用辅助；
     * {@code EXCEPTION} 异常分支（收进"更多操作"，且需二次确认）。
     */
    public String prominence;

    /** 是否必须填写原因（回退 / 退回 / 异常结案 / 取消）。 */
    public boolean requireReason;

    /** 未满足的前置条件（人话，空表示无已知阻断）。 */
    public List<String> blockers;

    /** 执行后的可见结果（用于"操作成功"提示，不写内部实现）。 */
    public String successHint;

    /** 风险提示（如"回退会作废已确认报价"）；无风险为 null。 */
    public String riskHint;

    /** 由谁执行更合适（角色提示，非强制）；无则 null。 */
    public String roleHint;
}
