package com.wxxm.vo;

/**
 * 工单详情里的知识检索结果（`T-P403` 二轮）。
 *
 * <p>与独立检索页的区别：这里的结果**带工单上下文**——品牌、型号、故障描述、当前诊断，
 * 并且上下文是由服务端从工单读出来的，前端不能自行伪造（否则等于绕过了数据权限）。
 *
 * <p><b>隐私边界</b>：`context` 只含设备与故障信息，**不含**客户姓名、手机号、地址、
 * 设备序列号；拼给 embedding 的 `suggestedQuery` 也会再走一遍脱敏。
 *
 * @param orderId        工单 id
 * @param context        工单上下文（设备 + 故障 + 诊断）
 * @param suggestedQuery 系统生成的初始查询（技师可编辑）
 * @param query          本次实际检索用的查询
 * @param scopeApplied   是否按工单的品牌/型号做了过滤
 * @param search         检索结果
 */
public record KnowledgeOrderSuggestionVO(Long orderId, ContextView context, String suggestedQuery,
                                         String query, boolean scopeApplied, KnowledgeSearchResponse search) {

    /**
     * 工单上下文。
     *
     * @param brand            设备品牌（可空）
     * @param deviceModel      设备型号（可空）
     * @param deviceLabel      "品牌 型号" 的展示串
     * @param faultType        诊断故障类型（可空）
     * @param faultDescription 客户描述的故障现象
     * @param diagnosis        当前诊断结论摘要（可空）
     */
    public record ContextView(String brand, String deviceModel, String deviceLabel, String faultType,
                              String faultDescription, String diagnosis) {
    }
}
