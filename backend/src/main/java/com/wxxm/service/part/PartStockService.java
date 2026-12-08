package com.wxxm.service.part;

import com.wxxm.common.ApiCode;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BizKeyConflictException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConcurrentInsertConflictException;
import com.wxxm.entity.Part;
import com.wxxm.entity.PartStock;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.PartLedgerMapper;
import com.wxxm.mapper.PartStockMapper;
import com.wxxm.mapper.PartUsageMapper;
import com.wxxm.service.order.ReservationReleaser;
import com.wxxm.vo.PartTxnKeyRow;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Map;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * 配件库存**写入口**（`T-P204` 的 `CONSUME` + `T-P210` 的 `RESERVE`/`RETURN`/`RELEASE`）。
 *
 * <p>本类是**唯一**直接改 `part_stock` 的业务服务（释放例外：`RELEASE` 复用
 * {@link ReservationReleaser#releaseOne} ，那条路径同时服务 `/actions` 的副作用，
 * 不允许再写第二套释放 SQL）。
 *
 * <p>每条移动严格按以下顺序执行，任一步失败都抛异常让**整个请求事务回滚**：
 * <ol>
 *   <li>内层业务键预读（同参重放 → 返回首次流水，不重复扣减）；</li>
 *   <li>条件 UPDATE 库存（`WHERE version=? AND <数量守卫>`），0 行先重读区分"不足"与"竞态"；</li>
 *   <li>插入 `part_stock_txn`（`ck_pst_after_nonneg` / `ck_pst_reason` 兜底）；</li>
 *   <li>`part_usage` 累计（预留/消耗/退回；`RELEASE` 不写，`V9-3`）。</li>
 * </ol>
 *
 * <p><b>不得</b>把"条件 UPDATE"改回"先 SELECT 再 UPDATE 绝对值"：并发下会超卖/负库存。
 */
@Service
public class PartStockService {

    /** 单行数量上限（`ck_qi_qty` 同口径；端点层先校验，这里再兜一层）。 */
    public static final BigDecimal MAX_QTY = new BigDecimal("9999.99");

    private static final int TXN_RESERVE = 2;
    private static final int TXN_CONSUME = 4;
    private static final int TXN_RETURN = 5;
    /** 版本竞态最多重试次数（每次重读余额行；不足则直接 4201）。 */
    private static final int MAX_ATTEMPTS = 3;
    private static final int MONEY_SCALE = 2;

    private final PartStockMapper partStockMapper;
    private final PartLedgerMapper partLedgerMapper;
    private final PartUsageMapper partUsageMapper;
    private final ReservationReleaser reservationReleaser;

    public PartStockService(PartStockMapper partStockMapper,
                            PartLedgerMapper partLedgerMapper,
                            PartUsageMapper partUsageMapper,
                            ReservationReleaser reservationReleaser) {
        this.partStockMapper = partStockMapper;
        this.partLedgerMapper = partLedgerMapper;
        this.partUsageMapper = partUsageMapper;
        this.reservationReleaser = reservationReleaser;
    }

    /**
     * 一次库存移动的结果（响应层只做格式化，不再回读数据库）。
     *
     * @param partId      配件 id
     * @param qty         本次数量
     * @param qtyOnHand   **移动后**在手量
     * @param qtyReserved **移动后**预留量
     * @param txnId       流水 id（重放时是首次流水）
     * @param replayed    是否命中内层业务键同参重放
     */
    public record MovementOutcome(long partId, BigDecimal qty, BigDecimal qtyOnHand,
                                  BigDecimal qtyReserved, Long txnId, boolean replayed) {
    }

    // ================================================================ RESERVE

    /**
     * 预留（`POST /orders/{id}/parts/reservations`）。
     *
     * @param order     工单（状态/网点已由端点层校验）
     * @param part      配件（启用状态已由端点层校验）
     * @param qty       数量（`> 0`）
     * @param requestId 请求标识（进 `biz_key`）
     * @return 移动结果
     */
    public MovementOutcome reserve(RepairOrder order, Part part, BigDecimal qty, String requestId) {
        long branchId = branchOf(order);
        String bizKey = bizKeyOf(order.id, part.getId(), TXN_RESERVE, requestId);
        MovementOutcome replayed = replay(bizKey, order.id, part.getId(), branchId, TXN_RESERVE,
                qty, null);
        if (replayed != null) {
            return replayed;
        }
        String actor = AuditActor.current();
        // 统一加锁顺序：先 part_usage，再 part_stock（与 consume/return 一致），避免反向加锁成环。
        // 若库存不足，整个事务回滚，part_usage 的累加不会留下。
        partUsageMapper.reserve(order.id, part.getId(), branchId, qty,
                nullSafe(part.getRefPrice()), actor);
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            // 第一次用普通读；版本竞态后的重读必须走**当前读**（FOR UPDATE）。
            // 否则 REPEATABLE READ 的一致性快照会一直返回旧版本，重试注定失败并误报 409。
            PartStock stock = attempt == 0
                    ? partStockMapper.findByPartAndBranch(part.getId(), branchId)
                    : partStockMapper.findByPartAndBranchForUpdate(part.getId(), branchId);
            if (stock == null) {
                throw new BusinessException(ApiCode.STOCK_INSUFFICIENT,
                        "配件 " + part.getId() + " 在该网点没有库存余额行，无法预留",
                        Map.of("available", "0.00", "requested", qty.toPlainString()));
            }
            BigDecimal beforeOnHand = nullSafe(stock.getQtyOnHand());
            BigDecimal beforeReserved = nullSafe(stock.getQtyReserved());
            BigDecimal available = beforeOnHand.subtract(beforeReserved);
            if (available.compareTo(qty) < 0) {
                throw new BusinessException(ApiCode.STOCK_INSUFFICIENT,
                        "配件 " + part.getId() + " 可用量不足（可用 " + available.toPlainString()
                                + "，请求 " + qty.toPlainString() + "）",
                        Map.of("available", available.toPlainString(), "requested", qty.toPlainString()));
            }
            int affected = partStockMapper.reserveStock(part.getId(), branchId, qty,
                    versionOf(stock), actor);
            if (affected != 1) {
                continue; // 版本竞态：重读后重试（不足会走上面的 4201）
            }
            BigDecimal afterOnHand = beforeOnHand;
            BigDecimal afterReserved = beforeReserved.add(qty);
            Long txnId = insertTxn(order.id, part.getId(), branchId, TXN_RESERVE, qty,
                    beforeOnHand, afterOnHand, beforeReserved, afterReserved, null, null,
                    bizKey, actor);
            return new MovementOutcome(part.getId(), qty, afterOnHand, afterReserved, txnId, false);
        }
        throw new ConcurrentInsertConflictException("库存预留时发生并发冲突，请重新获取订单详情后重试");
    }

    // ================================================================ CONSUME

    /**
     * 消耗（`POST /orders/{id}/parts/consumptions`）：`qty_on_hand` 与 `qty_reserved` **同减**。
     *
     * @param order     工单
     * @param part      配件
     * @param qty       数量
     * @param requestId 请求标识
     * @return 移动结果
     */
    public MovementOutcome consume(RepairOrder order, Part part, BigDecimal qty, String requestId) {
        long branchId = branchOf(order);
        String bizKey = bizKeyOf(order.id, part.getId(), TXN_CONSUME, requestId);
        MovementOutcome replayed = replay(bizKey, order.id, part.getId(), branchId, TXN_CONSUME,
                qty, null);
        if (replayed != null) {
            return replayed;
        }
        String actor = AuditActor.current();
        // 先做**只读**数量前置：库存明显不足时不得先写 part_usage（否则失败路径会在事务内留下可观察的半成品）
        PartStock stock = partStockMapper.findByPartAndBranch(part.getId(), branchId);
        if (stock == null) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                    "配件 " + part.getId() + " 缺少库存余额行，无法消耗");
        }
        BigDecimal beforeOnHand = nullSafe(stock.getQtyOnHand());
        BigDecimal beforeReserved = nullSafe(stock.getQtyReserved());
        if (beforeOnHand.compareTo(qty) < 0 || beforeReserved.compareTo(qty) < 0) {
            throw new BusinessException(ApiCode.STOCK_INSUFFICIENT,
                    "配件 " + part.getId() + " 库存不足（在手 " + beforeOnHand.toPlainString()
                            + "，预留 " + beforeReserved.toPlainString() + "，请求 " + qty.toPlainString() + "）");
        }
        // 累计口径判"未预留不能消耗"：条件 UPDATE 0 行 = 该单在该件上没有可消耗的累计预留
        if (partUsageMapper.consume(order.id, part.getId(), qty, actor) != 1) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                    "配件 " + part.getId() + " 未预留或累计预留不足，不能消耗");
        }
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            int affected = partStockMapper.consumeStock(part.getId(), branchId, qty,
                    versionOf(stock), actor);
            if (affected == 1) {
                BigDecimal afterOnHand = beforeOnHand.subtract(qty);
                BigDecimal afterReserved = beforeReserved.subtract(qty);
                Long txnId = insertTxn(order.id, part.getId(), branchId, TXN_CONSUME, qty,
                        beforeOnHand, afterOnHand, beforeReserved, afterReserved, null, null,
                        bizKey, actor);
                return new MovementOutcome(part.getId(), qty, afterOnHand, afterReserved, txnId, false);
            }
            // 版本竞态：只重读余额并重试库存条件更新（part_usage 已累加一次，不得重复累加）。
            // 重读必须是当前读，否则看不到并发方刚提交的新版本与预留量。
            stock = partStockMapper.findByPartAndBranchForUpdate(part.getId(), branchId);
            if (stock == null || nullSafe(stock.getQtyOnHand()).compareTo(qty) < 0
                    || nullSafe(stock.getQtyReserved()).compareTo(qty) < 0) {
                throw new BusinessException(ApiCode.STOCK_INSUFFICIENT,
                        "配件 " + part.getId() + " 库存被并发改动且已不足，请重试");
            }
            beforeOnHand = nullSafe(stock.getQtyOnHand());
            beforeReserved = nullSafe(stock.getQtyReserved());
        }
        throw new BusinessException(ApiCode.STOCK_INSUFFICIENT,
                "配件 " + part.getId() + " 库存被并发改动，请重试");
    }

    // ================================================================ RETURN

    /**
     * 退回未用件（`POST /orders/{id}/parts/returns`）：`qty_on_hand += qty`，**不动** `qty_reserved`。
     *
     * @param order      工单
     * @param part       配件
     * @param qty        数量
     * @param reasonCode 1 换件失败 / 2 错件 / 3 质检退回清点 / 4 其他
     * @param reasonNote 原因补充（4 时必填）
     * @param requestId  请求标识
     * @return 移动结果
     */
    public MovementOutcome returnStock(RepairOrder order, Part part, BigDecimal qty, int reasonCode,
                                       String reasonNote, String requestId) {
        long branchId = branchOf(order);
        String bizKey = bizKeyOf(order.id, part.getId(), TXN_RETURN, requestId);
        MovementOutcome replayed = replay(bizKey, order.id, part.getId(), branchId, TXN_RETURN,
                qty, reasonCode);
        if (replayed != null) {
            return replayed;
        }
        String actor = AuditActor.current();
        // ck_pu_balance 的可退量判据：consumed - returned >= qty，由条件 UPDATE 原子判定
        if (partUsageMapper.returnStock(order.id, part.getId(), qty, actor) != 1) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                    "配件 " + part.getId() + " 可退回量不足（累计消耗 - 已退回 < 请求量）");
        }
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            // 第一次普通读；竞态后的重读必须用**当前读**。若只把 FOR UPDATE 结果赋给局部变量后
            // continue，下一轮顶部又会普通读覆盖它，重试会永远看到旧 version → 误报 409。
            PartStock stock = attempt == 0
                    ? partStockMapper.findByPartAndBranch(part.getId(), branchId)
                    : partStockMapper.findByPartAndBranchForUpdate(part.getId(), branchId);
            if (stock == null) {
                throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                        "配件 " + part.getId() + " 缺少库存余额行，无法退回");
            }
            BigDecimal beforeOnHand = nullSafe(stock.getQtyOnHand());
            BigDecimal beforeReserved = nullSafe(stock.getQtyReserved());
            int affected = partStockMapper.returnStock(part.getId(), branchId, qty,
                    versionOf(stock), actor);
            if (affected != 1) {
                continue;
            }
            BigDecimal afterOnHand = beforeOnHand.add(qty);
            Long txnId = insertTxn(order.id, part.getId(), branchId, TXN_RETURN, qty,
                    beforeOnHand, afterOnHand, beforeReserved, beforeReserved, reasonCode, reasonNote,
                    bizKey, actor);
            return new MovementOutcome(part.getId(), qty, afterOnHand, beforeReserved, txnId, false);
        }
        throw new ConcurrentInsertConflictException("库存退回时发生并发冲突，请重试");
    }

    // ================================================================ RELEASE

    /**
     * 释放预留（`POST /orders/{id}/parts/releases`）：复用 {@link ReservationReleaser#releaseOne}。
     *
     * <p>返回后的 `qtyOnHand` / `qtyReserved` 反映库内最新余额（释放只减预留）。
     *
     * @param order      工单
     * @param partId     配件 id
     * @param qty        释放量
     * @param reasonCode 1 报价作废 / 2 订单取消 / 3 换件 / 4 其他
     * @param reasonNote 原因补充（4 时必填）
     * @param requestId  请求标识
     * @return 移动结果
     */
    public MovementOutcome release(RepairOrder order, long partId, BigDecimal qty, int reasonCode,
                                   String reasonNote, String requestId) {
        long branchId = branchOf(order);
        ReservationReleaser.ReleaseOutcome outcome = reservationReleaser.releaseOne(order.id, branchId,
                partId, qty, reasonCode, reasonNote, requestId);
        PartStock stock = partStockMapper.findByPartAndBranch(partId, branchId);
        BigDecimal onHand = stock == null ? BigDecimal.ZERO : nullSafe(stock.getQtyOnHand());
        BigDecimal reserved = stock == null ? BigDecimal.ZERO : nullSafe(stock.getQtyReserved());
        return new MovementOutcome(partId, qty, onHand, reserved, outcome.txnId(), !outcome.applied());
    }

    // ================================================================ helpers

    private Long insertTxn(Long orderId, Long partId, long branchId, int txnType, BigDecimal qty,
                           BigDecimal beforeOnHand, BigDecimal afterOnHand,
                           BigDecimal beforeReserved, BigDecimal afterReserved,
                           Integer reasonCode, String reasonNote, String bizKey, String actor) {
        PartLedgerMapper.MovementTxnRow row = new PartLedgerMapper.MovementTxnRow();
        row.partId = partId;
        row.branchId = branchId;
        row.orderId = orderId;
        row.txnType = txnType;
        row.qty = qty.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        row.beforeOnHand = beforeOnHand;
        row.afterOnHand = afterOnHand;
        row.beforeReserved = beforeReserved;
        row.afterReserved = afterReserved;
        row.reasonCode = reasonCode;
        row.reasonNote = reasonNote;
        row.bizKey = bizKey;
        row.operator = actor;
        try {
            partLedgerMapper.insertTxn(row);
            return row.id;
        } catch (DataIntegrityViolationException conflict) {
            // 并发：同 bizKey 的另一事务已提交。本事务的库存改动必须整体回滚，不能"吃掉"异常。
            PartTxnKeyRow raced;
            try {
                raced = partLedgerMapper.findTxnByBizKeyForUpdate(bizKey);
            } catch (org.springframework.dao.PessimisticLockingFailureException lockFailure) {
                throw new ConcurrentInsertConflictException("并发写入该业务键时发生锁冲突，请重试");
            }
            if (sameMovement(raced, orderId, partId, branchId, txnType, qty, reasonCode)) {
                throw new ConcurrentInsertConflictException(
                        "相同业务键的库存流水已由并发请求写入，请重新获取订单详情后重试");
            }
            throw new BizKeyConflictException("业务键 " + bizKey + " 已被参数不同的库存流水占用");
        }
    }

    /**
     * 内层业务键重放判定（`api-spec §5.5` `C16`）。
     *
     * @return 命中同参 → 结果；命中异参 → 抛 422；未命中 → null（继续正常写入）
     */
    private MovementOutcome replay(String bizKey, Long orderId, Long partId, long branchId, int txnType,
                                   BigDecimal qty, Integer reasonCode) {
        PartTxnKeyRow existing = partLedgerMapper.findTxnByBizKey(bizKey);
        if (existing == null) {
            return null;
        }
        if (!sameMovement(existing, orderId, partId, branchId, txnType, qty, reasonCode)) {
            throw new BizKeyConflictException("业务键 " + bizKey + " 已被参数不同的库存流水占用，"
                    + "请更换 requestId 后重试");
        }
        PartStock stock = partStockMapper.findByPartAndBranch(partId, branchId);
        BigDecimal onHand = stock == null ? BigDecimal.ZERO : nullSafe(stock.getQtyOnHand());
        BigDecimal reserved = stock == null ? BigDecimal.ZERO : nullSafe(stock.getQtyReserved());
        return new MovementOutcome(partId, qty, onHand, reserved, existing.id, true);
    }

    private static boolean sameMovement(PartTxnKeyRow existing, Long orderId, Long partId, Long branchId,
                                        int txnType, BigDecimal qty, Integer reasonCode) {
        return existing != null
                && existing.txnType != null && existing.txnType == txnType
                && Objects.equals(existing.orderId, orderId)
                && Objects.equals(existing.partId, partId)
                && Objects.equals(existing.branchId, branchId)
                && existing.qty != null && existing.qty.compareTo(qty) == 0
                && (reasonCode == null ? existing.reasonCode == null
                                       : Objects.equals(existing.reasonCode, reasonCode));
    }

    private static int versionOf(PartStock stock) {
        return stock.getVersion() == null ? 0 : stock.getVersion();
    }

    private static long branchOf(RepairOrder order) {
        return order.branchId == null ? 1L : order.branchId;
    }

    private static String bizKeyOf(Long orderId, Long partId, int txnType, String requestId) {
        return orderId + ":" + partId + ":" + txnType + ":" + requestId;
    }

    private static BigDecimal nullSafe(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
