package com.wxxm.service.order;

import com.wxxm.common.ApiCode;
import com.wxxm.common.JsonBody;
import com.wxxm.common.RequestIds;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.domain.order.OrderAction;
import com.wxxm.domain.order.OrderStateMachine;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.domain.order.Transition;
import com.wxxm.dto.RepairOrderUpdate;
import com.wxxm.entity.ApprovalRecord;
import com.wxxm.entity.Device;
import com.wxxm.entity.DiagnosisRevision;
import com.wxxm.entity.QuoteVersion;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.ApprovalRecordMapper;
import com.wxxm.mapper.AttachmentMapper;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.mapper.DiagnosisRevisionMapper;
import com.wxxm.mapper.PartLedgerMapper;
import com.wxxm.mapper.QcCheckMapper;
import com.wxxm.mapper.QuoteVersionMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.mapper.ReportVersionMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.quote.AmountCalculator;
import com.wxxm.service.quote.QuoteSnapshotHasher;
import com.wxxm.service.report.ReportService;
import com.wxxm.service.report.ReportSnapshotBuilder;
import com.wxxm.vo.OrderActionResponse;
import com.wxxm.vo.QcRoundRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 状态动作的**唯一入口**（`T-P214`；契约 `docs/api/endpoints-order.md` §10 / §12）。
 *
 * <p>**校验顺序逐字照 §10 ⑤**（测试按此断言，顺序错就是缺陷）：
 * <ol>
 *   <li>幂等（重放 → 200 回放；`409`+`4202`；`422`+`4202`）</li>
 *   <li>资源存在（`404`）</li>
 *   <li>**终态**（`70`/`80` → **HTTP 400** + `4102`，**先于权限**）</li>
 *   <li>权限（`403`）</li>
 *   <li>**边合法**（无匹配 → **HTTP 400** + `4101` + `allowedActions[]`）</li>
 *   <li>`expectedVersion`（不符 → `409` + `4106`）</li>
 *   <li>业务前置（→ **HTTP 200** + `4103`/`4104`/`4105`/`4107`/`4108`/`4201`）</li>
 * </ol>
 *
 * <p>**两条必须成立的反直觉结论**（`ADR-0052`）：
 * ① 终态判定先于权限——无权限者打终态单也得到 `400`/`4102` 而不是 `403`；
 * ② 边非法先于版本冲突——`S10` 上 `PASS_QC` 且版本过期 → `400`/`4101`，不是 `409`/`4106`。
 *
 * <p>状态更新一律**单条条件 UPDATE**（`WHERE id=? AND version=? AND status=?`），0 行 → `409`/`4106`；
 * 流水与全部副作用同事务（`api-spec §6.2`）。
 */
@Service
public class OrderActionService {

    /** 检测费服务端常量（`[假设-C]`，首版 `50.00`；**客户端任何入口都不得提供**，`C-27`）。 */
    public static final BigDecimal INSPECTION_FEE = new BigDecimal("50.00");
    /** `reason` 列长度（`VARCHAR(500)`，**按字符**截断，不是字节）。 */
    private static final int REASON_MAX = 500;
    /** 折扣审批阈值：百分比。 */
    private static final BigDecimal DISCOUNT_PCT_THRESHOLD = new BigDecimal("10");
    /** 折扣审批阈值：金额。 */
    private static final BigDecimal DISCOUNT_AMOUNT_THRESHOLD = new BigDecimal("500.00");

    /** `/actions` 顶层允许字段（`targetStatus`/`status`/`operator`… 一律 400）。 */
    private static final Set<String> TOP_ALLOWED = Set.of("action", "expectedVersion", "payload", "requestId");

    private final RepairOrderMapper repairOrderMapper;
    private final QuoteVersionMapper quoteVersionMapper;
    private final DiagnosisRevisionMapper diagnosisRevisionMapper;
    private final AttachmentMapper attachmentMapper;
    private final ApprovalRecordMapper approvalRecordMapper;
    private final QcCheckMapper qcCheckMapper;
    private final PartLedgerMapper partLedgerMapper;
    private final ReportVersionMapper reportVersionMapper;
    private final DeviceMapper deviceMapper;
    private final OrderStatusLogWriter logWriter;
    private final OrderActionGuard actionGuard;
    private final OrderAccessGuard accessGuard;
    private final ReservationReleaser reservationReleaser;
    private final OrderService orderService;
    /**
     * 报告服务（`DELIVER` 的同事务报告草稿副作用，`T-P212` 提供能力）。
     *
     * <p>依赖方向：`OrderActionService → ReportService`；`ReportService` 只依赖 mappers / 守卫 / 发号器，
     * **不反向依赖本类**，故无循环。`ReportSnapshotBuilder` 只是**静态引用**本类的
     * `INSPECTION_FEE` 常量（同一个检测费口径），不构成 bean 依赖。
     */
    private final ReportService reportService;

    public OrderActionService(RepairOrderMapper repairOrderMapper,
                              QuoteVersionMapper quoteVersionMapper,
                              DiagnosisRevisionMapper diagnosisRevisionMapper,
                              AttachmentMapper attachmentMapper,
                              ApprovalRecordMapper approvalRecordMapper,
                              QcCheckMapper qcCheckMapper,
                              PartLedgerMapper partLedgerMapper,
                              ReportVersionMapper reportVersionMapper,
                              DeviceMapper deviceMapper,
                              OrderStatusLogWriter logWriter,
                              OrderActionGuard actionGuard,
                              OrderAccessGuard accessGuard,
                              ReservationReleaser reservationReleaser,
                              OrderService orderService,
                              ReportService reportService) {
        this.repairOrderMapper = repairOrderMapper;
        this.quoteVersionMapper = quoteVersionMapper;
        this.diagnosisRevisionMapper = diagnosisRevisionMapper;
        this.attachmentMapper = attachmentMapper;
        this.approvalRecordMapper = approvalRecordMapper;
        this.qcCheckMapper = qcCheckMapper;
        this.partLedgerMapper = partLedgerMapper;
        this.reportVersionMapper = reportVersionMapper;
        this.deviceMapper = deviceMapper;
        this.logWriter = logWriter;
        this.actionGuard = actionGuard;
        this.accessGuard = accessGuard;
        this.reservationReleaser = reservationReleaser;
        this.orderService = orderService;
        this.reportService = reportService;
    }

    /**
     * 状态动作载体（避免十几个参数在私有方法间传递）。
     */
    private static final class Ctx {
        RepairOrder order;
        OrderStatus from;
        Transition transition;
        OrderAction action;
        JsonNode payload;
        String requestId;
        RepairOrderUpdate update;
        Map<String, Object> effects = new LinkedHashMap<>();
        String reason;
    }

    /**
     * 执行一次动作。
     *
     * @param orderId   工单 id
     * @param rawBody   原始请求体（幂等哈希基于原文）
     * @param idemKey   `Idempotency-Key`（必填）
     * @param principal 已认证主体
     * @return {@link OrderActionResponse}，或幂等回放的首次响应
     */
    @Transactional
    public Object act(Long orderId, String rawBody, String idemKey, AuthPrincipal principal) {
        // ① 幂等
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_ORDER_ACTION, idemKey,
                "POST", "/api/orders/" + orderId + "/actions", rawBody, "repair_order");
        // 参数类校验（缺 action / action 不在 13 码闭集 / 带 targetStatus → 400 + code=400）
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, TOP_ALLOWED, "请求体");
        OrderAction action = parseAction(JsonBody.requiredStr(root, "action", 32));
        Integer expectedVersion = JsonBody.intOrNull(root, "expectedVersion");
        if (expectedVersion == null) {
            throw new BadRequestException("expectedVersion 必填");
        }
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));
        JsonNode payload = JsonBody.child(root, "payload");
        if (payload != null && !payload.isObject()) {
            throw new BadRequestException("payload 必须是 JSON 对象");
        }
        JsonBody.rejectUnknown(payload, payloadAllowed(action), "payload");

        // ② 资源与写入范围。回放同样校验当前授权，合法重试仍可回放终态响应。
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);
        if (ticket.replay()) {
            requirePermission(principal, action.getPermissionCode());
            return ticket.replayData();
        }
        OrderStatus from = OrderStatus.of(order.status);

        // ③ 终态（先于权限）
        OrderStateMachine.assertNotTerminal(from, action);

        // ④ 权限
        requirePermission(principal, action.getPermissionCode());

        // ⑤ 边合法
        Transition transition = OrderStateMachine.resolve(action, from);

        // ⑥ expectedVersion（读校验保证顺序；真正的并发收敛在下面的条件 UPDATE）
        int currentVersion = order.version == null ? 0 : order.version;
        if (expectedVersion != currentVersion) {
            throw ConflictException.staleVersion(currentVersion);
        }

        // ⑦ 业务前置 + 副作用
        Ctx ctx = new Ctx();
        ctx.order = order;
        ctx.from = from;
        ctx.transition = transition;
        ctx.action = action;
        ctx.payload = payload;
        ctx.requestId = requestId;
        ctx.update = new RepairOrderUpdate();
        ctx.update.id = orderId;
        ctx.update.expectedVersion = expectedVersion;
        ctx.update.fromStatus = from.getCode();
        ctx.update.actor = AuditActor.current();
        ctx.update.status = transition.to().getCode();
        applyRules(ctx, principal);

        // 单条条件 UPDATE：0 行 = 状态或版本已变 → 409/4106
        int affected = repairOrderMapper.applyUpdate(ctx.update);
        if (affected != 1) {
            // 0 行 = 状态或版本已被并发改变：带上库内真实版本供前端刷新
            throw ConflictException.staleVersion(currentVersionOf(orderId));
        }

        // 流水（event_type 由 action 单键给出）
        logWriter.writeAction(orderId, action, from, transition.to(), reasonOf(ctx), requestId);

        OrderActionResponse response = new OrderActionResponse(orderId, transition.to().getCode(),
                transition.to().getLabel(), expectedVersion + 1,
                OrderStateMachine.allowedActionCodes(transition.to()),
                ctx.effects.isEmpty() ? Map.of() : ctx.effects);
        actionGuard.succeed(ticket, response, "repair_order", orderId);
        return response;
    }

    // ================================================================ 参数

    private static OrderAction parseAction(String code) {
        for (OrderAction action : OrderAction.values()) {
            if (action.getCode().equals(code)) {
                return action;
            }
        }
        // 不在 13 码闭集 → 参数类 400（**不是** 4101）
        throw new BadRequestException("action 不在 13 码闭集内：" + code);
    }

    private static void requirePermission(AuthPrincipal principal, String permission) {
        if (principal == null || principal.perms() == null || !principal.perms().contains(permission)) {
            throw new ForbiddenException("缺少权限：" + permission);
        }
    }

    /**
     * 每个动作的 `payload` 字段白名单（`endpoints-order.md §12` 的 payload 列）。
     * 出现未声明字段（含 `inspectionFee`、`reason`（NFF_CLOSE）、`targetStatus`）→ 400。
     */
    private static Set<String> payloadAllowed(OrderAction action) {
        return switch (action) {
            case START_DIAGNOSIS -> Set.of();
            case SUBMIT_DIAGNOSIS -> Set.of("diagnosisRevisionId");
            case CONFIRM_QUOTE -> Set.of("quoteVersionId", "snapshotHash", "approvalId");
            case COMPLETE_REPAIR -> Set.of("repairNote");
            case PASS_QC -> Set.of("qcCheckId");
            case DELIVER -> Set.of("receiverName", "receiverPhone", "signatureAttachmentId", "paidAmount");
            case QC_RETURN -> Set.of("qcCheckId", "reason");
            case REQUEST_MORE_DIAGNOSIS -> Set.of("reason");
            case ROLLBACK_STEP -> Set.of("reason", "secondConfirm");
            case NFF_CLOSE -> Set.of("diagnosisRevisionId", "approvalId");
            case REFUSE_REPAIR -> Set.of("reason", "cancelReasonCode");
            case CANCEL_EARLY -> Set.of("reason", "cancelReasonCode", "secondConfirm");
            case CANCEL_DIAGNOSING -> Set.of("reason", "cancelReasonCode");
        };
    }

    /** 读库内当前 `repair_order.version`（0 行更新的错误信封要带它）。 */
    private int currentVersionOf(Long orderId) {
        RepairOrder now = repairOrderMapper.findById(orderId);
        return now == null || now.version == null ? 0 : now.version;
    }

    private static String reasonOf(Ctx ctx) {
        String reason = ctx.reason;
        if (reason == null) {
            return null;
        }
        return reason.length() <= REASON_MAX ? reason : reason.substring(0, REASON_MAX);
    }

    // ================================================================ 业务规则

    private void applyRules(Ctx ctx, AuthPrincipal principal) {
        switch (ctx.action) {
            case START_DIAGNOSIS -> startDiagnosis(ctx);
            case SUBMIT_DIAGNOSIS -> submitDiagnosis(ctx);
            case CONFIRM_QUOTE -> confirmQuote(ctx);
            case COMPLETE_REPAIR -> completeRepair(ctx);
            case PASS_QC -> passQc(ctx);
            case DELIVER -> deliver(ctx);
            case QC_RETURN -> qcReturn(ctx);
            case REQUEST_MORE_DIAGNOSIS -> requestMoreDiagnosis(ctx);
            case ROLLBACK_STEP -> rollbackStep(ctx);
            case NFF_CLOSE -> nffClose(ctx);
            case REFUSE_REPAIR -> refuseRepair(ctx);
            case CANCEL_EARLY -> cancelEarly(ctx);
            case CANCEL_DIAGNOSING -> cancelDiagnosing(ctx);
        }
    }

    private void startDiagnosis(Ctx ctx) {
        Device device = deviceMapper.findActiveById(ctx.order.deviceId);
        if (device == null || device.sn == null || device.sn.isBlank()) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "设备序列号缺失，无法开始诊断");
        }
    }

    private void submitDiagnosis(Ctx ctx) {
        Long revisionId = JsonBody.longOrNull(ctx.payload, "diagnosisRevisionId");
        if (revisionId == null) {
            throw new BadRequestException("payload.diagnosisRevisionId 必填");
        }
        DiagnosisRevision revision = diagnosisRevisionMapper.findById(revisionId);
        if (revision == null || !ctx.order.id.equals(revision.orderId)) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "诊断版本不存在或不属于本单");
        }
        // 保修未定不得进 S40（`§12` 第 2 行）；**不要求报价已就绪**（`C-30`）
        if (ctx.order.warrantyStatus == null || ctx.order.warrantyStatus == 0) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                    "保修状态仍为 PENDING，请先做保修评估 + 人工裁决");
        }
    }

    private void confirmQuote(Ctx ctx) {
        Long versionId = JsonBody.longOrNull(ctx.payload, "quoteVersionId");
        String snapshotHash = JsonBody.str(ctx.payload, "snapshotHash");
        if (versionId == null || snapshotHash == null) {
            throw new BadRequestException("payload.quoteVersionId 与 payload.snapshotHash 必填");
        }
        if (ctx.order.warrantyStatus == null || ctx.order.warrantyStatus == 0) {
            // `07 §3.6` #8：保修未定不得开工
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "保修状态仍为 PENDING，不能确认报价开工");
        }
        if (ctx.order.quoteStatus == null || ctx.order.quoteStatus != 2) {
            throw new BusinessException(ApiCode.QUOTE_INVALID, "当前报价不是 SENT 状态，不能确认");
        }
        QuoteVersion version = quoteVersionMapper.findById(versionId);
        if (version == null || !ctx.order.id.equals(version.orderId)) {
            throw new BusinessException(ApiCode.QUOTE_INVALID, "报价版本不存在或不属于本单");
        }
        if (version.status == null || version.status != 2) {
            throw new BusinessException(ApiCode.QUOTE_INVALID, "报价版本不是 SENT 状态，不能确认");
        }
        // 防篡改：库内 hash 必须可由 snapshot_json 复算，且与客户端提交的一致
        String recomputed = QuoteSnapshotHasher.hashOf(version.snapshotJson);
        if (!recomputed.equals(version.snapshotHash) || !recomputed.equals(snapshotHash)) {
            throw new BusinessException(ApiCode.QUOTE_INVALID, "报价快照哈希不一致，报价可能已被篡改");
        }
        // 折扣超阈值必须有已通过的折扣审批（biz_type=2, biz_id=报价版本）
        if (exceedsDiscountThreshold(version) && approvalRecordMapper.countApproved(2, version.id) == 0) {
            throw new BusinessException(ApiCode.APPROVAL_REQUIRED, "折扣超过阈值且缺少审批，不能确认");
        }
        // 单条 UPDATE 同写三列（status + confirmed_by + confirmed_at），否则 ck_qv_confirmed → 3819
        int confirmed = quoteVersionMapper.confirmOneShot(version.id, AuditActor.current());
        if (confirmed != 1) {
            throw new BusinessException(ApiCode.QUOTE_INVALID, "报价已被其它操作改变，确认失败");
        }
        ctx.update.quoteStatus = 3;
        ctx.update.setQuotePointer = version.id;
        ctx.effects.put("quoteVersionId", version.id);
    }

    private static boolean exceedsDiscountThreshold(QuoteVersion version) {
        BigDecimal pct = version.discountPct == null ? BigDecimal.ZERO : version.discountPct;
        BigDecimal amount = version.discountAmount == null ? BigDecimal.ZERO : version.discountAmount;
        return pct.compareTo(DISCOUNT_PCT_THRESHOLD) > 0 || amount.compareTo(DISCOUNT_AMOUNT_THRESHOLD) > 0;
    }

    private void completeRepair(Ctx ctx) {
        String repairNote = JsonBody.optionalStr(ctx.payload, "repairNote", 1000);
        // 未结预留 = 0，判据是台账聚合（part_usage.reserved_qty 是累计值，不得当判据）
        if (partLedgerMapper.findOutstanding(ctx.order.id).isEmpty() == false) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "存在未结的配件预留，请先消耗或释放");
        }
        ctx.update.repairNote = repairNote;
    }

    private void passQc(Ctx ctx) {
        Long qcCheckId = JsonBody.longOrNull(ctx.payload, "qcCheckId");
        if (qcCheckId == null) {
            throw new BadRequestException("payload.qcCheckId 必填");
        }
        QcRoundRow round = qcCheckMapper.findLatestRound(ctx.order.id, qcCheckId);
        if (round == null) {
            // 本轮无质检轮次 → 4103（不是 500）
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "本单没有质检轮次，不能通过质检");
        }
        if (round.result == null || round.result != 1) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "指定轮次未判定为通过，不能 PASS_QC");
        }
        if (qcCheckMapper.countPendingItems(qcCheckId) > 0) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "存在待判定质检项，不能通过质检");
        }
    }

    private void deliver(Ctx ctx) {
        String receiverName = JsonBody.requiredStr(ctx.payload, "receiverName", 64);
        String receiverPhone = JsonBody.requiredStr(ctx.payload, "receiverPhone", 20);
        Long signatureAttachmentId = JsonBody.longOrNull(ctx.payload, "signatureAttachmentId");
        BigDecimal paidAmount = JsonBody.decimalOrNull(ctx.payload, "paidAmount");
        if (signatureAttachmentId == null) {
            throw new BadRequestException("payload.signatureAttachmentId 必填");
        }
        if (paidAmount == null) {
            throw new BadRequestException("payload.paidAmount 必填");
        }
        BigDecimal receivable = orderService.receivableOf(ctx.order);
        if (paidAmount.compareTo(receivable) < 0) {
            // 200 + 4103 + data.receivableAmount（供前端提示补收金额）
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "实收金额小于应收，不能交付",
                    Map.of("receivableAmount", AmountCalculator.money(receivable)));
        }
        if (attachmentMapper.countSignature(ctx.order.id, signatureAttachmentId) == 0) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "签名附件未绑定本单");
        }
        // ck_ro_delivered / ck_ro_warranty_end：一条 UPDATE 写完 8 列（含 warranty_*）
        ctx.update.delivered = true;
        ctx.update.receiverName = receiverName;
        ctx.update.receiverPhone = receiverPhone;
        ctx.update.signatureAttachmentId = signatureAttachmentId;
        ctx.update.paidAmount = paidAmount.setScale(2, java.math.RoundingMode.HALF_UP);
        // 质保期是**服务端常量**（首版假设 3 个月，无政策表），客户端任何入口都不得提供
        LocalDateTime deliveredAt = LocalDateTime.now();
        ctx.update.warrantyMonths = WarrantyPeriodCalculator.REPAIR_WARRANTY_MONTHS;
        ctx.update.warrantyEndAt = WarrantyPeriodCalculator.endOfWarranty(deliveredAt.toLocalDate());
        // 交付应生成 1 个报告草稿（D-I7、`api-spec §9 B6 ⑥`）—— 归 `T-P212`，本段实现
        createDeliveryReportDraft(ctx, deliveredAt);
    }

    /**
     * `DELIVER` 的报告草稿副作用（`T-P212` 提供能力，`T-P206` 接线）。
     *
     * <p>契约要求交付后同事务生成 1 个 `report_version(DRAFT)`（`api-spec §9` B6 ⑥、`§10 ⑧`"报告草稿 INSERT 同事务"）。三条实现要点：
     * <ol>
     *   <li>**复用优先**：本单已有未签发草稿 → 复用不新建（同一订单最多 1 个草稿，`§2 ⑧`）；</li>
     *   <li>**交付信息由上下文传入**：此刻 `delivered_at` 还没写库（那条 UPDATE 在本方法返回后才执行），
     *       读库会拿到空值，快照就会漏掉交付块；</li>
     *   <li>**不伪造**：缺诊断/报价/质检就省略对应块，不填假数据、也不返回假的 `reportDraftId`。</li>
     * </ol>
     *
     * @param ctx         动作上下文
     * @param deliveredAt 本次交付时间（与 UPDATE 写的 `delivered_at` 同一时刻来源）
     */
    private void createDeliveryReportDraft(Ctx ctx, LocalDateTime deliveredAt) {
        ReportSnapshotBuilder.DeliveryInput delivery = new ReportSnapshotBuilder.DeliveryInput(
                deliveredAt, ctx.update.receiverName, ctx.update.paidAmount,
                ctx.update.warrantyMonths, ctx.update.warrantyEndAt);
        Long reportDraftId = reportService.createDeliveryDraft(ctx.order, delivery, AuditActor.current());
        // 指针回写与状态列同一条 UPDATE（条件更新失败 → 409/4106，不会出现"草稿存在但订单指不到"）
        ctx.update.setReportPointer = reportDraftId;
        ctx.effects.put("reportDraftId", reportDraftId);
    }

    private void qcReturn(Ctx ctx) {
        Long qcCheckId = JsonBody.longOrNull(ctx.payload, "qcCheckId");
        ctx.reason = JsonBody.requiredStr(ctx.payload, "reason", REASON_MAX);
        if (qcCheckId == null) {
            throw new BadRequestException("payload.qcCheckId 必填");
        }
        QcRoundRow round = qcCheckMapper.findLatestRound(ctx.order.id, qcCheckId);
        if (round == null) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "本单没有质检轮次，不能退回");
        }
        if (qcCheckMapper.countFailedItems(qcCheckId) < 1) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "该轮次没有不合格项，不能退回");
        }
    }

    private void requestMoreDiagnosis(Ctx ctx) {
        ctx.reason = JsonBody.requiredStr(ctx.payload, "reason", REASON_MAX);
        if (ctx.order.quoteStatus != null && ctx.order.quoteStatus == 3) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "报价已确认，不能要求补充诊断");
        }
    }

    private void rollbackStep(Ctx ctx) {
        ctx.reason = JsonBody.requiredStr(ctx.payload, "reason", REASON_MAX);
        boolean secondConfirm = JsonBody.bool(ctx.payload, "secondConfirm", false);
        String actor = AuditActor.current();
        switch (ctx.from) {
            case DIAGNOSING -> {
                // B1 20→10：无副作用
            }
            case PENDING_APPROVAL -> {
                // B2 30→20：草稿报价作废（void_reason=1）+ 清指针 + 释放预留
                QuoteVersion active = quoteVersionMapper.findActive(ctx.order.id);
                boolean voided = voidQuote(active, 1);
                ctx.update.quoteStatus = 0;
                ctx.update.clearQuotePointer = true;
                ctx.effects.put("quoteVoided", voided);
                releaseReservations(ctx, ReservationReleaser.REASON_QUOTE_VOID);
            }
            case REPAIRING -> {
                // B3 40→30：已确认报价作废（void_reason=4）；已耗件时需二次确认（全仓唯一 4108）
                BigDecimal consumed = partLedgerMapper.sumConsumed(ctx.order.id);
                if (consumed != null && consumed.compareTo(BigDecimal.ZERO) > 0 && !secondConfirm) {
                    throw new BusinessException(ApiCode.SECOND_CONFIRM_REQUIRED,
                            "已消耗配件，回退需要 secondConfirm=true");
                }
                QuoteVersion confirmed = quoteVersionMapper.findLatestConfirmed(ctx.order.id);
                boolean voided = voidQuote(confirmed, 4);
                ctx.update.quoteStatus = 1;
                ctx.update.clearQuotePointer = true;
                ctx.effects.put("quoteVoided", voided);
                releaseReservations(ctx, ReservationReleaser.REASON_QUOTE_VOID);
            }
            case QC_PENDING -> {
                // B4 50→40：保留质检轮次，无副作用
            }
            case READY -> {
                // B5 60→50：本单 status=1 的报告 → 3（触发器允许 1→3）
                int voidedReports = reportVersionMapper.voidDrafts(ctx.order.id, "B5 rollback", actor);
                ctx.effects.put("reportDraftVoided", voidedReports);
            }
            default -> throw new IllegalStateException("B 组边未覆盖的状态：" + ctx.from);
        }
    }

    private void nffClose(Ctx ctx) {
        Long revisionId = JsonBody.longOrNull(ctx.payload, "diagnosisRevisionId");
        Long approvalId = JsonBody.longOrNull(ctx.payload, "approvalId");
        if (revisionId == null || approvalId == null) {
            throw new BadRequestException("payload.diagnosisRevisionId 与 payload.approvalId 必填");
        }
        Long currentRevisionId = ctx.order.currentDiagnosisRevisionId;
        if (currentRevisionId == null || !currentRevisionId.equals(revisionId)) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "指定的诊断版本不是当前生效版本");
        }
        DiagnosisRevision revision = diagnosisRevisionMapper.findById(revisionId);
        if (revision == null) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "诊断版本不存在");
        }
        // N2 当前诊断 result=2
        if (revision.result == null || revision.result != 2) {
            throw new BusinessException(ApiCode.NFF_PRECONDITION, "当前诊断结论不是 NFF");
        }
        // N3 证据 ≥ 1（只在已改绑到本版 revision.id 后才计入）
        if (attachmentMapper.countEvidence(revisionId) < 1) {
            throw new BusinessException(ApiCode.NFF_PRECONDITION, "NFF 缺少故障证据附件");
        }
        // N4 qc_required = 0
        if (revision.qcRequired == null || revision.qcRequired != 0) {
            throw new BusinessException(ApiCode.NFF_PRECONDITION, "NFF 要求 qc_required=false");
        }
        // N5 已耗件 = 0 且无未结预留
        BigDecimal consumed = partLedgerMapper.sumConsumed(ctx.order.id);
        if ((consumed != null && consumed.compareTo(BigDecimal.ZERO) > 0)
                || !partLedgerMapper.findOutstanding(ctx.order.id).isEmpty()) {
            throw new BusinessException(ApiCode.NFF_PRECONDITION, "NFF 要求本单无已耗配件且无未结预留");
        }
        // N6 报价 ∈ {未生成, 已作废}
        boolean quoteNotRequired = (ctx.order.quoteStatus != null && ctx.order.quoteStatus == 0)
                || ctx.order.currentQuoteVersionId == null;
        if (!quoteNotRequired) {
            throw new BusinessException(ApiCode.QUOTE_INVALID, "NFF 结案前必须作废报价（N6）");
        }
        // 审批：biz_type=1, biz_id=本单, decision=1
        ApprovalRecord approval = approvalRecordMapper.findById(approvalId);
        if (approval == null || approval.bizType == null || approval.bizType != 1
                || !ctx.order.id.equals(approval.bizId) || approval.decision == null || approval.decision != 1) {
            throw new BusinessException(ApiCode.APPROVAL_REQUIRED, "NFF 结案缺少有效的通过审批");
        }
        // reason 服务端合成（客户端传 reason → 已被 payload 白名单拦成 400）
        StringBuilder reason = new StringBuilder("NFF_CLOSE: ").append(revision.faultType);
        if (approval.comment != null && !approval.comment.isBlank()) {
            reason.append(" / 审批:").append(approval.comment);
        }
        // 按字符截断到 500（VARCHAR(500) 是字符语义；截断后不加省略号否则会超长）
        String composed = reason.toString();
        ctx.reason = composed.length() <= REASON_MAX ? composed : composed.substring(0, REASON_MAX);

        QuoteVersion active = quoteVersionMapper.findActive(ctx.order.id);
        boolean voided = voidQuote(active, 4);
        ctx.update.nff = 1;
        ctx.update.quoteStatus = 0;
        ctx.update.clearQuotePointer = true;
        ctx.effects.put("quoteVoided", voided);
        releaseReservations(ctx, ReservationReleaser.REASON_QUOTE_VOID);
    }

    private void refuseRepair(Ctx ctx) {
        ctx.reason = JsonBody.requiredStr(ctx.payload, "reason", REASON_MAX);
        Integer cancelReasonCode = JsonBody.intOrNull(ctx.payload, "cancelReasonCode");
        if (cancelReasonCode == null || cancelReasonCode < 1 || cancelReasonCode > 5) {
            throw new BadRequestException("payload.cancelReasonCode 必须是 1~5");
        }
        // 检测费一律写服务端常量（首版不支持减免，C-27）
        ctx.update.inspectionFee = INSPECTION_FEE;
        ctx.update.cancelReasonCode = cancelReasonCode;
        QuoteVersion active = quoteVersionMapper.findActive(ctx.order.id);
        boolean voided = voidQuote(active, 3);
        ctx.update.quoteStatus = 0;
        ctx.update.clearQuotePointer = true;
        ctx.effects.put("quoteVoided", voided);
        ctx.effects.put("inspectionFee", AmountCalculator.money(INSPECTION_FEE));
        releaseReservations(ctx, ReservationReleaser.REASON_ORDER_CANCELLED);
    }

    private void cancelEarly(Ctx ctx) {
        ctx.reason = JsonBody.requiredStr(ctx.payload, "reason", REASON_MAX);
        Integer cancelReasonCode = JsonBody.intOrNull(ctx.payload, "cancelReasonCode");
        if (cancelReasonCode == null || cancelReasonCode < 1 || cancelReasonCode > 5) {
            throw new BadRequestException("payload.cancelReasonCode 必须是 1~5");
        }
        // E3 要求二次确认（`07 E3`）；缺 secondConfirm=true → 400
        if (!JsonBody.bool(ctx.payload, "secondConfirm", false)) {
            throw new BadRequestException("CANCEL_EARLY 要求 payload.secondConfirm=true");
        }
        ctx.update.cancelReasonCode = cancelReasonCode;
    }

    private void cancelDiagnosing(Ctx ctx) {
        ctx.reason = JsonBody.requiredStr(ctx.payload, "reason", REASON_MAX);
        Integer cancelReasonCode = JsonBody.intOrNull(ctx.payload, "cancelReasonCode");
        if (cancelReasonCode == null || cancelReasonCode < 1 || cancelReasonCode > 5) {
            throw new BadRequestException("payload.cancelReasonCode 必须是 1~5");
        }
        ctx.update.cancelReasonCode = cancelReasonCode;
        QuoteVersion active = quoteVersionMapper.findActive(ctx.order.id);
        boolean voided = voidQuote(active, 3);
        ctx.update.quoteStatus = 0;
        ctx.update.clearQuotePointer = true;
        ctx.effects.put("quoteVoided", voided);
        releaseReservations(ctx, ReservationReleaser.REASON_ORDER_CANCELLED);
    }

    /**
     * 作废一张未确认/已确认的报价（一次性条件 UPDATE）。
     *
     * @param version      目标版本（可为 null）
     * @param voidReason 1 客户拒绝 / 2 诊断实质变更 / 3 订单取消 / 4 人工作废 / 5 被新版本取代
     * @return 是否真的作废了一行
     */
    private boolean voidQuote(QuoteVersion version, int voidReason) {
        if (version == null || version.id == null) {
            return false;
        }
        int affected = quoteVersionMapper.voidOneShot(version.id, voidReason, AuditActor.current());
        return affected == 1;
    }

    private void releaseReservations(Ctx ctx, int reasonCode) {
        Long branchId = ctx.order.branchId == null ? 1L : ctx.order.branchId;
        List<Long> released = reservationReleaser.releaseAll(ctx.order.id, branchId, reasonCode,
                ctx.requestId);
        if (!released.isEmpty()) {
            ctx.effects.put("releasedParts", released);
        }
    }

}
