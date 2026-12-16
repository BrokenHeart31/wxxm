package com.wxxm.service.order;

import com.wxxm.common.ApiCode;
import com.wxxm.common.JsonBody;
import com.wxxm.common.JsonSupport;
import com.wxxm.common.PageQuery;
import com.wxxm.common.PhoneMasker;
import com.wxxm.common.RequestIds;
import com.wxxm.common.TimeFormats;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.domain.order.OrderStateMachine;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.entity.ApprovalRecord;
import com.wxxm.entity.Customer;
import com.wxxm.domain.device.DeviceKind;
import com.wxxm.domain.device.DeviceModelCatalog;
import com.wxxm.entity.Device;
import com.wxxm.entity.DiagnosisRevision;
import com.wxxm.entity.OrderStatusLog;
import com.wxxm.entity.QuoteVersion;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.AfterSalesCaseMapper;
import com.wxxm.mapper.ApprovalRecordMapper;
import com.wxxm.mapper.AttachmentMapper;
import com.wxxm.mapper.CustomerMapper;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.mapper.DiagnosisRevisionMapper;
import com.wxxm.mapper.OrderFaultPartMapper;
import com.wxxm.mapper.OrderStatusLogMapper;
import com.wxxm.mapper.PartLedgerMapper;
import com.wxxm.mapper.PartUsageMapper;
import com.wxxm.mapper.QcCheckMapper;
import com.wxxm.mapper.QuoteVersionMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.mapper.ReportVersionMapper;
import com.wxxm.dto.RepairOrderUpdate;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.master.CustomerService;
import com.wxxm.service.master.DeviceService;
import com.wxxm.service.attachment.AttachmentService;
import com.wxxm.service.attachment.AttachmentVisibilityPolicy;
import com.wxxm.service.staff.StaffDirectory;
import com.wxxm.service.quote.AmountCalculator;
import com.wxxm.vo.AttachmentVO;
import com.wxxm.vo.AfterSalesCaseRow;
import com.wxxm.vo.CreateOrderResponse;
import com.wxxm.vo.DiagnosisItem;
import com.wxxm.vo.FaultPartVO;
import com.wxxm.vo.OrderCapabilityVO;
import com.wxxm.vo.OrderDetailVO;
import com.wxxm.vo.OrderListItem;
import com.wxxm.vo.OrderListRow;
import com.wxxm.vo.PageResult;
import com.wxxm.vo.PatchOrderResponse;
import com.wxxm.vo.QcRoundRow;
import com.wxxm.vo.TimelineItem;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工单主流程（`T-P202`）：建单 / 列表 / 详情 / 时间线 / `PATCH`。
 *
 * <p>契约来源：`docs/api/endpoints-order.md` §1~§5。
 *
 * <p>四条实现纪律：
 * <ol>
 *   <li>**建单是唯一无状态前置的写端点**，因此它是幂等 + 发号 + 三表落库 + 附件认领的"最厚"事务；</li>
 *   <li>**不改 `repair_order.status` 的端点不得递增 `version`**（`api-spec §6.1` 原则）；
 *       但 `PATCH` 会 `version+1`（它是本表写），冲突 → `409/4106`；</li>
 *   <li>客户手机号**只在服务内存里出现**，出网一律 {@link PhoneMasker}；</li>
 *   <li>列表排序固定 `created_at DESC, id DESC`；时间线是唯一的 `ASC` 例外。</li>
 * </ol>
 */
@Service
public class OrderService {

    /** 附件数上限（`§1 ④`）。 */
    private static final int MAX_ATTACHMENTS = 9;
    /** 派单来源 24h 窗口（`§1 ⑤`）。 */
    private static final long DERIVE_WINDOW_HOURS = 24L;

    /** 建单请求允许的字段（其余一律 400，含契约禁止字段 `orderNo`/`status`/`branchId`/`deviceId`/`orderId`/`operator`）。 */
    private static final Set<String> CREATE_ALLOWED = Set.of(
            "customerId", "customer", "device", "faultDesc", "attachmentIds",
            "sourceOrderId", "sourceCaseId", "requestId");
    private static final Set<String> CUSTOMER_ALLOWED = Set.of("name", "phone", "type");
    private static final Set<String> DEVICE_ALLOWED = Set.of(
            "brand", "model", "sn", "purchaseDate", "purchaseChannel", "warrantyMonths", "deviceKind");
    /** `PATCH` 允许的字段（客户信息字段不存在 → 传了就是 400）。 */
    private static final Set<String> PATCH_ALLOWED = Set.of(
            "expectedVersion", "faultDesc", "device", "appendAttachmentIds", "requestId");

    private final RepairOrderMapper repairOrderMapper;
    private final OrderStatusLogMapper orderStatusLogMapper;
    private final OrderStatusLogWriter logWriter;
    private final OrderNoGenerator orderNoGenerator;
    private final OrderActionGuard actionGuard;
    private final OrderAccessGuard accessGuard;
    private final DeviceOrderGuard deviceOrderGuard;
    private final CustomerService customerService;
    private final DeviceService deviceService;
    private final CustomerMapper customerMapper;
    private final AttachmentMapper attachmentMapper;
    private final DiagnosisRevisionMapper diagnosisRevisionMapper;
    private final QuoteVersionMapper quoteVersionMapper;
    private final QcCheckMapper qcCheckMapper;
    private final ReportVersionMapper reportVersionMapper;
    private final AfterSalesCaseMapper afterSalesCaseMapper;
    private final DeviceMapper deviceMapper;
    private final ApprovalRecordMapper approvalRecordMapper;
    private final AttachmentService attachmentService;
    private final StaffDirectory staffDirectory;
    private final PartLedgerMapper partLedgerMapper;
    private final PartUsageMapper partUsageMapper;
    private final OrderFaultPartMapper faultPartMapper;

    public OrderService(RepairOrderMapper repairOrderMapper,
                        OrderStatusLogMapper orderStatusLogMapper,
                        OrderStatusLogWriter logWriter,
                        OrderNoGenerator orderNoGenerator,
                        OrderActionGuard actionGuard,
                        OrderAccessGuard accessGuard,
                        DeviceOrderGuard deviceOrderGuard,
                        CustomerService customerService,
                        DeviceService deviceService,
                        CustomerMapper customerMapper,
                        AttachmentMapper attachmentMapper,
                        DiagnosisRevisionMapper diagnosisRevisionMapper,
                        QuoteVersionMapper quoteVersionMapper,
                        QcCheckMapper qcCheckMapper,
                        ReportVersionMapper reportVersionMapper,
                        AfterSalesCaseMapper afterSalesCaseMapper,
                        DeviceMapper deviceMapper,
                        ApprovalRecordMapper approvalRecordMapper,
                        AttachmentService attachmentService,
                        StaffDirectory staffDirectory,
                        PartLedgerMapper partLedgerMapper,
                        PartUsageMapper partUsageMapper,
                        OrderFaultPartMapper faultPartMapper) {
        this.repairOrderMapper = repairOrderMapper;
        this.orderStatusLogMapper = orderStatusLogMapper;
        this.logWriter = logWriter;
        this.orderNoGenerator = orderNoGenerator;
        this.actionGuard = actionGuard;
        this.accessGuard = accessGuard;
        this.deviceOrderGuard = deviceOrderGuard;
        this.customerService = customerService;
        this.deviceService = deviceService;
        this.customerMapper = customerMapper;
        this.attachmentMapper = attachmentMapper;
        this.diagnosisRevisionMapper = diagnosisRevisionMapper;
        this.quoteVersionMapper = quoteVersionMapper;
        this.qcCheckMapper = qcCheckMapper;
        this.reportVersionMapper = reportVersionMapper;
        this.afterSalesCaseMapper = afterSalesCaseMapper;
        this.deviceMapper = deviceMapper;
        this.approvalRecordMapper = approvalRecordMapper;
        this.attachmentService = attachmentService;
        this.staffDirectory = staffDirectory;
        this.partLedgerMapper = partLedgerMapper;
        this.partUsageMapper = partUsageMapper;
        this.faultPartMapper = faultPartMapper;
    }

    // ================================================================== 建单

    /**
     * 建单（`POST /api/orders`，`status=10`）。
     *
     * <p><b>事务隔离级别必须是 READ_COMMITTED（Round-4 实测修正）</b>：本方法先用一致性读
     * （`findActiveBySn` 查设备）打开快照，再用 `SELECT ... FOR UPDATE` 抢设备行锁。
     * MySQL 默认的 REPEATABLE READ 下，**加锁读不会刷新快照**，所以等锁的第二个事务拿到的
     * 仍是"抢锁之前"的旧快照——它查不到第一个事务刚提交的工单，于是两张活动单同时落库。
     * 30 轮真实双实例实测（Round-4）复现了这一点：设备行锁确实生效（两条单 `created_at`
     * 相差 20~40ms，说明串行化了），但两个请求都返回 200。
     *
     * <p>改成 READ_COMMITTED 后，每条一致性读都取最新已提交视图；互斥仍由设备行锁提供
     * （所有建单路径都会先锁同一行设备），因此不需要额外的 `FOR UPDATE`/间隙锁，
     * 也不会引入非同设备建单之间的阻塞。
     *
     * @param rawBody   原始请求体（幂等 `request_hash` 需要原文）
     * @param idemKey   `Idempotency-Key` 头
     * @param principal 已认证主体（`branch_id` 只从这里取）
     * @return {@link CreateOrderResponse}，或幂等回放时的首次响应
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Object create(String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_ORDER_CREATE, idemKey,
                "POST", "/api/orders", rawBody, "repair_order");
        if (ticket.replay()) {
            accessGuard.requireWrite(accessGuard.requireExisting(ticket.resourceId()), principal);
            return ticket.replayData();
        }
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, CREATE_ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));

        // 客户：customerId 与 customer{} 二选一
        Long customerId = JsonBody.longOrNull(root, "customerId");
        JsonNode customerNode = JsonBody.child(root, "customer");
        if (customerId != null && customerNode != null) {
            throw new BadRequestException("customerId 与 customer 只能二选一");
        }
        if (customerId == null && customerNode == null) {
            throw new BadRequestException("customerId 与 customer 必须提供其一");
        }
        Customer customer;
        if (customerId != null) {
            customer = customerService.requireActive(customerId);
        } else {
            JsonBody.rejectUnknown(customerNode, CUSTOMER_ALLOWED, "customer");
            customer = customerService.resolveOrCreate(JsonBody.str(customerNode, "name"),
                    JsonBody.str(customerNode, "phone"), JsonBody.intOrNull(customerNode, "type"));
        }

        // 设备：必填；sn 命中活跃设备则校验归属客户一致
        JsonNode deviceNode = JsonBody.child(root, "device");
        if (deviceNode == null) {
            throw new BadRequestException("device 必填");
        }
        JsonBody.rejectUnknown(deviceNode, DEVICE_ALLOWED, "device");
        Device device = deviceService.resolveOrCreate(customer.id,
                JsonBody.str(deviceNode, "brand"),
                JsonBody.str(deviceNode, "model"),
                JsonBody.str(deviceNode, "sn"),
                JsonBody.dateOrNull(deviceNode, "purchaseDate"),
                JsonBody.str(deviceNode, "purchaseChannel"),
                JsonBody.intOrNull(deviceNode, "warrantyMonths"),
                DeviceKind.parse(JsonBody.str(deviceNode, "deviceKind")));

        // 「一机一单」：同一台设备同时只能有一张未结束的工单（ADR-0090 / R115）。
        // 顺序很重要——先锁设备行，再查活动工单。反过来就是典型的 check-then-insert 竞态：
        // 两个请求都查到"没有活动工单"，然后都插入成功。
        // 锁住设备行后，第二个请求会在这一行上等第一个事务提交，再查时就能看到刚插入的单。
        deviceOrderGuard.requireNoActiveOrder(device.id, principal);

        String faultDesc = JsonBody.requiredStr(root, "faultDesc", 1000);

        // 来源互斥 + 前置
        Long sourceOrderId = JsonBody.longOrNull(root, "sourceOrderId");
        Long sourceCaseId = JsonBody.longOrNull(root, "sourceCaseId");
        if (sourceOrderId != null && sourceCaseId != null) {
            throw new BadRequestException("sourceOrderId 与 sourceCaseId 只能二选一");
        }
        if (sourceOrderId != null) {
            validateSourceOrder(sourceOrderId, customer.id);
        }
        if (sourceCaseId != null) {
            validateSourceCase(sourceCaseId, customer.id);
        }

        List<Long> attachmentIds = readAttachmentIds(root, "attachmentIds");

        // 发号 + 落库（同一事务；branch 行锁把并发发号串行化）
        String actor = AuditActor.current();
        Long branchId = principal.branchId() == null ? 1L : principal.branchId();
        RepairOrder order = new RepairOrder();
        order.orderNo = orderNoGenerator.nextOrderNo(actor);
        order.customerId = customer.id;
        order.deviceId = device.id;
        order.branchId = branchId;
        order.status = OrderStatus.RECEIVED.getCode();
        order.faultDesc = faultDesc;
        order.warrantyStatus = 0;
        order.quoteStatus = 0;
        order.nff = 0;
        order.relatedOrderId = sourceOrderId;
        order.sourceCaseId = sourceCaseId;
        order.version = 0;
        order.createdBy = actor;
        repairOrderMapper.insert(order);

        // 首条流水：event_type=1 / action=ORDER_CREATE / from_status=NULL / to_status=10
        logWriter.writeOrderCreated(order.id, requestId);

        // 附件认领：只能认领自己的暂存态（biz_id=0），影响行数≠请求数 → 403 + 整体回滚
        claimAttachments(order.id, attachmentIds, actor);

        CreateOrderResponse response = new CreateOrderResponse(order.id, order.orderNo,
                OrderStatus.RECEIVED.getLabel(), OrderStatus.RECEIVED.getDisplayName(),
                OrderStatus.RECEIVED.getCode(), order.version,
                OrderStateMachine.allowedActionCodes(OrderStatus.RECEIVED));
        actionGuard.succeed(ticket, response, "repair_order", order.id);
        return response;
    }

    private void validateSourceOrder(Long sourceOrderId, Long customerId) {
        RepairOrder source = repairOrderMapper.findById(sourceOrderId);
        if (source == null) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "来源订单不存在");
        }
        if (!Integer.valueOf(OrderStatus.CANCELLED.getCode()).equals(source.status)) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "来源订单状态不是 80 已取消，不允许派生");
        }
        if (!customerId.equals(source.customerId)) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "来源订单不属于同一客户");
        }
        LocalDateTime createdAt = source.createdAt;
        if (createdAt == null || createdAt.isBefore(LocalDateTime.now().minusHours(DERIVE_WINDOW_HOURS))) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                    "来源订单已超出 " + DERIVE_WINDOW_HOURS + " 小时派生窗口");
        }
        if (repairOrderMapper.countDerivedFrom(sourceOrderId) > 0) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "来源订单已被派生，不能重复派生");
        }
    }

    private void validateSourceCase(Long sourceCaseId, Long customerId) {
        AfterSalesCaseRow sourceCase = afterSalesCaseMapper.findById(sourceCaseId);
        if (sourceCase == null) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "来源售后事件不存在");
        }
        if (!Integer.valueOf(4).equals(sourceCase.status) || !Integer.valueOf(1).equals(sourceCase.type)) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "来源售后事件必须是已关闭的返修事件（type=1,status=4）");
        }
        RepairOrder original = repairOrderMapper.findById(sourceCase.orderId);
        if (original == null || !customerId.equals(original.customerId)) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "来源售后事件不属于同一客户");
        }
    }

    private List<Long> readAttachmentIds(JsonNode root, String field) {
        List<JsonNode> nodes = JsonBody.arrayOrEmpty(root, field);
        if (nodes.size() > MAX_ATTACHMENTS) {
            throw new BadRequestException(field + " 最多 " + MAX_ATTACHMENTS + " 个");
        }
        List<Long> ids = new ArrayList<>(nodes.size());
        for (JsonNode node : nodes) {
            if (!node.isNumber() || !node.canConvertToExactIntegral()) {
                throw new BadRequestException(field + " 的元素必须是整数 id");
            }
            ids.add(node.asLong());
        }
        return ids;
    }

    private void claimAttachments(Long orderId, List<Long> ids, String actor) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        String uploader = AuditActor.current();
        int affected = attachmentMapper.claimForOrder(ids, orderId, uploader, actor);
        if (affected != ids.size()) {
            // 非本人 / 已被他处认领 / 不是暂存态 → 403，且整单回滚（不留半个订单）
            throw new com.wxxm.common.exception.ForbiddenException("附件不存在、已被认领或不属于当前用户");
        }
    }

    // ================================================================== 列表

    /**
     * 工单分页列表（`GET /api/orders`）。
     *
     * @param current           页码（≥1）
     * @param size              每页条数（1~100）
     * @param statusCsv         `status` 多值（可空；元素可为 `10` 或 `10,20` 形态）
     * @param customerId        客户过滤（仅 `customer:read` 持有者有效；`CUSTOMER` 主体被强制覆盖）
     * @param deviceSn          设备序列号精确
     * @param orderNo           单号精确
     * @param createdFrom       创建时间下界（ISO-8601）
     * @param createdTo         创建时间上界（ISO-8601）
     * @param requestedBranchId 网点过滤（**仅 MGR/ADMIN**，其余传 → 403）
     * @param principal         已认证主体
     * @return 分页结果（手机号已脱敏）
     */
    public PageResult<OrderListItem> list(long current, long size, List<String> statusCsv, Long customerId,
                                          String deviceSn, String orderNo, String createdFrom, String createdTo,
                                          Long requestedBranchId, AuthPrincipal principal) {
        PageQuery page = PageQuery.of(current, size);
        List<Integer> statusList = parseStatuses(statusCsv);
        LocalDateTime from = parseTime(createdFrom, "createdFrom");
        LocalDateTime to = parseTime(createdTo, "createdTo");
        if (from != null && to != null && from.isAfter(to)) {
            throw new BadRequestException("createdFrom 不得晚于 createdTo");
        }
        Long effectiveCustomerId = customerId;
        Long branchFilter;
        if (principal != null && !principal.isStaff()) {
            // 小程序客户：服务端强制 customer_id = 令牌主体，忽略入参 customerId（§2 ③）
            effectiveCustomerId = principal.id();
            branchFilter = null;
        } else {
            branchFilter = accessGuard.listBranchFilter(requestedBranchId, principal);
        }
        // total 永远是真实 COUNT(*)：极端页码只让当前页为空（不谎报 total，QA115R2-D05 同源）
        long total = repairOrderMapper.countPage(statusList, effectiveCustomerId, trimToNull(deviceSn),
                trimToNull(orderNo), from, to, branchFilter);
        if (total == 0) {
            return PageResult.of(List.of(), 0L, current, size);
        }
        List<OrderListItem> records = repairOrderMapper
                .findPage(statusList, effectiveCustomerId, trimToNull(deviceSn), trimToNull(orderNo), from, to,
                        branchFilter, page.offset(), (int) size)
                .stream()
                .map(OrderService::toListItem)
                .toList();
        return PageResult.of(records, total, current, size);
    }

    private static OrderListItem toListItem(OrderListRow row) {
        OrderStatus status = OrderStatus.ofNullable(row.status);
        return new OrderListItem(row.orderId, row.orderNo,
                status == null ? 0 : status.getCode(),
                status == null ? null : status.getLabel(),
                row.customerName, PhoneMasker.mask(row.customerPhone),
                row.deviceBrand, row.deviceModel, row.deviceSn, row.branchId,
                TimeFormats.iso(row.createdAt), TimeFormats.iso(row.deliveredAt), row.warrantyStatus);
    }

    private static List<Integer> parseStatuses(List<String> statusCsv) {
        if (statusCsv == null || statusCsv.isEmpty()) {
            return null;
        }
        List<Integer> result = new ArrayList<>();
        for (String raw : statusCsv) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            for (String piece : raw.split(",")) {
                String trimmed = piece.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                try {
                    int code = Integer.parseInt(trimmed);
                    // 八态闭集（多值过滤也不能传闭集外的值）
                    OrderStatus.of(code);
                    result.add(code);
                } catch (RuntimeException ex) {
                    throw new BadRequestException("status 含非法值：" + trimmed);
                }
            }
        }
        return result.isEmpty() ? null : result;
    }

    private static LocalDateTime parseTime(String text, String field) {
        try {
            return TimeFormats.parseDateTime(text, field);
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException(ex.getMessage());
        }
    }

    // ================================================================== 详情

    /**
     * 工单聚合详情（`GET /api/orders/{id}`）。
     *
     * @param orderId   工单 id
     * @param principal 已认证主体（客户视图会裁字段）
     * @return 详情
     */
    public OrderDetailVO detail(Long orderId, AuthPrincipal principal) {
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireRead(order, principal);
        boolean customerView = principal == null || !principal.isStaff();
        // 财务最小必要投影（P1-4）：FIN 是"全网点只读"的财务报表岗，
        // 但"能读工单"不等于"能读全部维修细节"——诊断过程/质检细节/维修证据与财务无关。
        boolean financeView = !customerView && AttachmentVisibilityPolicy.isFinanceOnly(principal);

        OrderDetailVO vo = new OrderDetailVO();
        vo.orderId = order.id;
        vo.orderNo = order.orderNo;
        vo.statusCode = order.status == null ? 0 : order.status;
        OrderStatus status = OrderStatus.ofNullable(order.status);
        vo.statusLabel = status == null ? null : status.getLabel();
        vo.version = order.version == null ? 0 : order.version;
        vo.quoteStatusCode = order.quoteStatus == null ? 0 : order.quoteStatus;
        vo.nff = order.nff == null ? 0 : order.nff;
        vo.faultDesc = order.faultDesc;
        vo.inspectionFee = AmountCalculator.money(order.inspectionFee);
        vo.paidAmount = order.paidAmount == null ? null : AmountCalculator.money(order.paidAmount);
        vo.receiverName = order.receiverName;
        vo.receiverPhoneMasked = PhoneMasker.mask(order.receiverPhone);
        vo.deliveredAt = TimeFormats.iso(order.deliveredAt);
        vo.warrantyStatus = order.warrantyStatus == null ? 0 : order.warrantyStatus;
        vo.warrantyRuleCode = order.warrantyRuleCode;
        vo.warrantyMonths = order.warrantyMonths;
        vo.warrantyEndAt = TimeFormats.date(order.warrantyEndAt);
        vo.warrantyBasis = order.warrantyBasis;
        vo.allowedActions = OrderStateMachine.allowedActionCodes(status == null ? OrderStatus.RECEIVED : status);

        Customer customer = customerMapper.findEntityById(order.customerId);
        if (customer != null) {
            OrderDetailVO.CustomerView view = new OrderDetailVO.CustomerView();
            view.customerId = customer.id;
            view.name = customer.name;
            view.phoneMasked = PhoneMasker.mask(customer.phone);
            view.type = customer.type;
            vo.customer = view;
        }
        Device device = deviceMapper.findActiveById(order.deviceId);
        if (device != null) {
            OrderDetailVO.DeviceView view = new OrderDetailVO.DeviceView();
            view.deviceId = device.id;
            view.deviceKind = device.deviceKind;
            if (!customerView && principal.perms() != null && principal.perms().contains("device:read")) {
                view.structureKind = DeviceModelCatalog.structureKind(device.deviceKind, device.brand, device.model);
            }
            view.brand = device.brand;
            view.model = device.model;
            view.sn = device.sn;
            view.purchaseDate = TimeFormats.date(device.purchaseDate);
            view.purchaseChannel = device.purchaseChannel;
            view.warrantyMonths = device.warrantyMonths;
            vo.device = view;
        }

        if (!financeView && order.currentDiagnosisRevisionId != null) {
            DiagnosisRevision revision = diagnosisRevisionMapper.findById(order.currentDiagnosisRevisionId);
            if (revision != null) {
                vo.currentDiagnosis = toDiagnosisView(revision);
                if (!customerView) {
                    vo.currentDiagnosis.symptom = revision.symptom;
                    String submitter = revision.createdBy == null ? order.createdBy : revision.createdBy;
                    vo.canReviewNoFault = status == OrderStatus.PENDING_APPROVAL
                            && "NFF".equals(vo.currentDiagnosis.result)
                            && principal.perms() != null && principal.perms().contains("order:exception_close")
                            && !AuditActor.current().equals(submitter)
                            && !(principal.ptype() + ":" + principal.id()).equals(submitter);
                }
            }
        }
        QuoteVersion currentQuote = order.currentQuoteVersionId == null
                ? null : quoteVersionMapper.findById(order.currentQuoteVersionId);
        if (currentQuote != null) {
            OrderDetailVO.QuoteSummaryView summary = new OrderDetailVO.QuoteSummaryView();
            summary.versionId = currentQuote.id;
            summary.versionNo = currentQuote.versionNo;
            summary.status = quoteStatusLabel(currentQuote.status);
            summary.amountNet = AmountCalculator.money(currentQuote.amountNet);
            summary.taxAmount = AmountCalculator.money(currentQuote.taxAmount);
            summary.amountGross = AmountCalculator.money(currentQuote.amountGross);
            summary.snapshotHash = currentQuote.snapshotHash;
            summary.sentAt = TimeFormats.iso(currentQuote.sentAt);
            summary.confirmedAt = TimeFormats.iso(currentQuote.confirmedAt);
            vo.currentQuoteSummary = summary;
        }

        List<OrderDetailVO.QcRoundView> qcViews = new ArrayList<>();
        if (!financeView) {
            List<QcRoundRow> rounds = qcCheckMapper.findByOrder(order.id);
            for (QcRoundRow round : rounds) {
                OrderDetailVO.QcRoundView view = new OrderDetailVO.QcRoundView();
                view.qcCheckId = round.id == null ? 0L : round.id;
                view.roundNo = round.roundNo == null ? 0 : round.roundNo;
                view.result = round.result == null ? 0 : round.result;
                view.inspector = round.inspector;
                view.checkedAt = TimeFormats.iso(round.checkedAt);
                qcViews.add(view);
            }
        }
        vo.qcRounds = qcViews;

        vo.reports = financeView ? List.of() : reportVersionMapper.findByOrder(order.id).stream().map(row -> {
            OrderDetailVO.ReportRefView view = new OrderDetailVO.ReportRefView();
            view.reportVersionId = row.id;
            view.reportNo = row.reportNo;
            view.versionNo = row.versionNo == null ? 0 : row.versionNo;
            view.status = row.status == null ? 0 : row.status;
            view.contentHash = row.contentHash;
            return view;
        }).toList();

        vo.receivableAmount = AmountCalculator.money(receivableOf(order));

        if (customerView) {
            // 客户视图裁剪（§3 ⑩）：成本、内部说明、阻塞原因一律不下发
            vo.inspectionFee = null;
            vo.paidAmount = null;
            vo.receivableAmount = null;
            vo.blockedReason = null;
            vo.blockedSince = null;
            vo.warrantyBasis = null;
            vo.faultDesc = null;
            // 附件与审批同为内部信息（含网点内文件名、审批人）：客户视图不返回
            vo.attachments = List.of();
            vo.nffApproval = null;
        } else if (financeView) {
            // 财务投影（P1-4 / 最小必要）：只保留"这笔账"需要的字段。
            // 保留：单号/状态/金额/报价摘要/客户名与脱敏手机号/设备识别信息/交付时间/保修状态。
            // 裁剪：诊断过程、质检明细、报告引用、NFF 审批、阻塞原因、内部保修依据、收件人 PII。
            vo.blockedReason = null;
            vo.blockedSince = null;
            vo.faultDesc = null;
            vo.warrantyBasis = null;
            vo.warrantyRuleCode = null;
            vo.receiverName = null;
            vo.receiverPhoneMasked = null;
            vo.currentDiagnosis = null;
            vo.qcRounds = List.of();
            vo.reports = List.of();
            vo.nffApproval = null;
            // 财务岗没有业务动作权限；下发空集合，避免前端渲染出点了必然 403 的按钮
            vo.allowedActions = List.of();
            vo.attachments = attachmentService.listForOrder(order, principal).stream()
                    .map(OrderService::toAttachmentView).toList();
        } else {
            vo.blockedReason = order.blockedReason;
            vo.blockedSince = TimeFormats.iso(order.blockedSince);
            vo.attachments = attachmentService.listForOrder(order).stream().map(OrderService::toAttachmentView).toList();
            // `repair_order.nff` 只在 NFF_CLOSE 落库时置 1，因此不能用它判断"本单是否 NFF 流程"；
            // `biz_type=1` 的通过审批本身即信号：`ApprovalService` 只允许在"最新诊断=NFF 且 S30"时创建。
            vo.nffApproval = toNffApproval(approvalRecordMapper.findLatestApproved(1, order.id));
            vo.canReviewNoFault &= vo.nffApproval == null;
            vo.capability = capabilityOf(order, status, vo, principal);
            vo.faultParts = faultPartMapper.findByOrder(order.id).stream()
                    .map(row -> new FaultPartVO(row.getPartId(), row.getPartName(), row.getDeviceKind(),
                            row.getNote(), row.getCreatedBy(), TimeFormats.iso(row.getCreatedAt())))
                    .toList();
        }
        return vo;
    }

    /**
     * 生成操作能力计划（`ROUND-2` / 七）。
     *
     * <p>全部事实都从**本次详情已经查到的数据**里取，只有"未结预留 / 已耗配件"两项必须补查
     * （它们是台账聚合，无法从详情行推导）。不为了一次展示多打十几次查询。
     *
     * @param order     工单行
     * @param status    当前状态（可空）
     * @param vo        已装配的详情（诊断 / 质检 / 附件 / 审批已就绪）
     * @param principal 已认证主体（权限码来自令牌，不查库）
     * @return 计划；主体为空时返回空计划（不抛异常）
     */
    private OrderCapabilityVO capabilityOf(RepairOrder order, OrderStatus status, OrderDetailVO vo,
                                           AuthPrincipal principal) {
        OrderCapabilityPlanner.Facts facts = new OrderCapabilityPlanner.Facts();
        facts.status = status == null ? OrderStatus.RECEIVED : status;
        facts.quoteStatus = order.quoteStatus == null ? 0 : order.quoteStatus;
        facts.nff = order.nff == null ? 0 : order.nff;
        facts.hasDiagnosis = vo.currentDiagnosis != null;
        facts.diagnosisResult = vo.currentDiagnosis == null ? null : vo.currentDiagnosis.result;
        facts.qcRequired = vo.currentDiagnosis == null ? null : vo.currentDiagnosis.qcRequired;
        facts.warrantyPending = order.warrantyStatus == null || order.warrantyStatus == 0;
        facts.hasDeviceSn = vo.device != null && vo.device.sn != null && !vo.device.sn.isBlank();
        facts.receivable = receivableOf(order);
        facts.paid = order.paidAmount;
        facts.hasSignature = vo.attachments != null
                && vo.attachments.stream().anyMatch(item -> item.bizType == 3);
        facts.hasNffApproval = vo.nffApproval != null;
        facts.evidenceCount = order.currentDiagnosisRevisionId == null ? 0
                : (int) attachmentMapper.countEvidence(order.currentDiagnosisRevisionId);

        if (!vo.qcRounds.isEmpty()) {
            OrderDetailVO.QcRoundView latest = vo.qcRounds.get(vo.qcRounds.size() - 1);
            facts.latestQcCheckId = latest.qcCheckId == 0 ? null : latest.qcCheckId;
            facts.latestQcResult = latest.result;
            if (facts.latestQcCheckId != null) {
                facts.latestQcHasFailedItem = qcCheckMapper.countFailedItems(facts.latestQcCheckId) > 0;
                facts.latestQcHasPendingItem = qcCheckMapper.countPendingItems(facts.latestQcCheckId) > 0;
            }
        }

        facts.hasOutstandingReservation = !partLedgerMapper.findOutstanding(order.id).isEmpty();
        facts.hasConsumedPart = partUsageMapper.listByOrder(order.id).stream()
                .anyMatch(row -> row.consumedQty != null && row.consumedQty.signum() > 0);

        Set<String> perms = principal == null || principal.perms() == null ? Set.of() : principal.perms();
        return OrderCapabilityPlanner.plan(facts, perms);
    }

    /**
     * 附件只读视图转换（`ADR-0061`）。
     *
     * <p>**不透出 `storageKey`**：下载只走 `GET /attachments/{id}`，客户端不需要也不应该知道存储路径。
     */
    private static OrderDetailVO.AttachmentView toAttachmentView(AttachmentVO source) {
        OrderDetailVO.AttachmentView view = new OrderDetailVO.AttachmentView();
        view.attachmentId = source.attachmentId() == null ? 0L : source.attachmentId();
        view.bizType = source.bizType() == null ? 0 : source.bizType();
        view.bizId = source.bizId() == null ? 0L : source.bizId();
        view.fileName = source.fileName();
        view.contentType = source.contentType();
        view.sizeBytes = source.sizeBytes() == null ? 0L : source.sizeBytes();
        view.uploadedBy = source.uploadedBy();
        // 姓名由 listForOrder 批量解析后带出，这里只做透传（不额外查库）
        view.uploadedByName = source.uploadedByName();
        view.uploadedByActive = source.uploadedByActive();
        view.createdAt = source.createdAt();
        return view;
    }

    /**
     * NFF 通过审批视图（`ADR-0061`）。只认 `decision=1`：驳回记录不得被前端当成结案凭据。
     *
     * <p>注意 `repair_order.nff` **不能**用来判断"本单是否走 NFF 流程"——它只在 `NFF_CLOSE` 落库时置 1，
     * 结案前恒为 0。真正的信号是"存在 `biz_type=1` 的通过审批"（`ApprovalService` 只允许在
     * 最新诊断=NFF 且 `S30` 时创建）。
     */
    private OrderDetailVO.ApprovalView toNffApproval(ApprovalRecord record) {
        if (record == null || record.decision == null || record.decision != 1) {
            return null;
        }
        OrderDetailVO.ApprovalView view = new OrderDetailVO.ApprovalView();
        view.approvalId = record.id == null ? 0L : record.id;
        view.approver = record.approver;
        // 单条审批：一次查询即可，无 N+1。
        // 审批人可能为空（历史数据/系统自动审批）：此时不能调用 Map.get(null)——
        // 不可变 Map 对 null 键抛 NPE，会把整张工单详情打成 500。
        Long approverStaffId = record.approver == null ? null : StaffDirectory.parseStaffId(record.approver);
        StaffDirectory.StaffRef ref = approverStaffId == null
                ? null
                : staffDirectory.resolveByActors(java.util.List.of(record.approver)).get(approverStaffId);
        view.approverName = ref == null ? null : ref.displayName();
        view.approverActive = ref == null ? null : ref.active();
        view.approvedAt = TimeFormats.iso(record.approvedAt);
        view.comment = record.comment;
        return view;
    }

    private static OrderDetailVO.DiagnosisView toDiagnosisView(DiagnosisRevision revision) {
        OrderDetailVO.DiagnosisView view = new OrderDetailVO.DiagnosisView();
        view.revisionId = revision.id;
        view.revisionNo = revision.revisionNo == null ? 0 : revision.revisionNo;
        view.faultType = revision.faultType;
        view.result = resultLabel(revision.result);
        view.suggestedAction = revision.suggestedAction;
        view.materialChange = revision.materialChange == null ? 0 : revision.materialChange;
        view.changeSummary = revision.changeSummary;
        view.qcRequired = revision.qcRequired;
        view.createdAt = TimeFormats.iso(revision.createdAt);
        return view;
    }

    /**
     * 应收金额（派生值不落库，`C-02`）：`warranty_status IN (1,3)` → 0，否则最近已确认报价 + 检测费。
     *
     * @param order 工单
     * @return 应收
     */
    public BigDecimal receivableOf(RepairOrder order) {
        if (order.warrantyStatus != null && (order.warrantyStatus == 1 || order.warrantyStatus == 3)) {
            return BigDecimal.ZERO;
        }
        QuoteVersion confirmed = quoteVersionMapper.findLatestConfirmed(order.id);
        BigDecimal gross = confirmed == null || confirmed.amountGross == null
                ? BigDecimal.ZERO : confirmed.amountGross;
        BigDecimal fee = order.inspectionFee == null ? BigDecimal.ZERO : order.inspectionFee;
        return gross.add(fee);
    }

    /**
     * 报价状态码 → 出网字符串码（`quote-part` 头部的 `quoteVersionStatus` 枚举）。
     *
     * @param status 1~6
     * @return 字符串码
     */
    public static String quoteStatusLabel(Integer status) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case 1 -> "DRAFT";
            case 2 -> "SENT";
            case 3 -> "CONFIRMED";
            case 4 -> "REJECTED";
            case 5 -> "VOID";
            case 6 -> "SUPERSEDED";
            default -> String.valueOf(status);
        };
    }

    /**
     * 诊断结论码 → 出网字符串码（`REPAIRABLE` / `NFF` / `UNREPAIRABLE`）。
     *
     * @param result 1/2/3
     * @return 字符串码
     */
    public static String resultLabel(Integer result) {
        if (result == null) {
            return null;
        }
        return switch (result) {
            case 1 -> "REPAIRABLE";
            case 2 -> "NFF";
            case 3 -> "UNREPAIRABLE";
            default -> String.valueOf(result);
        };
    }

    // ================================================================== 时间线

    /**
     * 状态流水（`GET /api/orders/{id}/timeline`，**唯一** `operated_at ASC, id ASC` 排序）。
     *
     * @param orderId    工单 id
     * @param current    页码
     * @param size       条数（1~100）
     * @param eventTypes 可选 `eventType` 多值过滤
     * @param principal  已认证主体
     * @return 分页结果
     */
    public PageResult<TimelineItem> timeline(Long orderId, long current, long size, List<String> eventTypes,
                                             String action, AuthPrincipal principal) {
        PageQuery page = PageQuery.of(current, size);
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireRead(order, principal);
        if (action != null && !action.matches("[A-Z][A-Z0-9_]{0,31}")) {
            throw new BadRequestException("流水动作代码无效");
        }
        List<Integer> types = parseEventTypes(eventTypes);
        long total = orderStatusLogMapper.countPage(orderId, types, action);
        if (total == 0) {
            return PageResult.of(List.of(), 0L, current, size);
        }
        List<OrderStatusLog> rows = orderStatusLogMapper.findPage(orderId, types, action, page.offset(), (int) size);
        // 一次 IN 查询解析整页的显示名（ADR-0065 / T-P315）：不做逐行查询，也不改写 operator 原值
        Map<Long, StaffDirectory.StaffRef> staff =
                staffDirectory.resolveByActors(rows.stream().map(r -> r.operator).toList());
        boolean internalWarranty = principal.isStaff() && !AttachmentVisibilityPolicy.isFinanceOnly(principal);
        List<TimelineItem> records = rows.stream()
                .map(r -> toTimelineItem(r, staff, internalWarranty))
                .toList();
        return PageResult.of(records, total, current, size);
    }

    private static TimelineItem toTimelineItem(OrderStatusLog row, Map<Long, StaffDirectory.StaffRef> staff,
                                                boolean internalWarranty) {
        Long staffId = StaffDirectory.parseStaffId(row.operator);
        StaffDirectory.StaffRef ref = staffId == null ? null : staff.get(staffId);
        boolean warranty = OrderStatusLogWriter.ACTION_WARRANTY_DECISION.equals(row.action);
        JsonNode diff = warranty && internalWarranty ? JsonSupport.readTree(row.fieldDiff) : null;
        TimelineItem.WarrantyChange change = diff != null && diff.path("from").isInt() && diff.path("to").isInt()
                ? new TimelineItem.WarrantyChange(diff.path("from").asInt(), diff.path("to").asInt(),
                        JsonBody.arrayOrEmpty(diff, "evidenceAttachmentIds").stream().map(JsonNode::asLong).toList()) : null;
        return new TimelineItem(row.id == null ? 0 : row.id,
                row.eventType == null ? 0 : row.eventType,
                eventTypeLabel(row.eventType),
                row.action, row.fromStatus, row.toStatus, warranty && !internalWarranty ? null : row.reason, row.operator,
                ref == null ? null : ref.displayName(),
                ref == null ? null : ref.active(),
                TimeFormats.iso(row.operatedAt), row.requestId, change);
    }

    /**
     * `event_type` 中文名（1 正向 / 2 退回 / 3 回退 / 4 异常 / 5 售后 / 6 字段变更）。
     *
     * @param eventType 事件类型
     * @return 中文名
     */
    public static String eventTypeLabel(Integer eventType) {
        if (eventType == null) {
            return null;
        }
        return switch (eventType) {
            case 1 -> "正向";
            case 2 -> "退回";
            case 3 -> "回退";
            case 4 -> "异常结案";
            case 5 -> "售后";
            case 6 -> "字段变更";
            default -> "未知";
        };
    }

    private static List<Integer> parseEventTypes(List<String> eventTypes) {
        if (eventTypes == null || eventTypes.isEmpty()) {
            return null;
        }
        List<Integer> result = new ArrayList<>();
        for (String raw : eventTypes) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            for (String piece : raw.split(",")) {
                String trimmed = piece.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                try {
                    int value = Integer.parseInt(trimmed);
                    if (value < 1 || value > 6) {
                        throw new BadRequestException("eventType 只能是 1~6");
                    }
                    result.add(value);
                } catch (NumberFormatException ex) {
                    throw new BadRequestException("eventType 含非法值：" + trimmed);
                }
            }
        }
        return result.isEmpty() ? null : result;
    }

    // ================================================================== PATCH

    /**
     * 改基础信息（`PATCH /api/orders/{id}`）：按 `07 §3.5` 白名单，**每改一个字段写 1 行 `event_type=6`**。
     *
     * <p>`PATCH` **不是迁移入口**，因此终态返回 `200` + `4102`（`ADR-0052` 不改变本行语义）。
     *
     * @param orderId   工单 id
     * @param rawBody   原始请求体
     * @param principal 已认证主体
     * @return 变更结果
     */
    @Transactional
    public PatchOrderResponse patch(Long orderId, String rawBody, AuthPrincipal principal) {
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, PATCH_ALLOWED, "请求体");
        Integer expectedVersion = JsonBody.intOrNull(root, "expectedVersion");
        if (expectedVersion == null) {
            throw new BadRequestException("expectedVersion 必填");
        }
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));

        // 与故障部件写入保持 order -> device -> fault_part 的锁顺序。
        RepairOrder order = repairOrderMapper.lockById(orderId);
        if (order == null) throw new NotFoundException("工单不存在");
        accessGuard.requireWrite(order, principal);
        OrderStatus current = OrderStatus.of(order.status);
        if (current.isTerminal()) {
            throw new BusinessException(ApiCode.TERMINAL_STATE, "订单已处于终态，不允许修改基础信息");
        }
        if (current.getCode() >= OrderStatus.PENDING_APPROVAL.getCode()) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "S30 及以上状态不允许修改基础信息");
        }

        String faultDesc = JsonBody.str(root, "faultDesc");
        if (faultDesc != null && faultDesc.length() > 1000) {
            throw new BadRequestException("faultDesc 长度不得超过 1000");
        }
        JsonNode deviceNode = JsonBody.child(root, "device");
        List<Long> appendAttachmentIds = readAttachmentIds(root, "appendAttachmentIds");
        if (faultDesc == null && deviceNode == null && appendAttachmentIds.isEmpty()) {
            throw new BadRequestException("空 PATCH：没有可变更的字段");
        }

        // 状态白名单（S10 全开；S20 仅 faultDesc / appendAttachmentIds / device{sn,model}）
        String brand = null;
        String model = null;
        String sn = null;
        DeviceKind deviceKind = null;
        LocalDate purchaseDate = null;
        String purchaseChannel = null;
        Integer warrantyMonths = null;
        if (deviceNode != null) {
            JsonBody.rejectUnknown(deviceNode, DEVICE_ALLOWED, "device");
            boolean s10 = current == OrderStatus.RECEIVED;
            brand = s10 ? JsonBody.str(deviceNode, "brand") : null;
            model = JsonBody.str(deviceNode, "model");
            deviceKind = DeviceKind.parse(JsonBody.str(deviceNode, "deviceKind"));
            sn = JsonBody.str(deviceNode, "sn");
            purchaseDate = s10 ? JsonBody.dateOrNull(deviceNode, "purchaseDate") : null;
            purchaseChannel = s10 ? JsonBody.str(deviceNode, "purchaseChannel") : null;
            warrantyMonths = s10 ? JsonBody.intOrNull(deviceNode, "warrantyMonths") : null;
            if (!s10 && (JsonBody.has(deviceNode, "brand") || JsonBody.has(deviceNode, "purchaseDate")
                    || JsonBody.has(deviceNode, "purchaseChannel") || JsonBody.has(deviceNode, "warrantyMonths"))) {
                throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                        "S20 仅允许改 device.sn / device.model");
            }
            if (!s10) {
                // S20 改设备必须持 device:write
                requirePermission(principal, "device:write");
            } else if (sn != null || deviceKind != null) {
                requirePermission(principal, "device:write");
            }
        }

        if (!java.util.Objects.equals(order.version, expectedVersion)) {
            throw ConflictException.staleVersion(order.version);
        }

        // 历史设备形态不允许被覆盖。先取得设备锁并检查前置，再做任何写入。
        Device previous = null;
        boolean kindChanged = false;
        if (deviceNode != null) {
            previous = deviceMapper.lockActiveById(order.deviceId);
            if (previous == null) throw new NotFoundException("设备不存在");
            boolean modelChanged = (brand != null || model != null) && !DeviceModelCatalog.sameModel(
                    previous.brand, previous.model, brand == null ? previous.brand : brand,
                    model == null ? previous.model : model);
            kindChanged = deviceKind != null && deviceKind != previous.deviceKind;
            if (kindChanged && faultPartMapper.findAnyIdByDevice(order.deviceId) != null) {
                throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                        "该设备已有故障部件记录，请联系服务经理核对档案并保留历史记录。");
            }
            if ((modelChanged || kindChanged) && repairOrderMapper.hasQuoteOrPartMovement(orderId)) {
                throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                        "本单已有报价或配件记录。请联系服务经理核对设备资料和现有记录。");
            }
        }

        // 条件更新仍校验客户端版本（0 行 → 4106）
        String actor = AuditActor.current();
        List<String> changedFields = new ArrayList<>();
        RepairOrderUpdate update = new RepairOrderUpdate();
        update.id = orderId;
        update.expectedVersion = expectedVersion;
        update.actor = actor;
        update.faultDesc = faultDesc;
        int affected = repairOrderMapper.applyUpdate(update);
        if (affected != 1) {
            throw ConflictException.staleVersion(currentVersionOf(orderId));
        }
        int newVersion = expectedVersion + 1;
        if (faultDesc != null) {
            changedFields.add("faultDesc");
            logWriter.writeFieldChange(orderId, OrderStatusLogWriter.ACTION_FIELD_UPDATE, current,
                    "faultDesc", null, faultDesc, requestId);
        }

        if (deviceNode != null) {
            try {
                deviceMapper.patchDevice(order.deviceId, brand, model, sn, deviceKind, purchaseDate, purchaseChannel,
                        warrantyMonths, actor);
            } catch (org.springframework.dao.DataIntegrityViolationException duplicate) {
                // sn 撞 uk_device_sn → 4103（契约 §5 ⑤）
                throw new BusinessException(ApiCode.PRECONDITION_FAILED, "设备序列号已被其它设备占用");
            }
            if (kindChanged) {
                changedFields.add("device.deviceKind");
                logWriter.writeFieldChange(orderId, OrderStatusLogWriter.ACTION_FIELD_UPDATE, current,
                        "device.deviceKind", previous.deviceKind == null ? null : previous.deviceKind.name(),
                        deviceKind.name(), requestId);
            }
            if (brand != null) {
                changedFields.add("device.brand");
                logWriter.writeFieldChange(orderId, OrderStatusLogWriter.ACTION_FIELD_UPDATE, current,
                        "device.brand", null, brand, requestId);
            }
            if (model != null) {
                changedFields.add("device.model");
                logWriter.writeFieldChange(orderId, OrderStatusLogWriter.ACTION_FIELD_UPDATE, current,
                        "device.model", null, model, requestId);
            }
            if (sn != null) {
                changedFields.add("device.sn");
                logWriter.writeFieldChange(orderId, OrderStatusLogWriter.ACTION_FIELD_UPDATE, current,
                        "device.sn", null, sn, requestId);
            }
            if (purchaseDate != null) {
                changedFields.add("device.purchaseDate");
                logWriter.writeFieldChange(orderId, OrderStatusLogWriter.ACTION_FIELD_UPDATE, current,
                        "device.purchaseDate", null, purchaseDate.toString(), requestId);
            }
            if (purchaseChannel != null) {
                changedFields.add("device.purchaseChannel");
                logWriter.writeFieldChange(orderId, OrderStatusLogWriter.ACTION_FIELD_UPDATE, current,
                        "device.purchaseChannel", null, purchaseChannel, requestId);
            }
            if (warrantyMonths != null) {
                changedFields.add("device.warrantyMonths");
                logWriter.writeFieldChange(orderId, OrderStatusLogWriter.ACTION_FIELD_UPDATE, current,
                        "device.warrantyMonths", null, warrantyMonths, requestId);
            }
        }

        if (!appendAttachmentIds.isEmpty()) {
            claimAttachments(orderId, appendAttachmentIds, actor);
            for (Long id : appendAttachmentIds) {
                changedFields.add("attachment." + id);
                logWriter.writeFieldChange(orderId, OrderStatusLogWriter.ACTION_FIELD_UPDATE, current,
                        "attachment." + id, null, orderId, requestId);
            }
        }
        return new PatchOrderResponse(orderId, newVersion, changedFields);
    }

    /** 读库内当前 `repair_order.version`（0 行更新的错误信封要带它）。 */
    private int currentVersionOf(Long orderId) {
        RepairOrder now = repairOrderMapper.findById(orderId);
        return now == null || now.version == null ? 0 : now.version;
    }

    private static void requirePermission(AuthPrincipal principal, String permission) {
        if (principal == null || principal.perms() == null || !principal.perms().contains(permission)) {
            throw new com.wxxm.common.exception.ForbiddenException("缺少权限：" + permission);
        }
    }

    /**
     * 诊断版本列表（供 `DiagnosisService` 复用同一投影口径）。
     *
     * @param revisions 版本行
     * @param currentRevisionId 当前生效版本 id
     * @return 列表项
     */
    public List<DiagnosisItem> toDiagnosisItems(List<DiagnosisRevision> revisions, Long currentRevisionId) {
        List<DiagnosisItem> items = new ArrayList<>(revisions.size());
        for (DiagnosisRevision revision : revisions) {
            long evidence = attachmentMapper.countEvidence(revision.id);
            items.add(new DiagnosisItem(revision.id, revision.revisionNo == null ? 0 : revision.revisionNo,
                    resultLabel(revision.result), revision.faultType, revision.suggestedAction,
                    revision.materialChange == null ? 0 : revision.materialChange, revision.changeSummary,
                    evidence, revision.id.equals(currentRevisionId), revision.createdBy,
                    TimeFormats.iso(revision.createdAt)));
        }
        return items;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
