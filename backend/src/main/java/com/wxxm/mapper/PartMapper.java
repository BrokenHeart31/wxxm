package com.wxxm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wxxm.domain.device.DeviceKind;
import com.wxxm.entity.Part;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * part 读取路径（`GET /api/parts`，endpoints-quote-part §8）。
 *
 * <p>口径：只查 {@code deleted_at IS NULL}；{@code keyword} 走 {@code LIKE '%x%'} 同时匹配 code / name
 * （首版接受全表扫，`part` 是小表；数据量增长时改 FULLTEXT，记为技术债）。
 *
 * <p>分页**不引入** {@code mybatis-plus-jsqlparser}（`pom.xml` 未声明该依赖，禁止为此加依赖）：
 * 显式 {@code LIMIT #{offset}, #{size}} + 独立 {@code COUNT(*)}，两条 SQL 共用同一 WHERE 子句。
 */
@Mapper
public interface PartMapper extends BaseMapper<Part> {

    String PAGE_FILTER = """
            FROM part
            WHERE 1=1
            <choose>
              <when test="settlementOrderId != null">
                AND EXISTS (SELECT 1 FROM part_usage pu
                            WHERE pu.order_id = #{settlementOrderId} AND pu.part_id = part.id)
              </when>
              <otherwise>AND deleted_at IS NULL</otherwise>
            </choose>
            <if test="keyword != null">
              AND (code LIKE CONCAT('%', #{keyword}, '%') OR name LIKE CONCAT('%', #{keyword}, '%')
                   OR category LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="status != null">AND status = #{status}</if>
            <if test="deviceKind != null">AND device_kind = #{deviceKind}</if>
            <if test="candidates and deviceKind == null">AND device_kind IS NULL</if>
            <if test="category != null">AND category = #{category}</if>
            """;

    @Select("""
            <script>
            SELECT id, code, name, unit, ref_price, status, device_kind, category,
                   compatible_brand, compatible_model, deleted_at
            """ + PAGE_FILTER + """
             ORDER BY code ASC, id ASC
             LIMIT #{offset}, #{size}
            </script>
            """)
    List<Part> findPage(@Param("keyword") String keyword, @Param("status") Integer status,
                        @Param("deviceKind") DeviceKind deviceKind, @Param("category") String category,
                        @Param("candidates") boolean candidates, @Param("settlementOrderId") Long settlementOrderId,
                        @Param("offset") int offset, @Param("size") int size);

    @Select("<script>SELECT COUNT(*) " + PAGE_FILTER + "</script>")
    long countPage(@Param("keyword") String keyword, @Param("status") Integer status,
                   @Param("deviceKind") DeviceKind deviceKind, @Param("category") String category,
                   @Param("candidates") boolean candidates, @Param("settlementOrderId") Long settlementOrderId);

    /**
     * 按主键取配件，**包含已软删**（退回/释放必须能处理已停用件，否则库存永远卡住）。
     *
     * <p>与 {@link #findActiveById} 的区别只说一件事：是否过滤 `deleted_at`。
     */
    @Select("""
            SELECT id, code, name, unit, ref_price, status, device_kind, category, compatible_brand, compatible_model, deleted_at,
                   created_by, created_at, updated_by, updated_at
              FROM part
             WHERE id = #{id}
             LIMIT 1
            """)
    Part findById(@Param("id") Long id);

    /** 按主键取**未删除**配件；软删或不存在均返回 null（调用方翻译成 404）。 */
    @Select("""
            SELECT id, code, name, unit, ref_price, status, device_kind, category, compatible_brand, compatible_model, deleted_at,
                   created_by, created_at, updated_by, updated_at
              FROM part
             WHERE id = #{id}
               AND deleted_at IS NULL
             LIMIT 1
            """)
    Part findActiveById(@Param("id") Long id);
}
