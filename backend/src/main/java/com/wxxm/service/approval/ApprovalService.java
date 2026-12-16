package com.wxxm.service.approval;

import com.wxxm.common.ApiCode;
import com.wxxm.common.JsonBody;
import com.wxxm.common.TimeFormats;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.entity.ApprovalRecord;
import com.wxxm.entity.DiagnosisRevision;
import com.wxxm.entity.QuoteVersion;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.AfterSalesCaseMapper;
import com.wxxm.mapper.ApprovalRecordMapper;
import com.wxxm.mapper.DiagnosisRevisionMapper;
import com.wxxm.mapper.QuoteVersionMapper;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.vo.AfterSalesCaseRow;
import com.wxxm.vo.ApprovalVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.util.Set;

/**
 * 审批决策（`endpoints-order.md §11`；`C12` 时序的落地点）。
 *
 * <p>审批**只产生凭据，不改业务对象**：改状态由后续动作消费 `approvalId`（这条边界是"审批"与"动作"
 * 能各自独立审计的前提）。
 *
 * <p>四条规则：
 * <ol>
 *   <li>权限**按 `bizType` 映射**（`1 NFF`→`order:exception_close`、`2 折扣`→`quote:approve`、
 *       `3 退款`→`finance:refund`、`4 特批`→`order:waiver`）；</li>
 *   <li>`approver` = 令牌主体，`requested_by` 由服务端从目标对象推导，二者相同 → `4107`（自审）；</li>
 *   <li>同一 `(bizType, bizId)` 已有 `decision=1` → `4107`（不得重复通过）；
 *       **注意 `approval_record` 无唯一键**（`V9-1`），这条只由本方法的事务内先查后插保证，
 *       DB 不拦——并发两个审批人同时通过时理论上可能落两行，属**已如实登记的边界**；</li>
 *   <li>不用幂等键（`api-spec §5.1`）：重复提交靠"已存在通过决策 → `4107`"表达，而不是回放。</li>
 * </ol>
 *
 * <p><b>已知边界（主理人 2026-10-28 裁决，不是遗漏）：审批人权限的校验时点在"审批创建时刻"。</b>
 * `approval_record` 没有"审批人当时持有哪些权限"的快照列，因此下游动作（如 `NFF_CLOSE` 消费
 * `approvalId`）在**动作时刻无法回溯**校验审批人当时是否持 `order:exception_close`，只能校验
 * "存在 `(biz_type, biz_id, decision=1)` 这一事实"。可接受的三条理由：
 * ① 审批是**独立端点**，它的权限在此刻经 `@PreAuthorize` 闸门校验并留痕（`approver` 落库）；
 * ② 动作只消费"已通过"这一事实，不重复鉴权；
 * ③ 伪造审批必须先通过本端点的权限闸门。
 * 若 `T-P215` 需要更强的证据（"审批当时的权限快照"），那是**新任务**（`V9` 需给 `approval_record`
 * 加 `approver_perms` 列或引入权限审计表），不在 P2 第二段的范围内——**不要在代码或文档里
 * 声称本段已经解决这一点**。
 */
@Service
public class ApprovalService {

    /** 1 NFF（对象是订单）。 */
    public static final int BIZ_NFF = 1;
    /** 2 折扣（对象是报价版本）。 */
    public static final int BIZ_DISCOUNT = 2;
    /** 3 退款（对象是售后事件）。 */
    public static final int BIZ_REFUND = 3;
    /** 4 特批（对象是订单）。 */
    public static final int BIZ_WAIVER = 4;

    private static final Set<String> ALLOWED = Set.of("bizType", "bizId", "decision", "comment");

    private final ApprovalRecordMapper approvalRecordMapper;
    private final OrderAccessGuard accessGuard;
    private final QuoteVersionMapper quoteVersionMapper;
    private final DiagnosisRevisionMapper diagnosisRevisionMapper;
    private final AfterSalesCaseMapper afterSalesCaseMapper;

    public ApprovalService(ApprovalRecordMapper approvalRecordMapper,
                           OrderAccessGuard accessGuard,
                           QuoteVersionMapper quoteVersionMapper,
                           DiagnosisRevisionMapper diagnosisRevisionMapper,
                           AfterSalesCaseMapper afterSalesCaseMapper) {
        this.approvalRecordMapper = approvalRecordMapper;
        this.accessGuard = accessGuard;
        this.quoteVersionMapper = quoteVersionMapper;
        this.diagnosisRevisionMapper = diagnosisRevisionMapper;
        this.afterSalesCaseMapper = afterSalesCaseMapper;
    }

    /**
     * 记录一次审批决策。
     *
     * @param rawBody   原始请求体（**无幂等键**）
     * @param principal 已认证主体（`approver` 只从这里取）
     * @return 审批结果
     */
    @Transactional
    public ApprovalVO decide(String rawBody, AuthPrincipal principal) {
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, ALLOWED, "请求体");
        Integer bizType = JsonBody.intOrNull(root, "bizType");
        Long bizId = JsonBody.longOrNull(root, "bizId");
        String decisionRaw = JsonBody.str(root, "decision");
        if (bizType == null || bizId == null || decisionRaw == null) {
            throw new BadRequestException("bizType / bizId / decision 必填");
        }
        if (bizType < BIZ_NFF || bizType > BIZ_WAIVER) {
            throw new BadRequestException("bizType 只能是 1(NFF) / 2(折扣) / 3(退款) / 4(特批)");
        }
        int decision = parseDecision(decisionRaw);
        String comment = JsonBody.optionalStr(root, "comment", 500);
        requirePermission(principal, bizType);

        String requestedBy;
        switch (bizType) {
            case BIZ_NFF -> {
                // NFF 场景优先取最近诊断的创建人（`§11 ⑤`）
                RepairOrder order = accessGuard.lockForWrite(bizId, principal);
                DiagnosisRevision latest = diagnosisRevisionMapper.findLatest(order.id);
                requestedBy = latest != null && latest.createdBy != null
                        ? latest.createdBy : order.createdBy;
                if (!Integer.valueOf(OrderStatus.PENDING_APPROVAL.getCode()).equals(order.status)) {
                    throw new BusinessException(ApiCode.NFF_PRECONDITION, "NFF 审批要求订单处于 S30");
                }
                if (latest == null || latest.result == null || latest.result != 2) {
                    throw new BusinessException(ApiCode.NFF_PRECONDITION, "最新诊断结论不是 NFF，不能做 NFF 审批");
                }
            }
            case BIZ_DISCOUNT -> {
                QuoteVersion version = quoteVersionMapper.findById(bizId);
                if (version == null) {
                    throw new NotFoundException("报价版本不存在");
                }
                accessGuard.requireWrite(accessGuard.requireExisting(version.orderId), principal);
                requestedBy = version.createdBy;
                if (version.status == null || version.status != 1) {
                    // 折扣只能在 DRAFT 上批：SENT 之后价格已给客户看，再批折扣等于绕过管控
                    throw new BusinessException(ApiCode.QUOTE_INVALID, "折扣审批只允许在 DRAFT 报价上进行");
                }
            }
            case BIZ_REFUND -> {
                AfterSalesCaseRow row = afterSalesCaseMapper.lockById(bizId);
                if (row == null) {
                    throw new NotFoundException("售后事件不存在");
                }
                // 财务退款审批沿用售后事实读取的范围及独立 finance:refund 授权。
                accessGuard.requireRead(accessGuard.requireExisting(row.orderId), principal);
                if (!Integer.valueOf(2).equals(row.type)) {
                    throw new BadRequestException("退款审批仅适用于退款事件");
                }
                requestedBy = row.createdBy;
                if (row.status == null || row.status < 1 || row.status > 3) {
                    throw new BusinessException(ApiCode.AFTER_SALES_STATE, "售后事件当前状态不允许审批");
                }
            }
            case BIZ_WAIVER -> {
                RepairOrder order = accessGuard.requireExisting(bizId);
                accessGuard.requireWrite(order, principal);
                requestedBy = order.createdBy;
                int status = order.status == null ? 0 : order.status;
                if (status != OrderStatus.DIAGNOSING.getCode()
                        && status != OrderStatus.PENDING_APPROVAL.getCode()) {
                    throw new BusinessException(ApiCode.PRECONDITION_FAILED, "特批只允许在 S20 / S30 申请");
                }
            }
            default -> throw new BadRequestException("bizType 非法");
        }

        String approver = AuditActor.current();
        if (requestedBy != null && (requestedBy.equals(approver)
                || requestedBy.equals(principal.ptype() + ":" + principal.id()))) {
            // 自审：申请人不得批准自己的申请
            throw new BusinessException(ApiCode.APPROVAL_REQUIRED, "审批人不得与申请人相同（禁止自审）");
        }
        if (approvalRecordMapper.countApproved(bizType, bizId) > 0) {
            throw new BusinessException(ApiCode.APPROVAL_REQUIRED, "该对象已存在通过的审批，不得重复通过");
        }

        ApprovalRecord record = new ApprovalRecord();
        record.bizType = bizType;
        record.bizId = bizId;
        record.requestedBy = requestedBy == null ? approver : requestedBy;
        record.approver = approver;
        record.decision = decision;
        record.comment = comment;
        record.createdBy = approver;
        approvalRecordMapper.insert(record);

        ApprovalRecord stored = approvalRecordMapper.findById(record.id);
        return new ApprovalVO(record.id, bizType, bizId, decision, approver,
                stored == null ? null : TimeFormats.iso(stored.approvedAt));
    }

    private static int parseDecision(String raw) {
        return switch (raw.trim()) {
            case "APPROVED", "1" -> 1;
            case "REJECTED", "2" -> 2;
            default -> throw new BadRequestException("decision 只能是 APPROVED / REJECTED");
        };
    }

    private static void requirePermission(AuthPrincipal principal, int bizType) {
        String required = switch (bizType) {
            case BIZ_NFF -> "order:exception_close";
            case BIZ_DISCOUNT -> "quote:approve";
            case BIZ_REFUND -> "finance:refund";
            case BIZ_WAIVER -> "order:waiver";
            default -> throw new BadRequestException("bizType 非法");
        };
        if (principal == null || principal.perms() == null || !principal.perms().contains(required)) {
            throw new ForbiddenException("bizType=" + bizType + " 需要权限：" + required);
        }
    }
}
