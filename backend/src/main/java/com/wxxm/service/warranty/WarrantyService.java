package com.wxxm.service.warranty;

import com.wxxm.common.ApiCode;
import com.wxxm.common.JsonBody;
import com.wxxm.common.RequestIds;
import com.wxxm.common.TimeFormats;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.entity.ApprovalRecord;
import com.wxxm.entity.Device;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.ApprovalRecordMapper;
import com.wxxm.mapper.AttachmentMapper;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.service.order.OrderActionGuard;
import com.wxxm.service.order.OrderStatusLogWriter;
import com.wxxm.service.rule.WarrantyEngine;
import com.wxxm.service.rule.WarrantyInput;
import com.wxxm.service.rule.WarrantyStatus;
import com.wxxm.service.rule.WarrantyVerdict;
import com.wxxm.vo.WarrantyDecisionVO;
import com.wxxm.vo.WarrantyEvaluationVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 保修端点（`T-P203`；契约 `docs/api/endpoints-order.md` §8 / §9）。
 *
 * <p>两个端点的职责边界必须分清（这是本类存在的主要理由）：
 * <ul>
 *   <li>{@code POST /warranty-evaluations}：**只算不判、零写入**。它回答"按规则算出来是什么、为什么"，
 *       绝不改 `repair_order.warranty_status`（`shouldNotPersistAnyWarrantyField` 钉这条）；</li>
 *   <li>{@code POST /warranty-decisions}：**人工裁决留痕**。写 6 列 `warranty_*`，
 *       且 `warranty_original_value` 用 `COALESCE` 语义**只写一次**（不覆盖原值）。</li>
 * </ul>
 *
 * <p>规则本身全部在纯函数 {@link WarrantyEngine} 里（`T-P106`），本类只负责取输入、落列、留痕。
 */
@Service
public class WarrantyService {

    /** 人工裁决固定规则码（不占用 `W-01`~`W-07` 闭集）。 */
    public static final String MANUAL_DECISION_RULE = "MANUAL_DECISION";

    private static final Set<String> EVAL_ALLOWED = Set.of("overrides");
    private static final Set<String> OVERRIDES_ALLOWED = Set.of("purchaseDate", "warrantyMonths");
    private static final Set<String> DECISION_ALLOWED = Set.of(
            "decision", "reason", "evidenceAttachmentIds", "approvalId", "requestId", "expectedVersion");

    private final RepairOrderMapper repairOrderMapper;
    private final DeviceMapper deviceMapper;
    private final ApprovalRecordMapper approvalRecordMapper;
    private final AttachmentMapper attachmentMapper;
    private final OrderAccessGuard accessGuard;
    private final OrderActionGuard actionGuard;
    private final OrderStatusLogWriter logWriter;

    public WarrantyService(RepairOrderMapper repairOrderMapper,
                           DeviceMapper deviceMapper,
                           ApprovalRecordMapper approvalRecordMapper,
                           AttachmentMapper attachmentMapper,
                           OrderAccessGuard accessGuard,
                           OrderActionGuard actionGuard,
                           OrderStatusLogWriter logWriter) {
        this.repairOrderMapper = repairOrderMapper;
        this.deviceMapper = deviceMapper;
        this.approvalRecordMapper = approvalRecordMapper;
        this.attachmentMapper = attachmentMapper;
        this.accessGuard = accessGuard;
        this.actionGuard = actionGuard;
        this.logWriter = logWriter;
    }

    // ============================================================ 只算不判

    /**
     * 保修资格评估（**零写入**；不要求 `Idempotency-Key` / `requestId` / `expectedVersion`）。
     *
     * @param orderId   工单 id
     * @param rawBody   请求体（可空；允许 `overrides{purchaseDate,warrantyMonths}`）
     * @param principal 已认证主体（必须持 `order:read`，客户 `order:read:self` 会被 403）
     * @return 评估结果
     */
    @Transactional(readOnly = true)
    public WarrantyEvaluationVO evaluate(Long orderId, String rawBody, AuthPrincipal principal) {
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, EVAL_ALLOWED, "请求体");

        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireRead(order, principal);
        OrderStatus status = OrderStatus.of(order.status);
        if (status.isTerminal()) {
            throw new BusinessException(ApiCode.TERMINAL_STATE, "订单已处于终态，保修评估无意义");
        }
        if (status.getCode() >= OrderStatus.REPAIRING.getCode()) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "维修已开始（S40+），保修评估无意义");
        }

        Device device = deviceMapper.findActiveById(order.deviceId);
        LocalDate purchaseDate = device == null ? null : device.purchaseDate;
        Integer warrantyMonths = device == null ? null : device.warrantyMonths;
        String purchaseChannel = device == null ? null : device.purchaseChannel;

        // overrides 仅用于"假设值试算"，**不落库**
        JsonNode overrides = JsonBody.child(root, "overrides");
        if (overrides != null) {
            JsonBody.rejectUnknown(overrides, OVERRIDES_ALLOWED, "overrides");
            LocalDate overrideDate = JsonBody.dateOrNull(overrides, "purchaseDate");
            Integer overrideMonths = JsonBody.intOrNull(overrides, "warrantyMonths");
            if (overrideDate != null) {
                purchaseDate = overrideDate;
            }
            if (overrideMonths != null) {
                if (overrideMonths < 0 || overrideMonths > 600) {
                    throw new BadRequestException("overrides.warrantyMonths 必须在 0 ~ 600 之间");
                }
                warrantyMonths = overrideMonths;
            }
        }

        ApprovalRecord waiverApproval = approvalRecordMapper.findLatestApproved(4, orderId);
        boolean hasWaiverApproval = waiverApproval != null;
        LocalDate today = LocalDate.now();
        WarrantyVerdict verdict = WarrantyEngine.evaluate(
                new WarrantyInput(purchaseDate, warrantyMonths, purchaseChannel, today, hasWaiverApproval));

        WarrantyEvaluationVO vo = new WarrantyEvaluationVO();
        vo.suggestedStatus = verdict.warrantyStatus().getLabel();
        vo.warrantyStatus = verdict.warrantyStatus().getLabel();
        vo.warrantyStatusLabel = verdict.warrantyStatus().getLabel();
        vo.ruleCode = verdict.ruleCode().getCode();
        vo.basis = verdict.basis();
        vo.missingInputs = verdict.missingInputs();
        vo.expiresAt = TimeFormats.date(verdict.expiresAt());
        Map<String, Object> computed = new LinkedHashMap<>();
        computed.put("warrantyEndAt", TimeFormats.date(verdict.expiresAt()));
        computed.put("warrantyMonths", warrantyMonths);
        computed.put("purchaseDate", TimeFormats.date(purchaseDate));
        computed.put("purchaseChannel", purchaseChannel);
        computed.put("today", TimeFormats.date(today));
        computed.put("hasWaiverApproval", hasWaiverApproval);
        if (hasWaiverApproval && principal.perms().contains("order:waiver")) {
            computed.put("waiverApprovalId", waiverApproval.id);
        }
        vo.computed = computed;
        return vo;
    }

    // ============================================================ 人工裁决

    /**
     * 保修人工裁决 / 特批（写 `warranty_*` 六列 + 1 行 `event_type=6` 流水）。
     *
     * @param orderId   工单 id
     * @param rawBody   原始请求体（幂等需要原文）
     * @param idemKey   `Idempotency-Key`
     * @param principal 已认证主体（须持 `order:waiver`，由控制器 `@PreAuthorize` 保证）
     * @return 裁决结果，或幂等回放数据
     */
    @Transactional
    public Object decide(Long orderId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_WARRANTY_DECISION, idemKey,
                "POST", "/api/orders/" + orderId + "/warranty-decisions", rawBody, "repair_order");
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, DECISION_ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));
        Integer expectedVersion = JsonBody.intOrNull(root, "expectedVersion");
        if (expectedVersion == null) {
            throw new BadRequestException("expectedVersion 必填");
        }

        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);
        if (ticket.replay()) {
            return ticket.replayData();
        }
        OrderStatus status = OrderStatus.of(order.status);
        if (status.isTerminal()) {
            throw new BusinessException(ApiCode.TERMINAL_STATE, "订单已处于终态，不允许保修裁决");
        }
        if (status == OrderStatus.RECEIVED) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "尚未诊断，保修裁决无依据");
        }
        if (status.getCode() > OrderStatus.PENDING_APPROVAL.getCode()) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "保修裁决只允许在 S20 / S30 进行");
        }
        int version = order.version == null ? 0 : order.version;
        if (expectedVersion != version) {
            throw ConflictException.staleVersion(version);
        }

        int decision = parseDecision(JsonBody.str(root, "decision"));
        String reason = JsonBody.requiredStr(root, "reason", 500);
        if (reason.length() < 10) {
            throw new BadRequestException("reason 长度不得少于 10");
        }
        Long approvalId = JsonBody.longOrNull(root, "approvalId");
        if (decision == WarrantyStatus.WAIVED.getCode()) {
            if (approvalId == null) {
                throw new BadRequestException("decision=WAIVED 时 approvalId 必填");
            }
            ApprovalRecord approval = approvalRecordMapper.findById(approvalId);
            if (approval == null || approval.bizType == null || approval.bizType != 4
                    || !orderId.equals(approval.bizId) || approval.decision == null || approval.decision != 1) {
                // 特批凭据不合法 → 4107
                throw new BusinessException(ApiCode.APPROVAL_REQUIRED,
                        "approvalId 不是本单的有效特批审批（biz_type=4, decision=1）");
            }
        }
        int current = order.warrantyStatus == null ? 0 : order.warrantyStatus;
        if (decision == current) {
            throw new BadRequestException("decision 与当前保修状态相同，无意义裁决");
        }
        List<Long> evidenceIds = readEvidenceIds(root);
        if (!evidenceIds.isEmpty() && (!principal.isStaff()
                || com.wxxm.service.attachment.AttachmentVisibilityPolicy.isFinanceOnly(principal)
                || attachmentMapper.countWarrantyEvidence(orderId, evidenceIds) != evidenceIds.size())) {
            throw new ForbiddenException("只能引用本工单可查阅的保修证据");
        }

        String actor = AuditActor.current();
        int affected = repairOrderMapper.applyWarrantyDecision(orderId, expectedVersion, status.getCode(),
                decision, current, MANUAL_DECISION_RULE, reason, actor);
        if (affected != 1) {
            RepairOrder now = repairOrderMapper.findById(orderId);
            throw ConflictException.staleVersion(now == null || now.version == null ? 0 : now.version);
        }
        // 1 行 event_type=6 流水：from = to = 当前状态
        logWriter.writeWarrantyDecision(orderId, status, current, decision, reason, requestId, evidenceIds);

        // 回读一次：decided_at / warranty_original_value / version 都以**库内真实值**为准
        // （不拿应用时钟猜时间，也不猜 COALESCE 的落库结果）
        RepairOrder refreshed = repairOrderMapper.findById(orderId);
        WarrantyDecisionVO response = new WarrantyDecisionVO(decision,
                refreshed == null ? current : refreshed.warrantyOriginalValue,
                MANUAL_DECISION_RULE, refreshed == null ? reason : refreshed.warrantyBasis, actor,
                refreshed == null ? null : TimeFormats.iso(refreshed.warrantyDecidedAt),
                refreshed == null ? expectedVersion + 1 : refreshed.version, evidenceIds);
        actionGuard.succeed(ticket, response, "repair_order", orderId);
        return response;
    }

    private static List<Long> readEvidenceIds(JsonNode root) {
        List<JsonNode> nodes = JsonBody.arrayOrEmpty(root, "evidenceAttachmentIds");
        if (nodes.size() > 10) {
            throw new BadRequestException("保修裁决最多引用 10 份附件");
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (JsonNode node : nodes) {
            if (!node.isIntegralNumber() || !node.canConvertToLong() || node.asLong() <= 0 || !ids.add(node.asLong())) {
                throw new BadRequestException("证据附件编号必须为互不重复的正整数");
            }
        }
        return List.copyOf(ids);
    }

    private static int parseDecision(String raw) {
        if (raw == null) {
            throw new BadRequestException("decision 必填");
        }
        return switch (raw.trim()) {
            case "IN_WARRANTY", "1" -> WarrantyStatus.IN_WARRANTY.getCode();
            case "OUT_OF_WARRANTY", "2" -> WarrantyStatus.OUT_OF_WARRANTY.getCode();
            case "WAIVED", "3" -> WarrantyStatus.WAIVED.getCode();
            default -> throw new BadRequestException(
                    "decision 只能是 IN_WARRANTY / OUT_OF_WARRANTY / WAIVED");
        };
    }
}
