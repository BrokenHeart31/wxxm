package com.wxxm.mapper;

import com.wxxm.entity.OrderStatusLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * `order_status_log` 访问（**只 INSERT + 只读查询，无 UPDATE / DELETE 方法**）。
 *
 * <p>这是"流水 = 状态事实"不变量的代码级保证（`docs/design/11-p2-core-loop-arch.md` §2.4 ③）：
 * 表没有唯一键（`V3:107`），故同一请求写多行（`PATCH` 的 N 字段 → N 行 `event_type=6`）不会 `1062`；
 * 反过来，历史流水也不允许被改写或删除——**本接口刻意不提供任何写历史的方法**。
 *
 * <p>写入口统一收敛到 `com.wxxm.service.order.OrderStatusLogWriter`，业务代码不得直接调本 Mapper。
 */
@Mapper
public interface OrderStatusLogMapper {

    /**
     * 追加一行流水。
     *
     * @param row 流水行（`operator` 必填，`operated_at` 取库时钟 `NOW(3)` 保证与 `created_at` 同源）
     * @return 影响行数（恒 1）
     */
    @Insert("""
            INSERT INTO order_status_log (order_id, event_type, action, from_status, to_status, reason,
                                          field_diff, operator, operated_at, request_id,
                                          created_by, created_at, updated_by, updated_at)
            VALUES (#{orderId}, #{eventType}, #{action}, #{fromStatus}, #{toStatus}, #{reason},
                    #{fieldDiff}, #{operator}, NOW(3), #{requestId},
                    #{operator}, NOW(3), #{operator}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(OrderStatusLog row);

    /**
     * 按时间**正序**读取流水（`operated_at ASC, id ASC`，契约唯一的排序例外）。
     *
     * @param orderId    工单 id
     * @param eventTypes 可选 `event_type` 多值过滤；null / 空表示不过滤
     * @param offset     偏移
     * @param size       条数
     * @return 流水行
     */
    @Select("""
            <script>
            SELECT id, order_id, event_type, action, from_status, to_status, reason, field_diff,
                   operator, operated_at, request_id
              FROM order_status_log
             WHERE order_id = #{orderId}
            <if test="eventTypes != null and eventTypes.size() > 0">
               AND event_type IN
               <foreach collection="eventTypes" item="et" open="(" separator="," close=")">#{et}</foreach>
            </if>
            <if test="action != null">AND action = #{action}</if>
             ORDER BY operated_at ASC, id ASC
             LIMIT #{offset}, #{size}
            </script>
            """)
    List<OrderStatusLog> findPage(@Param("orderId") Long orderId,
                                  @Param("eventTypes") List<Integer> eventTypes,
                                  @Param("action") String action,
                                  @Param("offset") int offset,
                                  @Param("size") int size);

    /**
     * 与 {@link #findPage} 完全同构的计数。
     *
     * @param orderId    工单 id
     * @param eventTypes 可选 `event_type` 多值过滤
     * @return 总行数
     */
    @Select("""
            <script>
            SELECT COUNT(*)
              FROM order_status_log
             WHERE order_id = #{orderId}
            <if test="eventTypes != null and eventTypes.size() > 0">
               AND event_type IN
               <foreach collection="eventTypes" item="et" open="(" separator="," close=")">#{et}</foreach>
            </if>
            <if test="action != null">AND action = #{action}</if>
            </script>
            """)
    long countPage(@Param("orderId") Long orderId, @Param("eventTypes") List<Integer> eventTypes,
                   @Param("action") String action);

    /**
     * 某工单流水总行数（测试断言"失败请求不写流水"用）。
     *
     * @param orderId 工单 id
     * @return 行数
     */
    @Select("SELECT COUNT(*) FROM order_status_log WHERE order_id = #{orderId}")
    long countByOrder(@Param("orderId") Long orderId);
}
