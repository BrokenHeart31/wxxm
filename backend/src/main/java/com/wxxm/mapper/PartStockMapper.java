package com.wxxm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wxxm.entity.PartStock;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;

/**
 * part_stock 余额行读写（`V5`；`GET /api/parts/{id}/stock` + 配件台账四条端点）。
 *
 * <p><b>并发纪律</b>：本接口**没有**"先查再算再写"的路径。四条写语句都是
 * `WHERE ... AND version = #{version} AND <数量守卫>` 的**条件 UPDATE**：
 * <ul>
 *   <li>0 行 = 版本被并发改动**或**数量守卫不成立；调用方必须重读后区分（不足 → `4201`，竞态 → 重试一次）；</li>
 *   <li>数量守卫写在 UPDATE 内（`qty_on_hand - qty_reserved >= qty` / `qty_on_hand >= qty AND qty_reserved >= qty`），
 *       数据库层面杜绝负库存（`ck_pst_after_nonneg` 是第二道保险）；</li>
 *   <li>`version = version + 1` 与业务列同一条语句，不依赖 MyBatis-Plus 乐观锁插件（`ADR-0049`）。</li>
 * </ul>
 */
@Mapper
public interface PartStockMapper extends BaseMapper<PartStock> {

    /** 按 `uk_part_stock(part_id, branch_id)` 取唯一余额行；无行返回 null。 */
    @Select("""
            SELECT id, part_id, branch_id, qty_on_hand, qty_reserved, version,
                   created_by, created_at, updated_by, updated_at
              FROM part_stock
             WHERE part_id = #{partId}
               AND branch_id = #{branchId}
             LIMIT 1
            """)
    PartStock findByPartAndBranch(@Param("partId") Long partId, @Param("branchId") Long branchId);

    /**
     * 当前读余额行（`FOR UPDATE`）。仅用于**释放**路径：释放量必须按"本单未结预留"判定，
     * 而该值来自流水聚合，需要先锁住余额行让同配件的释放串行化（普通快照读看不到并发已提交的释放）。
     */
    @Select("""
            SELECT id, part_id, branch_id, qty_on_hand, qty_reserved, version,
                   created_by, created_at, updated_by, updated_at
              FROM part_stock
             WHERE part_id = #{partId}
               AND branch_id = #{branchId}
             LIMIT 1
             FOR UPDATE
            """)
    PartStock findByPartAndBranchForUpdate(@Param("partId") Long partId, @Param("branchId") Long branchId);

    /**
     * 预留：`qty_reserved += qty`，要求可用量足够。
     *
     * @return 1 成功 / 0 版本变化或可用量不足
     */
    @Update("""
            UPDATE part_stock
               SET qty_reserved = qty_reserved + #{qty},
                   version = version + 1,
                   updated_by = #{actor},
                   updated_at = NOW(3)
             WHERE part_id = #{partId}
               AND branch_id = #{branchId}
               AND version = #{version}
               AND qty_on_hand - qty_reserved >= #{qty}
            """)
    int reserveStock(@Param("partId") Long partId,
                     @Param("branchId") Long branchId,
                     @Param("qty") BigDecimal qty,
                     @Param("version") int version,
                     @Param("actor") String actor);

    /**
     * 消耗：`qty_on_hand -= qty` **且** `qty_reserved -= qty`（同一条语句、同一版本）。
     *
     * @return 1 成功 / 0 版本变化或任一数量不足
     */
    @Update("""
            UPDATE part_stock
               SET qty_on_hand = qty_on_hand - #{qty},
                   qty_reserved = qty_reserved - #{qty},
                   version = version + 1,
                   updated_by = #{actor},
                   updated_at = NOW(3)
             WHERE part_id = #{partId}
               AND branch_id = #{branchId}
               AND version = #{version}
               AND qty_on_hand >= #{qty}
               AND qty_reserved >= #{qty}
            """)
    int consumeStock(@Param("partId") Long partId,
                     @Param("branchId") Long branchId,
                     @Param("qty") BigDecimal qty,
                     @Param("version") int version,
                     @Param("actor") String actor);

    /**
     * 退回：`qty_on_hand += qty`，**不动** `qty_reserved`（退回针对已消耗量）。
     *
     * @return 1 成功 / 0 版本变化
     */
    @Update("""
            UPDATE part_stock
               SET qty_on_hand = qty_on_hand + #{qty},
                   version = version + 1,
                   updated_by = #{actor},
                   updated_at = NOW(3)
             WHERE part_id = #{partId}
               AND branch_id = #{branchId}
               AND version = #{version}
            """)
    int returnStock(@Param("partId") Long partId,
                    @Param("branchId") Long branchId,
                    @Param("qty") BigDecimal qty,
                    @Param("version") int version,
                    @Param("actor") String actor);

    /**
     * 释放：`qty_reserved -= qty`，**绝不碰** `qty_on_hand`（碰了就是虚增库存）。
     *
     * <p>条件更新以版本 + 预留量判定；`ReservationReleaser` 的 `releaseStock` 是同一语义的
     * 历史入口（`/actions` 副作用），两者共享同一条 SQL 口径与同一张流水表。
     *
     * @return 1 成功 / 0 版本变化或预留不足
     */
    @Update("""
            UPDATE part_stock
               SET qty_reserved = qty_reserved - #{qty},
                   version = version + 1,
                   updated_by = #{actor},
                   updated_at = NOW(3)
             WHERE part_id = #{partId}
               AND branch_id = #{branchId}
               AND version = #{version}
               AND qty_reserved >= #{qty}
            """)
    int releaseStockWithVersion(@Param("partId") Long partId,
                                @Param("branchId") Long branchId,
                                @Param("qty") BigDecimal qty,
                                @Param("version") int version,
                                @Param("actor") String actor);
}
