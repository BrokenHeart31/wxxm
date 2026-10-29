package com.wxxm.service.order;

import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.ApiCode;
import com.wxxm.entity.PartStock;
import com.wxxm.mapper.PartLedgerMapper;
import com.wxxm.mapper.PartStockMapper;
import com.wxxm.vo.OutstandingPartRow;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * `/actions` 的**内部释放路径**：把某单的未结预留全部释放（`RELEASE(3)`）。
 *
 * <p>副作用触发点（`endpoints-order.md §12.1` + `§6.3`）：B2（30→20 报价作废）、B3（40→30）、
 * E4（20→80 取消）、E1（NFF 结案）、E2（拒修）。
 *
 * <p>三条口径：
 * <ol>
 *   <li>判据用**台账聚合**（`part_stock_txn` 的 `2 − 3 − 4`），**不用** `part_usage.reserved_qty`
 *       ——后者是累计值不含释放（`V9-3`），拿它当判据会把已释放的当成仍占用；</li>
 *   <li>逐行条件更新 `WHERE qty_reserved >= ?`，0 行 → `4201` 并整事务回滚（不留半成品）；</li>
 *   <li>**只减 `qty_reserved`，不碰 `qty_on_hand`**；`part_usage` **不写**。</li>
 * </ol>
 *
 * <p>与 `T-P210` 的关系：本类只服务"动作码的副作用"，`POST /parts/releases` 端点的入参校验、内层
 * `biz_key` 幂等回放、`reasonNote` 必填等由 `T-P210` 在端点层实现，**两者共享 SQL 口径但不重复实现**。
 */
@Component
public class ReservationReleaser {

    /** `RELEASE` 的原因闭集（`09 §4.6` 的 3 段：1 报价作废 / 2 订单取消 / 3 换件 / 4 其他）。 */
    public static final int REASON_QUOTE_VOID = 1;
    public static final int REASON_ORDER_CANCELLED = 2;
    public static final int REASON_PARTS_SWAPPED = 3;
    public static final int REASON_OTHER = 4;

    private static final int SCALE = 2;

    private final PartLedgerMapper partLedgerMapper;
    private final PartStockMapper partStockMapper;

    public ReservationReleaser(PartLedgerMapper partLedgerMapper, PartStockMapper partStockMapper) {
        this.partLedgerMapper = partLedgerMapper;
        this.partStockMapper = partStockMapper;
    }

    /**
     * 释放本单全部未结预留。
     *
     * @param orderId    工单 id
     * @param branchId   工单所属网点（`part_stock.branch_id`）
     * @param reasonCode 原因码（1 报价作废 / 2 订单取消 / 3 换件 / 4 其他）
     * @param requestId  请求体 `requestId`（进 `biz_key` 第 4 段）
     * @return 已释放的配件 id 列表（空列表 = 本来没有未结预留，属正常业务而非失败）
     * @throws BusinessException `4201`：条件更新 0 行（预留量已被并发改动），整事务回滚
     */
    public List<Long> releaseAll(Long orderId, Long branchId, int reasonCode, String requestId) {
        List<OutstandingPartRow> outstanding = partLedgerMapper.findOutstanding(orderId);
        if (outstanding == null || outstanding.isEmpty()) {
            return List.of();
        }
        String actor = AuditActor.current();
        List<Long> released = new ArrayList<>();
        for (OutstandingPartRow row : outstanding) {
            BigDecimal qty = row.outstanding == null ? BigDecimal.ZERO : row.outstanding;
            if (qty.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            PartStock stock = partStockMapper.findByPartAndBranch(row.partId, branchId);
            if (stock == null) {
                // 有流水却无余额行：数据不一致，属于必须暴露的缺陷（不是静默跳过）
                throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                        "配件 " + row.partId + " 存在预留流水但缺少库存余额行，无法释放");
            }
            BigDecimal beforeReserved = nullSafe(stock.getQtyReserved());
            BigDecimal beforeOnHand = nullSafe(stock.getQtyOnHand());
            int affected = partLedgerMapper.releaseStock(row.partId, branchId, qty, actor);
            if (affected != 1) {
                // 条件 UPDATE 0 行 = 预留量已被并发减少，整事务回滚（不留半成品）
                throw new BusinessException(ApiCode.STOCK_INSUFFICIENT,
                        "配件 " + row.partId + " 的预留量不足，释放失败（需 " + qty.toPlainString() + "）");
            }
            PartLedgerMapper.ReleaseTxnRow txn = new PartLedgerMapper.ReleaseTxnRow();
            txn.partId = row.partId;
            txn.branchId = branchId;
            txn.orderId = orderId;
            txn.qty = qty.setScale(SCALE, java.math.RoundingMode.HALF_UP);
            txn.beforeOnHand = beforeOnHand;
            txn.afterOnHand = beforeOnHand;
            txn.beforeReserved = beforeReserved;
            txn.afterReserved = beforeReserved.subtract(txn.qty);
            txn.reasonCode = reasonCode;
            txn.bizKey = orderId + ":" + row.partId + ":3:" + requestId;
            txn.operator = actor;
            partLedgerMapper.insertReleaseTxn(txn);
            released.add(row.partId);
        }
        return List.copyOf(released);
    }

    private static BigDecimal nullSafe(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
