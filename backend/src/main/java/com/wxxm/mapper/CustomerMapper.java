package com.wxxm.mapper;

import com.wxxm.entity.Customer;
import com.wxxm.vo.CustomerRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * `customer` 访问（DDL `V2__master_data.sql` §3.7；契约 `endpoints-quote-part.md §10`）。
 *
 * <p>口径：
 * <ul>
 *   <li>逻辑删除 = `deleted_at IS NULL`（**不用** MP 的 `@TableLogic`，全项目统一显式 SQL）；</li>
 *   <li>活跃唯一键是 `uk_customer_phone(phone, active_flag)`，`active_flag` 是生成列 ⇒ 同一手机号
 *       在"旧行已删"后可以重建客户（`ADR-0038`），因此查询必须显式过滤 `deleted_at`；</li>
 *   <li>`customer` 是**全局主数据**，不加网点过滤（`endpoints-quote-part §11 ⑤` 同一口径）。</li>
 * </ul>
 */
@Mapper
public interface CustomerMapper {

    String COLUMNS = "id, name, phone, type, remark, deleted_at, created_by, created_at, updated_by, updated_at";

    /** 只读 customer（api-spec 第 2.1 节 /auth/me 第 7 项）。 */
    @Select("""
            SELECT id, name, phone
              FROM customer
             WHERE id = #{id}
               AND deleted_at IS NULL
             LIMIT 1
            """)
    CustomerRow findActiveById(@Param("id") Long id);

    /**
     * 按主键取**未删除**客户实体（建单 `customerId` 路径的存在性校验）。
     *
     * @param id 客户 id
     * @return 客户；不存在 / 已软删返回 null
     */
    @Select("SELECT " + COLUMNS + " FROM customer WHERE id = #{id} AND deleted_at IS NULL LIMIT 1")
    Customer findEntityById(@Param("id") Long id);

    /**
     * 按手机号取**活跃**客户（`uk_customer_phone` 命中判断）。
     *
     * @param phone 手机号（明文，11 位）
     * @return 客户；不存在返回 null
     */
    @Select("SELECT " + COLUMNS + " FROM customer WHERE phone = #{phone} AND deleted_at IS NULL LIMIT 1")
    Customer findActiveByPhone(@Param("phone") String phone);

    /**
     * 新建客户。
     *
     * @param customer 客户（`name`/`phone` 必填，`type` 默认 1）
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO customer (name, phone, type, remark, deleted_at, created_by, created_at, updated_by, updated_at)
            VALUES (#{name}, #{phone}, #{type}, #{remark}, NULL, #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Customer customer);

    /**
     * 分页查询（`created_at DESC, id DESC`）。
     *
     * @param keyword 姓名模糊（可空，≤64）
     * @param phone   手机号精确（可空，≤20）
     * @param offset  偏移
     * @param size    条数
     * @return 客户列表
     */
    @Select("""
            <script>
            SELECT id, name, phone, type, remark, created_at
              FROM customer
             WHERE deleted_at IS NULL
            <if test="keyword != null and keyword != ''">
               AND name LIKE CONCAT('%', #{keyword}, '%')</if>
            <if test="phone != null and phone != ''"> AND phone = #{phone}</if>
             ORDER BY created_at DESC, id DESC
             LIMIT #{offset}, #{size}
            </script>
            """)
    List<Customer> findPage(@Param("keyword") String keyword,
                            @Param("phone") String phone,
                            @Param("offset") int offset,
                            @Param("size") int size);

    /** 与 {@link #findPage} **同一 WHERE** 的计数。 */
    @Select("""
            <script>
            SELECT COUNT(*)
              FROM customer
             WHERE deleted_at IS NULL
            <if test="keyword != null and keyword != ''">
               AND name LIKE CONCAT('%', #{keyword}, '%')</if>
            <if test="phone != null and phone != ''"> AND phone = #{phone}</if>
            </script>
            """)
    long countPage(@Param("keyword") String keyword, @Param("phone") String phone);
}
