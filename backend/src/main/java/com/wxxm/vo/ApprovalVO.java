package com.wxxm.vo;

/**
 * 审批决策响应（`endpoints-order.md §11 ⑩`）。
 *
 * @param approvalId 审批记录 id
 * @param bizType    1 NFF / 2 折扣 / 3 退款 / 4 特批
 * @param bizId      业务对象 id
 * @param decision   1 通过 / 2 驳回
 * @param approver   审批人（= 令牌主体）
 * @param approvedAt 审批时间
 */
public record ApprovalVO(long approvalId,
                         int bizType,
                         long bizId,
                         int decision,
                         String approver,
                         String approvedAt) {
}
