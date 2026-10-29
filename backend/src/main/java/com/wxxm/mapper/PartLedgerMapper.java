package com.wxxm.mapper;

import com.wxxm.vo.OutstandingPartRow;
import com.wxxm.vo.PartUsageRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.util.List;

/**
 * 配件台账的**聚合读 + 释放写**（`V5__inventory.sql`；`api-spec §6` 的 `C-11` 口径）。
 *
 * <p>**本接口只承担 `/actions` 的内部释放路径**（B2/B3/E4/NFF 的 `RELEASE` 副作用），
 * 与 `T-P210` 将提供的 `POST /parts/releases` 端点共享同一 SQL 口径但**不重复实现业务**
 * ——后者另需 `reasonNote`、内层 `biz_key` 幂等回放等端点级语义，由 `T-P210` 负责。
 *
 * <p>三条硬约束：
 * <ol>
 *   <li>`RELEASE` **只减 `qty_reserved`，绝不碰 `qty_on_hand`**（碰了就是虚增库存）；</li>
 *   <li>释放量由**条件 UPDATE** 判定（`WHERE qty_reserved >= ?`），0 行即"超释放"，不先查后写；</li>
 *   <li>`part_usage` **不写**（累计口径不含释放，`V9-3`）。</li>
 * </ol>
 */
@Mapper
public interface PartLedgerMapper {

    /** 台账聚合表达式（`2` 预留 +`qty`；`3` 释放 −`qty`；`4` 消耗 −`qty`；其余不计）。 */
    String OUTSTANDING_EXPR =
            "SUM(CASE txn_type WHEN 2 THEN qty WHEN 3 THEN -qty WHEN 4 THEN -qty ELSE 0 END)";

    /**
     * 本单**未结预留**逐配件明细（`HAVING outstanding > 0`）。
     *
     * @param orderId 工单 id
     * @return 明细行（空集 = 无未结预留）
     */
    @Select("SELECT part_id, " + OUTSTANDING_EXPR + " AS outstanding FROM part_stock_txn "
            + "WHERE order_id = #{orderId} GROUP BY part_id HAVING outstanding > 0")
    List<OutstandingPartRow> findOutstanding(@Param("orderId") Long orderId);

    /**
     * 本单**某配件**的未结预留（台账聚合；无流水返回 `0.00`）。
     *
     * <p>释放端点必须用它做"不得超过本单未结预留"的判据：`part_stock.qty_reserved` 是**网点级**聚合，
     * 别的工单也占用同一行，直接拿它当上限会允许 A 单释放掉 B 单的预留。
     *
     * @param orderId 工单 id
     * @param partId  配件 id
     * @return 未结预留（`>= 0`）
     */
    @Select("SELECT COALESCE(" + OUTSTANDING_EXPR + ", 0) FROM part_stock_txn "
            + "WHERE order_id = #{orderId} AND part_id = #{partId}")
    BigDecimal findOutstandingOfPart(@Param("orderId") Long orderId, @Param("partId") Long partId);

    /**
     * 追加 `RESERVE(2)` / `CONSUME(4)` / `RETURN(5)` 流水（`RELEASE(3)` 仍走
     * {@link #insertReleaseTxn}，两条 SQL 同一张表、同一组列语义）。
     *
     * <p>`qty` 一律正数绝对值，方向由 `txn_type` 决定（`ADR-0041`）；
     * `ck_pst_after_nonneg` 要求 `after_reserved <= after_on_hand`，故五个快照列必须先算后插。
     *
     * @param row 流水行
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty,
                                        before_on_hand, after_on_hand, before_reserved, after_reserved,
                                        reason_code, reason_note, biz_key, operator, operated_at,
                                        created_by, created_at, updated_by, updated_at)
            VALUES (#{partId}, #{branchId}, #{orderId}, #{txnType}, #{qty},
                    #{beforeOnHand}, #{afterOnHand}, #{beforeReserved}, #{afterReserved},
                    #{reasonCode}, #{reasonNote}, #{bizKey}, #{operator}, NOW(3),
                    #{operator}, NOW(3), #{operator}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertTxn(MovementTxnRow row);

    /**
     * 按 `biz_key` 回读一条库存流水（`uk_pst_biz_key` 的冲突判定入口）。
     *
     * <p>契约 `api-spec §3.2`：`uk_pst_biz_key` 冲突时**先读已有流水**——
     * 参数一致 → 幂等成功（调用方跳过写入）；不一致 → `422` + `4202` + `BIZ_KEY_CONFLICT`。
     *
     * @param bizKey 业务键（`orderId:partId:TYPE:requestId`）
     * @return 流水关键列；不存在返回 null
     */
    @Select("SELECT id, part_id, branch_id, order_id, txn_type, qty, reason_code "
            + "FROM part_stock_txn WHERE biz_key = #{bizKey}")
    com.wxxm.vo.PartTxnKeyRow findTxnByBizKey(@Param("bizKey") String bizKey);

    /**
     * 按 `biz_key` **当前读**回读（`SELECT ... FOR UPDATE`，用于 `1062` 冲突后的分支判定）。
     *
     * <p><b>为什么不能用 {@link #findTxnByBizKey}</b>：普通 `SELECT` 在 `REPEATABLE READ` 下走一致性快照，
     * 只能看到"本事务第一条读语句之前"已提交的数据。并发方是在本事务进行中才提交的，快照里根本没有它
     * ——回读必然为 `null`，于是 `409`（可重试）会被永远误判成 `422`（不可重试），
     * 契约 `api-spec §3.2` 的"并发撞键 → 409"就成了死代码。
     *
     * <p>`FOR UPDATE` 是**当前读**：绕过快照、读最新已提交版本并加行锁，才能看到刚被并发方插入的那一行。
     * 调用点必须已在事务内（`OrderActionService#act` 的 `@Transactional`）。
     *
     * @param bizKey 业务键（`orderId:partId:TYPE:requestId`）
     * @return 最新已提交的流水关键列；不存在返回 null
     */
    @Select("SELECT id, part_id, branch_id, order_id, txn_type, qty, reason_code "
            + "FROM part_stock_txn WHERE biz_key = #{bizKey} FOR UPDATE")
    com.wxxm.vo.PartTxnKeyRow findTxnByBizKeyForUpdate(@Param("bizKey") String bizKey);

    /**
     * 本单**已消耗**总量（`part_usage.consumed_qty` 累计值，N5 / B3 用）。
     *
     * @param orderId 工单 id
     * @return 累计消耗数量（无行返回 0）
     */
    @Select("SELECT COALESCE(SUM(consumed_qty), 0) FROM part_usage WHERE order_id = #{orderId}")
    BigDecimal sumConsumed(@Param("orderId") Long orderId);

    /**
     * 本单**实际消耗**逐配件明细（报告快照"配件明细"要素，`07 §4.5 R-I2`）。
     *
     * <p>取 `part_usage.consumed_qty > 0` 的行并 join `part` 拿名称/单位：
     * 报告是交付凭证，写"实际装进机器的件"，不写"客户同意换的件"（后者由 `partsPlanned` 承担）。
     *
     * @param orderId 工单 id
     * @return 消耗明细（无消耗返回空集）
     */
    @Select("SELECT pu.part_id, p.name, p.unit, pu.consumed_qty FROM part_usage pu "
            + "JOIN part p ON p.id = pu.part_id "
            + "WHERE pu.order_id = #{orderId} AND pu.consumed_qty > 0 ORDER BY pu.part_id ASC")
    List<PartUsageRow> findUsage(@Param("orderId") Long orderId);

    /**
     * 条件释放预留：`qty_reserved -= qty`（不碰 `qty_on_hand`）。
     *
     * @param partId   配件 id
     * @param branchId 网点 id（取工单 `branch_id`）
     * @param qty      释放量（正数）
     * @param actor    操作者
     * @return 受影响行数（0 = 预留量不足，调用方须整事务回滚）
     */
    @Update("""
            UPDATE part_stock
               SET qty_reserved = qty_reserved - #{qty},
                   version = version + 1,
                   updated_by = #{actor},
                   updated_at = NOW(3)
             WHERE part_id = #{partId}
               AND branch_id = #{branchId}
               AND qty_reserved >= #{qty}
            """)
    int releaseStock(@Param("partId") Long partId,
                     @Param("branchId") Long branchId,
                     @Param("qty") BigDecimal qty,
                     @Param("actor") String actor);

    /**
     * 追加 `RELEASE(3)` 流水（`ck_pst_reason` 要求 `txn_type=3` 时 `reason_code` 非空）。
     *
     * @param row 流水行
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty,
                                        before_on_hand, after_on_hand, before_reserved, after_reserved,
                                        reason_code, reason_note, biz_key, operator, operated_at,
                                        created_by, created_at, updated_by, updated_at)
            VALUES (#{partId}, #{branchId}, #{orderId}, 3, #{qty},
                    #{beforeOnHand}, #{afterOnHand}, #{beforeReserved}, #{afterReserved},
                    #{reasonCode}, #{reasonNote}, #{bizKey}, #{operator}, NOW(3),
                    #{operator}, NOW(3), #{operator}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertReleaseTxn(ReleaseTxnRow row);

    /**
     * `RESERVE(2)` / `CONSUME(4)` / `RETURN(5)` 流水载体。
     */
    class MovementTxnRow {
        public Long id;
        public Long partId;
        public Long branchId;
        public Long orderId;
        public Integer txnType;
        public BigDecimal qty;
        public BigDecimal beforeOnHand;
        public BigDecimal afterOnHand;
        public BigDecimal beforeReserved;
        public BigDecimal afterReserved;
        public Integer reasonCode;
        public String reasonNote;
        public String bizKey;
        public String operator;
    }

    /**
     * `RELEASE` 流水载体（只放 SQL 需要的字段，避免为一个内部副作用造一个完整实体）。
     */
    class ReleaseTxnRow {
        public Long id;
        public Long partId;
        public Long branchId;
        public Long orderId;
        public BigDecimal qty;
        public BigDecimal beforeOnHand;
        public BigDecimal afterOnHand;
        public BigDecimal beforeReserved;
        public BigDecimal afterReserved;
        public Integer reasonCode;
        public String reasonNote;
        public String bizKey;
        public String operator;
    }
}
