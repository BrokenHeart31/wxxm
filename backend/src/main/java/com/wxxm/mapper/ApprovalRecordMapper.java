package com.wxxm.mapper;

import com.wxxm.entity.ApprovalRecord;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * `approval_record` 访问（`endpoints-order.md §11`；`approval_record` **只追加、无唯一键**）。
 *
 * <p>"同一 `(bizType, bizId)` 只允许一条通过"**只能靠服务层先查后插**（`V9-1` 已知边界），
 * 因此本接口把查询方法命名为 {@link #countApproved}，让调用方必须显式处理"已存在通过记录 → 4107"。
 */
@Mapper
public interface ApprovalRecordMapper {

    String COLUMNS = "id, biz_type, biz_id, requested_by, approver, decision, comment, approved_at, "
            + "created_by, created_at, updated_by, updated_at";

    /**
     * 插入一条审批决策。
     *
     * @param record 审批记录（`approved_at` 由服务端赋值）
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO approval_record (biz_type, biz_id, requested_by, approver, decision, comment,
                                         approved_at, created_by, created_at, updated_by, updated_at)
            VALUES (#{bizType}, #{bizId}, #{requestedBy}, #{approver}, #{decision}, #{comment},
                    NOW(3), #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ApprovalRecord record);

    /**
     * 统计某业务对象上**已通过**的审批条数（`decision=1`）。
     *
     * @param bizType 业务类型
     * @param bizId   业务对象 id
     * @return 条数（>0 表示不得再通过）
     */
    @Select("SELECT COUNT(*) FROM approval_record WHERE biz_type = #{bizType} AND biz_id = #{bizId} "
            + "AND decision = 1")
    long countApproved(@Param("bizType") Integer bizType, @Param("bizId") Long bizId);

    /**
     * 取某业务对象上最近一条**已通过**的审批（`NFF_CLOSE` 用它取 `comment` 合成 `reason`）。
     *
     * @param bizType 业务类型
     * @param bizId   业务对象 id
     * @return 审批记录；无则 null
     */
    @Select("SELECT " + COLUMNS + " FROM approval_record WHERE biz_type = #{bizType} AND biz_id = #{bizId} "
            + "AND decision = 1 ORDER BY id DESC LIMIT 1")
    ApprovalRecord findLatestApproved(@Param("bizType") Integer bizType, @Param("bizId") Long bizId);

    /**
     * 按主键读取（动作里校验 `approvalId` 归属与结论）。
     *
     * @param id 审批记录 id
     * @return 记录；不存在返回 null
     */
    @Select("SELECT " + COLUMNS + " FROM approval_record WHERE id = #{id}")
    ApprovalRecord findById(@Param("id") Long id);
}
