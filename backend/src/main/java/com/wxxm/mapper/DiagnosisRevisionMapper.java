package com.wxxm.mapper;

import com.wxxm.entity.DiagnosisRevision;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * `diagnosis_revision` 访问（**只插入 + 只读**：诊断不可变，`D-I2`）。
 *
 * <p>本接口刻意**不提供 UPDATE / DELETE**：契约层没有 `PUT`/`PATCH`（`C10`），
 * 服务层也不应存在改历史诊断的代码路径。
 */
@Mapper
public interface DiagnosisRevisionMapper {

    String COLUMNS = "id, order_id, revision_no, fault_type, result, symptom, root_cause, suggested_action, "
            + "parts_plan_json, qc_required, material_change, change_summary, supersedes_id, "
            + "created_by, created_at, updated_by, updated_at";

    /**
     * 插入新版本。
     *
     * @param revision 诊断版本
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO diagnosis_revision (order_id, revision_no, fault_type, result, symptom, root_cause,
                                            suggested_action, parts_plan_json, qc_required, material_change,
                                            change_summary, supersedes_id,
                                            created_by, created_at, updated_by, updated_at)
            VALUES (#{orderId}, #{revisionNo}, #{faultType}, #{result}, #{symptom}, #{rootCause},
                    #{suggestedAction}, #{partsPlanJson}, #{qcRequired}, #{materialChange},
                    #{changeSummary}, #{supersedesId},
                    #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(DiagnosisRevision revision);

    /**
     * 取某单的**最新一版**（`revision_no` 最大）：`material_change` 比对对象。
     *
     * @param orderId 工单 id
     * @return 最新版本；无版本返回 null
     */
    @Select("SELECT " + COLUMNS + " FROM diagnosis_revision WHERE order_id = #{orderId} "
            + "ORDER BY revision_no DESC LIMIT 1")
    DiagnosisRevision findLatest(@Param("orderId") Long orderId);

    /**
     * 取当前 `revision_no` 的最大值。
     *
     * @param orderId 工单 id
     * @return 最大版本号；无版本返回 0
     */
    @Select("SELECT COALESCE(MAX(revision_no), 0) FROM diagnosis_revision WHERE order_id = #{orderId}")
    int findMaxRevisionNo(@Param("orderId") Long orderId);

    /**
     * 按主键读取。
     *
     * @param id 版本 id
     * @return 版本；不存在返回 null
     */
    @Select("SELECT " + COLUMNS + " FROM diagnosis_revision WHERE id = #{id}")
    DiagnosisRevision findById(@Param("id") Long id);

    /**
     * 版本列表，**`revision_no ASC`**（`endpoints-order.md §7` 尾注"排序例外（第二处）：
     * 本端点 `revision_no ASC`（版本序列语义）"是唯一权威）。
     *
     * <p>与 `findLatest` 的 `DESC LIMIT 1` 不冲突：那个是"取最新一版"（单行，靠 `MAX` 语义），
     * 这个是"工单诊断版本的时间线"，方向按契约固定为升序。**不要**把两者改成同一方向。
     *
     * @param orderId 工单 id
     * @param offset  偏移
     * @param size    条数
     * @return 版本列表（`revision_no` 升序）
     */
    @Select("SELECT " + COLUMNS + " FROM diagnosis_revision WHERE order_id = #{orderId} "
            + "ORDER BY revision_no ASC LIMIT #{offset}, #{size}")
    List<DiagnosisRevision> findPageAsc(@Param("orderId") Long orderId,
                                        @Param("offset") int offset,
                                        @Param("size") int size);

    /**
     * 版本总数。
     *
     * @param orderId 工单 id
     * @return 行数
     */
    @Select("SELECT COUNT(*) FROM diagnosis_revision WHERE order_id = #{orderId}")
    long countByOrder(@Param("orderId") Long orderId);

    /**
     * 本单全部诊断版本 id（附件归属聚合用；`biz_type=1` 的证据可挂在任一版本上）。
     *
     * @param orderId 工单 id
     * @return 版本 id 列表（升序）
     */
    @Select("SELECT id FROM diagnosis_revision WHERE order_id = #{orderId} ORDER BY revision_no ASC")
    List<Long> findIdsByOrder(@Param("orderId") Long orderId);
}
