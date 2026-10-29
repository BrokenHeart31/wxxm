package com.wxxm.mapper;

import com.wxxm.entity.QcCheck;
import com.wxxm.entity.QcItem;
import com.wxxm.vo.QcItemRow;
import com.wxxm.vo.QcItemRow;
import com.wxxm.vo.QcRoundRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * `qc_check` / `qc_item` 访问（`V6__qc_report.sql` §3.18 / §3.19）。
 *
 * <p>**写路径只有 INSERT，没有任何 `UPDATE` / `DELETE`**——这是"已提交轮次只读"（`07 §3.5`）
 * 在代码层的唯一保证：第一次不合格的结论是事实，退回后开**新一轮**新行，
 * 绝不改写历史 `qc_item` 或历史 `result`。
 *
 * <p>守卫口径（`endpoints-order.md §12` 第 5、7 行）：
 * <ul>
 *   <li>`PASS_QC`：指定 `qcCheckId` 必须存在且 `result=1`（无 `conclusion=2`、无 `conclusion=3`）；</li>
 *   <li>`QC_RETURN`：该轮 ≥1 项 `conclusion=2`；</li>
 *   <li>**无任何轮次 → `4103`**（不是 500、不是空成功）。</li>
 * </ul>
 */
@Mapper
public interface QcCheckMapper {

    /**
     * 取某单指定轮次（`null` = 最新一轮）。
     *
     * @param orderId   工单 id
     * @param qcCheckId 指定轮次 id（可为 null）
     * @return 轮次；不存在返回 null
     */
    @Select("""
            <script>
            SELECT id, order_id, round_no, result, inspector, checked_at, remark
              FROM qc_check
             WHERE order_id = #{orderId}
            <if test="qcCheckId != null"> AND id = #{qcCheckId}</if>
             ORDER BY round_no DESC
             LIMIT 1
            </script>
            """)
    QcRoundRow findLatestRound(@Param("orderId") Long orderId, @Param("qcCheckId") Long qcCheckId);

    /**
     * 按主键取轮次（报告快照按 `qc_check_id` 精确回读，不用"最新一轮"猜）。
     *
     * @param id 轮次 id
     * @return 实体；不存在返回 null
     */
    @Select("""
            SELECT id, order_id, round_no, result, inspector, checked_at, remark,
                   created_by, created_at, updated_by, updated_at
              FROM qc_check
             WHERE id = #{id}
            """)
    QcCheck findById(@Param("id") Long id);

    /**
     * 统计某轮次里不合格项数量（`conclusion=2`）——`QC_RETURN` 前置。
     *
     * @param qcCheckId 轮次 id
     * @return 不合格项数
     */
    @Select("SELECT COUNT(*) FROM qc_item WHERE qc_check_id = #{qcCheckId} AND conclusion = 2")
    long countFailedItems(@Param("qcCheckId") Long qcCheckId);

    /**
     * 统计某轮次里待判定项数量（`conclusion=3`）——存在则阻断 `PASS_QC`。
     *
     * @param qcCheckId 轮次 id
     * @return 待判定项数
     */
    @Select("SELECT COUNT(*) FROM qc_item WHERE qc_check_id = #{qcCheckId} AND conclusion = 3")
    long countPendingItems(@Param("qcCheckId") Long qcCheckId);

    /**
     * 本单全部质检轮次（详情页展示用，`round_no ASC`）。
     *
     * @param orderId 工单 id
     * @return 轮次列表
     */
    @Select("SELECT id, order_id, round_no, result, inspector, checked_at, remark FROM qc_check "
            + "WHERE order_id = #{orderId} ORDER BY round_no ASC")
    List<QcRoundRow> findByOrder(@Param("orderId") Long orderId);

    /**
     * 下一个轮次号（`COALESCE(MAX(round_no),0)+1`，**必须与 INSERT 同事务**）。
     *
     * <p>并发两轮时两个事务会读到同一个 `MAX`，由 `uk_qc_order_round` 兜底：撞键 → 重算重试 1 次
     * （`endpoints-qc-report.md §1 ⑨`）。
     *
     * @param orderId 工单 id
     * @return 下一个轮次号（无历史轮次时为 1）
     */
    @Select("SELECT COALESCE(MAX(round_no), 0) + 1 FROM qc_check WHERE order_id = #{orderId}")
    int nextRoundNo(@Param("orderId") Long orderId);

    /**
     * 本单**最新一轮通过**的轮次（报告生成的追溯三列之一；NFF 单不写）。
     *
     * @param orderId 工单 id
     * @return 轮次；无通过轮次返回 null
     */
    @Select("SELECT id, order_id, round_no, result, inspector, checked_at, remark FROM qc_check "
            + "WHERE order_id = #{orderId} AND result = 1 ORDER BY round_no DESC LIMIT 1")
    QcRoundRow findLatestPassed(@Param("orderId") Long orderId);

    /**
     * INSERT 轮次头（`result`/`inspector`/`checked_at` **一次写全**，满足 `ck_qc_checked`）。
     *
     * @param check 轮次（`roundNo`/`result`/`inspector`/`checkedAt` 必填，`createdBy` 必填）
     * @return 影响行数（恒 1）
     */
    @Insert("""
            INSERT INTO qc_check (order_id, round_no, result, inspector, checked_at, remark,
                                  created_by, created_at, updated_by, updated_at)
            VALUES (#{orderId}, #{roundNo}, #{result}, #{inspector}, #{checkedAt}, #{remark},
                    #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(QcCheck check);

    /**
     * INSERT 一条检查项（**只插入**，永不 UPDATE）。
     *
     * @param item 检查项（`qcCheckId`/`checkCode`/`checkName`/`conclusion`/`createdBy` 必填）
     * @return 影响行数（恒 1）
     */
    @Insert("""
            INSERT INTO qc_item (qc_check_id, check_code, check_name, expected, actual, conclusion, remark,
                                 created_by, created_at, updated_by, updated_at)
            VALUES (#{qcCheckId}, #{checkCode}, #{checkName}, #{expected}, #{actual}, #{conclusion}, #{remark},
                    #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertItem(QcItem item);

    /**
     * 某轮次的全部检查项（`id ASC` = 录入序，`09 §1.7` 第 5 条：顺序本身是信息，不排序）。
     *
     * @param qcCheckId 轮次 id
     * @return 明细（空集表示该轮无明细，属数据异常）
     */
    @Select("""
            SELECT id, qc_check_id, check_code, check_name, expected, actual, conclusion, remark
              FROM qc_item
             WHERE qc_check_id = #{qcCheckId}
             ORDER BY id ASC
            """)
    List<QcItemRow> findItems(@Param("qcCheckId") Long qcCheckId);
}
