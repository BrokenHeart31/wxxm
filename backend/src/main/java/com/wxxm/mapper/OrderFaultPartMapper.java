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

    @Select("""
            SELECT * FROM order_fault_part WHERE order_id = #{orderId} AND part_id = #{partId} FOR UPDATE
            """)
    OrderFaultPart findByOrderAndPart(@Param("orderId") Long orderId, @Param("partId") String partId);

    /** 设备档案共用：检查任一历史工单已标记的部件。先持有设备行锁。 */
    @Select("""
            SELECT fp.id FROM order_fault_part fp
            JOIN repair_order ro ON ro.id = fp.order_id
            WHERE ro.device_id = #{deviceId} LIMIT 1 FOR UPDATE OF fp
            """)
    Long findAnyIdByDevice(@Param("deviceId") Long deviceId);

    @Delete("""
            DELETE FROM order_fault_part WHERE order_id = #{orderId} AND part_id = #{partId}
            """)
    int deleteByOrderAndPart(@Param("orderId") Long orderId, @Param("partId") String partId);

    @Select("""
            SELECT COUNT(*) FROM order_fault_part WHERE order_id = #{orderId} AND part_id = #{partId}
            """)
    int countByOrderAndPart(@Param("orderId") Long orderId, @Param("partId") String partId);
}
