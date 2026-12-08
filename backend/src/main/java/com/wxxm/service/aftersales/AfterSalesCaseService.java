package com.wxxm.service.aftersales;

import com.wxxm.common.ApiCode;
import com.wxxm.common.JsonBody;
import com.wxxm.common.PageQuery;
import com.wxxm.common.RequestIds;
import com.wxxm.common.TimeFormats;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.domain.aftersales.CaseAction;
import com.wxxm.domain.aftersales.CaseStateMachine;
import com.wxxm.domain.aftersales.CaseStatus;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.entity.AfterSalesCase;
import com.wxxm.entity.ApprovalRecord;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.AfterSalesCaseMapper;
import com.wxxm.mapper.ApprovalRecordMapper;
import com.wxxm.mapper.AttachmentMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.approval.ApprovalService;
import com.wxxm.service.order.DeviceOrderGuard;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.service.order.OrderActionGuard;
import com.wxxm.service.order.OrderNoGenerator;
import com.wxxm.service.order.OrderStatusLogWriter;
import com.wxxm.vo.CaseActionVO;
import com.wxxm.vo.CaseCreatedVO;
import com.wxxm.vo.CaseListItem;
import com.wxxm.vo.CaseView;
import com.wxxm.vo.PageResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 售后事件（`T-P211`；契约 `docs/api/endpoints-qc-report.md §6~§8`）。
 *
 * <p><b>五条不可协商的纪律（改代码前先读）</b>：
 * <ol>
 *   <li>**原单零写入**（`A-I1`）：本类只**读** `repair_order`，没有一行 `UPDATE repair_order`。
 *       售后全流程结束后原单的 `updated_at` / `version` / `status` 必须逐列不变 —— 这是可被测试证明的
 *       不变量，不是口头承诺；</li>
 *   <li>**不写原单流水**：`event_type=5` P2 不由任何端点产生（`11 §2.4 ③`）。唯一写流水的是
 *       `REWORK` 的 `CLOSE` 派生的**新单**（`event_type=1` + `action='CASE_REWORK_CREATE'`）；</li>
 *   <li>**状态变更只有一条路径**：`UPDATE ... WHERE id=? AND status=?`，0 行 → `4402`。
 *       禁止"先查后改"，否则两个并发 `CLOSE` 会写出两条关闭事实；</li>
 *   <li>**敏感结论不由模型决定**：退款金额上限、是否需要退款审批、返修派生都走确定性代码
 *       （`AGENTS §7.3`）；本类不含任何模型调用；</li>
 *   <li>**审批只是凭据**：`REFUND` 的 `CLOSE` 校验"存在 `(biz_type=3, biz_id=case.id, decision=1)`"这一事实
 *       （`4107`），不在本类重复鉴权审批人 —— 审批人权限在 `ApprovalService` 的端点闸门处校验并留痕。</li>
 * </ol>
 *
 * <p><b>已知边界（如实记录，不得宣称已解决）</b>：
 * <ul>
 *   <li>`approval_record` **无唯一键**（`V9-1`），"同一事件只允许一条通过"由 `ApprovalService` 的先查后插
 *       保证，DB 不拦并发双批；</li>
 *   <li>幂等回放只校验"记录属于当前主体"（`OrderActionGuard`），**不等于**重跑一次数据范围授权检查
 *       —— 若主体在同一会话内被调离网点，回放仍会返回首次响应（`R-回放范围`，归 `T-P215` 复核）；</li>
 *   <li>列表数据范围落在**原单网点**（`join repair_order`）：售后事件自身没有网点列。`CS` 本网点、
 *       `FIN` 全网点只读、`MGR`/`ADMIN` 全网点 —— 与 `OrderAccessGuard` 同口径。
 *       契约 §8 ⑤ 写的"`CS`/`FIN` 全网点只读"与 `CS` 持有 `after_sales:create/handle` 自相矛盾，
 *       按 `OrderAccessGuard` 的统一口径实现并登记差异（`T-P211` 报告）。</li>
 * </ul>
 */
@Service
public class AfterSalesCaseService {

    private static final Logger log = LoggerFactory.getLogger(AfterSalesCaseService.class);

    /** 1 返修（`CLOSE` 派生新单）。 */
    public static final int TYPE_REWORK = 1;
    /** 2 退款（`refundAmount` 必填 + `finance:refund` + 审批）。 */
    public static final int TYPE_REFUND = 2;
    /** 3 投诉。 */
    public static final int TYPE_COMPLAINT = 3;
    /** 4 质保争议。 */
    public static final int TYPE_DISPUTE = 4;

    /** 创建请求允许字段；`status`/`activeCase`/`newOrderId`/`approvalId`/`caseNo` 不在其中 → `400`。 */
    private static final Set<String> CREATE_ALLOWED = Set.of(
            "orderId", "type", "reason", "refundAmount", "attachmentIds", "requestId");
    /** 动作请求允许字段；`status`/`targetStatus`/`newOrderId`/`orderId` 不在其中 → `400`。 */
    private static final Set<String> ACTION_ALLOWED = Set.of(
            "action", "reason", "closeNote", "approvalId", "requestId");

    /** 附件上限（与建单/质检一致）。 */
    private static final int MAX_ATTACHMENTS = 9;

    private final AfterSalesCaseMapper caseMapper;
    private final RepairOrderMapper repairOrderMapper;
    private final ApprovalRecordMapper approvalRecordMapper;
    private final AttachmentMapper attachmentMapper;
    private final OrderNoGenerator orderNoGenerator;
    private final OrderActionGuard actionGuard;
    private final OrderAccessGuard accessGuard;
    private final DeviceOrderGuard deviceOrderGuard;
    private final OrderStatusLogWriter logWriter;

    public AfterSalesCaseService(AfterSalesCaseMapper caseMapper,
                                 RepairOrderMapper repairOrderMapper,
                                 ApprovalRecordMapper approvalRecordMapper,
                                 AttachmentMapper attachmentMapper,
                                 OrderNoGenerator orderNoGenerator,
                                 OrderActionGuard actionGuard,
                                 OrderAccessGuard accessGuard,
                                 DeviceOrderGuard deviceOrderGuard,
                                 OrderStatusLogWriter logWriter) {
        this.caseMapper = caseMapper;
        this.repairOrderMapper = repairOrderMapper;
        this.approvalRecordMapper = approvalRecordMapper;
        this.attachmentMapper = attachmentMapper;
        this.orderNoGenerator = orderNoGenerator;
        this.actionGuard = actionGuard;
        this.accessGuard = accessGuard;
        this.deviceOrderGuard = deviceOrderGuard;
        this.logWriter = logWriter;
    }

    // ================================================================ 创建

    /**
     * 创建售后事件（`POST /api/after-sales-cases`）。
     *
     * <p>校验顺序（与 `ADR-0052` 的既有口径一致：先 404 → 数据范围 → 参数 → 业务前置）：
     * 幂等 → 体字段白名单 → `requestId` → 原单 404 → 数据范围 403 → 类型/金额参数 →
     * 原单状态 `4103` → 活跃唯一 `4402` → 落库。
     *
     * @param rawBody   原始请求体（幂等 `request_hash` 基于原文）
     * @param idemKey   `Idempotency-Key`（必填）
     * @param principal 已认证主体
     * @return {@link CaseCreatedVO}，或幂等回放的首次响应
     */
    @Transactional
    public Object create(String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_CASE_CREATE, idemKey,
                "POST", "/api/after-sales-cases", rawBody, "after_sales_case");

        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, CREATE_ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));

        Long orderId = JsonBody.longOrNull(root, "orderId");
        if (orderId == null) {
            throw new BadRequestException("orderId 必填");
        }
        int type = parseType(JsonBody.str(root, "type"));
        String reason = JsonBody.requiredStr(root, "reason", 500);
        List<Long> attachmentIds = readAttachmentIds(root);

        // ② 资源存在 + 数据范围（跨网点 403；客户主体 403）
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);

        // ③ 类型相关的金额校验（先参数、后业务前置）
        BigDecimal refundAmount = validateAmount(root, type, order);

        // ④ 权限：REFUND 另需 finance:refund（缺 → 真实 403，不是 200+code）
        if (type == TYPE_REFUND) {
            requirePermission(principal, "finance:refund", "创建退款事件");
        }

        if (ticket.replay()) {
            return ticket.replayData();
        }

        // ⑤ 原单必须已交付/已取消（售后只在终态单上开）
        requireTerminalOrder(order);

        // ⑥ 同单同类型活跃唯一（预检 + 唯一键双保险）
        if (caseMapper.countActive(orderId, type) > 0) {
            throw new BusinessException(ApiCode.AFTER_SALES_STATE,
                    "该工单已有同类型的活跃售后事件，请先关闭原事件再新建");
        }

        String actor = AuditActor.current();
        AfterSalesCase row = new AfterSalesCase();
        row.caseNo = orderNoGenerator.nextCaseNo(actor);
        row.orderId = orderId;
        row.type = type;
        row.status = CaseStatus.OPEN.getCode();
        row.reason = reason;
        row.refundAmount = refundAmount;
        row.openedAt = LocalDateTime.now();
        row.createdBy = actor;
        insertWithActiveGuard(row, orderId, type);

        bindAttachments(attachmentIds, row.id);

        log.info("after-sales case opened caseId={} caseNo={} orderId={} type={} refundAmount={} requestId={}",
                row.id, row.caseNo, orderId, type, refundAmount, requestId);

        CaseCreatedVO response = new CaseCreatedVO(row.id, row.caseNo, orderId,
                typeLabel(type), typeLabelText(type),
                CaseStatus.OPEN.getLabel(), CaseStatus.OPEN.getDisplayName(),
                CaseView.amount(refundAmount), TimeFormats.iso(row.openedAt));
        actionGuard.succeed(ticket, response, "after_sales_case", row.id);
        return response;
    }

    /**
     * 插入事件；撞 `uk_asc_active`（`1062`）→ `4402`。
     *
     * <p>为什么不是 `409`：`uk_asc_active` 表达的是**业务状态**（同单同类型已有活跃事件），
     * 不是"请求并发冲突"，重试也不会成功（`ADR-0044 ①` / 契约 §6 ⑨）。
     *
     * <p><b>为什么不在 `1062` 之后回查 {@code countActive} 再判断</b>（`T-P204` 踩过的同一坑）：
     * 本方法运行在 REPEATABLE READ 事务里，事务快照在请求进入时就已建立，
     * **看不到并发方刚刚提交的行** —— 回查会得到 0，于是把业务冲突翻成 500。
     * 正确做法是直接读驱动给出的约束名：唯一键就是"活跃事件已存在"的权威判据。
     *
     * @param row     事件
     * @param orderId 原单 id（错误消息用）
     * @param type    类型（错误消息用）
     */
    private void insertWithActiveGuard(AfterSalesCase row, Long orderId, int type) {
        try {
            caseMapper.insert(row);
        } catch (DataIntegrityViolationException conflict) {
            if (violatesActiveCaseKey(conflict)) {
                throw new BusinessException(ApiCode.AFTER_SALES_STATE,
                        "该工单已有同类型的活跃售后事件（并发创建被拒绝）", activeCaseData(orderId, type));
            }
            throw conflict;
        }
    }

    /** 驱动异常链里是否点名 `uk_asc_active`（MySQL 1062 消息格式：`Duplicate entry ... for key '...uk_asc_active'`）。 */
    private static boolean violatesActiveCaseKey(DataIntegrityViolationException conflict) {
        Throwable cause = conflict.getMostSpecificCause();
        String message = cause == null ? null : cause.getMessage();
        return message != null && message.contains("uk_asc_active");
    }

    /** `4402` 的 `data`：并发冲突时也给出可判别的上下文（不新增错误码）。 */
    private static Map<String, Object> activeCaseData(Long orderId, int type) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", orderId);
        data.put("type", typeLabel(type));
        data.put("reason", "ACTIVE_CASE_EXISTS");
        return data;
    }

    /**
     * 金额校验（契约 §6 ⑤）。
     *
     * <p>三条规则各自对应一个不同的失败语义，**不得合并**：
     * <ul>
     *   <li>`REFUND` 缺金额 / 非 `REFUND` 传金额 → `400`（对齐 `ck_asc_refund`，先拦成参数错误不让 `3819` 冒 `500`）；</li>
     *   <li>`0 < refundAmount` 不成立 → `400`（构造错误，重试无意义）；</li>
     *   <li>`paid_amount IS NULL` → `4103`；`refundAmount > paid_amount` → `4401`（业务前置/超限，补数据后可重试）。</li>
     * </ul>
     *
     * @param root  请求体
     * @param type  类型
     * @param order 原单
     * @return 退款金额（非退款恒 null）
     */
    private static BigDecimal validateAmount(JsonNode root, int type, RepairOrder order) {
        BigDecimal amount = JsonBody.decimalOrNull(root, "refundAmount");
        if (type != TYPE_REFUND) {
            if (amount != null) {
                throw new BadRequestException("非退款事件不得传 refundAmount（ck_asc_refund 要求该列为 NULL）");
            }
            return null;
        }
        if (amount == null) {
            throw new BadRequestException("type=REFUND 时 refundAmount 必填");
        }
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BadRequestException("refundAmount 必须大于 0");
        }
        BigDecimal paid = order.paidAmount;
        if (paid == null) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                    "原单没有实收金额（paid_amount 为空），无法创建退款事件");
        }
        if (amount.compareTo(paid) > 0) {
            throw new BusinessException(ApiCode.REFUND_EXCEEDS,
                    "退款金额 " + amount.toPlainString() + " 超过实收金额 " + paid.toPlainString(),
                    refundExceedsData(paid, amount));
        }
        return amount;
    }

    /** `4401` 的 `data`：给出上限与请求额，便于前端直接提示（不新增错误码）。 */
    private static Map<String, Object> refundExceedsData(BigDecimal paid, BigDecimal requested) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("paidAmount", CaseView.amount(paid));
        data.put("refundAmount", CaseView.amount(requested));
        return data;
    }

    // ================================================================ 动作

    /**
     * 售后事件流转（`POST /api/after-sales-cases/{id}/actions`）。
     *
     * <p>判定顺序：幂等 → 体白名单 → 事件 404 → 数据范围 403 → 终态 `4402` → 边合法 `4402` →
     * 动作必填字段 `400` → 类型相关权限 403 → 退款审批 `4107` → 条件更新（0 行 `4402`）。
     *
     * @param caseId    事件 id
     * @param rawBody   原始请求体
     * @param idemKey   `Idempotency-Key`（必填）
     * @param principal 已认证主体
     * @return {@link CaseActionVO}，或幂等回放的首次响应
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Object act(Long caseId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_CASE_ACTION, idemKey,
                "POST", "/api/after-sales-cases/" + caseId + "/actions", rawBody, "after_sales_case");

        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, ACTION_ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));
        CaseAction action = parseAction(JsonBody.str(root, "action"));
        String reason = JsonBody.optionalStr(root, "reason", 500);
        String closeNote = JsonBody.optionalStr(root, "closeNote", 500);
        Long approvalId = JsonBody.longOrNull(root, "approvalId");

        // ② 404 + 数据范围（事件没有网点列 → 落到原单）
        AfterSalesCase current = requireCase(caseId);
        RepairOrder original = accessGuard.requireExisting(current.orderId);
        accessGuard.requireWrite(original, principal);

        if (ticket.replay()) {
            requireClosePermission(action, current.type, principal);
            return ticket.replayData();
        }

        // ③ 终态：任何动作一律 4402（DB 触发器同时冻结，两道防线）
        CaseStatus from = CaseStatus.of(current.status);
        if (from.isTerminal()) {
            throw new BusinessException(ApiCode.AFTER_SALES_STATE,
                    "售后事件已" + from.getDisplayName() + "，不能再执行任何动作", allowedActionsData(from));
        }

        // ④ 边表：非法迁移 = 售后状态不允许（售后事件不是订单迁移入口，ADR-0052 不收窄此处）
        Optional<CaseStatus> resolved = CaseStateMachine.resolve(action, from);
        if (resolved.isEmpty()) {
            throw new BusinessException(ApiCode.AFTER_SALES_STATE,
                    "当前状态 " + from.getLabel() + " 不允许动作 " + action.getCode(),
                    allowedActionsData(from));
        }
        CaseStatus to = resolved.get();

        // ⑤ 动作必填字段
        if (action.isReasonRequired() && reason == null) {
            throw new BadRequestException("REJECT 必须提供 reason（1~500）");
        }
        if (action.isCloseNoteRequired() && closeNote == null) {
            throw new BadRequestException("CLOSE 必须提供 closeNote（1~500）");
        }
        if (approvalId != null && !(action == CaseAction.CLOSE && current.type == TYPE_REFUND)) {
            throw new BadRequestException("approvalId 只用于 REFUND 事件的 CLOSE");
        }

        // ⑥ 类型相关的额外权限与前置
        requireClosePermission(action, current.type, principal);
        if (action == CaseAction.CLOSE && current.type == TYPE_REFUND) {
            requireRefundApproval(caseId, approvalId);
        }
        Long newOrderId = null;
        if (action == CaseAction.CLOSE && current.type == TYPE_REWORK) {
            deviceOrderGuard.requireNoActiveOrder(original.deviceId, principal);
            // 新单必须先 INSERT 拿到 id：终态后触发器禁止再改本行，new_order_id 只能一次写全
            newOrderId = createReworkOrder(current, original, requestId);
        }

        String actor = AuditActor.current();
        int affected = caseMapper.applyAction(caseId, from.getCode(), to.getCode(),
                action == CaseAction.CLOSE ? closeNote : null,
                approvalId, newOrderId, actor);
        if (affected != 1) {
            // 并发：另一个请求已把状态改走。整个事务回滚（含上面派生的新单），不留下孤儿单
            throw new BusinessException(ApiCode.AFTER_SALES_STATE,
                    "售后事件状态已被其它请求改变，请刷新后重试");
        }

        log.info("after-sales case action caseId={} action={} from={} to={} newOrderId={} approvalId={} "
                        + "rejectedReason={} requestId={}",
                caseId, action.getCode(), from.getLabel(), to.getLabel(), newOrderId, approvalId,
                action == CaseAction.REJECT ? reason : null, requestId);

        AfterSalesCase stored = caseMapper.findEntityById(caseId);
        CaseActionVO response = new CaseActionVO(caseId, to.getLabel(), to.getDisplayName(),
                stored == null ? null : TimeFormats.iso(stored.closedAt),
                newOrderId, approvalId, CaseStateMachine.allowedActionCodes(to));
        actionGuard.succeed(ticket, response, "after_sales_case", caseId);
        return response;
    }

    /**
     * `REWORK` 的 `CLOSE` 派生新单（契约 §7 ⑤）。
     *
     * <p>新单：`status=10`、`related_order_id=原单`、`source_case_id=本事件`、同 `customer_id`/`device_id`/
     * `branch_id`、新 `order_no`；`fault_desc` 取事件的 `reason`（返修原因即送修故障描述）。
     * 首条流水 `event_type=1` + `action='CASE_REWORK_CREATE'`（`§7 ⑫`）。
     *
     * <p>**只新建、不改原单**（`A-I1`）：这里没有一行 `UPDATE repair_order`。
     *
     * @param current   事件（`id`/`orderId`/`reason` 已读）
     * @param original  原单（只读来源：客户/设备/网点）
     * @param requestId 请求体 `requestId`（写新单流水）
     * @return 新单 id
     */
    private Long createReworkOrder(AfterSalesCase current, RepairOrder original, String requestId) {
        String actor = AuditActor.current();
        RepairOrder derived = new RepairOrder();
        derived.orderNo = orderNoGenerator.nextOrderNo(actor);
        derived.customerId = original.customerId;
        derived.deviceId = original.deviceId;
        derived.branchId = original.branchId;
        derived.status = OrderStatus.RECEIVED.getCode();
        // 返修原因即新单的故障描述（长度 500 < fault_desc 1000，无需截断）
        derived.faultDesc = current.reason;
        derived.warrantyStatus = 0;
        derived.quoteStatus = 0;
        derived.nff = 0;
        derived.relatedOrderId = original.id;
        derived.sourceCaseId = current.id;
        derived.version = 0;
        derived.createdBy = actor;
        repairOrderMapper.insert(derived);
        logWriter.writeCaseReworkCreated(derived.id, requestId);
        return derived.id;
    }

    /**
     * 退款关闭的审批前置（`4107`）。
     *
     * <p>校验三件事：`approvalId` 必填 → 记录存在且属于本事件 → `biz_type=3` 且 `decision=1`。
     *
     * @param caseId     事件 id
     * @param approvalId 审批 id（可能为 null）
     */
    private void requireRefundApproval(Long caseId, Long approvalId) {
        if (approvalId == null) {
            throw new BusinessException(ApiCode.APPROVAL_REQUIRED, "关闭退款事件必须提供 approvalId");
        }
        ApprovalRecord approval = approvalRecordMapper.findById(approvalId);
        if (approval == null
                || !Integer.valueOf(ApprovalService.BIZ_REFUND).equals(approval.bizType)
                || !caseId.equals(approval.bizId)) {
            throw new BusinessException(ApiCode.APPROVAL_REQUIRED,
                    "审批记录不存在，或不是本退款事件的审批（biz_type=3）");
        }
        if (!Integer.valueOf(1).equals(approval.decision)) {
            throw new BusinessException(ApiCode.APPROVAL_REQUIRED, "该审批未通过，不能据此关闭退款事件");
        }
    }

    // ================================================================ 列表

    /**
     * 售后事件分页列表（`GET /api/after-sales-cases`）。
     *
     * @param current   页码（≥1）
     * @param size      每页条数（1~100，>100 → `400`）
     * @param orderId   原单过滤（可空）
     * @param typeCsv   `type` 多值（可空；接受 `REWORK,REFUND` 或 `1,2`）
     * @param statusCsv `status` 多值（可空；接受 `OPEN,PROCESSING` 或 `1,2`）
     * @param caseNo    事件号精确（可空）
     * @param principal 已认证主体（数据范围来源）
     * @return 分页结果
     */
    public PageResult<CaseView> list(long current, long size, Long orderId, List<String> typeCsv,
                                     List<String> statusCsv, String caseNo, AuthPrincipal principal) {
        PageQuery page = PageQuery.of(current, size);
        List<Integer> types = parseTypes(typeCsv);
        List<Integer> statuses = parseStatuses(statusCsv);
        // 网点过滤：CS 本网点 / FIN 全网点只读 / MGR·ADMIN 全网点（与 OrderAccessGuard 同口径）
        Long branchId = accessGuard.listBranchFilter(null, principal);
        String normalizedCaseNo = caseNo == null || caseNo.isBlank() ? null : caseNo.trim();

        long total = caseMapper.countPage(orderId, types, statuses, normalizedCaseNo, branchId);
        List<CaseListItem> rows = total == 0
                ? List.of()
                : caseMapper.page(orderId, types, statuses, normalizedCaseNo, branchId, page.size(), page.offset());
        List<CaseView> records = new ArrayList<>(rows.size());
        for (CaseListItem row : rows) {
            records.add(toView(row, principal));
        }
        return PageResult.of(records, total, page.current(), page.size());
    }

    /**
     * 按原单查售后事件（工单详情页用；`orderId` 必填，避免无过滤全表扫）。
     *
     * @param orderId   原单 id
     * @param principal 已认证主体
     * @return 该单全部事件（新→旧）
     */
    public List<CaseView> listByOrder(Long orderId, AuthPrincipal principal) {
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireRead(order, principal);
        List<CaseListItem> rows = caseMapper.page(orderId, null, null, null, null, PageQuery.MAX_SIZE, 0);
        List<CaseView> views = new ArrayList<>(rows.size());
        for (CaseListItem row : rows) {
            views.add(toView(row, principal));
        }
        return List.copyOf(views);
    }

    private static CaseView toView(CaseListItem row, AuthPrincipal principal) {
        CaseStatus status = CaseStatus.of(row.status);
        boolean refundPermission = principal.perms().contains("finance:refund");
        boolean approved = Integer.valueOf(1).equals(row.refundApprovalDecision);
        boolean canDecide = refundPermission && row.type == TYPE_REFUND && !status.isTerminal()
                && !approved && !AuditActor.current().equals(row.createdBy);
        return new CaseView(row.caseId, row.caseNo, row.orderId,
                typeLabel(row.type), typeLabelText(row.type),
                status.getLabel(), status.getDisplayName(), row.reason,
                CaseView.amount(row.refundAmount),
                TimeFormats.iso(row.openedAt), TimeFormats.iso(row.closedAt),
                row.newOrderId, row.activeFlag != null && row.activeFlag == 1,
                refundPermission && approved ? row.refundApprovalId : null,
                row.refundApprovalDecision == null ? null : approved ? "APPROVED" : "REJECTED",
                canDecide);
    }

    // ================================================================ 辅助

    private AfterSalesCase requireCase(Long caseId) {
        AfterSalesCase row = caseMapper.lockEntityById(caseId);
        if (row == null) {
            throw new NotFoundException("售后事件不存在");
        }
        return row;
    }

    /** 原单必须已交付或已取消（否则 `4103`：售后只在终态单上开）。 */
    private static void requireTerminalOrder(RepairOrder order) {
        OrderStatus status = OrderStatus.of(order.status);
        if (!status.isTerminal()) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                    "只有已交付或已取消的工单才能开售后事件，当前状态：" + status.getDisplayName());
        }
    }

    /** 权限判定：`principal.perms()` 是令牌 claims 快照（`ADR-0048`），最坏 30 分钟延迟。 */
    private static void requireClosePermission(CaseAction action, int type, AuthPrincipal principal) {
        if (action == CaseAction.CLOSE && type == TYPE_REFUND) {
            requirePermission(principal, "finance:refund", "关闭退款事件");
        }
        if (action == CaseAction.CLOSE && type == TYPE_REWORK) {
            requirePermission(principal, "order:create", "关闭返修事件");
        }
    }

    private static void requirePermission(AuthPrincipal principal, String permission, String what) {
        if (principal == null || principal.perms() == null || !principal.perms().contains(permission)) {
            throw new ForbiddenException(what + "需要权限：" + permission);
        }
    }

    /** `4402` 的 `data`：给出当前状态允许的动作，便于前端与调用方自解释。 */
    private static Map<String, Object> allowedActionsData(CaseStatus status) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("currentStatus", status.getLabel());
        data.put("allowedActions", CaseStateMachine.allowedActionCodes(status));
        data.put("terminal", status.isTerminal());
        return data;
    }

    private static int parseType(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BadRequestException("type 必填");
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "REWORK", "1" -> TYPE_REWORK;
            case "REFUND", "2" -> TYPE_REFUND;
            case "COMPLAINT", "3" -> TYPE_COMPLAINT;
            case "DISPUTE", "4" -> TYPE_DISPUTE;
            default -> throw new BadRequestException("type 只能是 REWORK / REFUND / COMPLAINT / DISPUTE");
        };
    }

    /** 类型字符串码（`1→REWORK`…）。 */
    public static String typeLabel(Integer type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case TYPE_REWORK -> "REWORK";
            case TYPE_REFUND -> "REFUND";
            case TYPE_COMPLAINT -> "COMPLAINT";
            case TYPE_DISPUTE -> "DISPUTE";
            default -> String.valueOf(type);
        };
    }

    /** 类型中文名。 */
    public static String typeLabelText(Integer type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case TYPE_REWORK -> "返修";
            case TYPE_REFUND -> "退款";
            case TYPE_COMPLAINT -> "投诉";
            case TYPE_DISPUTE -> "质保争议";
            default -> "未知";
        };
    }

    private static CaseAction parseAction(String raw) {
        try {
            return CaseAction.parse(raw);
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException(ex.getMessage());
        }
    }

    /** `type` 多值：接受字符串码与数字码（前端两种都可能传）。 */
    private static List<Integer> parseTypes(List<String> csv) {
        if (csv == null || csv.isEmpty()) {
            return null;
        }
        List<Integer> values = new ArrayList<>();
        for (String token : csv) {
            for (String piece : token.split(",")) {
                String trimmed = piece.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                values.add(parseType(trimmed));
            }
        }
        return values.isEmpty() ? null : List.copyOf(values);
    }

    /** `status` 多值：接受字符串码与数字码。 */
    private static List<Integer> parseStatuses(List<String> csv) {
        if (csv == null || csv.isEmpty()) {
            return null;
        }
        List<Integer> values = new ArrayList<>();
        for (String token : csv) {
            for (String piece : token.split(",")) {
                String trimmed = piece.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                values.add(parseStatus(trimmed));
            }
        }
        return values.isEmpty() ? null : List.copyOf(values);
    }

    private static int parseStatus(String raw) {
        switch (raw.toUpperCase(Locale.ROOT)) {
            case "OPEN", "1":
                return CaseStatus.OPEN.getCode();
            case "PROCESSING", "2":
                return CaseStatus.PROCESSING.getCode();
            case "WAIT_CUSTOMER", "3":
                return CaseStatus.WAIT_CUSTOMER.getCode();
            case "CLOSED", "4":
                return CaseStatus.CLOSED.getCode();
            case "REJECTED", "5":
                return CaseStatus.REJECTED.getCode();
            default:
                throw new BadRequestException("status 只能是 OPEN / PROCESSING / WAIT_CUSTOMER / CLOSED / REJECTED");
        }
    }

    private static List<Long> readAttachmentIds(JsonNode root) {
        List<JsonNode> nodes = JsonBody.arrayOrEmpty(root, "attachmentIds");
        if (nodes.size() > MAX_ATTACHMENTS) {
            throw new BadRequestException("attachmentIds 最多 " + MAX_ATTACHMENTS + " 个");
        }
        List<Long> ids = new ArrayList<>(nodes.size());
        for (JsonNode node : nodes) {
            if (!node.isNumber() || !node.canConvertToExactIntegral()) {
                throw new BadRequestException("attachmentIds 的元素必须是整数 id");
            }
            ids.add(node.asLong());
        }
        return ids;
    }

    /**
     * 绑定售后附件（`biz_type=4 AND biz_id=0 AND uploaded_by=本人 → case.id`）。
     *
     * @param ids    附件 id 列表（可空）
     * @param caseId 事件 id
     * @throws ForbiddenException 行数不符（非本人 / 已被其它事件占用 / 不是售后类型）
     */
    private void bindAttachments(List<Long> ids, Long caseId) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        String uploader = AuditActor.current();
        int affected = attachmentMapper.bindCaseAttachments(ids, caseId, uploader, uploader);
        if (affected != ids.size()) {
            // 契约 §9 ⑫：绑定失败以 403 记安全日志（记 id 与 uploader，用于排查越权绑定）
            log.warn("after-sales attachment bind rejected caseId={} attachmentIds={} uploader={} affected={}",
                    caseId, ids, uploader, affected);
            throw new ForbiddenException("附件不存在、不属于当前用户或已被其它售后事件占用");
        }
    }
}
