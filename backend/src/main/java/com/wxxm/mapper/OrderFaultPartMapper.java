package com.wxxm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wxxm.entity.OrderFaultPart;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 工单故障部件读写（`V20`）。 */
@Mapper
public interface OrderFaultPartMapper extends BaseMapper<OrderFaultPart> {

    @Select("""
            SELECT * FROM order_fault_part WHERE order_id = #{orderId} ORDER BY id ASC
            """)
    List<OrderFaultPart> findByOrder(@Param("orderId") Long orderId);

    @Delete("""
            DELETE FROM order_fault_part WHERE order_id = #{orderId} AND part_id = #{partId}
            """)
    int deleteByOrderAndPart(@Param("orderId") Long orderId, @Param("partId") String partId);

    @Select("""
            SELECT COUNT(*) FROM order_fault_part WHERE order_id = #{orderId} AND part_id = #{partId}
            """)
    int countByOrderAndPart(@Param("orderId") Long orderId, @Param("partId") String partId);
}
