package com.wxxm.vo;

import java.util.List;
import java.util.Map;

/**
 * 保修资格评估响应（`endpoints-order.md §8 ⑩`）。
 *
 * <p>**两个状态字段并存且同值**，不是冗余：
 * <ul>
 *   <li>`suggestedStatus` 是契约 §8 ⑩ 的字段名（"建议保修状态"）——该端点**只算不判**，名称强调"建议"；</li>
 *   <li>`warrantyStatus` 与本段任务书口径一致，便于前端与其它端点同名直取。</li>
 * </ul>
 * 两者**永远相同**，任何一个改动都必须同步（`shouldNotPersistAnyWarrantyField` 会同时断言两者不落库）。
 */
public class WarrantyEvaluationVO {

    /** 建议状态字符串码（`PENDING` / `IN_WARRANTY` / `OUT_OF_WARRANTY` / `WAIVED`）。 */
    public String suggestedStatus;
    /** 与 {@link #suggestedStatus} 同值的别名。 */
    public String warrantyStatus;
    /** 状态中文名。 */
    public String warrantyStatusLabel;
    /** 规则码（`W-01`~`W-07`）。 */
    public String ruleCode;
    /** 人话依据（必含到期日，`AGENTS §7.2` 可解释性）。 */
    public String basis;
    /** 缺失输入项（仅 `PENDING` 时非空）。 */
    public List<String> missingInputs;
    /** 质保到期日 `yyyy-MM-dd`（无购买日期时为 null）。 */
    public String expiresAt;
    /** 计算所用输入（前端可展示"按什么算的"）。 */
    public Map<String, Object> computed;
}
