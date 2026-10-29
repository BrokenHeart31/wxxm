package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.approval.ApprovalService;
import com.wxxm.vo.ApprovalVO;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 审批决策端点（`docs/api/endpoints-order.md §11`）。
 *
 * <p>**无 `Idempotency-Key`**（`api-spec §5.1`）：重复提交同一个决策由"已存在通过决策 → `4107`"表达，
 * 不用幂等回放（回放会把"第二次通过"伪装成成功，正好掩盖重复审批这个缺陷）。
 *
 * <p>**不加 `@PreAuthorize`**：权限按运行时 `bizType` 映射（1/2/3/4 → 四个不同权限码），
 * 注解无法表达"由请求体字段决定所需权限"，因此校验在 service 内显式进行。
 */
@RestController
@RequestMapping("/approvals")
public class ApprovalController {

    private final ApprovalService approvalService;

    public ApprovalController(ApprovalService approvalService) {
        this.approvalService = approvalService;
    }

    /**
     * 记录一次审批决策。
     *
     * @param rawBody   原始请求体 `{bizType, bizId, decision, comment?}`
     * @param principal 已认证主体（`approver` = 令牌主体）
     * @return `{approvalId,bizType,bizId,decision,approver,approvedAt}`
     */
    @PostMapping
    public R<ApprovalVO> decide(@RequestBody(required = false) String rawBody,
                                @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(approvalService.decide(rawBody, principal));
    }
}
