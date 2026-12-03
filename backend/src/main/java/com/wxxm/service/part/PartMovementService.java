package com.wxxm.service.part;

import com.wxxm.common.ApiCode;
import com.wxxm.common.JsonBody;
import com.wxxm.common.RequestIds;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.domain.device.PartCompatibility;
import com.wxxm.entity.Device;
import com.wxxm.entity.Part;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.mapper.PartMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.service.order.OrderActionGuard;
import com.wxxm.service.quote.AmountCalculator;
import com.wxxm.vo.PartConsumeResponse;
import com.wxxm.vo.PartMovementLine;
import com.wxxm.vo.PartReleaseResponse;
import com.wxxm.vo.PartReserveResponse;
import com.wxxm.vo.PartReturnResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 配件台账四条端点的**编排层**（`T-P204`/`T-P210`；契约 `endpoints-quote-part §5~§7、§12`）。
 *
 * <p>职责边界：
 * <ul>
 *   <li>请求体解析与**未声明字段一律 400**（`branchId`/`txnType`/`bizKey`/`before/after*` 全部禁止）；</li>
 *   <li>工单存在 / 数据范围 / 状态前置 / 配件主数据 / 原因闭集；</li>
 *   <li>**不直接写库存表**：全部委托 {@link PartStockService}，释放委托其内部复用的
 *       `ReservationReleaser#releaseOne`（唯一实现）。</li>
 * </ul>
 *
 * <p>事务：四条端点各自**单事务**，任一配件行失败 → 整请求回滚（契约 ⑧）。
 * 幂等：外层 `Idempotency-Key`（`scope` 按端点固定）＋内层 `biz_key`（`orderId:partId:TYPE:requestId`）。
 */
@Service
public class PartMovementService {

    /** 单请求明细上限（契约 ④：1~50）。 */
    private static final int MAX_ITEMS = 50;
    /** 数量精度：`DECIMAL(12,2)`，超过 2 位小数一律 400（禁止静默四舍五入库存）。 */
    private static final int QTY_SCALE = 2;

    private static final Set<String> RESERVE_ALLOWED = Set.of("items", "requestId", "expectedVersion");
    private static final Set<String> CONSUME_ALLOWED = Set.of("items", "requestId");
    private static final Set<String> RETURN_ALLOWED = Set.of("items", "requestId", "reasonCode", "reasonNote");
    private static final Set<String> RELEASE_ALLOWED = Set.of("items", "requestId", "reasonCode", "reasonNote");
    private static final Set<String> ITEM_ALLOWED = Set.of("partId", "qty");

    /** 四条端点的状态前置（`09 §4.5`；`70` 始终终态）。 */
    private static final Set<Integer> RESERVE_STATUS = Set.of(30, 40);
    private static final Set<Integer> CONSUME_STATUS = Set.of(40);
    private static final Set<Integer> RETURN_STATUS = Set.of(40, 50, 60);
    private static final Set<Integer> RELEASE_STATUS = Set.of(30, 40, 50, 80);

    private final PartStockService partStockService;
    private final PartLedgerQuery ledgerQuery;
    private final PartMapper partMapper;
    private final DeviceMapper deviceMapper;
    private final OrderAccessGuard accessGuard;
    private final OrderActionGuard actionGuard;

    public PartMovementService(PartStockService partStockService,
                               PartLedgerQuery ledgerQuery,
                               PartMapper partMapper, DeviceMapper deviceMapper,
                               OrderAccessGuard accessGuard,
                               OrderActionGuard actionGuard) {
        this.partStockService = partStockService;
        this.ledgerQuery = ledgerQuery;
        this.partMapper = partMapper;
        this.deviceMapper = deviceMapper;
        this.accessGuard = accessGuard;
        this.actionGuard = actionGuard;
    }

    /** 请求明细（解析后的强类型视图）。 */
    private record Item(long partId, BigDecimal qty) {
    }

    // ================================================================ RESERVE

    /**
     * 预留（`POST /orders/{id}/parts/reservations`）。
     *
     * @param orderId   工单 id
     * @param rawBody   原始请求体
     * @param idemKey   `Idempotency-Key`
     * @param principal 已认证主体
     * @return 响应或幂等回放
     */
    @Transactional
    public Object reserve(Long orderId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_PART_RESERVE, idemKey,
                "POST", "/api/orders/" + orderId + "/parts/reservations", rawBody, "part_stock_txn");
        if (ticket.replay()) {
            return ticket.replayData();
        }
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, RESERVE_ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);
        requireStatus(order, RESERVE_STATUS, false, "预留");
        Device device = deviceMapper.findActiveById(order.deviceId);
        Integer expectedVersion = JsonBody.intOrNull(root, "expectedVersion");
        if (expectedVersion != null && expectedVersion != (order.version == null ? 0 : order.version)) {
            throw ConflictException.staleVersion(order.version == null ? 0 : order.version);
        }
        List<Item> items = parseItems(root);
        List<PartMovementLine> lines = new ArrayList<>(items.size());
        List<Long> partIds = new ArrayList<>(items.size());
        for (Item item : items) {
            Part part = partMapper.findActiveById(item.partId());
            PartCompatibility.requireSelectable(part, device);
            lines.add(toLine(partStockService.reserve(order, part, item.qty(), requestId)));
            partIds.add(part.getId());
        }
        PartReserveResponse response = new PartReserveResponse(orderId, lines,
                ledgerQuery.usageSummaries(orderId, partIds));
        actionGuard.succeed(ticket, response, "part_stock_txn", firstTxnId(lines));
        return response;
    }

    // ================================================================ CONSUME

    /**
     * 消耗（`POST /orders/{id}/parts/consumptions`）。
     */
    @Transactional
    public Object consume(Long orderId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_PART_CONSUME, idemKey,
                "POST", "/api/orders/" + orderId + "/parts/consumptions", rawBody, "part_stock_txn");
        if (ticket.replay()) {
            return ticket.replayData();
        }
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, CONSUME_ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);
        requireStatus(order, CONSUME_STATUS, false, "消耗");
        List<Item> items = parseItems(root);
        List<PartMovementLine> lines = new ArrayList<>(items.size());
        for (Item item : items) {
            Part part = requirePart(item.partId());
            lines.add(toLine(partStockService.consume(order, part, item.qty(), requestId)));
        }
        PartConsumeResponse response = new PartConsumeResponse(orderId, lines,
                ledgerQuery.allReservedSettled(orderId));
        actionGuard.succeed(ticket, response, "part_stock_txn", firstTxnId(lines));
        return response;
    }

    // ================================================================ RETURN

    /**
     * 退回（`POST /orders/{id}/parts/returns`）。
     */
    @Transactional
    public Object returnStock(Long orderId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_PART_RETURN, idemKey,
                "POST", "/api/orders/" + orderId + "/parts/returns", rawBody, "part_stock_txn");
        if (ticket.replay()) {
            return ticket.replayData();
        }
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, RETURN_ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));
        int reasonCode = requireReason(root, true);
        String reasonNote = requireReasonNote(root, reasonCode);
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);
        requireStatus(order, RETURN_STATUS, false, "退回");
        List<Item> items = parseItems(root);
        List<PartMovementLine> lines = new ArrayList<>(items.size());
        List<Long> partIds = new ArrayList<>(items.size());
        for (Item item : items) {
            Part part = requirePart(item.partId());
            lines.add(toLine(partStockService.returnStock(order, part, item.qty(), reasonCode,
                    reasonNote, requestId)));
            partIds.add(part.getId());
        }
        PartReturnResponse response = new PartReturnResponse(orderId, lines,
                ledgerQuery.usageSummaries(orderId, partIds));
        actionGuard.succeed(ticket, response, "part_stock_txn", firstTxnId(lines));
        return response;
    }

    // ================================================================ RELEASE

    /**
     * 释放（`POST /orders/{id}/parts/releases`）：`reasonCode` 省略按 `4`（`ck_pst_reason` 要求非空）。
     */
    @Transactional
    public Object release(Long orderId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_PART_RELEASE, idemKey,
                "POST", "/api/orders/" + orderId + "/parts/releases", rawBody, "part_stock_txn");
        if (ticket.replay()) {
            return ticket.replayData();
        }
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, RELEASE_ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));
        // 省略 → 4（其他）；显式传入必须 1~4
        int reasonCode = requireReason(root, false);
        String reasonNote = requireReasonNote(root, reasonCode);
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);
        requireStatus(order, RELEASE_STATUS, true, "释放");
        List<Item> items = parseItems(root);
        List<PartMovementLine> lines = new ArrayList<>(items.size());
        for (Item item : items) {
            // 释放不要求配件仍启用（停用件也必须能释放），但仍要求主数据存在
            requirePart(item.partId());
            lines.add(toLine(partStockService.release(order, item.partId(), item.qty(), reasonCode,
                    reasonNote, requestId)));
        }
        PartReleaseResponse response = new PartReleaseResponse(orderId, lines,
                ledgerQuery.outstanding(orderId).stream()
                        .map(row -> new com.wxxm.vo.PartOutstandingLine(row.partId,
                                money(row.outstanding)))
                        .toList());
        actionGuard.succeed(ticket, response, "part_stock_txn", firstTxnId(lines));
        return response;
    }

    // ================================================================ 参数

    private static List<Item> parseItems(JsonNode root) {
        List<JsonNode> raw = JsonBody.arrayOrEmpty(root, "items");
        if (raw.isEmpty()) {
            throw new BadRequestException("items 必填，至少 1 行");
        }
        if (raw.size() > MAX_ITEMS) {
            throw new BadRequestException("items 最多 " + MAX_ITEMS + " 行");
        }
        Set<Long> seen = new HashSet<>();
        List<Item> items = new ArrayList<>(raw.size());
        for (JsonNode element : raw) {
            JsonBody.rejectUnknown(element, ITEM_ALLOWED, "items[]");
            Long partId = JsonBody.longOrNull(element, "partId");
            if (partId == null || partId <= 0) {
                throw new BadRequestException("items[].partId 必填且必须为正整数");
            }
            if (!seen.add(partId)) {
                // 同请求内重复 partId 会让同一 biz_key 出现两行：第二行必撞 uk_pst_biz_key
                throw new BadRequestException("items[].partId 不得重复：" + partId);
            }
            BigDecimal qty = JsonBody.decimalOrNull(element, "qty");
            if (qty == null || qty.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BadRequestException("items[].qty 必填且必须大于 0");
            }
            if (qty.compareTo(PartStockService.MAX_QTY) > 0) {
                throw new BadRequestException("items[].qty 不得超过 " + PartStockService.MAX_QTY.toPlainString());
            }
            if (qty.stripTrailingZeros().scale() > QTY_SCALE) {
                throw new BadRequestException("items[].qty 最多 2 位小数");
            }
            items.add(new Item(partId, qty.setScale(QTY_SCALE, RoundingMode.UNNECESSARY)));
        }
        return items;
    }

    /**
     * 原因码闭集：`RETURN` 必填；`RELEASE` 省略按 `4`。
     */
    private static int requireReason(JsonNode root, boolean required) {
        Integer code = JsonBody.intOrNull(root, "reasonCode");
        if (code == null) {
            if (required) {
                throw new BadRequestException("reasonCode 必填（1 换件失败 / 2 错件 / 3 质检退回清点 / 4 其他）");
            }
            return 4;
        }
        if (code < 1 || code > 4) {
            throw new BadRequestException("reasonCode 必须是 1~4");
        }
        return code;
    }

    private static String requireReasonNote(JsonNode root, int reasonCode) {
        String note = JsonBody.optionalStr(root, "reasonNote", 255);
        if (reasonCode == 4 && (note == null || note.isBlank())) {
            throw new BadRequestException("reasonCode=4 时 reasonNote 必填");
        }
        return note;
    }

    private Part requirePart(long partId) {
        Part part = partMapper.findById(partId);
        if (part == null) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "配件不存在：" + partId);
        }
        return part;
    }

    /**
     * 状态前置：`70` 恒为终态；`80` 仅当端点显式允许（释放）才不是终态。
     */
    private static void requireStatus(RepairOrder order, Set<Integer> allowed, boolean allow80, String action) {
        int status = order.status;
        if (status == 70 || (status == 80 && !allow80)) {
            throw new BusinessException(ApiCode.TERMINAL_STATE, "订单已处于终态，不能" + action + "配件",
                    Map.of("reason", "PART_MOVEMENT_STATUS", "statusCode", status));
        }
        if (!allowed.contains(status)) {
            throw new BusinessException(ApiCode.ILLEGAL_TRANSITION,
                    "订单当前状态（" + status + "）不允许" + action + "配件",
                    Map.of("reason", "PART_MOVEMENT_STATUS", "statusCode", status));
        }
    }

    private static PartMovementLine toLine(PartStockService.MovementOutcome outcome) {
        BigDecimal available = outcome.qtyOnHand().subtract(outcome.qtyReserved());
        return new PartMovementLine(outcome.partId(), money(outcome.qty()), money(outcome.qtyOnHand()),
                money(outcome.qtyReserved()), money(available),
                outcome.txnId() == null ? 0L : outcome.txnId(), outcome.replayed());
    }

    private static Long firstTxnId(List<PartMovementLine> lines) {
        for (PartMovementLine line : lines) {
            if (line.txnId() > 0) {
                return line.txnId();
            }
        }
        return null;
    }

    private static String money(BigDecimal value) {
        return AmountCalculator.money(value == null ? BigDecimal.ZERO : value);
    }
}
