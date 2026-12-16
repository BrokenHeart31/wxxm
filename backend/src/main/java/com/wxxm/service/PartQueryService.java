package com.wxxm.service;

import com.wxxm.common.PageQuery;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.domain.device.DeviceKind;
import com.wxxm.domain.device.PartCompatibility;
import com.wxxm.entity.Device;
import com.wxxm.entity.Part;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.entity.PartStock;
import com.wxxm.mapper.PartMapper;
import com.wxxm.mapper.PartStockMapper;
import com.wxxm.security.DataScope;
import com.wxxm.vo.PageResult;
import com.wxxm.vo.PartItem;
import com.wxxm.vo.PartStockView;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 配件查询（`GET /api/parts` 与 `GET /api/parts/{id}/stock`，endpoints-quote-part §8 / §9）。
 *
 * <p>本服务**只读**：零写入、无事务、无幂等键。两条端点的入参校验全在这里做，控制器只做参数绑定：
 * <ul>
 *   <li>`size ≤ 100`、`current ≥ 1`、`keyword` 长度 ≤ 64、`status ∈ {0,1}` —— 违者 400；</li>
 *   <li>库存查询的 `branchId` 由 {@link DataScope#resolveBranch(Long)} 收敛，跨网点且非 MGR/ADMIN → 403；</li>
 *   <li>配件不存在或已软删 → 404；库存无行 → 返回全 0 且 `stockInitialized=false`，**不造行**。</li>
 * </ul>
 */
@Service
public class PartQueryService {

    /** 契约 §8 ④：`keyword` 长度上限 64。 */
    private static final int MAX_KEYWORD_LENGTH = 64;
    /** 出网精度：数量与金额统一 2 位小数（与 `DECIMAL(12,2)` 列同口径）。 */
    private static final int MONEY_SCALE = 2;
    /** 无库存行时的零值字符串。 */
    private static final String ZERO = "0.00";

    private final PartMapper partMapper;
    private final PartStockMapper partStockMapper;
    private final DeviceMapper deviceMapper;
    private final OrderAccessGuard orderAccess;

    public PartQueryService(PartMapper partMapper, PartStockMapper partStockMapper,
                            DeviceMapper deviceMapper, OrderAccessGuard orderAccess) {
        this.partMapper = partMapper;
        this.partStockMapper = partStockMapper;
        this.deviceMapper = deviceMapper;
        this.orderAccess = orderAccess;
    }

    /**
     * 配件主数据分页查询。
     *
     * @param keyword 模糊匹配 code / name，可为 null（已 trim；长度 > 64 时 400）
     * @param status  1 启用 / 0 停用，可为 null（其它值 400）
     * @param current 页码，从 1 开始
     * @param size    每页条数，1 ~ 100
     * @return 分页结果（refPrice 为 2 位小数字符串）
     */
    public PageResult<PartItem> listParts(String keyword, Integer status, long current, long size,
                                        String requestedKind, String category, Long orderId,
                                        boolean settlement, AuthPrincipal principal) {
        PageQuery page = PageQuery.of(current, size);
        if (status != null && status != 0 && status != 1) {
            throw new BadRequestException("status 只能是 0 或 1");
        }
        String normalizedKeyword = normalizeKeyword(keyword);
        String normalizedCategory = category == null || category.isBlank() ? null : category.strip();
        if (normalizedCategory != null && normalizedCategory.length() > 32) {
            throw new BadRequestException("配件子类不能超过 32 个字符");
        }
        if (settlement && orderId == null) {
            throw new BadRequestException("请先选择工单再查看本单配件记录");
        }
        Device device = deviceFor(orderId, principal);
        DeviceKind kind = settlement ? null : orderId == null ? DeviceKind.parse(requestedKind) : device == null ? null : device.deviceKind;
        boolean candidates = orderId != null && !settlement;
        Long settlementOrderId = settlement ? orderId : null;

        // total 永远是真实 COUNT(*)：极端页码只让当前页为空，绝不把 total 谎报成 0（QA115R2-D05）
        long total = partMapper.countPage(normalizedKeyword, status, kind, normalizedCategory, candidates, settlementOrderId);
        if (total == 0) {
            return PageResult.of(List.of(), 0L, current, size);
        }
        List<Part> rows = partMapper.findPage(normalizedKeyword, status, kind, normalizedCategory, candidates, settlementOrderId, page.offset(), (int) size);
        List<PartItem> records = rows.stream().map(part -> toItem(part, device, orderId != null, settlement)).toList();
        return PageResult.of(records, total, current, size);
    }

    /**
     * 单配件在某网点的库存余额。
     *
     * @param partId            配件 id
     * @param requestedBranchId 请求的网点 id（null = 默认本人网点）
     * @param scope             调用主体的数据范围（由 {@code DataScopeResolver} 从令牌推导）
     * @return 余额（含服务端计算的 available）
     * @throws ForbiddenException 跨网点且无跨网点权限；或主体无所属网点
     * @throws NotFoundException  配件不存在或已软删
     */
    /** 一页一次读取，未建账和数量为零沿用单项查询语义。 */
    public List<PartStockView> stocks(List<Long> ids, DataScope scope) {
        if (ids == null || ids.isEmpty() || ids.size() > 100 ||
                ids.stream().anyMatch(id -> id == null || id < 1)) {
            throw new BadRequestException("请选择 1 至 100 个配件");
        }
        Long branch = scope.resolveBranch(null);
        if (branch == null) throw new ForbiddenException("当前账号未分配网点");
        return partStockMapper.findForBranch(ids, branch).stream()
                .map(row -> balance(row.getPartId(), branch, row.getId() == null ? null : row))
                .toList();
    }

    public PartStockView stockOf(long partId, Long requestedBranchId, DataScope scope) {
        // 先做授权（网点收敛）再探存在性：越权方不应通过 404/200 的差异探测其它网点是否有某配件
        Long branchId = scope.resolveBranch(requestedBranchId);
        if (branchId == null) {
            throw new ForbiddenException("当前主体无所属网点，无法查询库存");
        }
        Part part = partMapper.findActiveById(partId);
        if (part == null) {
            throw new NotFoundException("配件不存在");
        }
        PartStock stock = partStockMapper.findByPartAndBranch(partId, branchId);
        return balance(part.getId(), branchId, stock);
    }

    private static PartStockView balance(Long id, Long branchId, PartStock stock) {
        if (stock == null) {
            return new PartStockView(id, branchId, ZERO, ZERO, ZERO, 0, false, null);
        }
        BigDecimal onHand = nullSafe(stock.getQtyOnHand());
        BigDecimal reserved = nullSafe(stock.getQtyReserved());
        BigDecimal available = onHand.subtract(reserved);
        return new PartStockView(id, branchId, money(onHand), money(reserved), money(available),
                stock.getVersion() == null ? 0 : stock.getVersion(), true, stock.getUpdatedAt());
    }

    private Device deviceFor(Long orderId, AuthPrincipal principal) {
        if (orderId == null) return null;
        RepairOrder order = orderAccess.requireExisting(orderId);
        orderAccess.requireRead(order, principal);
        return deviceMapper.findActiveById(order.deviceId);
    }

    private static PartItem toItem(Part part, Device device, boolean forOrder, boolean settlement) {
        PartCompatibility compatibility = forOrder ? PartCompatibility.assess(part, device) : null;
        return new PartItem(part.getId(), part.getCode(), part.getName(), part.getUnit(),
                money(part.getRefPrice()), part.getStatus(), part.getDeviceKind(), part.getCategory(),
                part.getCompatibleBrand(), part.getCompatibleModel(), compatibility,
                settlement || (compatibility != null && compatibility.selectable(device)));
    }

    private static String normalizeKeyword(String keyword) {
        if (keyword == null) {
            return null;
        }
        String trimmed = keyword.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_KEYWORD_LENGTH) {
            throw new BadRequestException("keyword 长度不得超过 " + MAX_KEYWORD_LENGTH);
        }
        return trimmed;
    }

    private static BigDecimal nullSafe(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    /** `BigDecimal -> "x.xx"`：统一 2 位小数，避免撞上科学计数法或浮点尾差。 */
    private static String money(BigDecimal value) {
        return nullSafe(value).setScale(MONEY_SCALE, RoundingMode.HALF_UP).toPlainString();
    }
}
