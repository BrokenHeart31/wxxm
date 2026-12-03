package com.wxxm.mapper;

import com.wxxm.dto.RepairOrderUpdate;
import com.wxxm.entity.RepairOrder;
import com.wxxm.vo.OrderListRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * `repair_order` 访问（DDL `V3__order_core.sql` §3.11）。
 *
 * <p>三条写纪律（`api-spec §6.1` + `AGENTS §7`）：
 * <ol>
 *   <li>**任何** UPDATE 都带 `WHERE id = ? AND version = ?`，并 `version = version + 1`；
 *       受影响 0 行**不是"没数据"**而是"状态已变"，必须翻译成 `409` + `4106`（不得统一 500）；</li>
 *   <li>动作类更新额外带 `AND status = ?`（`fromStatus`），双保险防"读后被人改状态"；</li>
 *   <li>`DELIVER` 必须**一条** UPDATE 写完 6 列，否则 `ck_ro_delivered`/`ck_ro_warranty_end` 报 `3819`。</li>
 * </ol>
 */
@Mapper
public interface RepairOrderMapper {
    @Select("""
            SELECT EXISTS(SELECT 1 FROM quote_version WHERE order_id = #{orderId})
                OR EXISTS(SELECT 1 FROM part_stock_txn WHERE order_id = #{orderId})
            """)
    boolean hasQuoteOrPartMovement(@Param("orderId") Long orderId);


    String COLUMNS = """
            id, order_no, customer_id, device_id, branch_id, status, fault_desc,
            current_diagnosis_revision_id, current_quote_version_id, current_report_version_id,
            warranty_status, warranty_rule_code, warranty_basis, warranty_decided_by, warranty_decided_at,
            warranty_original_value, warranty_months, warranty_end_at, quote_status, nff,
            blocked_reason, blocked_since, repair_note, inspection_fee, paid_amount,
            receiver_name, receiver_phone, signature_attachment_id, delivered_at,
            related_order_id, source_case_id, cancel_reason_code, version,
            created_by, created_at, updated_by, updated_at
            """;

    /**
     * 按主键读取（不存在返回 null，由调用方翻成 404）。
     *
     * @param id 工单 id
     * @return 聚合根
     */
    @Select("SELECT " + COLUMNS + " FROM repair_order WHERE id = #{id}")
    RepairOrder findById(@Param("id") Long id);

    /** Serialize diagnosis evidence writes with transitions of the same order. */
    @Select("SELECT " + COLUMNS + " FROM repair_order WHERE id = #{id} FOR UPDATE")
    RepairOrder lockById(@Param("id") Long id);

    /**
     * 查这台设备当前**未结束**的工单（`ADR-0090` / `R115`）。
     *
     * <p>"未结束" = 状态不在终态（70 已交付 / 80 已取消）。调用方必须**先**用
     * {@link com.wxxm.mapper.DeviceMapper#lockActiveById} 锁住设备行，否则这条查询不构成并发保证。
     *
     * @param deviceId 设备 id
     * @return 活动工单；没有返回 null（多于一张也只返回最早的一张，用于给出可读提示）
     */
    @Select("SELECT " + COLUMNS
            + " FROM repair_order"
            + " WHERE device_id = #{deviceId} AND status NOT IN (70, 80)"
            + " ORDER BY id ASC"
            + " LIMIT 1")
    RepairOrder findActiveByDeviceId(@Param("deviceId") Long deviceId);

    /**
     * 建单 INSERT（`status=10`、`version=0`、`quote_status=0`、`warranty_status=0`、`nff=0` 由实体显式赋值）。
     *
     * @param order 聚合根
     * @return 影响行数（恒 1）
     */
    @Insert("""
            INSERT INTO repair_order (order_no, customer_id, device_id, branch_id, status, fault_desc,
                                      warranty_status, quote_status, nff, related_order_id, source_case_id,
                                      version, created_by, created_at, updated_by, updated_at)
            VALUES (#{orderNo}, #{customerId}, #{deviceId}, #{branchId}, #{status}, #{faultDesc},
                    #{warrantyStatus}, #{quoteStatus}, #{nff}, #{relatedOrderId}, #{sourceCaseId},
                    0, #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(RepairOrder order);

    /**
     * **唯一的条件更新入口**（`version+1` + 可选的 `AND status = fromStatus`）。
     *
     * <p>仅供 `OrderActionService` / `OrderService`（PATCH）/ `DiagnosisService` 使用；
     * 命名带 `apply` 提醒调用方：它返回的是"受影响行数"，0 行必须翻译成 `4106`，**不是**静默成功。
     *
     * @param u 更新参数（`id`/`expectedVersion`/`actor` 必填）
     * @return 受影响行数（1 成功 / 0 版本或状态已变）
     */
    @Update("""
            <script>
            UPDATE repair_order
               SET version = version + 1,
                   updated_by = #{actor},
                   updated_at = NOW(3)
                   <if test="status != null">, status = #{status}</if>
                   <if test="faultDesc != null">, fault_desc = #{faultDesc}</if>
                   <if test="currentDiagnosisRevisionId != null">
                     , current_diagnosis_revision_id = #{currentDiagnosisRevisionId}</if>
                   <if test="quoteStatus != null">, quote_status = #{quoteStatus}</if>
                   <if test="clearQuotePointer">, current_quote_version_id = NULL</if>
                   <if test="setQuotePointer != null">, current_quote_version_id = #{setQuotePointer}</if>
                   <if test="setReportPointer != null">, current_report_version_id = #{setReportPointer}</if>
                   <if test="nff != null">, nff = #{nff}</if>
                   <if test="repairNote != null">, repair_note = #{repairNote}</if>
                   <if test="inspectionFee != null">, inspection_fee = #{inspectionFee}</if>
                   <if test="cancelReasonCode != null">, cancel_reason_code = #{cancelReasonCode}</if>
                   <if test="delivered">
                     , delivered_at = NOW(3)
                     , receiver_name = #{receiverName}
                     , receiver_phone = #{receiverPhone}
                     , signature_attachment_id = #{signatureAttachmentId}
                     , paid_amount = #{paidAmount}
                     , warranty_months = #{warrantyMonths}
                     , warranty_end_at = #{warrantyEndAt}</if>
             WHERE id = #{id}
               AND version = #{expectedVersion}
               <if test="fromStatus != null"> AND status = #{fromStatus}</if>
            </script>
            """)
    int applyUpdate(RepairOrderUpdate u);

    /**
     * 保修人工裁决（`warranty-decisions`）：写 6 列 `warranty_*` + `version+1`。
     *
     * <p>`warranty_original_value = COALESCE(warranty_original_value, ?)` —— **只写一次原值**，
     * 第二次裁决不会覆盖第一次留下的原值（`endpoints-order.md §9 ⑤⑨`、`shouldKeepOriginalWarrantyValue`）。
     *
     * @param id            工单 id
     * @param expectedVersion 期望版本
     * @param status        当前状态（条件更新第二重保护；允许 `20`/`30`）
     * @param warrantyStatus 新值
     * @param originalValue  本次裁决前的值
     * @param ruleCode      `MANUAL_DECISION`
     * @param basis         裁决理由（落 `warranty_basis`）
     * @param decidedBy     裁决人 username
     * @return 受影响行数
     */
    @Update("""
            UPDATE repair_order
               SET warranty_status = #{warrantyStatus},
                   warranty_original_value = COALESCE(warranty_original_value, #{originalValue}),
                   warranty_rule_code = #{ruleCode},
                   warranty_basis = #{basis},
                   warranty_decided_by = #{decidedBy},
                   warranty_decided_at = NOW(3),
                   version = version + 1,
                   updated_by = #{decidedBy},
                   updated_at = NOW(3)
             WHERE id = #{id}
               AND version = #{expectedVersion}
               AND status = #{status}
            """)
    int applyWarrantyDecision(@Param("id") Long id,
                             @Param("expectedVersion") Integer expectedVersion,
                             @Param("status") Integer status,
                             @Param("warrantyStatus") Integer warrantyStatus,
                             @Param("originalValue") Integer originalValue,
                             @Param("ruleCode") String ruleCode,
                             @Param("basis") String basis,
                             @Param("decidedBy") String decidedBy);

    /**
     * 分页查询（`created_at DESC, id DESC` 固定排序，`api-spec §1`）。
     *
     * @param statusList 状态多值过滤；null / 空 = 不过滤
     * @param customerId 客户过滤（`CUSTOMER` 主体由服务端强制）
     * @param deviceSn   设备序列号精确
     * @param orderNo    单号精确
     * @param createdFrom 创建时间下界（含）
     * @param createdTo   创建时间上界（含）
     * @param branchId   网点过滤（已由 `DataScope` 收敛，null = 跨网点）
     * @param offset     偏移
     * @param size       条数
     * @return 投影行
     */
    @Select("""
            <script>
            SELECT ro.id AS order_id, ro.order_no, ro.status,
                   c.name AS customer_name, c.phone AS customer_phone,
                   d.brand AS device_brand, d.model AS device_model, d.sn AS device_sn,
                   ro.branch_id, ro.created_at, ro.delivered_at, ro.warranty_status
              FROM repair_order ro
              JOIN customer c ON c.id = ro.customer_id
              JOIN device d ON d.id = ro.device_id
             WHERE 1 = 1
            <if test="statusList != null and statusList.size() > 0">
               AND ro.status IN
               <foreach collection="statusList" item="st" open="(" separator="," close=")">#{st}</foreach>
            </if>
            <if test="customerId != null"> AND ro.customer_id = #{customerId}</if>
            <if test="deviceSn != null and deviceSn != ''"> AND d.sn = #{deviceSn}</if>
            <if test="orderNo != null and orderNo != ''"> AND ro.order_no = #{orderNo}</if>
            <if test="createdFrom != null"> AND ro.created_at &gt;= #{createdFrom}</if>
            <if test="createdTo != null"> AND ro.created_at &lt;= #{createdTo}</if>
            <if test="branchId != null"> AND ro.branch_id = #{branchId}</if>
             ORDER BY ro.created_at DESC, ro.id DESC
             LIMIT #{offset}, #{size}
            </script>
            """)
    List<OrderListRow> findPage(@Param("statusList") List<Integer> statusList,
                                @Param("customerId") Long customerId,
                                @Param("deviceSn") String deviceSn,
                                @Param("orderNo") String orderNo,
                                @Param("createdFrom") LocalDateTime createdFrom,
                                @Param("createdTo") LocalDateTime createdTo,
                                @Param("branchId") Long branchId,
                                @Param("offset") int offset,
                                @Param("size") int size);

    /**
     * 与 {@link #findPage} **同一 WHERE** 的计数（`total` 与列表必须同口径）。
     */
    @Select("""
            <script>
            SELECT COUNT(*)
              FROM repair_order ro
              JOIN customer c ON c.id = ro.customer_id
              JOIN device d ON d.id = ro.device_id
             WHERE 1 = 1
            <if test="statusList != null and statusList.size() > 0">
               AND ro.status IN
               <foreach collection="statusList" item="st" open="(" separator="," close=")">#{st}</foreach>
            </if>
            <if test="customerId != null"> AND ro.customer_id = #{customerId}</if>
            <if test="deviceSn != null and deviceSn != ''"> AND d.sn = #{deviceSn}</if>
            <if test="orderNo != null and orderNo != ''"> AND ro.order_no = #{orderNo}</if>
            <if test="createdFrom != null"> AND ro.created_at &gt;= #{createdFrom}</if>
            <if test="createdTo != null"> AND ro.created_at &lt;= #{createdTo}</if>
            <if test="branchId != null"> AND ro.branch_id = #{branchId}</if>
            </script>
            """)
    long countPage(@Param("statusList") List<Integer> statusList,
                   @Param("customerId") Long customerId,
                   @Param("deviceSn") String deviceSn,
                   @Param("orderNo") String orderNo,
                   @Param("createdFrom") LocalDateTime createdFrom,
                   @Param("createdTo") LocalDateTime createdTo,
                   @Param("branchId") Long branchId);

    /**
     * 同 `sn` 的**已取消**原单是否已被派生（`sourceOrderId` 前置：未被派生）。
     *
     * @param sourceOrderId 原单 id
     * @return 已派生的新单数量（0 表示未被派生）
     */
    @Select("SELECT COUNT(*) FROM repair_order WHERE related_order_id = #{sourceOrderId}")
    long countDerivedFrom(@Param("sourceOrderId") Long sourceOrderId);
}
