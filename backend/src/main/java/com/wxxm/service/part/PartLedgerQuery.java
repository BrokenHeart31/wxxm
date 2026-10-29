package com.wxxm.service.part;

import com.wxxm.mapper.PartLedgerMapper;
import com.wxxm.mapper.PartUsageMapper;
import com.wxxm.service.quote.AmountCalculator;
import com.wxxm.vo.OutstandingPartRow;
import com.wxxm.vo.PartUsageQtyRow;
import com.wxxm.vo.PartUsageSummary;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 配件台账的**只读查询**（`T-P210`）：未结预留、累计汇总、是否已结清。
 *
 * <p>本类不写库，只负责把"哪个字段才是判据"这件事集中到一个地方，避免每个端点各写一遍：
 * <ul>
 *   <li>**未结预留** = `part_stock_txn` 台账聚合（`2−3−4`），`part_usage.reserved_qty` 是累计值不含释放（`V9-3`）；</li>
 *   <li>**累计预留/消耗/退回** = `part_usage`，仅用于展示与报告，不参与"是否还有预留"的判断；</li>
 *   <li>数量出网统一 2 位小数字符串（`DECIMAL(12,2)` 同口径）。</li>
 * </ul>
 */
@Component
public class PartLedgerQuery {

    private final PartLedgerMapper partLedgerMapper;
    private final PartUsageMapper partUsageMapper;

    public PartLedgerQuery(PartLedgerMapper partLedgerMapper, PartUsageMapper partUsageMapper) {
        this.partLedgerMapper = partLedgerMapper;
        this.partUsageMapper = partUsageMapper;
    }

    /** 本单未结预留逐配件明细（空集 = 已结清）。 */
    public List<OutstandingPartRow> outstanding(Long orderId) {
        List<OutstandingPartRow> rows = partLedgerMapper.findOutstanding(orderId);
        return rows == null ? List.of() : rows;
    }

    /** 本单某配件的未结预留（无流水 = 0）。 */
    public BigDecimal outstandingOf(Long orderId, Long partId) {
        BigDecimal value = partLedgerMapper.findOutstandingOfPart(orderId, partId);
        return value == null ? BigDecimal.ZERO : value;
    }

    /** 台账聚合是否已无未结预留（`COMPLETE_REPAIR` 前置的同一判据）。 */
    public boolean allReservedSettled(Long orderId) {
        return outstanding(orderId).isEmpty();
    }

    /** 指定配件的累计汇总（无行时返回全 0，用于响应展示，不伪造"已预留"）。 */
    public List<PartUsageSummary> usageSummaries(Long orderId, List<Long> partIds) {
        List<PartUsageSummary> result = new ArrayList<>(partIds.size());
        for (Long partId : partIds) {
            PartUsageQtyRow row = partUsageMapper.findByOrderAndPart(orderId, partId);
            result.add(new PartUsageSummary(partId,
                    money(row == null ? null : row.reservedQty),
                    money(row == null ? null : row.consumedQty),
                    money(row == null ? null : row.returnedQty)));
        }
        return List.copyOf(result);
    }

    private static String money(BigDecimal value) {
        return AmountCalculator.money(value == null ? BigDecimal.ZERO : value);
    }
}
