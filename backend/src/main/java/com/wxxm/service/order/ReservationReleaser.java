package com.wxxm.service.order;

import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BizKeyConflictException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConcurrentInsertConflictException;
import com.wxxm.common.ApiCode;
import com.wxxm.entity.PartStock;
import com.wxxm.mapper.PartLedgerMapper;
import com.wxxm.mapper.PartStockMapper;
import com.wxxm.vo.OutstandingPartRow;
import com.wxxm.vo.PartTxnKeyRow;
import org.springframework.dao.DataIntegrityViolationException;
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
 *
 * <p><b>`uk_pst_biz_key` 冲突的三分语义</b>（`api-spec §3.2`；审计 `A-07` 修复点）：
 * <ol>
 *   <li>同键**同参**（同单/同件/同网点/同原因/同数量）→ 说明这次释放已经发生过，**跳过写入**即为幂等成功
 *       ——绝不重复扣减 `qty_reserved`；</li>
 *   <li>同键**异参** → `422` + `4202` + `data.reason=BIZ_KEY_CONFLICT`（客户端把一个 `requestId` 用在了
 *       两次不同写入上，不可重试）；</li>
 *   <li>并发撞键（另一事务刚提交同键行）→ `409` + `4202` + `CONCURRENT_INSERT_CONFLICT`（可重试）。
 *       本事务已扣减预留，故**必须整体回滚**，不能在这里"吃掉"异常。</li>
 * </ol>
 * 此前第 2/3 类会以 `DataIntegrityViolationException` 冒到兜底处理器变成 `500`，库内虽无重复数据，
 * 但客户端无法区分"该换 requestId"与"服务端炸了"。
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
            // 业务键：orderId:partId:3:requestId（P-I2）。先查后写，避免"重复释放把预留扣两次"。
            String bizKey = bizKeyOf(orderId, row.partId, requestId);
            PartTxnKeyRow existing = partLedgerMapper.findTxnByBizKey(bizKey);
            if (existing != null) {
                if (sameRelease(existing, orderId, row.partId, branchId, reasonCode, qty)) {
                    // 同键同参：本次释放**已经发生过**（客户端重试/上层重复调用），跳过写入即为幂等成功
                    continue;
                }
                throw new BizKeyConflictException("业务键 " + bizKey + " 已被参数不同的释放流水占用，"
                        + "请更换 requestId 后重试");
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
            txn.bizKey = bizKey;
            txn.operator = actor;
            try {
                partLedgerMapper.insertReleaseTxn(txn);
            } catch (DataIntegrityViolationException conflict) {
                // 并发：另一事务刚插了同键行（本事务已扣减预留 → 必须整体回滚，不在这里"吃掉"异常）。
                // 回读必须走**当前读**（FOR UPDATE）：普通 SELECT 在 REPEATABLE READ 下是快照读，
                // 看不到本事务开始后才提交的并发行，会把 409 永远误判成 422。
                PartTxnKeyRow raced;
                try {
                    raced = partLedgerMapper.findTxnByBizKeyForUpdate(bizKey);
                } catch (org.springframework.dao.PessimisticLockingFailureException lockFailure) {
                    // 1062 的失败 INSERT 会留下共享锁，随后的 FOR UPDATE 要排他锁 → 两个并发重试可能互等而死锁
                    // （MySQL 1213/1205）。这仍是"并发冲突"而非服务端故障：本事务已扣减预留，整体回滚后
                    // 让客户端退避重试即可，**不能冒成 500**。
                    throw new ConcurrentInsertConflictException("并发写入该业务键时发生锁冲突，请重试");
                }
                if (raced != null && sameRelease(raced, orderId, row.partId, branchId, reasonCode, qty)) {
                    throw new ConcurrentInsertConflictException(
                            "相同业务键的释放流水已由并发请求写入，请重新获取订单详情后重试");
                }
                throw new BizKeyConflictException("业务键 " + bizKey + " 已被参数不同的释放流水占用，"
                        + "请更换 requestId 后重试");
            }
            released.add(row.partId);
        }
        return List.copyOf(released);
    }

    /** 业务键口径（`orderId:partId:3:requestId`，与 `V5` 注释及 `api-spec §6` 一致）。 */
    private static String bizKeyOf(Long orderId, Long partId, String requestId) {
        return orderId + ":" + partId + ":3:" + requestId;
    }

    /**
     * 已有流水与本次写入意图是否**完全同参**（决定"幂等跳过"还是"业务键冲突"）。
     *
     * @param existing   库内已有行
     * @param orderId    工单 id
     * @param partId     配件 id
     * @param branchId   网点 id
     * @param reasonCode 原因码
     * @param qty        释放量
     * @return true = 同键同参（可安全跳过）
     */
    private static boolean sameRelease(PartTxnKeyRow existing, Long orderId, Long partId, Long branchId,
                                       int reasonCode, BigDecimal qty) {
        return existing.txnType != null && existing.txnType == 3
                && java.util.Objects.equals(existing.orderId, orderId)
                && java.util.Objects.equals(existing.partId, partId)
                && java.util.Objects.equals(existing.branchId, branchId)
                && java.util.Objects.equals(existing.reasonCode, reasonCode)
                && existing.qty != null && existing.qty.compareTo(qty) == 0;
    }

    private static BigDecimal nullSafe(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
