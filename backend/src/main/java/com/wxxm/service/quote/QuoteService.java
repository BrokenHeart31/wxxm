package com.wxxm.service.quote;

import com.wxxm.common.ApiCode;
import com.wxxm.common.JsonBody;
import com.wxxm.common.PageQuery;
import com.wxxm.common.RequestIds;
import com.wxxm.common.TimeFormats;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConcurrentInsertConflictException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.entity.Device;
import com.wxxm.entity.DiagnosisRevision;
import com.wxxm.entity.Part;
import com.wxxm.entity.QuoteItem;
import com.wxxm.entity.QuoteVersion;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.ApprovalRecordMapper;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.mapper.DiagnosisRevisionMapper;
import com.wxxm.mapper.PartMapper;
import com.wxxm.mapper.QuoteItemMapper;
import com.wxxm.mapper.QuoteVersionMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.dto.RepairOrderUpdate;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.service.order.OrderActionGuard;
import com.wxxm.service.order.OrderService;
import com.wxxm.service.order.OrderStatusLogWriter;
import com.wxxm.vo.PageResult;
import com.wxxm.vo.QuoteCreatedVO;
import com.wxxm.vo.QuoteItemView;
import com.wxxm.vo.QuoteTransitionVO;
import com.wxxm.vo.QuoteVersionVO;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 报价最小可用闭环（`T-P203`；契约 `docs/api/endpoints-quote-part.md` §1~§4）。
 *
 * <p>本段只做"**单版本**最小闭环"：建草稿 → 发送 → 确认（`CONFIRM_QUOTE` 在 `/actions`）；
 * 版本化强化（新版本取代 `SENT`、`CONFIRMED` 改价、折扣审批策略）归 `T-P209`，**本类只实现 A/C/B′ 三条分支**，
 * 分支 B（取代 `SENT`）按契约一并实现但**不做**折扣审批的自动补齐。
 *
 * <p>三条 DB 级硬约束（`V4`）：
 * <ol>
 *   <li>`uk_qv_active`：同单最多一个 `DRAFT`/`SENT`；取代时**必须先把旧 `SENT` 置 6**再插新草稿，
 *       顺序反了必 `1062`。本类对 `1062` **重试 1 次**，仍冲突 → `409`+`4202`+`CONCURRENT_INSERT_CONFLICT`；</li>
 *   <li>`ck_qv_gross`：`amount_gross = amount_net + tax_amount`（由 {@link AmountCalculator} 保证同式）；</li>
 *   <li>`ck_qv_confirmed` 只在 `CONFIRM_QUOTE`（`/actions`）涉及，本类不写 `status=3`。</li>
 * </ol>
 */
@Service
public class QuoteService {

    private static final int MAX_LINES = 100;
    private static final BigDecimal MAX_UNIT_PRICE = new BigDecimal("999999.99");
    private static final BigDecimal MAX_QTY = new BigDecimal("9999.99");
    /** 折扣审批阈值（与 `T-P209` 的口径一致；本段只在 `send` 时校验审批是否存在）。 */
    private static final BigDecimal DISCOUNT_PCT_THRESHOLD = new BigDecimal("10");
    private static final BigDecimal DISCOUNT_AMOUNT_THRESHOLD = new BigDecimal("500.00");

    private static final Set<String> CREATE_ALLOWED = Set.of(
            "items", "taxRate", "discountPct", "discountAmount", "approvalId",
            "expectedVersion", "requestId");
    private static final Set<String> ITEM_ALLOWED = Set.of(
            "itemType", "partId", "name", "unit", "unitPrice", "qty");
    private static final Set<String> SEND_ALLOWED = Set.of("expectedVersion", "requestId");
    private static final Set<String> REJECT_ALLOWED = Set.of("reason", "expectedVersion", "requestId");

    private final QuoteVersionMapper quoteVersionMapper;
    private final QuoteItemMapper quoteItemMapper;
    private final RepairOrderMapper repairOrderMapper;
    private final PartMapper partMapper;
    private final DeviceMapper deviceMapper;
    private final DiagnosisRevisionMapper diagnosisRevisionMapper;
    private final ApprovalRecordMapper approvalRecordMapper;
    private final OrderAccessGuard accessGuard;
    private final OrderActionGuard actionGuard;
    private final OrderStatusLogWriter logWriter;
    private final OrderService orderService;

    public QuoteService(QuoteVersionMapper quoteVersionMapper,
                        QuoteItemMapper quoteItemMapper,
                        RepairOrderMapper repairOrderMapper,
                        PartMapper partMapper,
                        DeviceMapper deviceMapper,
                        DiagnosisRevisionMapper diagnosisRevisionMapper,
                        ApprovalRecordMapper approvalRecordMapper,
                        OrderAccessGuard accessGuard,
                        OrderActionGuard actionGuard,
                        OrderStatusLogWriter logWriter,
                        OrderService orderService) {
        this.quoteVersionMapper = quoteVersionMapper;
        this.quoteItemMapper = quoteItemMapper;
        this.repairOrderMapper = repairOrderMapper;
        this.partMapper = partMapper;
        this.deviceMapper = deviceMapper;
        this.diagnosisRevisionMapper = diagnosisRevisionMapper;
        this.approvalRecordMapper = approvalRecordMapper;
        this.accessGuard = accessGuard;
        this.actionGuard = actionGuard;
        this.logWriter = logWriter;
        this.orderService = orderService;
    }

    // ============================================================ 建 / 覆盖

    /**
     * 新建或覆盖报价版本（`POST /orders/{id}/quotes`）。
     *
     * @param orderId   工单 id
     * @param rawBody   原始请求体
     * @param idemKey   `Idempotency-Key`
     * @param principal 已认证主体
     * @return {@link QuoteCreatedVO}，或幂等回放数据
     */
    @Transactional
    public Object create(Long orderId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_QUOTE_CREATE, idemKey,
                "POST", "/api/orders/" + orderId + "/quotes", rawBody, "quote_version");
        if (ticket.replay()) {
            return ticket.replayData();
        }
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, CREATE_ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));
        Integer expectedVersion = JsonBody.intOrNull(root, "expectedVersion");
        if (expectedVersion == null) {
            throw new BadRequestException("expectedVersion 必填");
        }

        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);
        requireState(order, OrderStatus.PENDING_APPROVAL, "只有 S30 才能创建报价");
        if (order.warrantyStatus == null || order.warrantyStatus == 0) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "保修状态未定，不得报价");
        }
        if (expectedVersion != (order.version == null ? 0 : order.version)) {
            throw ConflictException.staleVersion(order.version == null ? 0 : order.version);
        }

        // 金额入参
        BigDecimal taxRate = JsonBody.decimalOrNull(root, "taxRate");
        if (taxRate == null) {
            throw new BadRequestException("taxRate 必填");
        }
        if (taxRate.compareTo(BigDecimal.ZERO) < 0 || taxRate.compareTo(BigDecimal.ONE) > 0) {
            throw new BadRequestException("taxRate 必须在 0 ~ 1 之间");
        }
        BigDecimal discountPct = JsonBody.decimalOrNull(root, "discountPct");
        BigDecimal discountAmount = JsonBody.decimalOrNull(root, "discountAmount");
        BigDecimal pct = discountPct == null ? BigDecimal.ZERO : discountPct;
        BigDecimal amount = discountAmount == null ? BigDecimal.ZERO : discountAmount;
        if (pct.compareTo(BigDecimal.ZERO) > 0 && amount.compareTo(BigDecimal.ZERO) > 0) {
            throw new BadRequestException("discountPct 与 discountAmount 只能二选一");
        }
        requireDiscountPermission(principal, pct, amount);
        Long approvalId = JsonBody.longOrNull(root, "approvalId");

        // 明细
        List<AmountCalculator.InputLine> lines = parseLines(root);

        AmountCalculator.Totals totals;
        try {
            totals = AmountCalculator.compute(lines, taxRate, pct, amount);
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException(ex.getMessage());
        }

        // 分支判定（A 新建 / B 取代 SENT / B′ 拒绝 CONFIRMED / C 覆盖草稿）
        QuoteVersion active = quoteVersionMapper.findActive(orderId);
        QuoteVersion confirmed = quoteVersionMapper.findLatestConfirmed(orderId);
        if (active == null && confirmed != null) {
            // B′：已确认版本不可直接取代，唯一路径是先 ROLLBACK_STEP(B3)
            throw new BusinessException(ApiCode.QUOTE_INVALID,
                    "已确认报价不可直接取代，请先执行 ROLLBACK_STEP（B3）作废后再新建");
        }
        int versionNo;
        Long supersedesId = null;
        Long targetId = null;
        boolean overwrite = false;
        if (active != null && active.status != null && active.status == 1) {
            // C 覆盖：同一版本原地更新，version_no 不变
            overwrite = true;
            targetId = active.id;
            versionNo = active.versionNo;
        } else {
            if (active != null && active.status != null && active.status == 2) {
                // B 取代：先把旧 SENT 置 6（腾出 uk_qv_active 槽位），再插新草稿
                int superseded = quoteVersionMapper.supersedeOneShot(active.id, 5, AuditActor.current());
                if (superseded != 1) {
                    throw new BusinessException(ApiCode.QUOTE_INVALID, "报价已被其它操作改变，请重试");
                }
                supersedesId = active.id;
            }
            versionNo = quoteVersionMapper.nextVersionNo(orderId);
        }

        Device device = deviceMapper.findActiveById(order.deviceId);
        String generatedAt = TimeFormats.iso(LocalDateTime.now());
        Map<String, Object> snapshot = buildSnapshot(order, device, versionNo, taxRate, pct, amount, totals,
                AuditActor.current(), generatedAt);
        QuoteSnapshotHasher.Snapshot snapshotResult = QuoteSnapshotHasher.of(snapshot);

        QuoteVersion version = new QuoteVersion();
        version.orderId = orderId;
        version.versionNo = versionNo;
        version.status = 1;
        version.amountNet = totals.amountNet();
        version.taxAmount = totals.taxAmount();
        version.amountGross = totals.amountGross();
        version.taxRate = totals.taxRate();
        version.discountPct = totals.discountPct();
        version.discountAmount = totals.discountAmount();
        version.approvalId = approvalId;
        version.snapshotJson = snapshotResult.json();
        version.snapshotHash = snapshotResult.hash();
        version.supersedesVersionId = supersedesId;
        version.updatedBy = AuditActor.current();
        version.createdBy = AuditActor.current();

        Long versionId;
        if (overwrite) {
            int updated = quoteVersionMapper.overwriteDraft(targetId, version);
            if (updated != 1) {
                throw new BusinessException(ApiCode.QUOTE_INVALID, "草稿已被其它操作改变，请重试");
            }
            versionId = targetId;
            quoteItemMapper.deleteByVersion(versionId);
        } else {
            versionId = insertVersionWithRetry(version, orderId);
        }
        insertItems(versionId, totals.lines());

        // 订单指针 + quote_status（条件 UPDATE，0 行 → 409/4106）
        RepairOrderUpdate update = new RepairOrderUpdate();
        update.id = orderId;
        update.expectedVersion = expectedVersion;
        update.actor = AuditActor.current();
        update.quoteStatus = 1;
        update.setQuotePointer = versionId;
        if (repairOrderMapper.applyUpdate(update) != 1) {
            throw ConflictException.staleVersion(currentVersionOf(orderId));
        }

        boolean needsApproval = pct.compareTo(DISCOUNT_PCT_THRESHOLD) > 0
                || amount.compareTo(DISCOUNT_AMOUNT_THRESHOLD) > 0;
        QuoteCreatedVO response = new QuoteCreatedVO(versionId, versionNo,
                OrderService.quoteStatusLabel(1), AmountCalculator.money(totals.amountNet()),
                AmountCalculator.money(totals.taxAmount()), AmountCalculator.money(totals.amountGross()),
                snapshotResult.hash(), toItemViews(totals.lines()), needsApproval);
        actionGuard.succeed(ticket, response, "quote_version", versionId);
        return response;
    }

    private Long insertVersionWithRetry(QuoteVersion version, Long orderId) {
        try {
            quoteVersionMapper.insert(version);
            return version.id;
        } catch (DataIntegrityViolationException conflict) {
            // uk_qv_active / uk_qv_order_ver 冲突：重读后重试 1 次（契约 §1 ⑨）
            QuoteVersion active = quoteVersionMapper.findActive(orderId);
            if (active != null && active.status != null && active.status == 2) {
                quoteVersionMapper.supersedeOneShot(active.id, 5, AuditActor.current());
            }
            version.versionNo = quoteVersionMapper.nextVersionNo(orderId);
            try {
                quoteVersionMapper.insert(version);
                return version.id;
            } catch (DataIntegrityViolationException again) {
                // 重试 1 次仍冲突 → 409 + 4202 + CONCURRENT_INSERT_CONFLICT（前端应重读详情后重报）
                throw new ConcurrentInsertConflictException("并发创建报价冲突，请重新获取订单详情后重试");
            }
        }
    }

    private void insertItems(Long versionId, List<AmountCalculator.LineAmount> lines) {
        for (AmountCalculator.LineAmount line : lines) {
            QuoteItem item = new QuoteItem();
            item.quoteVersionId = versionId;
            item.lineNo = line.lineNo();
            item.itemType = line.itemType();
            item.partId = line.partId();
            item.nameSnapshot = line.name();
            item.unitSnapshot = line.unit();
            item.unitPrice = line.unitPrice();
            item.qty = line.qty();
            item.amount = line.amount();
            item.createdBy = AuditActor.current();
            quoteItemMapper.insert(item);
        }
    }

    private List<AmountCalculator.InputLine> parseLines(JsonNode root) {
        List<JsonNode> raw = JsonBody.arrayOrEmpty(root, "items");
        if (raw.isEmpty()) {
            throw new BadRequestException("items 必填，至少 1 行");
        }
        if (raw.size() > MAX_LINES) {
            throw new BadRequestException("items 最多 " + MAX_LINES + " 行");
        }
        List<AmountCalculator.InputLine> lines = new ArrayList<>(raw.size());
        int lineNo = 1;
        for (JsonNode element : raw) {
            JsonBody.rejectUnknown(element, ITEM_ALLOWED, "items[]");
            Integer itemType = JsonBody.intOrNull(element, "itemType");
            if (itemType == null || itemType < 1 || itemType > 3) {
                throw new BadRequestException("items[].itemType 必须是 1/2/3");
            }
            BigDecimal unitPrice = JsonBody.decimalOrNull(element, "unitPrice");
            BigDecimal qty = JsonBody.decimalOrNull(element, "qty");
            if (unitPrice == null || unitPrice.compareTo(BigDecimal.ZERO) < 0) {
                throw new BadRequestException("items[].unitPrice 必填且不得为负");
            }
            if (unitPrice.compareTo(MAX_UNIT_PRICE) > 0) {
                throw new BadRequestException("items[].unitPrice 不得超过 " + MAX_UNIT_PRICE.toPlainString());
            }
            if (qty == null || qty.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BadRequestException("items[].qty 必填且必须大于 0");
            }
            if (qty.compareTo(MAX_QTY) > 0) {
                throw new BadRequestException("items[].qty 不得超过 " + MAX_QTY.toPlainString());
            }
            String name = JsonBody.str(element, "name");
            String unit = JsonBody.str(element, "unit");
            Long partId = JsonBody.longOrNull(element, "partId");
            if (itemType == 2) {
                if (partId == null) {
                    throw new BadRequestException("items[].itemType=PART 时 partId 必填");
                }
                Part part = partMapper.findActiveById(partId);
                if (part == null || part.getStatus() == null || part.getStatus() != 1) {
                    throw new BusinessException(ApiCode.PRECONDITION_FAILED, "配件不存在或已停用：" + partId);
                }
                // 配件行的名称/单位由服务端从主数据覆盖（C3：客户端传值被忽略）
                name = part.getName();
                unit = part.getUnit();
            } else if (name == null || unit == null) {
                throw new BadRequestException("items[].name 与 items[].unit 必填");
            }
            lines.add(new AmountCalculator.InputLine(lineNo++, itemType, partId, name, unit, unitPrice, qty));
        }
        return lines;
    }

    private Map<String, Object> buildSnapshot(RepairOrder order, Device device, int versionNo,
                                              BigDecimal taxRate, BigDecimal pct, BigDecimal discountAmount,
                                              AmountCalculator.Totals totals, String generatedBy,
                                              String generatedAt) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        // specVersion 固定 "1"：结构一旦变更必须升级，否则旧快照无法复算
        snapshot.put("specVersion", "1");
        snapshot.put("orderId", order.id);
        snapshot.put("orderNo", order.orderNo);
        snapshot.put("customerId", order.customerId);
        snapshot.put("deviceId", order.deviceId);
        snapshot.put("deviceSn", device == null ? null : device.sn);
        snapshot.put("diagnosisRevisionId", order.currentDiagnosisRevisionId);
        // 版本号必须从库里读，不能用"当前版本=1"猜（诊断可多次修订）
        DiagnosisRevision diagnosis = order.currentDiagnosisRevisionId == null
                ? null : diagnosisRevisionMapper.findById(order.currentDiagnosisRevisionId);
        snapshot.put("diagnosisRevisionNo", diagnosis == null ? null : diagnosis.revisionNo);
        snapshot.put("warrantyStatus", order.warrantyStatus);
        snapshot.put("versionNo", versionNo);
        snapshot.put("taxRate", AmountCalculator.rate4(taxRate));
        snapshot.put("discountPct", AmountCalculator.money(pct));
        snapshot.put("discountAmount", AmountCalculator.money(totals.discountAmount()));
        snapshot.put("amountNet", AmountCalculator.money(totals.amountNet()));
        snapshot.put("taxAmount", AmountCalculator.money(totals.taxAmount()));
        snapshot.put("amountGross", AmountCalculator.money(totals.amountGross()));
        List<Map<String, Object>> items = new ArrayList<>(totals.lines().size());
        for (AmountCalculator.LineAmount line : totals.lines()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("lineNo", line.lineNo());
            entry.put("itemType", line.itemType());
            entry.put("partId", line.partId());
            entry.put("name", line.name());
            entry.put("unit", line.unit());
            entry.put("unitPrice", AmountCalculator.money(line.unitPrice()));
            entry.put("qty", AmountCalculator.money(line.qty()));
            entry.put("amount", AmountCalculator.money(line.amount()));
            items.add(entry);
        }
        snapshot.put("items", items);
        snapshot.put("generatedBy", generatedBy);
        snapshot.put("generatedAt", generatedAt);
        return snapshot;
    }

    // ============================================================ 列表

    /**
     * 报价版本列表（`GET /orders/{id}/quotes`，`version_no DESC`）。
     *
     * @param orderId   工单 id
     * @param current   页码
     * @param size      条数（1~100）
     * @param principal 已认证主体
     * @return 分页结果
     */
    public PageResult<QuoteVersionVO> list(Long orderId, long current, long size, AuthPrincipal principal) {
        PageQuery page = PageQuery.of(current, size);
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireRead(order, principal);
        boolean customerView = principal == null || !principal.isStaff();
        long total = quoteVersionMapper.countByOrder(orderId);
        if (total == 0) {
            return PageResult.of(List.of(), 0L, current, size);
        }
        List<QuoteVersionVO> records = new ArrayList<>();
        for (QuoteVersion version : quoteVersionMapper.findPageDesc(orderId, page.offset(), (int) size)) {
            // 客户视图只见 SENT / CONFIRMED（避免泄露未发送价格与内部作废原因）
            if (customerView && (version.status == null || (version.status != 2 && version.status != 3))) {
                continue;
            }
            records.add(toVersionVO(version, order.currentQuoteVersionId));
        }
        return PageResult.of(records, total, current, size);
    }

    private QuoteVersionVO toVersionVO(QuoteVersion version, Long currentVersionId) {
        List<QuoteItemView> items = quoteItemMapper.findByVersion(version.id).stream()
                .map(item -> new QuoteItemView(item.lineNo == null ? 0 : item.lineNo,
                        item.itemType == null ? 0 : item.itemType, item.partId, item.nameSnapshot,
                        item.unitSnapshot, AmountCalculator.money(item.unitPrice),
                        AmountCalculator.money(item.qty), AmountCalculator.money(item.amount)))
                .toList();
        return new QuoteVersionVO(version.id, version.versionNo == null ? 0 : version.versionNo,
                OrderService.quoteStatusLabel(version.status),
                AmountCalculator.money(version.amountNet), AmountCalculator.money(version.taxAmount),
                AmountCalculator.money(version.amountGross), AmountCalculator.rate4(version.taxRate),
                AmountCalculator.money(version.discountPct), AmountCalculator.money(version.discountAmount),
                version.voidReason, version.snapshotHash,
                TimeFormats.iso(version.sentAt), TimeFormats.iso(version.confirmedAt),
                version.id.equals(currentVersionId), items);
    }

    private static List<QuoteItemView> toItemViews(List<AmountCalculator.LineAmount> lines) {
        return lines.stream()
                .map(line -> new QuoteItemView(line.lineNo(), line.itemType(), line.partId(), line.name(),
                        line.unit(), AmountCalculator.money(line.unitPrice()), AmountCalculator.money(line.qty()),
                        AmountCalculator.money(line.amount())))
                .toList();
    }

    // ============================================================ 发送 / 拒绝

    /**
     * 发送报价（`POST /orders/{id}/quotes/{vid}/send`）：`1 DRAFT → 2 SENT`。
     *
     * @param orderId   工单 id
     * @param versionId 报价版本 id
     * @param rawBody   原始请求体（空体 `{}`）
     * @param idemKey   `Idempotency-Key`
     * @param principal 已认证主体
     * @return {@link QuoteTransitionVO}
     */
    @Transactional
    public Object send(Long orderId, Long versionId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_QUOTE_SEND, idemKey,
                "POST", "/api/orders/" + orderId + "/quotes/" + versionId + "/send", rawBody, "quote_version");
        if (ticket.replay()) {
            return ticket.replayData();
        }
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, SEND_ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));
        Integer expectedVersion = JsonBody.intOrNull(root, "expectedVersion");
        if (expectedVersion == null) {
            throw new BadRequestException("expectedVersion 必填");
        }
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);
        requireState(order, OrderStatus.PENDING_APPROVAL, "只有 S30 才能发送报价");
        QuoteVersion version = requireVersionOfOrder(orderId, versionId);
        if (version.status == null || version.status != 1) {
            throw new BusinessException(ApiCode.QUOTE_INVALID, "只有 DRAFT 报价可以发送");
        }
        // 防篡改：库内 hash 必须可由 snapshot_json 复算
        String recomputed = QuoteSnapshotHasher.hashOf(version.snapshotJson);
        if (!recomputed.equals(version.snapshotHash)) {
            throw new BusinessException(ApiCode.QUOTE_INVALID, "报价快照哈希不一致，拒绝发送");
        }
        // 折扣超阈值必须有已通过的折扣审批（biz_type=2, biz_id=报价版本）
        BigDecimal pct = version.discountPct == null ? BigDecimal.ZERO : version.discountPct;
        BigDecimal amount = version.discountAmount == null ? BigDecimal.ZERO : version.discountAmount;
        if ((pct.compareTo(DISCOUNT_PCT_THRESHOLD) > 0 || amount.compareTo(DISCOUNT_AMOUNT_THRESHOLD) > 0)
                && approvalRecordMapper.countApproved(2, version.id) == 0) {
            throw new BusinessException(ApiCode.APPROVAL_REQUIRED, "折扣超过阈值且缺少审批，不能发送");
        }
        if (quoteVersionMapper.sendOneShot(version.id, AuditActor.current()) != 1) {
            throw new BusinessException(ApiCode.QUOTE_INVALID, "报价已被其它操作改变，发送失败");
        }
        RepairOrderUpdate update = new RepairOrderUpdate();
        update.id = orderId;
        update.expectedVersion = expectedVersion;
        update.actor = AuditActor.current();
        update.quoteStatus = 2;
        update.setQuotePointer = version.id;
        if (repairOrderMapper.applyUpdate(update) != 1) {
            throw ConflictException.staleVersion(currentVersionOf(orderId));
        }
        // 1 行 event_type=6 流水（from = to = 30）
        logWriter.writeFieldChange(orderId, "QUOTE_SEND", OrderStatus.PENDING_APPROVAL,
                "quoteStatus", 1, 2, requestId);
        QuoteVersion refreshed = quoteVersionMapper.findById(version.id);
        QuoteTransitionVO response = new QuoteTransitionVO(version.id,
                OrderService.quoteStatusLabel(2), refreshed == null ? null : TimeFormats.iso(refreshed.sentAt), 2);
        actionGuard.succeed(ticket, response, "quote_version", version.id);
        return response;
    }

    /**
     * 客户拒绝报价（`POST /orders/{id}/quotes/{vid}/reject`）：`2 SENT → 4 REJECTED`，订单**留在 S30**。
     *
     * @param orderId   工单 id
     * @param versionId 报价版本 id
     * @param rawBody   原始请求体（`reason` 必填 1~255）
     * @param idemKey   `Idempotency-Key`
     * @param principal 已认证主体
     * @return {@link QuoteTransitionVO}
     */
    @Transactional
    public Object reject(Long orderId, Long versionId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_QUOTE_REJECT, idemKey,
                "POST", "/api/orders/" + orderId + "/quotes/" + versionId + "/reject", rawBody, "quote_version");
        if (ticket.replay()) {
            return ticket.replayData();
        }
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, REJECT_ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));
        String reason = JsonBody.requiredStr(root, "reason", 255);
        Integer expectedVersion = JsonBody.intOrNull(root, "expectedVersion");
        if (expectedVersion == null) {
            throw new BadRequestException("expectedVersion 必填");
        }
        RepairOrder order = accessGuard.requireExisting(orderId);
        // 员工持 quote:confirm 代客拒绝；客户本人持 quote:reject:self（令牌 scope）
        if (principal == null) {
            throw new ForbiddenException("未认证");
        }
        if (principal.isStaff()) {
            if (principal.perms() == null || !principal.perms().contains("quote:confirm")) {
                throw new ForbiddenException("缺少权限：quote:confirm");
            }
            accessGuard.requireWrite(order, principal);
        } else if (!principal.id().equals(order.customerId)) {
            throw new ForbiddenException("客户只能拒绝自己的报价");
        }
        requireState(order, OrderStatus.PENDING_APPROVAL, "只有 S30 才能拒绝报价");
        QuoteVersion version = requireVersionOfOrder(orderId, versionId);
        if (version.status == null || version.status != 2) {
            throw new BusinessException(ApiCode.QUOTE_INVALID, "只有 SENT 报价可以拒绝");
        }
        if (quoteVersionMapper.rejectOneShot(version.id, AuditActor.current()) != 1) {
            throw new BusinessException(ApiCode.QUOTE_INVALID, "报价已被其它操作改变，拒绝失败");
        }
        RepairOrderUpdate update = new RepairOrderUpdate();
        update.id = orderId;
        update.expectedVersion = expectedVersion;
        update.actor = AuditActor.current();
        update.quoteStatus = 4;
        update.setQuotePointer = version.id;
        if (repairOrderMapper.applyUpdate(update) != 1) {
            throw ConflictException.staleVersion(currentVersionOf(orderId));
        }
        logWriter.writeFieldChange(orderId, "QUOTE_REJECT", OrderStatus.PENDING_APPROVAL,
                "quoteStatus", 2, 4, requestId);
        QuoteTransitionVO response = new QuoteTransitionVO(version.id,
                OrderService.quoteStatusLabel(4), TimeFormats.iso(version.sentAt), 4);
        actionGuard.succeed(ticket, response, "quote_version", version.id);
        return response;
    }

    /** 读库内当前 `repair_order.version`（0 行更新的错误信封要带它）。 */
    private int currentVersionOf(Long orderId) {
        RepairOrder now = repairOrderMapper.findById(orderId);
        return now == null || now.version == null ? 0 : now.version;
    }

    private QuoteVersion requireVersionOfOrder(Long orderId, Long versionId) {
        QuoteVersion version = versionId == null ? null : quoteVersionMapper.findById(versionId);
        if (version == null) {
            throw new NotFoundException("报价版本不存在");
        }
        if (!orderId.equals(version.orderId)) {
            throw new NotFoundException("报价版本不属于该工单");
        }
        return version;
    }

    private static void requireState(RepairOrder order, OrderStatus expected, String message) {
        OrderStatus status = OrderStatus.of(order.status);
        if (status.isTerminal()) {
            throw new BusinessException(ApiCode.TERMINAL_STATE, "订单已处于终态");
        }
        if (status != expected) {
            throw new BusinessException(ApiCode.ILLEGAL_TRANSITION, message);
        }
    }

    private static void requireDiscountPermission(AuthPrincipal principal, BigDecimal pct, BigDecimal amount) {
        boolean hasDiscount = pct.compareTo(BigDecimal.ZERO) > 0 || amount.compareTo(BigDecimal.ZERO) > 0;
        if (!hasDiscount) {
            return;
        }
        if (principal == null || principal.perms() == null || !principal.perms().contains("quote:discount")) {
            throw new ForbiddenException("填写折扣需要权限：quote:discount");
        }
    }
}
