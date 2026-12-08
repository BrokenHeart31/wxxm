package com.wxxm.mapper;

import com.wxxm.entity.AfterSalesCase;
import com.wxxm.vo.AfterSalesCaseRow;
import com.wxxm.vo.CaseListItem;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * `after_sales_case` 访问（`V7__after_sales.sql` §3.21；`T-P211`）。
 *
 * <p><b>本接口不提供任何写 `repair_order` 的能力</b>（`A-I1`：售后全流程原单零写入）。
 * 唯一间接写单的地方是 `REWORK` 的 `CLOSE` 派生新单，走 {@code RepairOrderMapper.insert}（新建，不改旧）。
 *
 * <p>状态变更**只有一条路径** {@link #applyAction}：条件更新 `WHERE id=? AND status=?`，
 * 受影响 0 行即"状态已变"，由服务层翻成 `4402`（不是 `409`：这是业务状态而非版本冲突）。
 * 禁止"先查后改"——两个并发的 `CLOSE` 都通过预检时会写成两条关闭事实。
 */
@Mapper
public interface AfterSalesCaseMapper {

    /** 实体列（新建 / 流转后回读）。 */
    String COLUMNS = "id, case_no, order_id, type, status, reason, refund_amount, approval_id, new_order_id, "
            + "opened_at, closed_at, close_note, created_by, created_at, updated_by, updated_at";

    /**
     * 旧式投影列（保持 `AfterSalesCaseRow` 与既有调用方不变）。
     *
     * <p>比 {@link #COLUMNS} 多取 `approval_id`/`closed_at`/`close_note`（对既有读取方是新增列，不破坏映射）。
     */
    String ROW_COLUMNS = "id, case_no, order_id, type, status, reason, refund_amount, approval_id, new_order_id, "
            + "opened_at, closed_at, close_note, created_by";

    /** 列表投影列（`caseId` 由 `id` 重命名；`isActive` 取 STORED 生成列 `active_case`）。 */
    String LIST_COLUMNS = "c.id AS caseId, c.case_no AS caseNo, c.order_id AS orderId, c.type AS type, "
            + "c.status AS status, c.reason AS reason, c.refund_amount AS refundAmount, "
            + "c.opened_at AS openedAt, c.closed_at AS closedAt, c.new_order_id AS newOrderId, "
            + "c.active_case AS activeFlag, c.created_by AS createdBy, "
            + "approval.id AS refundApprovalId, approval.decision AS refundApprovalDecision";

    /** 列表过滤条件（`page` 与 `countPage` 共用一份字面量，防两处漂移）。 */
    String LIST_WHERE = """
             WHERE 1 = 1
               <if test="orderId != null">AND c.order_id = #{orderId}</if>
               <if test="caseNo != null">AND c.case_no = #{caseNo}</if>
               <if test="types != null and types.size() > 0">
                 AND c.type IN <foreach collection="types" item="t" open="(" separator="," close=")">#{t}</foreach>
               </if>
               <if test="statuses != null and statuses.size() > 0">
                 AND c.status IN <foreach collection="statuses" item="s" open="(" separator="," close=")">#{s}</foreach>
               </if>
               <if test="branchId != null">AND o.branch_id = #{branchId}</if>
            """;

    /**
     * 按主键读取实体（新建/流转所需全部列）。
     *
     * @param id 事件 id
     * @return 事件；不存在返回 null
     */
    @Select("SELECT " + COLUMNS + " FROM after_sales_case WHERE id = #{id}")
    AfterSalesCase findEntityById(@Param("id") Long id);

    @Select("SELECT " + COLUMNS + " FROM after_sales_case WHERE id = #{id} FOR UPDATE")
    AfterSalesCase lockEntityById(@Param("id") Long id);

    /**
     * 按主键读取投影行（`ApprovalService` 的退款审批前置、`OrderService` 的 `sourceCaseId` 校验用）。
     *
     * @param id 事件 id
     * @return 投影行；不存在返回 null
     */
    @Select("SELECT " + ROW_COLUMNS + " FROM after_sales_case WHERE id = #{id}")
    AfterSalesCaseRow findById(@Param("id") Long id);

    @Select("SELECT " + ROW_COLUMNS + " FROM after_sales_case WHERE id = #{id} FOR UPDATE")
    AfterSalesCaseRow lockById(@Param("id") Long id);

    /**
     * 统计同单同类型的**活跃**事件数（`status IN (1,2,3)`，与 `uk_asc_active` 同一集合）。
     *
     * <p>这是**预检**：真正的唯一性由 `uk_asc_active` 保证。并发下预检都会通过，随后两方之一撞 `1062`
     * → 服务层翻成 `4402`。只靠预检会漏，只靠 `1062` 会让错误消息不可读，两者都要。
     *
     * @param orderId 原单 id
     * @param type    事件类型
     * @return 活跃事件数
     */
    @Select("SELECT COUNT(*) FROM after_sales_case WHERE order_id = #{orderId} AND type = #{type} "
            + "AND status IN (1,2,3)")
    long countActive(@Param("orderId") Long orderId, @Param("type") Integer type);

    /**
     * 新建事件（`active_case` 由 `status` 派生，不手写）。
     *
     * @param row 事件（`caseNo`/`orderId`/`type`/`status`/`reason`/`openedAt`/`createdBy` 已填）
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO after_sales_case (case_no, order_id, type, status, reason, refund_amount,
                                          opened_at, created_by, created_at, updated_by, updated_at)
            VALUES (#{caseNo}, #{orderId}, #{type}, #{status}, #{reason}, #{refundAmount},
                    #{openedAt}, #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AfterSalesCase row);

    /**
     * **唯一**的状态变更入口：条件更新（`WHERE id=? AND status=?`）。
     *
     * <p>只写流转相关的列 —— 不写 `reason`（开启原因不可改）、不写 `case_no`/`order_id`/`type`
     * （事件身份不可改）、不写 `refund_amount`（金额在创建时定死；金额变更必须新开事件）。
     *
     * @param id           事件 id
     * @param expectedFrom 期望的当前状态（乐观条件）
     * @param to           目标状态
     * @param closeNote    `CLOSE` 的结论（其余动作传 null）
     * @param approvalId   `REFUND` 的 `CLOSE` 审批 id（其余传 null）
     * @param newOrderId   `REWORK` 的 `CLOSE` 新单 id（其余传 null）
     * @param actor        操作者
     * @return 受影响行数（1 成功 / 0 状态已变 → `4402`）
     */
    @Update("""
            UPDATE after_sales_case
               SET status = #{to},
                   close_note = #{closeNote},
                   closed_at = IF(#{to} IN (4,5), NOW(3), closed_at),
                   approval_id = #{approvalId},
                   new_order_id = #{newOrderId},
                   updated_by = #{actor},
                   updated_at = NOW(3)
             WHERE id = #{id} AND status = #{expectedFrom}
            """)
    int applyAction(@Param("id") Long id,
                    @Param("expectedFrom") Integer expectedFrom,
                    @Param("to") Integer to,
                    @Param("closeNote") String closeNote,
                    @Param("approvalId") Long approvalId,
                    @Param("newOrderId") Long newOrderId,
                    @Param("actor") String actor);

    /**
     * 列表分页（`GET /api/after-sales-cases`，契约 §8）。
     *
     * <p>`branchId` 非空时按**原单所属网点**过滤（`join repair_order`）：售后事件没有网点列，
     * 数据范围必须落在原单上，否则跨网点可见性无法表达。
     *
     * @param orderId  原单过滤（可空）
     * @param types    类型多值（可空）
     * @param statuses 状态多值（可空）
     * @param caseNo   事件号精确（可空）
     * @param branchId 网点过滤（null = 跨网点）
     * @param size     条数
     * @param offset   偏移
     * @return 当前页
     */
    @Select("<script>SELECT " + LIST_COLUMNS
            + " FROM after_sales_case c JOIN repair_order o ON o.id = c.order_id"
            + " LEFT JOIN approval_record approval ON approval.id = ("
            + "   SELECT a.id FROM approval_record a WHERE c.type = 2 AND a.biz_type = 3 AND a.biz_id = c.id"
            + "   ORDER BY (a.id = c.approval_id) DESC, a.decision ASC, a.id DESC LIMIT 1)"
            + LIST_WHERE
            + " ORDER BY c.id DESC LIMIT #{size} OFFSET #{offset}</script>")
    List<CaseListItem> page(@Param("orderId") Long orderId,
                            @Param("types") List<Integer> types,
                            @Param("statuses") List<Integer> statuses,
                            @Param("caseNo") String caseNo,
                            @Param("branchId") Long branchId,
                            @Param("size") long size,
                            @Param("offset") int offset);

    /**
     * 列表计数（与 {@link #page} 同一过滤条件，逐条对应）。
     *
     * @param orderId  原单过滤
     * @param types    类型多值
     * @param statuses 状态多值
     * @param caseNo   事件号精确
     * @param branchId 网点过滤
     * @return 总条数
     */
    @Select("<script>SELECT COUNT(*) FROM after_sales_case c JOIN repair_order o ON o.id = c.order_id"
            + LIST_WHERE
            + "</script>")
    long countPage(@Param("orderId") Long orderId,
                   @Param("types") List<Integer> types,
                   @Param("statuses") List<Integer> statuses,
                   @Param("caseNo") String caseNo,
                   @Param("branchId") Long branchId);
}
