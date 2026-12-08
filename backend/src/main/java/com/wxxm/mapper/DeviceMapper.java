package com.wxxm.mapper;

import com.wxxm.domain.device.DeviceKind;
import com.wxxm.entity.Device;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * `device` 访问（DDL `V2__master_data.sql` §3.8；契约 `endpoints-quote-part.md §11`）。
 *
 * <p>口径：只查 `deleted_at IS NULL`；`sn` **精确**匹配（`uk_device_sn`）；客户是全局主数据，
 * **不加网点过滤**（`§11 ⑤` 明确"客服仅见本网点客户？**否**"）。
 *
 * <p>分页不引入 `mybatis-plus-jsqlparser`（`pom.xml` 禁改）：显式 `LIMIT/OFFSET` + 独立 `COUNT(*)`。
 */
@Mapper
public interface DeviceMapper {

    String COLUMNS = "id, customer_id, brand, model, device_kind, sn, purchase_date, purchase_channel, warranty_months, "
            + "deleted_at, created_by, created_at, updated_by, updated_at";

    /**
     * 按 `sn` 取**未删除**设备（"一机一档"命中判断）。
     *
     * @param sn 设备序列号
     * @return 设备；不存在返回 null
     */
    @Select("SELECT " + COLUMNS + " FROM device WHERE sn = #{sn} AND deleted_at IS NULL LIMIT 1")
    Device findActiveBySn(@Param("sn") String sn);

    /**
     * 按主键取**未删除**设备。
     *
     * @param id 设备 id
     * @return 设备；不存在 / 已软删返回 null
     */
    @Select("SELECT " + COLUMNS + " FROM device WHERE id = #{id} AND deleted_at IS NULL LIMIT 1")
    Device findActiveById(@Param("id") Long id);

    /**
     * 对设备行加**悲观写锁**，用于串行化"同一设备并发建单"（`ADR-0090` / `R115`）。
     *
     * <p>为什么必须锁设备行、而不是先 `SELECT COUNT(*)` 再插入：两个并发请求都能查到
     * "没有活动工单"，然后同时插入成功。设备行是这两个请求**唯一必然相同**的加锁对象，
     * 拿到 `FOR UPDATE` 之后，第二个请求会阻塞到第一个提交，再查就能看到刚插入的工单。
     *
     * <p>锁随建单事务一起释放（提交或回滚），不额外引入锁表或分布式锁。
     *
     * @param id 设备 id
     * @return 设备（仅用于确认行存在并持有锁）；不存在返回 null
     */
    @Select("SELECT " + COLUMNS + " FROM device WHERE id = #{id} AND deleted_at IS NULL FOR UPDATE")
    Device lockActiveById(@Param("id") Long id);

    /**
     * 新建设备（`sn` 撞 `uk_device_sn` 时抛 `1062`，由上层事务内重查一次再决定复用）。
     *
     * @param device 设备（`customerId`/`brand`/`model`/`sn` 必填）
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO device (customer_id, brand, model, device_kind, sn, purchase_date, purchase_channel, warranty_months,
                                deleted_at, created_by, created_at, updated_by, updated_at)
            VALUES (#{customerId}, #{brand}, #{model}, #{deviceKind}, #{sn}, #{purchaseDate}, #{purchaseChannel},
                    #{warrantyMonths}, NULL, #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Device device);

    /**
     * 分页查询（`created_at DESC, id DESC`，`api-spec §1`）。
     *
     * @param sn         序列号精确（可空）
     * @param customerId 归属客户（可空）
     * @param brand      品牌模糊（可空）
     * @param offset     偏移
     * @param size       条数
     * @return 设备列表
     */
    @Select("""
            <script>
            SELECT id, customer_id, brand, model, device_kind, sn, purchase_date, purchase_channel, warranty_months
              FROM device
             WHERE deleted_at IS NULL
            <if test="sn != null and sn != ''"> AND sn = #{sn}</if>
            <if test="customerId != null"> AND customer_id = #{customerId}</if>
            <if test="brand != null and brand != ''">
               AND brand LIKE CONCAT('%', #{brand}, '%')</if>
             ORDER BY created_at DESC, id DESC
             LIMIT #{offset}, #{size}
            </script>
            """)
    List<Device> findPage(@Param("sn") String sn,
                          @Param("customerId") Long customerId,
                          @Param("brand") String brand,
                          @Param("offset") int offset,
                          @Param("size") int size);

    /** 与 {@link #findPage} **同一 WHERE** 的计数。 */
    @Select("""
            <script>
            SELECT COUNT(*)
              FROM device
             WHERE deleted_at IS NULL
            <if test="sn != null and sn != ''"> AND sn = #{sn}</if>
            <if test="customerId != null"> AND customer_id = #{customerId}</if>
            <if test="brand != null and brand != ''">
               AND brand LIKE CONCAT('%', #{brand}, '%')</if>
            </script>
            """)
    long countPage(@Param("sn") String sn,
                   @Param("customerId") Long customerId,
                   @Param("brand") String brand);

    /**
     * 条件更新设备基础信息（仅 `PATCH` 用；`PATCH` 不改 `repair_order` 时也需保护）。
     *
     * <p>`sn` 变更会撞 `uk_device_sn` → `1062` → 服务层翻成 `4103`（`endpoints-order.md §5 ⑤`）。
     *
     * @param id              设备 id
     * @param brand           品牌（null 不改）
     * @param model           型号（null 不改）
     * @param sn              序列号（null 不改）
     * @param purchaseDate    购买日期（null 不改）
     * @param purchaseChannel 购买渠道（null 不改）
     * @param warrantyMonths  质保月数（null 不改）
     * @param actor           操作者
     * @return 受影响行数（1 成功 / 0 设备不存在）
     */
    @org.apache.ibatis.annotations.Update("""
            <script>
            UPDATE device
               SET updated_by = #{actor}, updated_at = NOW(3)
                   <if test="brand != null">, brand = #{brand}</if>
                   <if test="model != null">, model = #{model}</if>
                   <if test="deviceKind != null">, device_kind = #{deviceKind}</if>
                   <if test="sn != null">, sn = #{sn}</if>
                   <if test="purchaseDate != null">, purchase_date = #{purchaseDate}</if>
                   <if test="purchaseChannel != null">, purchase_channel = #{purchaseChannel}</if>
                   <if test="warrantyMonths != null">, warranty_months = #{warrantyMonths}</if>
             WHERE id = #{id} AND deleted_at IS NULL
            </script>
            """)
    int patchDevice(@Param("id") Long id,
                    @Param("brand") String brand,
                    @Param("model") String model,
                    @Param("sn") String sn,
                    @Param("deviceKind") DeviceKind deviceKind,
                    @Param("purchaseDate") java.time.LocalDate purchaseDate,
                    @Param("purchaseChannel") String purchaseChannel,
                    @Param("warrantyMonths") Integer warrantyMonths,
                    @Param("actor") String actor);
}
