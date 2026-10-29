package com.wxxm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wxxm.entity.PartStock;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * part_stock 读取路径（`GET /api/parts/{id}/stock`，endpoints-quote-part §9）。
 *
 * <p>只读：本任务**不造行**、不做条件更新。无行时由服务层返回全 0 且 {@code stockInitialized=false}。
 */
@Mapper
public interface PartStockMapper extends BaseMapper<PartStock> {

    /** 按 {@code uk_part_stock(part_id, branch_id)} 取唯一余额行；无行返回 null。 */
    @Select("""
            SELECT id, part_id, branch_id, qty_on_hand, qty_reserved, version,
                   created_by, created_at, updated_by, updated_at
              FROM part_stock
             WHERE part_id = #{partId}
               AND branch_id = #{branchId}
             LIMIT 1
            """)
    PartStock findByPartAndBranch(@Param("partId") Long partId, @Param("branchId") Long branchId);
}
