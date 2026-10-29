package com.wxxm.mapper;

import com.wxxm.vo.PartUsageQtyRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.util.List;

/**
 * `part_usage` 的工单维度累计汇总（`V5__inventory.sql` §3.17）。
 *
 * <p><b>它不是库存事实来源</b>（`ADR-0041`）：真实数量变更只在 `part_stock_txn`。
 * 本表只承载"某单某件累计预留/消耗/退回"，用于报告快照与 `CONSUME` 的累计前置判断。
 *
 * <p>三条口径（与 `endpoints-quote-part` §5~§7 一致）：
 * <ul>
 *   <li>`reserved_qty` 是**累计值**，`RELEASE` **不回落**（`V9-3`）——"未结预留"必须走台账聚合；</li>
 *   <li>`unit_price_snapshot` **只在首次插入时**写 `part.ref_price`，重跑不得覆盖；</li>
 *   <li>`ck_pu_balance` 要求 `returned_qty <= consumed_qty`，退回用条件 UPDATE 原子判定，不先查后写。</li>
 * </ul>
 */
@Mapper
public interface PartUsageMapper {

    /**
     * 预留累加（不存在则插入，`unit_price_snapshot` 取首次的 `part.ref_price`）。
     *
     * <p>使用 MySQL 8.0.19+ 的**行别名**（`AS new`）而非已弃用的 `VALUES()`（`R18`）。
     *
     * @return 影响行数（1 插入 / 2 更新，均视为成功）
     */
    @Insert("""
            INSERT INTO part_usage (order_id, part_id, branch_id, reserved_qty, consumed_qty, returned_qty,
                                    unit_price_snapshot, created_by, updated_by)
            VALUES (#{orderId}, #{partId}, #{branchId}, #{qty}, 0.00, 0.00,
                    #{unitPrice}, #{actor}, #{actor}) AS new
            ON DUPLICATE KEY UPDATE reserved_qty = part_usage.reserved_qty + new.reserved_qty,
                                    updated_by = new.updated_by,
                                    updated_at = NOW(3)
            """)
    int reserve(@Param("orderId") Long orderId,
                @Param("partId") Long partId,
                @Param("branchId") Long branchId,
                @Param("qty") BigDecimal qty,
                @Param("unitPrice") BigDecimal unitPrice,
                @Param("actor") String actor);

    /**
     * 消耗累加，并**原子校验**累计预留足够（`reserved_qty - consumed_qty >= qty`）。
     *
     * @return 0 行 = 未预留 / 预留不足（调用方映射 `4103`，且整事务回滚）
     */
    @Update("""
            UPDATE part_usage
               SET consumed_qty = consumed_qty + #{qty},
                   updated_by = #{actor},
                   updated_at = NOW(3)
             WHERE order_id = #{orderId}
               AND part_id = #{partId}
               AND reserved_qty - consumed_qty >= #{qty}
            """)
    int consume(@Param("orderId") Long orderId,
                @Param("partId") Long partId,
                @Param("qty") BigDecimal qty,
                @Param("actor") String actor);

    /**
     * 退回累加，并**原子校验**可退量（`consumed_qty - returned_qty >= qty`）。
     *
     * @return 0 行 = 超退 / 无消耗（调用方映射 `4103`）
     */
    @Update("""
            UPDATE part_usage
               SET returned_qty = returned_qty + #{qty},
                   updated_by = #{actor},
                   updated_at = NOW(3)
             WHERE order_id = #{orderId}
               AND part_id = #{partId}
               AND consumed_qty - returned_qty >= #{qty}
            """)
    int returnStock(@Param("orderId") Long orderId,
                    @Param("partId") Long partId,
                    @Param("qty") BigDecimal qty,
                    @Param("actor") String actor);

    /** 单行读取（响应汇总与诊断用）；无行返回 null。 */
    @Select("""
            SELECT part_id, reserved_qty, consumed_qty, returned_qty, unit_price_snapshot
              FROM part_usage
             WHERE order_id = #{orderId}
               AND part_id = #{partId}
             LIMIT 1
            """)
    PartUsageQtyRow findByOrderAndPart(@Param("orderId") Long orderId, @Param("partId") Long partId);

    /** 本单全部配件累计（按 `part_id` 升序，稳定顺序）。 */
    @Select("""
            SELECT part_id, reserved_qty, consumed_qty, returned_qty, unit_price_snapshot
              FROM part_usage
             WHERE order_id = #{orderId}
             ORDER BY part_id ASC
            """)
    List<PartUsageQtyRow> listByOrder(@Param("orderId") Long orderId);
}
